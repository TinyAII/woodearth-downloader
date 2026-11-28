package com.woodearth.downloader.core.plugin

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 从 GitHub 仓库取插件定义。仓库根目录放 `plugin.json`（或与仓库同名的 `<repo>.json`）。
 *
 * 两条通道，顺序有讲究：
 *  1. **api.github.com** —— 国内可达，返回 base64 内容。优先用它。
 *  2. **raw.githubusercontent.com** —— 海外快、无限流，但在国内常被墙，只作兜底。
 *
 * 这个顺序是实测出来的：raw 在这台机器上 code=000（连不上），API 正常。
 */
object PluginFetcher {

    private const val TIMEOUT_MS = 15_000
    private const val MAX_BYTES = 512 * 1024
    private const val UA = "Downloader-Plugin-Installer"

    data class Repo(val owner: String, val name: String)

    /** 接受 `owner/repo`、完整 GitHub URL、带 .git 的地址。 */
    fun parse(input: String): Repo? {
        var s = input.trim()
        if (s.isEmpty()) return null
        s = s.removePrefix("https://").removePrefix("http://")
        s = s.removePrefix("github.com/").removePrefix("www.github.com/")
        s = s.removeSuffix(".git").removeSuffix("/")
        val parts = s.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val owner = parts[0]
        val name = parts[1]
        if (!owner.matches(Regex("[A-Za-z0-9_.-]+"))) return null
        if (!name.matches(Regex("[A-Za-z0-9_.-]+"))) return null
        return Repo(owner, name)
    }

    suspend fun fetch(input: String): Result<String> = withContext(Dispatchers.IO) {
        val repo = parse(input)
            ?: return@withContext Result.failure(
                IllegalArgumentException("看不懂这个地址，应该是 owner/repo 或 GitHub 仓库链接")
            )

        // 通道一：API（国内可达）
        runCatching { fetchViaApi(repo) }.getOrNull()?.let { return@withContext Result.success(it) }
        // 通道二：raw（海外兜底）
        runCatching { fetchViaRaw(repo) }.getOrNull()?.let { return@withContext Result.success(it) }

        Result.failure(IOException("仓库里没找到 plugin.json，或网络无法访问 GitHub"))
    }

    private fun fetchViaApi(repo: Repo): String? {
        val meta = httpGetJson("https://api.github.com/repos/${repo.owner}/${repo.name}")
            ?: return null
        val branch = meta.optString("default_branch").ifBlank { "main" }

        for (fileName in listOf("plugin.json", "${repo.name}.json")) {
            val obj = httpGetJson(
                "https://api.github.com/repos/${repo.owner}/${repo.name}/contents/$fileName?ref=$branch"
            ) ?: continue
            val content = obj.optString("content").replace("\n", "").replace("\r", "")
            if (content.isBlank()) continue
            val text = runCatching {
                String(Base64.decode(content, Base64.DEFAULT), Charsets.UTF_8)
            }.getOrNull() ?: continue
            if (text.trimStart().startsWith("{")) return text
        }
        return null
    }

    private fun fetchViaRaw(repo: Repo): String? {
        val candidates = listOf(
            "https://raw.githubusercontent.com/${repo.owner}/${repo.name}/main/plugin.json",
            "https://raw.githubusercontent.com/${repo.owner}/${repo.name}/master/plugin.json",
            "https://raw.githubusercontent.com/${repo.owner}/${repo.name}/main/${repo.name}.json",
            "https://raw.githubusercontent.com/${repo.owner}/${repo.name}/master/${repo.name}.json",
        )
        for (url in candidates) {
            val body = runCatching { httpGet(url) }.getOrNull() ?: continue
            if (body.trimStart().startsWith("{")) return body
        }
        return null
    }

    private fun httpGetJson(url: String): JSONObject? =
        runCatching { JSONObject(httpGet(url)) }.getOrNull()

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Accept", "application/vnd.github+json, application/json, text/plain, */*")
        conn.setRequestProperty("User-Agent", UA)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                val sb = StringBuilder()
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw IOException("文件过大")
                    sb.append(String(buf, 0, n, Charsets.UTF_8))
                }
                return sb.toString()
            }
        } finally {
            conn.disconnect()
        }
    }
}
