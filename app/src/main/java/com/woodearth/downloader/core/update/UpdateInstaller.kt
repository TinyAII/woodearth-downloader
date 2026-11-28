package com.woodearth.downloader.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 应用内更新：自己下载、自己校验、下完直接拉起系统安装器。
 *
 * 刻意**不进下载列表、不发通知**——更新包是一次性的、下完马上要装，
 * 塞进任务列表只会让用户多点两下，还容易和用户自己的下载任务混在一起。
 *
 * 也不走 [com.woodearth.downloader.core.DownloadEngine]：
 * 那个引擎为「大文件续传」设计（分片、临时文件、SAF 发布），
 * 装个包用不上，而且安装器只认本地真实路径。
 */
object UpdateInstaller {

    sealed interface State {
        data object Idle : State

        /** [total] 为 0 表示服务端没给 Content-Length，只能显示已下载字节。 */
        data class Downloading(val received: Long, val total: Long) : State

        /** 缺「安装未知应用」权限，需要用户去系统设置里开。 */
        data object NeedPermission : State

        /** 安装器已经拉起，等系统弹确认框。 */
        data object Installing : State

        data class Failed(val message: String) : State
    }

    private const val TIMEOUT_MS = 20_000
    private const val BUFFER = 64 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** 卡在权限上的那次更新。用户授权回来后直接续上，不必重填。 */
    @Volatile
    private var pending: UpdateInfo? = null

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private fun dir(context: Context): File =
        File(context.filesDir, "update").apply { mkdirs() }

    fun reset() {
        job?.cancel()
        job = null
        pending = null
        _state.value = State.Idle
    }

    /** 用户中途取消：停下载、清状态。已下完但没装的包留着，下次直接复用。 */
    fun cancel() {
        job?.cancel()
        job = null
        _state.value = State.Idle
    }

    fun start(context: Context, info: UpdateInfo) {
        if (!info.downloadUrl.startsWith("http", ignoreCase = true)) {
            _state.value = State.Failed("下载地址无效")
            return
        }
        if (!canInstall(context)) {
            pending = info
            _state.value = State.NeedPermission
            return
        }
        pending = null
        job?.cancel()

        val app = context.applicationContext
        job = scope.launch {
            try {
                val apk = download(app, info)
                withContext(Dispatchers.Main) { install(app, apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = State.Failed(e.message ?: "下载失败")
            }
        }
    }

    /**
     * 用户从系统设置回来后调用：权限开了就直接接着下载，
     * 没开就继续停在 NeedPermission，别拿一个莫名其妙的报错糊他。
     */
    fun retryAfterPermission(context: Context) {
        val info = pending ?: return
        if (!canInstall(context)) return
        // 先把状态回落，避免 start() 里重复写 NeedPermission
        _state.value = State.Idle
        start(context, info)
    }

    /**
     * 宿主 Activity 回到前台时调用。
     *
     * 从安装器回来有两种情况：装完了（进程会被系统杀掉重开，走不到这里），
     * 或者用户点了取消。后者要是还停在 [State.Installing]，弹窗就再也不出来了，
     * 所以这里回落一次，让「立即更新」按钮重新可用。
     */
    fun onHostResume(context: Context) {
        if (_state.value is State.Installing) {
            reset()
            return
        }
        retryAfterPermission(context)
    }

    /** 当前是否停在「等权限」这一步。 */
    fun waitingPermission(): Boolean = pending != null && _state.value is State.NeedPermission

    fun canInstall(context: Context): Boolean =
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    /** 跳系统设置让用户允许「安装未知应用」。 */
    fun openPermissionSettings(context: Context) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    private suspend fun download(context: Context, info: UpdateInfo): File =
        withContext(Dispatchers.IO) {
            val folder = dir(context)
            // 私有目录里只该有一个包，旧的先清掉，别越堆越多
            folder.listFiles()?.forEach { if (!it.name.endsWith(".part")) it.delete() }

            val target = File(folder, "update-${info.latestVersion}.apk")
            val part = File(folder, "update-${info.latestVersion}.apk.part")
            part.delete()

            val conn = (URL(info.downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Accept", "*/*")
                // Gitee 的 release 资源会 302 到 CDN，默认 UA 有时被挡
                setRequestProperty(
                    "User-Agent",
                    "WoodEarthDownloader/${info.latestVersion}"
                )
            }

            try {
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")

                val total = conn.contentLengthLong.takeIf { it > 0 } ?: 0L
                _state.value = State.Downloading(0, total)

                val digest = MessageDigest.getInstance("SHA-256")
                var received = 0L
                var lastPush = 0L

                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(BUFFER)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            received += n
                            val now = System.currentTimeMillis()
                            // 每 64KB 推一次太密，节流到 ~8 帧/秒足够顺滑
                            if (now - lastPush > 120) {
                                lastPush = now
                                _state.value = State.Downloading(received, total)
                            }
                        }
                    }
                }

                if (received <= 0L) throw IOException("下载到的文件是空的")
                if (total > 0 && received != total) throw IOException("下载不完整")
                _state.value = State.Downloading(received, received)

                // 接口给了 sha256 就校验。规范说它只用于发现文件损坏，
                // 但一段 hash 而已，能挡住半截包就值。
                val expect = info.sha256.trim().lowercase()
                if (expect.length == 64) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (actual != expect) {
                        part.delete()
                        throw IOException("安装包校验失败，已丢弃")
                    }
                }

                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IOException("无法保存安装包")
                target
            } finally {
                runCatching { conn.disconnect() }
            }
        }

    private fun install(context: Context, apk: File) {
        val authority = "${context.packageName}.fileprovider"
        val uri = try {
            FileProvider.getUriForFile(context, authority, apk)
        } catch (e: Exception) {
            _state.value = State.Failed("无法读取安装包：${e.message ?: "未知错误"}")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(intent) }.isSuccess
        _state.value = if (launched) State.Installing
        else State.Failed("没有找到系统安装程序")
    }
}
