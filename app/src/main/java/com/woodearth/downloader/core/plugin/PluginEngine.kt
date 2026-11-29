package com.woodearth.downloader.core.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * 插件执行器：把「原始链接」按插件规则一步步解析成「真实下载地址」。
 *
 * v2 的四个新能力（老插件不用改，行为不变）：
 *  - **会话**：一次解析 = 一个 [Session]，cookie 和 Referer 自动跨步骤传递，
 *    规则里不用手写 Cookie 头；
 *  - **变量**：`save` 把某步结果存起来，后面用 `$名字` / `$名字.字段` 引用；
 *  - **数组**：`extract.all` 一次取出全部匹配，`fields` 映射成记录；
 *  - **扇出**：`loop` 对数组逐项跑子步骤，一个分享页产出多条直链。
 *
 * 变量约定（url / headers / body / name 里都能用）：
 *  - `$url`   用户输入的原始链接
 *  - `$1..$n` 插件 match 正则的分组
 *  - `$prev`  上一步的结果
 *  - `$名字`  某一步 `save` 存下来的值；记录型变量还能 `$名字.字段`
 */
object PluginEngine {

    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    private const val TIMEOUT_MS = 15_000
    private const val MAX_REDIRECT = 5
    /** 一次解析最多发多少个请求，防止写错规则把站点打爆。 */
    private const val MAX_REQUESTS = 80
    /** 一次扇出最多展开多少个文件。 */
    private const val MAX_LOOP_ITEMS = 60

    data class Match(val plugin: Plugin, val groups: List<String>)

    /**
     * 一条解析结果。
     *
     * [headers] 是**下载时要用到的会话头**（Cookie / Referer）——不少网盘的直链离开
     * 登录会话就是 403，光给地址下不下来，所以把会话头一起带出去。
     */
    data class ResolvedFile(
        val name: String,
        val url: String,
        val size: Long? = null,
        val headers: Map<String, String> = emptyMap(),
    )

