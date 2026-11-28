package com.woodearth.downloader.core

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

/**
 * 公共下载目录的进出口。
 *
 * 为什么不直接往 /sdcard/Download 写文件：Android 10 起那需要 MANAGE_EXTERNAL_STORAGE（所有文件访问），
 * 门槛高、审核严、对用户也不友好。MediaStore 是官方给的正路：
 * 不需要任何存储权限，文件出现在文件管理器的「下载」里，卸载 App 也不会被删。
 *
 * 代价是要复制一次（临时占用双倍空间）。对单文件下载来说这笔账划得来。
 */
object Downloads {

    /**
     * 把私有目录里的成品复制进公共 Download，成功后删掉私有副本。
     * 返回 content:// 地址；任何一步失败都返回 null 并**保留**私有文件，用户至少还能在应用目录里找到。
     */
    fun publish(context: Context, file: File): String? {
        if (!file.exists() || file.length() == 0L) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, mimeOf(file.name))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            // IS_PENDING=1：写完之前对文件管理器不可见，避免出现半截文件
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val uri: Uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        } catch (_: Exception) {
            return null
        }

        try {
            val out = resolver.openOutputStream(uri) ?: run {
                resolver.delete(uri, null, null)
                return null
            }
            out.use { os ->
                file.inputStream().use { ins ->
                    ins.copyTo(os, 64 * 1024)
                }
            }
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }

        runCatching {
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null
            )
        }

        file.delete()
        return uri.toString()
    }

    /**
     * 把成品复制到用户用 SAF 选择的目录（`ACTION_OPEN_DOCUMENT_TREE` 拿到的树）。
     * 成功后删掉私有副本。失败返回 null，调用方应退回 [publish]，别把文件弄丢。
     */
    fun publishToTree(context: Context, file: File, treeUri: String): String? = runCatching {
        if (!file.exists() || file.length() == 0L) return null
        val tree = Uri.parse(treeUri)
        val resolver = context.contentResolver
        // 树 URI 本身不是文档 URI，要先定位到根文档
        val rootDoc = DocumentsContract.buildDocumentUriUsingTree(
            tree,
            DocumentsContract.getTreeDocumentId(tree)
        )
        val target = DocumentsContract.createDocument(
            resolver,
            rootDoc,
            mimeOf(file.name),
            file.name
        ) ?: return null

        try {
            resolver.openOutputStream(target)?.use { os ->
                file.inputStream().use { ins -> ins.copyTo(os, 64 * 1024) }
            } ?: run {
                runCatching { resolver.delete(target, null, null) }
                return null
            }
        } catch (_: Exception) {
            runCatching { resolver.delete(target, null, null) }
            return null
        }

        file.delete()
        target.toString()
    }.getOrNull()

    /** 读 SAF 目录的显示名，用于界面回显。拿不到就返回 null。 */
    fun treeName(context: Context, treeUri: String): String? = runCatching {
        val tree = Uri.parse(treeUri)
        val rootDoc = DocumentsContract.buildDocumentUriUsingTree(
            tree,
            DocumentsContract.getTreeDocumentId(tree)
        )
        context.contentResolver.query(rootDoc, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idx < 0) null else c.getString(idx)
        }
    }.getOrNull()

    /** 用系统查看器打开。没有可处理的应用时返回 false，不会崩。 */    fun open(context: Context, uri: String, fileName: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uri), mimeOf(fileName))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // 从 Activity 启动时**不要**加 NEW_TASK：那会重建任务栈，
            // 返回本应用时 Activity 可能被重建，页面状态（页签、滚动位置）就丢了
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    fun mimeOf(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }
}
