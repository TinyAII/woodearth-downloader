package com.woodearth.downloader.core.plugin

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 官方插件源。
 *
 * 清单放 GitHub，但国内直连 raw 基本不通（实测 0.1 秒就被拒），
 * 所以按加速前缀逐个试，第一个能用的就用——不把加速源写死在清单里，
 * 以后换通道只改 [MIRRORS] 一处。
 */
object PluginSource {

    /** GitHub 上的清单。国内基本打不开，只作备用。 */
    private const val MANIFEST_GH =
        "https://raw.githubusercontent.com/TinyAII/woodearth-downloader/main/plugins/plugins.json"

    /** Gitee 上的同一份清单。自有仓库，国内直连，实测 0.5 秒左右。 */
    private const val MANIFEST_GITEE =
        "https://gitee.com/ctsq/woodearth-downloader/raw/main/plugins/plugins.json"

    /**
     * 按顺序尝试，第一个通的就用。
     *
     * 实测（2026-12）：Gitee 0.5s，ghfast 时通时挂（挂的时候 20s 超时），
     * gh-proxy 0.7s，ghproxy 4s 以上，GitHub 直连不通。
     * 所以 Gitee 排第一——自有仓库不会被第三方加速站拖死；
     * 其余几条只是它万一抽风时的退路。
     */
    /** 加速前缀，只用于 GitHub 地址（插件包还放在 GitHub release 上）。 */
    private val MIRRORS = listOf(
        "https://gh-proxy.com/",
        "https://ghfast.top/",
    )

    private val MANIFEST_SOURCES = listOf(
        MANIFEST_GITEE,
        "https://gh-proxy.com/" + MANIFEST_GH,
        "https://ghfast.top/" + MANIFEST_GH,
        MANIFEST_GH,
    )

    /** release 里的附件清单（含下载次数）。改了 release 只要改这个 tag。 */
    private const val ASSETS_API =
        "https://api.github.com/repos/TinyAII/woodearth-downloader/releases/tags/plugin-store"

    /**
     * 单个源的超时。以前是 20 秒，一个源挂掉用户就要干等 20 秒才换下一个；
     * 清单只有几 KB，6 秒拿不到基本就是这条通道废了，赶紧换。
     */
    private const val TIMEOUT_MS = 6_000
    private const val MAX_PACK = 8 * 1024 * 1024
    private const val UA = "UniverseDownloader-PluginSource"

    /** 清单里的一个插件。 */
    data class Entry(
        val id: String,
        val name: String,
        val version: String,
        val desc: String,
        val author: String,
        val url: String,
        val sha256: String,
        val minApp: String,
        val tags: List<String>,
        /** 清单里的快照值；实时值由 [downloadCounts] 覆盖。 */
        val downloads: Int = 0,
    )

    data class Snapshot(
        val entries: List<Entry>,
        /** true 表示网络没拉到、这份是上次的缓存。 */
        val fromCache: Boolean,
    )

    private fun cacheFile(context: Context) = File(context.filesDir, "plugin-source.json")
    private fun stampFile(context: Context) = File(context.filesDir, "plugin-source.at")

    /** 上次缓存的清单（只解析，不联网）。给界面做「秒开」用。 */
    fun cached(context: Context): List<Entry>? =
        runCatching {
            cacheFile(context).takeIf { it.isFile }?.readText()
        }.getOrNull()?.let { text ->
            runCatching { parse(text) }.getOrNull()
        }

    /** 上次成功拉取的时间，用来在界面上说「几分钟前更新」。 */
    fun lastFetched(context: Context): Long =
        stampFile(context).takeIf { it.isFile }?.let { runCatching { it.readText().toLong() }.getOrNull() } ?: 0L

    /** 拉清单。网络失败就退回缓存，让用户至少能看到上次的列表。 */
    suspend fun fetch(context: Context): Result<Snapshot> = withContext(Dispatchers.IO) {
        val text = runCatching { getManifest() }.getOrNull()
        if (text != null) {
            val entries = runCatching { parse(text) }.getOrElse {
                return@withContext Result.failure(IOException("清单格式不对：${it.message}"))
            }
            runCatching {
                cacheFile(context).writeText(text)
                stampFile(context).writeText(System.currentTimeMillis().toString())
            }
            return@withContext Result.success(Snapshot(entries, fromCache = false))
        }

        val cached = runCatching { cacheFile(context).takeIf { it.isFile }?.readText() }.getOrNull()
        val entries = cached?.let { runCatching { parse(it) }.getOrNull() }
        if (entries != null) {
            Result.success(Snapshot(entries, fromCache = true))
        } else {
            Result.failure(IOException("拉不到插件清单，检查一下网络"))
        }
    }

