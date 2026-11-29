package com.woodearth.downloader.core.plugin

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 插件包：一个 zip，扩展名 `.wdplugin`。
 *
 * ```
 * plugin.json   必填，就是这个插件的完整定义
 * icon.png      可选，详情页和列表里显示的图标
 * README.md     可选，导出时会自动生成一份说明
 * ```
 *
 * 导入时**只按名字挑这几个条目读进内存**，不往磁盘解压路径，
 * 所以不用担心 zip 里塞 `../../` 之类的路径穿越——根本没有落盘这一步。
 */
object PluginPack {

    const val EXT = ".wdplugin"
    /** 系统文件选择器里给 .wdplugin 用的类型。文件管理器多半认不出扩展名，所以导入时按魔数判断。 */
    const val MIME = "application/zip"

    private const val ENTRY_PLUGIN = "plugin.json"
    private const val ENTRY_ICON = "icon.png"
    private const val ENTRY_README = "README.md"

    private const val MAX_JSON = 256 * 1024
    private const val MAX_ICON = 2 * 1024 * 1024
    private const val MAX_README = 64 * 1024
    private const val MAX_ENTRIES = 64
    /** 代码插件：单个界面文件 512 KB，整包界面文件 4 MB，最多 40 个。 */
    private const val MAX_UI_FILE = 512 * 1024
    private const val MAX_UI_TOTAL = 4 * 1024 * 1024
    private const val MAX_UI_FILES = 40
    /** 整个包的上限。插件定义的 JSON 才几 KB，图标撑死 1 MB。 */
    private const val MAX_PACK = 8L * 1024 * 1024

    data class Package(
        val plugin: Plugin,
        /** 原样保留 PNG 字节，由 PluginManager 落盘。 */
        val icon: ByteArray?,
        val readme: String?,
        /** 代码插件的界面文件：`ui/` 下的相对路径 → 内容。 */
        val uiFiles: Map<String, ByteArray> = emptyMap(),
    )

    /** zip 魔数判断。比扩展名可靠——用户从聊天软件存下来的文件常被改名。 */
    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte())

    fun read(context: Context, uri: Uri): Result<Package> {
        val bytes = runCatching {
            // 先看长度：插件包只有几十 KB，选错文件（比如几个 G 的压缩包）不能整个读进内存
            val length = context.contentResolver.openAssetFileDescriptor(uri, "r")
                ?.use { it.length } ?: -1L
            if (length > MAX_PACK) throw IOException("文件太大，不像是插件包")
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IOException("打不开这个文件")
        }.getOrElse { return Result.failure(IllegalArgumentException("读取失败：${it.message}")) }
        return read(bytes)
    }

    fun read(bytes: ByteArray): Result<Package> {
        if (!isZip(bytes)) {
            return Result.failure(IllegalArgumentException("这不是插件包（压缩包格式不对）"))
        }
        var json: String? = null
        var icon: ByteArray? = null
        var readme: String? = null
        var count = 0
        val uiFiles = LinkedHashMap<String, ByteArray>()
        var uiBytes = 0

        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++count > MAX_ENTRIES) {
                        return Result.failure(IllegalArgumentException("插件包里的文件太多"))
                    }
                    if (entry.isDirectory) continue
                    val name = entry.name.trimStart('/')
                    when {
                        name.equals(ENTRY_PLUGIN, true) ||
                            name.endsWith("/$ENTRY_PLUGIN", true) -> {
                            json = readLimited(zip, MAX_JSON).toString(Charsets.UTF_8)
                        }

                        name.equals(ENTRY_ICON, true) ||
                            name.endsWith("/$ENTRY_ICON", true) -> {
                            icon = readLimited(zip, MAX_ICON)
                        }

                        name.equals(ENTRY_README, true) ||
                            name.endsWith("/$ENTRY_README", true) -> {
                            readme = readLimited(zip, MAX_README).toString(Charsets.UTF_8)
                        }

                        // 代码插件的界面文件：只认 ui/ 下面的，路径里的 .. 一律拒绝
                        name.contains("/ui/", true) || name.startsWith("ui/", true) -> {
                            val at = name.lowercase().indexOf("ui/")
                            val rel = name.substring(at + 3).trimStart('/')
                            if (rel.isEmpty() || rel.contains("..")) continue
                            if (uiFiles.size >= MAX_UI_FILES) {
                                return Result.failure(IllegalArgumentException("插件界面文件太多"))
                            }
                            val data = readLimited(zip, MAX_UI_FILE)
                            uiBytes += data.size
                            if (uiBytes > MAX_UI_TOTAL) {
                                return Result.failure(IllegalArgumentException("插件界面文件太大"))
                            }
                            uiFiles[rel] = data
                        }
                    }
                }
            }
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("插件包已损坏：${e.message}"))
        }

        val text = json ?: return Result.failure(IllegalArgumentException("插件包里缺少 plugin.json"))
        val plugin = runCatching { Plugin.fromJson(JSONObject(text)) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("plugin.json 格式不对"))
        val entry = plugin.ui
        if (entry != null && uiFiles.keys.none { it.equals(entry, true) }) {
            return Result.failure(
                IllegalArgumentException("plugin.json 写了 ui 入口 $entry，但包里没有 ui/$entry")
            )
        }
        return Result.success(Package(plugin, icon, readme, uiFiles))
    }

    fun write(
        out: OutputStream,
        plugin: Plugin,
        icon: ByteArray?,
        readme: String?,
        /** 代码插件的界面文件，原样塞回包里。 */
        uiFiles: Map<String, ByteArray> = emptyMap(),
    ) {
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(ENTRY_PLUGIN))
            zip.write(Plugin.toJson(plugin).toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            if (icon != null && icon.isNotEmpty()) {
                zip.putNextEntry(ZipEntry(ENTRY_ICON))
                zip.write(icon)
                zip.closeEntry()
            }
            uiFiles.forEach { (rel, data) ->
                if (rel.contains("..")) return@forEach
                zip.putNextEntry(ZipEntry("ui/$rel"))
                zip.write(data)
                zip.closeEntry()
            }
            val doc = readme?.takeIf { it.isNotBlank() } ?: defaultReadme(plugin)
            zip.putNextEntry(ZipEntry(ENTRY_README))
            zip.write(doc.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    /** 导出时没给 README 就现写一份，别人拿到包至少知道怎么装、怎么用。 */
    fun defaultReadme(plugin: Plugin): String = buildString {
        appendLine("# ${plugin.name}")
        appendLine()
        if (plugin.description.isNotBlank()) {
            appendLine(plugin.description)
            appendLine()
        }
        appendLine("- 类型：" + if (plugin.type == Plugin.Type.WEB) "网页型（内嵌站点页面）" else "规则型（${plugin.steps.size} 步解析）")
        appendLine("- 版本：v${plugin.version}")
        appendLine("- 标识：${plugin.id}")
        if (plugin.type == Plugin.Type.WEB && !plugin.webUrl.isNullOrBlank()) {
            appendLine("- 入口：${plugin.webUrl}")
        }
        appendLine()
        appendLine("## 怎么装")
        appendLine()
        appendLine("把 .wdplugin 文件传到手机，打开 App →「管理」→ 右上角 + →「从插件包导入」，选中它即可。")
        appendLine()
        appendLine("插件是纯数据，不含任何可执行代码。")
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val buf = ByteArrayOutputStream()
        val chunk = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            buf.write(chunk, 0, n)
            if (buf.size() > limit) throw IOException("插件包里有个条目过大")
        }
        return buf.toByteArray()
    }
}
