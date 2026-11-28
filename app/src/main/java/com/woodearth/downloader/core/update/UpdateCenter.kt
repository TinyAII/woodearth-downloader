package com.woodearth.downloader.core.update

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** 一次「有新版本」的结果。字段一一对应接口的 CheckResult。 */
data class UpdateInfo(
    val latestVersion: String,
    val notes: String,
    val force: Boolean,
    val publishTime: String,
    val downloadUrl: String,
    val sha256: String,
)

/**
 * 版本检查。用的是 BumpAPI 的**公开**接口 `GET /api/v1/check`：
 * 这个接口不需要鉴权，所以客户端里只放 app_key（公开值），
 * 管理用的 bp_ 密钥绝不能进 App——那等于让任何人替你发版。
 *
 * 接口规范明确要求：客户端启动时调用一次，任何失败都静默处理，不要弹错误框。
 */
object UpdateCenter {
    private const val BASE = "https://bump.tinyaii.cn"
    /** 公开的应用标识，不是密钥。 */
    private const val APP_KEY = "app_8d74d0b0e787e39c1abe27ff"
    /** 发版时 assets 里的 platform 用同一个值。 */
    private const val PLATFORM = "android"

    private const val PREF = "update"
    private const val KEY_DEVICE = "device_id"
    private const val TIMEOUT_MS = 8000
    private const val MAX_BYTES = 64 * 1024

    private val _info = MutableStateFlow<UpdateInfo?>(null)
    val info: StateFlow<UpdateInfo?> = _info

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking

    /** 至少查成功过一次（用来在设置页区分「已是最新」和「还没查」）。 */
    private val _checked = MutableStateFlow(false)
    val checked: StateFlow<Boolean> = _checked

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /** 用户点了「稍后」。新一轮结果会重置它。 */
    private val _dismissed = MutableStateFlow(false)
    val dismissed: StateFlow<Boolean> = _dismissed

    fun dismiss() {
        _dismissed.value = true
    }

    fun currentVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifBlank { "0.0.0" }

    /** 返回有更新时的结果；没有更新或失败都返回 null（失败不打扰用户）。 */
    suspend fun check(context: Context): UpdateInfo? = withContext(Dispatchers.IO) {
        if (_checking.value) return@withContext _info.value
        _checking.value = true
        _error.value = null
        try {
            val found = request(context)
            _info.value = found
            _checked.value = true
            // 有新的结果就让弹窗重新出现一次
            if (found != null) _dismissed.value = false
            found
        } catch (e: Exception) {
            _error.value = e.message ?: "检查失败"
            _info.value = null
            null
        } finally {
            _checking.value = false
        }
    }

    private fun request(context: Context): UpdateInfo? {
        val url = URL(
            "$BASE/api/v1/check" +
                "?app_key=${enc(APP_KEY)}" +
                "&current_version=${enc(numericVersion(currentVersion(context)))}" +
                "&platform=${enc(PLATFORM)}" +
                "&device_id=${enc(deviceId(context))}"
        )
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.setRequestProperty("Accept", "application/json")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val text = conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                val sb = StringBuilder()
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw IOException("响应过大")
                    sb.append(String(buf, 0, n, Charsets.UTF_8))
                }
                sb.toString()
            }
            val o = JSONObject(text)
            if (!o.optBoolean("has_update", false)) return null
            val version = o.optString("latest_version")
            if (version.isBlank()) return null
            return UpdateInfo(
                latestVersion = version,
                notes = o.optString("release_notes"),
                force = o.optBoolean("force_update", false),
                publishTime = o.optString("publish_time"),
                downloadUrl = o.optString("download_url"),
                sha256 = o.optString("sha256"),
            )
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 接口只接受 2–4 段纯数字（`\d+(\.\d+){1,3}`），
     * versionName 万一带了后缀（0.1.0-debug）会被 400，这里先裁干净。
     */
    private fun numericVersion(raw: String): String =
        Regex("\\d+(\\.\\d+){1,3}").find(raw)?.value ?: "0.0.0"

    /** 灰度分桶要一个稳定的设备标识；服务端不存它，只用来算桶。 */
    private fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        prefs.getString(KEY_DEVICE, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val id = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE, id).apply()
        return id
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