    /** 找到第一个启用的、匹配该链接的插件。 */
    fun match(plugins: List<Plugin>, url: String): Match? {
        for (plugin in plugins) {
            // 网页型插件不参与「链接 → 直链」的解析，它只是工作台里的一个入口；
            // 而且它的 match 往往是空串，Regex("") 能匹配一切，会挡住后面所有规则插件。
            if (!plugin.enabled || plugin.type != Plugin.Type.RULE) continue
            if (plugin.match.isBlank()) continue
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

    /** 老接口：只要第一条地址。 */
    suspend fun resolve(
        match: Match,
        originalUrl: String,
        config: Map<String, String> = emptyMap(),
    ): String? = resolveAll(match, originalUrl, config).firstOrNull()?.url

    /**
     * 跑完整条规则。任何一步失败返回空列表——
     * 调用方据此回退到「把原始链接直接交给引擎」。
     */
    suspend fun resolveAll(
        match: Match,
        originalUrl: String,
        config: Map<String, String> = emptyMap(),
        /** 已保存的登录态：域名 → cookie。解析时先灌进会话。 */
        seed: Map<String, Map<String, String>> = emptyMap(),
        /** 插件声明的 UA（已解析成实际字符串）；null = 用默认手机 UA。 */
        ua: String? = null,
    ): List<ResolvedFile> = withContext(Dispatchers.IO) {
        val run = Run(match.groups, match.plugin.steps, originalUrl, config, seed, ua)
        runCatching { run.execute() }.getOrDefault(emptyList())
    }

    /**
     * 表单登录：按插件声明的登录接口发一次请求，成功就把这次会话的 cookie 交出去。
     * 密码只在这一次请求里用，不落盘。
     */
    suspend fun loginForm(
        login: Plugin.Login,
        values: Map<String, String>,
        /** 登录请求用哪个 UA（登录自己的优先，没有就继承插件的）。 */
        ua: String? = null,
    ): Result<Map<String, Map<String, String>>> = withContext(Dispatchers.IO) {
        runCatching {
            Run(emptyList(), emptyList(), login.url, emptyMap(), emptyMap(), ua)
                .formLogin(login, values)
        }.getOrElse { Result.failure(it) }
    }

    /**
     * 按 URL 的域从会话里拼 Cookie 头（父域的 cookie 也会带上）。
     * 代码插件推送下载时如果没自己给 Cookie，就用这个兜住。
     */
    fun cookieHeader(cookies: Map<String, Map<String, String>>, url: String): String? {
        val host = runCatching { URL(url).host.lowercase() }.getOrNull() ?: return null
        val keys = cookies.keys.filter { host == it || host.endsWith(".$it") }.sortedBy { it.length }
        if (keys.isEmpty()) return null
        val merged = LinkedHashMap<String, String>()
        keys.forEach { cookies[it]?.forEach { (k, v) -> merged[k] = v } }
        if (merged.isEmpty()) return null
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /**
     * 代码插件用的单次请求：带已保存的会话、能看到状态码（401 也是结果）。
     * 返回的 [Fetch.cookies] 是这次请求之后的完整 cookie 表，调用方负责存回去。
     */
    data class Fetch(
        val status: Int,
        val body: String,
        val url: String,
        val cookies: Map<String, Map<String, String>>,
    )

    suspend fun fetch(
        seed: Map<String, Map<String, String>>,
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
    ): Fetch? = withContext(Dispatchers.IO) {
        runCatching {
            Run(emptyList(), emptyList(), url, emptyMap(), seed, null)
                .fetchOnce(url, method, headers, body)
        }.getOrNull()
    }

    // ---------------------------------------------------------------- 执行

    private class Run(
        private val groups: List<String>,
        private val steps: List<Plugin.Step>,
        private val originalUrl: String,
        private val config: Map<String, String>,
        seed: Map<String, Map<String, String>>,
        private val ua: String? = null,
    ) {
        private val session = Session(seed)
        private val results = mutableListOf<ResolvedFile>()
        private var requests = 0

        fun execute(): List<ResolvedFile> {
            val scope = Scope(null)
            scope.put("url", originalUrl)
            var last = ""
            val ok = walk(steps, scope) { value -> last = value }
            if (!ok) return emptyList()
            // 没有扇出：最后一个标量结果就是唯一地址
            if (results.isEmpty()) {
                if (!last.startsWith("http", true)) return emptyList()
                results += ResolvedFile(guessName(last), last, null, downloadHeaders(last))
            }
            return results
        }

        /** 顺序执行一串步骤；[onValue] 收到每个标量结果（顶层用来记 last）。 */
        private fun walk(
            steps: List<Plugin.Step>,
            scope: Scope,
            onValue: (String) -> Unit,
        ): Boolean {
            for (step in steps) {
                if (step.loop != null) {
                    if (!execLoop(step, scope)) return false
                    continue
                }
                when (val out = execRequest(step, scope)) {
                    is StepOut.Failed -> return false
                    is StepOut.Value -> {
                        step.save?.let { scope.put(it, out.text) }
                        scope.put("prev", out.text)
                        onValue(out.text)
                    }

                    StepOut.Stored -> Unit
                }
            }
            return true
        }

        /** 对一个数组变量逐项跑子步骤，每项产出一条直链。 */
        private fun execLoop(step: Plugin.Step, scope: Scope): Boolean {
            val loop = step.loop ?: return false
            val items = scope.records(loop.over)
            if (items == null) return false
            if (items.isEmpty()) return false
            for (item in items.take(MAX_LOOP_ITEMS)) {
                val child = Scope(scope)
                child.put(loop.asName, item)
                var last: String? = null
                var failed = false
                for (sub in loop.steps) {
                    // 不支持嵌套扇出：规则写错时宁可失败，也不要组合爆炸
                    if (sub.loop != null) {
                        failed = true
                        break
                    }
                    when (val out = execRequest(sub, child)) {
                        is StepOut.Failed -> failed = true
                        is StepOut.Value -> {
                            last = out.text
                            sub.save?.let { child.put(it, out.text) }
                            child.put("prev", out.text)
                        }

                        StepOut.Stored -> Unit
                    }
                    if (failed) break
                }
                val url = last ?: continue
                if (!url.startsWith("http", true)) continue
                val name = render(step.name ?: "", child).ifBlank { guessName(url) }
                results += ResolvedFile(
                    name = name,
                    url = url,
                    size = item["size"]?.trim()?.toLongOrNull(),
                    headers = downloadHeaders(url),
                )
            }
            return true
        }

        private fun execRequest(step: Plugin.Step, scope: Scope): StepOut {
            val url = render(step.url, scope)
            if (url.isBlank()) return StepOut.Failed
            val headers = step.headers.mapValues { (_, v) -> render(v, scope) }
            val body = step.body?.let { render(it, scope) }
            val resp = request(url, step.method, headers, body)
            if (resp == null) return StepOut.Failed

            val extract = step.extract ?: return StepOut.Value(resp.body.trim())
            if (extract.all || extract.fields.isNotEmpty()) {
                val records = extractRecords(resp.body, extract)
                if (records.isEmpty()) return StepOut.Failed
                scope.put(step.save?.takeIf { it.isNotBlank() } ?: "list", records)
                return StepOut.Stored
            }
            val one = extractOne(resp.body, extract)
            if (one == null) return StepOut.Failed
            return StepOut.Value(one)
        }

        // ------------------------------------------------------- 请求 / 会话

        private fun request(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: String?,
            /** 代码插件要自己看状态码（401 也是结果），规则步骤则视非 2xx 为失败。 */
            acceptAnyStatus: Boolean = false,
        ): Response? {
            var target = url
            var verb = method.uppercase()
            var payload = body
            if (!payload.isNullOrEmpty() && verb == "GET") verb = "POST"

            for (hop in 0..MAX_REDIRECT) {
                if (++requests > MAX_REQUESTS) return null
                val u = runCatching { URL(target) }.getOrNull() ?: return null
                val conn = runCatching { u.openConnection() as HttpURLConnection }.getOrNull()
                    ?: return null
                conn.requestMethod = verb
                // 自己跟跳转：只有这样才收得到每一跳的 Set-Cookie
                conn.instanceFollowRedirects = false
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                conn.setRequestProperty("User-Agent", ua ?: UserAgents.MOBILE)
                conn.setRequestProperty("Accept", "*/*")
                if (!hasHeader(headers, "Referer")) {
                    session.referer?.let { conn.setRequestProperty("Referer", it) }
                }
                if (!hasHeader(headers, "Cookie")) {
                    session.cookieHeader(u.host)?.let { conn.setRequestProperty("Cookie", it) }
                }
                headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                if (!payload.isNullOrEmpty()) {
                    conn.doOutput = true
                    if (!hasHeader(headers, "Content-Type")) {
                        conn.setRequestProperty(
                            "Content-Type",
                            "application/x-www-form-urlencoded; charset=UTF-8"
                        )
                    }
                    val wrote = runCatching {
                        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    }.isSuccess
                    if (!wrote) {
                        conn.disconnect()
                        return null
                    }
                }

                val code = runCatching { conn.responseCode }.getOrNull()
                if (code == null) {
                    conn.disconnect()
                    return null
                }
                // 每一跳的 Set-Cookie 都收进会话
                conn.headerFields.forEach { (name, values) ->
                    if (name != null && name.equals("Set-Cookie", true)) {
                        values.forEach { session.store(u.host, it) }
                    }
                }

                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank() || hop == MAX_REDIRECT) return null
                    target = runCatching { URL(u, location).toString() }.getOrNull() ?: return null
                    // 303 一律转 GET；301/302 只对 POST 转 GET
                    if (code == 303 || ((code == 301 || code == 302) && verb == "POST")) {
                        verb = "GET"
                        payload = null
                    }
                    session.referer = u.toString()
                    continue
                }

                if (code !in 200..299 && !acceptAnyStatus) {
                    conn.disconnect()
                    return null
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.let { input ->
                    runCatching { input.use { readLimited(it) } }.getOrNull()
                } ?: ""
                conn.disconnect()
                session.referer = target
                return Response(code, text, target)
            }
            return null
        }

        private fun readLimited(input: InputStream): String {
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
            return sb.toString()
        }

        /** 下载这条直链时要带的头。声明了 UA 就一起带上——网盘直链常校验 UA。 */
        private fun downloadHeaders(url: String): Map<String, String> =
            session.headersFor(url) + listOfNotNull(
                ua?.let { "User-Agent" to it }
            ).toMap()

        private fun hasHeader(headers: Map<String, String>, name: String): Boolean =
            headers.keys.any { it.equals(name, true) }

        /** 代码插件的一次请求：跑完整跳转，把最终状态码和 cookie 交出去。 */
        fun fetchOnce(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: String?,
        ): Fetch? {
            val resp = request(url, method, headers, body, acceptAnyStatus = true) ?: return null
            return Fetch(resp.status, resp.body, resp.url, session.snapshot())
        }

        /**
         * 表单登录：POST 一次，把会话里的 cookie 交出去。
         * [values] 是用户填的字段，替换 body 里的 `{key}` 占位。
         */
        fun formLogin(
            login: Plugin.Login,
            values: Map<String, String>,
        ): Result<Map<String, Map<String, String>>> {
            val body = login.body?.let { template ->
                var out = template
                values.forEach { (k, v) -> out = out.replace("{$k}", v) }
                out
            }
            val resp = request(login.url, login.method, login.headers, body)
                ?: return Result.failure(IllegalStateException("登录请求没成功"))
            val done = login.done
            val ok = when {
                done == null -> true
                done.url.isNotBlank() -> {
                    val check = request(done.url, "GET", emptyMap(), null)
                    check != null && (done.contains.isBlank() || check.body.contains(done.contains))
                }

                else -> done.contains.isBlank() || resp.body.contains(done.contains)
            }
            if (!ok) {
                return Result.failure(IllegalStateException("登录没通过：账号密码不对，或者站点要验证码"))
            }
            val cookies = session.snapshot()
            if (cookies.isEmpty()) {
                return Result.failure(IllegalStateException("登录成功但没拿到 cookie，这个站点可能不支持"))
            }
            return Result.success(cookies)
        }

        // ---------------------------------------------------------- 变量替换

        private fun render(template: String, scope: Scope): String {
            if (template.isEmpty()) return template
            var out = template
            // 名字长的先替换，避免 $a 把 $abc 的前缀吃掉
            val names = scope.keys()
                .filter { it.isNotBlank() && !it[0].isDigit() }
                .sortedByDescending { it.length }
            for (name in names) {
                when (val value = scope.get(name)) {
                    is Map<*, *> -> value.forEach { (k, v) ->
                        out = out.replace("\$$name.$k", v?.toString().orEmpty())
                    }

                    is String -> out = out.replace("\$$name", value)
                    else -> Unit
                }
            }
            for (i in groups.size downTo 1) {
                out = out.replace("$$i", groups[i - 1])
            }
            config.forEach { (k, v) -> out = out.replace("{$k}", v) }
            return out
        }
    }

    private sealed interface StepOut {
        data class Value(val text: String) : StepOut

        /** 这一步取的是数组，已经存进变量表，没有标量结果。 */
        data object Stored : StepOut

        data object Failed : StepOut
    }

    private data class Response(val status: Int, val body: String, val url: String)

    /** 一次解析的会话：cookie jar + 最后访问的地址（当默认 Referer）。 */
    private class Session(seed: Map<String, Map<String, String>> = emptyMap()) {
        private val jar = mutableMapOf<String, MutableMap<String, String>>()
        var referer: String? = null

        init {
            seed.forEach { (domain, bag) ->
                if (bag.isNotEmpty()) jar.getOrPut(domain) { mutableMapOf() }.putAll(bag)
            }
        }

        /**
         * 按域取 cookie。**后缀匹配**：`passport.123pan.com` 存的 cookie，
         * 请求 `www.123pan.com` 时也要带上——网盘的登录域和接口域经常不是同一个。
         */
        fun cookieHeader(host: String): String? {
            val hosts = jar.keys
                .filter { host == it || host.endsWith(".$it") }
                .sortedBy { it.length } // 域短的先写，子域的覆盖同名的
            if (hosts.isEmpty()) return null
            val merged = LinkedHashMap<String, String>()
            hosts.forEach { domain -> jar[domain]?.forEach { (k, v) -> merged[k] = v } }
            return merged.takeIf { it.isNotEmpty() }
                ?.entries
                ?.joinToString("; ") { "${it.key}=${it.value}" }
        }

        /** 导出成可落盘的形式。 */
        fun snapshot(): Map<String, Map<String, String>> =
            jar.mapValues { (_, bag) -> bag.toMap() }.filterValues { it.isNotEmpty() }

        /** 下载这条直链时需要随身带的会话头。 */
        fun headersFor(url: String): Map<String, String> = buildMap {
            val host = runCatching { URL(url).host }.getOrNull()
            if (host != null) cookieHeader(host)?.let { put("Cookie", it) }
            referer?.let { put("Referer", it) }
        }

        fun store(host: String, rawCookie: String) {
            val first = rawCookie.substringBefore(';')
            val eq = first.indexOf('=')
            if (eq <= 0) return
            val name = first.substring(0, eq).trim()
            val value = first.substring(eq + 1).trim()
            if (name.isEmpty()) return
            // Domain= 说了算：网盘常把登录 cookie 挂在父域上，只按 host 存就串不过去
            val domain = rawCookie.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("domain=", true) }
                ?.substringAfter('=')
                ?.trim()
                ?.trimStart('.')
                ?.lowercase()
                ?.takeIf { it.isNotEmpty() }
                ?: host
            val bag = jar.getOrPut(domain) { mutableMapOf() }
            val expired = value.isEmpty() || rawCookie.contains("Max-Age=0", true)
            if (expired) bag.remove(name) else bag[name] = value
        }
    }

    /** 变量作用域：循环每项开一个子作用域，读不到就往上找。 */
    private class Scope(private val parent: Scope?) {
        private val values = mutableMapOf<String, Any>()

        fun put(key: String, value: Any) {
            values[key] = value
        }

        fun get(key: String): Any? = values[key] ?: parent?.get(key)

        fun keys(): Set<String> = values.keys + (parent?.keys() ?: emptySet())

        @Suppress("UNCHECKED_CAST")
        fun records(key: String): List<Map<String, String>>? =
            get(key) as? List<Map<String, String>>
    }

    // ------------------------------------------------------------ 取值

    private fun extractOne(response: String, rule: Plugin.Extract): String? = when (rule.kind) {
        Plugin.Extract.Kind.TEXT -> response.trim().takeIf { it.isNotEmpty() }
        Plugin.Extract.Kind.REGEX -> {
            val regex = runCatching { Regex(rule.pattern) }.getOrNull() ?: return null
            val m = regex.find(response) ?: return null
            (if (m.groupValues.size > 1) m.groupValues[1] else m.value)
                .trim().takeIf { it.isNotEmpty() }
        }

        Plugin.Extract.Kind.JSON -> jsonNodes(response, rule.pattern).firstOrNull()?.let(::scalarOf)
    }

    private fun extractRecords(
        response: String,
        rule: Plugin.Extract,
    ): List<Map<String, String>> = when (rule.kind) {
        Plugin.Extract.Kind.TEXT ->
            listOf(mapOf("value" to response.trim())).filter { it["value"]!!.isNotEmpty() }

        Plugin.Extract.Kind.REGEX -> {
            val regex = runCatching { Regex(rule.pattern) }.getOrNull() ?: return emptyList()
            regex.findAll(response).mapNotNull { m ->
                val v = (if (m.groupValues.size > 1) m.groupValues[1] else m.value).trim()
                v.takeIf { it.isNotEmpty() }?.let { mapOf("value" to it) }
            }.toList()
        }

        Plugin.Extract.Kind.JSON -> jsonNodes(response, rule.pattern).mapNotNull { node ->
            if (rule.fields.isNotEmpty()) {
                val obj = (node as? JSONObject) ?: return@mapNotNull null
                val record = rule.fields.mapValues { (_, sub) -> fieldOf(obj, sub).orEmpty() }
                record.takeIf { values -> values.values.any { it.isNotBlank() } }
            } else {
                scalarOf(node)?.let { mapOf("value" to it) }
            }
        }
    }

    /** 极简 JSON 路径：`data.list[*].url`、`data.list.*.url`、`a.b.0.c` 都认。 */
    private fun jsonNodes(json: String, path: String): List<Any> {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: runCatching { JSONArray(json) }.getOrNull()
            ?: return emptyList()
        return walk(root, segments(path))
    }

    private fun fieldOf(obj: JSONObject, sub: String): String? =
        walk(obj, segments(sub)).firstOrNull()?.let(::scalarOf)

    private fun segments(path: String): List<String> =
        path.replace("[*]", ".*")
            .replace(Regex("\\[(\\d+)]"), ".$1")
            .split('.')
            .filter { it.isNotEmpty() }

    private fun walk(root: Any?, path: List<String>): List<Any> {
        var nodes: List<Any?> = listOf(root)
        for (seg in path) {
            val next = mutableListOf<Any?>()
            for (node in nodes) {
                when {
                    seg == "*" -> when (node) {
                        is JSONObject -> node.keys().forEach { next += node.opt(it) }
                        is JSONArray -> for (i in 0 until node.length()) next += node.opt(i)
                    }

                    node is JSONObject -> next += node.opt(seg)
                    node is JSONArray -> seg.toIntOrNull()?.let {
                        if (it in 0 until node.length()) next += node.opt(it)
                    }
                }
            }
            nodes = next
        }
        return nodes.filterNotNull()
    }

    private fun scalarOf(node: Any?): String? = when (node) {
        is String -> node.trim().takeIf { it.isNotEmpty() }
        is Number, is Boolean -> node.toString()
        else -> null
    }

    /** 从直链里猜个文件名，猜不出来就返回空串（交给引擎按 URL 命名）。 */
    private fun guessName(url: String): String {
        val path = runCatching { URL(url).path }.getOrNull().orEmpty()
        val raw = path.substringAfterLast('/', "")
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }
}