    private fun parse(text: String): List<Entry> {
        val root = JSONObject(text)
        val arr: JSONArray = root.optJSONArray("plugins") ?: JSONArray()
        val out = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val url = o.optString("url").trim()
            // 没有 id 或下载地址的条目直接跳过：装也装不了，别在界面上占位
            if (id.isEmpty() || url.isEmpty()) continue
            out += Entry(
                id = id,
                name = o.optString("name").ifBlank { id },
                // 清单里写成数字或字符串都收：插件本身的 version 是 int
                version = if (o.has("version")) o.opt("version")?.toString().orEmpty() else "",
                desc = o.optString("desc"),
                author = o.optString("author"),
                url = url,
                sha256 = o.optString("sha256").trim().lowercase(),
                minApp = o.optString("minApp"),
                downloads = o.optInt("downloads", 0),
                tags = o.optJSONArray("tags")?.let { t ->
                    (0 until t.length()).mapNotNull { t.optString(it).takeIf { s -> s.isNotBlank() } }
                } ?: emptyList(),
            )
        }
        return out
    }

    /**
     * 下载并解包，先不落盘。
     *
     * 拆成两步是为了让界面能先弹权限确认——带界面或带能力的插件不能一声不响就装进去。
     * sha256 必须对得上：插件能读写网盘 cookie，包被换了就是供应链事故。
     */
    suspend fun download(context: Context, entry: Entry): Result<PluginPack.Package> =
        withContext(Dispatchers.IO) {
            val appVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull().orEmpty()
            if (entry.minApp.isNotBlank() && appVersion.isNotBlank() &&
                compareVersion(appVersion, entry.minApp) < 0
            ) {
                return@withContext Result.failure(
                    IllegalArgumentException("需要 ${entry.minApp} 或更新的版本，当前是 $appVersion")
                )
            }

            val bytes = runCatching { getBytes(entry.url) }.getOrElse {
                return@withContext Result.failure(IOException("下载失败：${it.message}"))
            }

            if (entry.sha256.isNotBlank()) {
                val actual = sha256(bytes)
                if (!actual.equals(entry.sha256, ignoreCase = true)) {
                    return@withContext Result.failure(
                        IOException(
                            "文件校验失败，可能被篡改（期望 ${entry.sha256.take(8)}…，实际 ${actual.take(8)}…）"
                        )
                    )
                }
            }

            PluginPack.read(bytes)
        }

    /** 落盘。纯数据插件下载完直接调这个；带界面/能力的先让用户确认。 */
    fun installPack(pack: PluginPack.Package): Result<Plugin> = PluginManager.import(pack)

    /** 这个包装之前要不要弹权限确认。 */
    fun needsConfirm(pack: PluginPack.Package): Boolean =
        pack.plugin.ui != null || pack.plugin.permissions.isNotEmpty()

    /**
     * 每个包被下载了多少次（文件名 → 次数）。
     *
     * 走 GitHub 的 releases API，一次请求就能拿到全部 asset 的计数，
     * 比每个包单独查省事。失败就返回空表，界面用清单里的快照值兜底。
     */
    suspend fun downloadCounts(): Map<String, Int> = withContext(Dispatchers.IO) {
        val json = runCatching { getTextPlain(ASSETS_API) }.getOrNull() ?: return@withContext emptyMap()
        runCatching {
            val assets = JSONObject(json).optJSONArray("assets") ?: return@withContext emptyMap()
            buildMap {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name")
                    if (name.isNotBlank()) put(name, a.optInt("download_count", 0))
                }
            }
        }.getOrDefault(emptyMap())
    }

    /** 已装版本，没装返回 null。 */
    fun installedVersion(id: String): String? =
        PluginManager.plugins.value.firstOrNull { it.id == id }?.version?.toString()

    /**
     * 版本比较：0.2.10 要大于 0.2.9，所以按点分段比数字，不能直接比字符串。
     */
    fun compareVersion(a: String, b: String): Int {
        val pa = a.split('.', '-', '+')
        val pb = b.split('.', '-', '+')
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val na = pa.getOrNull(i)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            val nb = pb.getOrNull(i)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            if (na != nb) return na - nb
        }
        return 0
    }

    // ---------------------------------------------------------------- 网络

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /**
     * 把地址套上加速前缀逐个试。
     *
     * 只有 GitHub 的地址需要套：Gitee 是自有仓库，直连就快，
     * 套上第三方代理反而多绕一跳。
     */
    private fun candidates(raw: String): List<String> {
        if (!raw.contains("raw.githubusercontent.com") && !raw.contains("github.com/")) {
            return listOf(raw)
        }
        if (MIRRORS.any { it.isNotEmpty() && raw.startsWith(it) }) return listOf(raw)
        return MIRRORS.map { prefix -> prefix + raw }
    }

    private fun open(raw: String): HttpURLConnection {
        val conn = URL(raw).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "*/*")
        return conn
    }

    /** GitHub API 不经加速前缀：套上去只会白等三次超时，直连反而通。 */
    private fun getTextPlain(raw: String): String {
        val conn = open(raw)
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val body = conn.inputStream.use { it.readBytes() }
            if (body.size > MAX_PACK) throw IOException("响应太大")
            return String(body, Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    /** 逐个试清单源。Gitee 地址本身就是完整地址，不能再套加速前缀。 */
    private fun getManifest(): String {
        var last: Exception? = null
        for (src in MANIFEST_SOURCES) {
            try {
                return getText(src)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("网络不可用")
    }

    private fun getText(raw: String): String {
        var last: Exception? = null
        for (url in candidates(raw)) {
            try {
                val conn = open(url)
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IOException("HTTP $code")
                    val body = conn.inputStream.use { it.readBytes() }
                    if (body.size > MAX_PACK) throw IOException("清单太大")
                    return String(body, Charsets.UTF_8)
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("网络不可用")
    }

    private fun getBytes(raw: String): ByteArray {
        var last: Exception? = null
        for (url in candidates(raw)) {
            try {
                val conn = open(url)
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IOException("HTTP $code")
                    val len = conn.contentLengthLong
                    if (len > MAX_PACK) throw IOException("包太大")
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    conn.inputStream.use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > MAX_PACK) throw IOException("包太大")
                        }
                    }
                    return out.toByteArray()
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("网络不可用")
    }
}
