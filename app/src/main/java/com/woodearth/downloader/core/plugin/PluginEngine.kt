package com.woodearth.downloader.core.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 插件执行器：把「原始链接」按插件规则一步步解析成「真实下载地址」。
 *
 * 变量约定（所有步骤的 url / headers / body 里都能用）：
 *  - `$url`  用户输入的原始链接
 *  - `$1..$n` 插件 match 正则的分组
 *  - `$prev` 上一步提取出来的结果
 */
object PluginEngine {

    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    private const val TIMEOUT_MS = 15_000

    data class Match(val plugin: Plugin, val groups: List<String>)

    /** 找到第一个启用的、匹配该链接的插件。 */
    fun match(plugins: List<Plugin>, url: String): Match? {
        for (plugin in plugins.filter { it.enabled }) {
            val regex = runCatching { Regex(plugin.match) }.getOrNull() ?: continue
            val m = regex.find(url) ?: continue
            val groups = if (m.groupValues.size > 1) {
                (1 until m.groupValues.size).map { m.groupValues[it] }
            } else {
                emptyList()
            }
            return Match(plugin, groups)
        }
        return null
    }

    /**
     * 依次执行所有步骤，返回最终地址。任何一步失败返回 null——
     * 调用方据此回退到「把原始链接直接交给引擎」。
     * [config] 是插件配置值，用来替换步骤里的 `{key}` 占位符。
     */
    suspend fun resolve(
        match: Match,
        originalUrl: String,
        config: Map<String, String> = emptyMap(),
    ): String? = withContext(Dispatchers.IO) {
        var prev = originalUrl
        for (step in match.plugin.steps) {
            val target = applyConfig(
                substitute(step.url, match.groups, originalUrl, prev),
                config
            )
            if (target.isBlank()) return@withContext null
            val headers = step.headers.mapValues { (_, v) ->
                substitute(v, match.groups, originalUrl, prev)
            }
            val body = step.body?.let { substitute(it, match.groups, originalUrl, prev) }

            val response = runCatching {
                request(target, step.method, headers, body)
            }.getOrNull() ?: return@withContext null

            prev = extract(response, step.extract) ?: return@withContext null
        }
        prev.takeIf { it.startsWith("http", true) }
    }

    private fun substitute(template: String, groups: List<String>, url: String, prev: String): String {
        var out = template.replace("\$url", url).replace("\$prev", prev)
        // 从大到小替换，避免 $1 吃掉 $10 的前缀
        for (i in groups.size downTo 1) {
            out = out.replace("$$i", groups[i - 1])
        }
        return out
    }

    /** 把 `{key}` 换成插件配置值。 */
    private fun applyConfig(template: String, config: Map<String, String>): String {
        if (config.isEmpty()) return template
        var out = template
        config.forEach { (k, v) -> out = out.replace("{$k}", v) }
        return out
    }

    private fun request(
        target: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
    ): String {
        val conn = URL(target).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        )
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (!body.isNullOrEmpty()) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray()) }
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val stream = conn.inputStream
            val text = stream.use { input ->
                val buf = ByteArray(8192)
                val sb = StringBuilder()
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_RESPONSE_BYTES) throw IOException("响应过大")
                    sb.append(String(buf, 0, n, Charsets.UTF_8))
                }
                sb.toString()
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun extract(response: String, rule: Plugin.Extract): String? = when (rule.kind) {
        Plugin.Extract.Kind.TEXT -> response.trim().takeIf { it.isNotEmpty() }
        Plugin.Extract.Kind.REGEX -> {
            val regex = runCatching { Regex(rule.pattern) }.getOrNull() ?: return null
            val m = regex.find(response) ?: return null
            (if (m.groupValues.size > 1) m.groupValues[1] else m.value).trim().takeIf { it.isNotEmpty() }
        }
        Plugin.Extract.Kind.JSON -> jsonPath(response, rule.pattern)
    }

    /** 极简 JSON 路径：`data.videos.0.url`，数字段按数组下标取。 */
    private fun jsonPath(json: String, path: String): String? {
        if (path.isBlank()) return null
        var node: Any = runCatching { JSONObject(json) }.getOrNull() ?: return null
        for (seg in path.split('.')) {
            node = when (val cur = node) {
                is JSONObject -> cur.opt(seg) ?: return null
                is org.json.JSONArray -> {
                    val idx = seg.toIntOrNull() ?: return null
                    if (idx < 0 || idx >= cur.length()) return null
                    cur.opt(idx) ?: return null
                }
                else -> return null
            }
        }
        return when (node) {
            is String -> node.trim().takeIf { it.isNotEmpty() }
            is Number, is Boolean -> node.toString()
            else -> null
        }
    }
}
