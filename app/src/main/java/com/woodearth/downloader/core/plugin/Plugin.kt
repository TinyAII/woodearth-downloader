package com.woodearth.downloader.core.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * 一个解析插件：把「页面链接」变成「真实可下载地址」。
 *
 * 设计成纯数据（没有代码执行），所以：
 *  - 不需要 JS 引擎，不碰 NDK；
 *  - 插件写坏了最多是不生效，不会把 App 搞崩；
 *  - 规则是脚本的子集，以后要加脚本能力不会推翻这套结构。
 *
 * v2 加了四样东西（老插件一个字段都不用改，行为完全不变）：
 *  - [Step.save] 把某一步的结果存进变量表，后面用 `$名字` 引用；
 *  - [Extract.all] 一次取出**全部**匹配（网盘分享页里的一串文件）；
 *  - [Extract.fields] 把每个元素映射成带名字的记录（`$f.name` / `$f.id`）；
 *  - [Step.loop] 对一个数组变量逐项跑一组子步骤 —— 每个文件一条直链。
 *
 * cookie 和 Referer 不写进规则：引擎按「一次解析 = 一个会话」自动串起来。
 */
data class Plugin(
    val id: String,
    val name: String,
    /** 匹配用户输入的链接。正则，用 group(1..n) 给步骤里的 $1 引用。网页型插件忽略此项。 */
    val match: String,
    val steps: List<Step>,
    val enabled: Boolean = true,
    val version: Int = 1,
    val description: String = "",
    /** 规则型：链接 → 地址；网页型：内嵌官方页面，接管页面里的下载。 */
    val type: Type = Type.RULE,
    /** 网页型插件的地址。 */
    val webUrl: String? = null,
    /** 插件自己的配置项，在详情页渲染成开关/选项。 */
    val config: List<ConfigField> = emptyList(),
    /** 登录方式。有它，详情页才会出现「登录」入口，解析时才会带上登录态。 */
    val login: Login? = null,
    /**
     * 插件级 User-Agent：`pc` / `mobile` 走预设，其它字符串当原始 UA。
     * 不写就用默认手机 UA。登录页可以用 [Login.ua] 单独覆盖。
     */
    val ua: String? = null,
    /**
     * 插件的操作页面（声明式）。不写就用内置的默认页：一个链接输入框 + 解析 + 文件列表。
     *
     * 页面只描述**界面**，不描述逻辑——解析仍然走 [steps]，
     * `inputs` 里的值作为 `{key}` 占位符喂给规则。
     */
    val page: Page? = null,
    /**
     * 代码插件的入口（相对 `ui/` 的文件名，例如 `index.html`）。
     * 有它就说明这个插件自带界面和逻辑，由 WebView 跑，不再走 [steps]。
     */
    val ui: String? = null,
    /** 代码插件声明要用的能力。没声明的能力，桥会直接拒绝。 */
    val permissions: List<String> = emptyList(),
    val author: String? = null,
    val homepage: String? = null,
) {
    enum class Type { RULE, WEB }

    /**
     * 插件的操作页面。字段都给了默认值，插件只写想改的那几项就行，
     * 一项不写就等于内置默认页（一个链接框 + 解析 + 文件列表）。
     */
    data class Page(
        val title: String = "",
        val inputs: List<Input> = emptyList(),
        val actionLabel: String = "解析",
        val resultTitle: String = "共 \$count 个文件",
        val showSize: Boolean = true,
        val multiple: Boolean = true,
        val pushLabel: String = "推送选中",
        val pushAllLabel: String = "全部推送",
    ) {
        data class Input(
            val key: String,
            val label: String,
            /** URL 类型的输入就是「要解析的链接」，其余进配置表当 `{key}` 用。 */
            val type: InputType = InputType.TEXT,
            val placeholder: String = "",
            val required: Boolean = false,
            val default: String = "",
        )

        enum class InputType { URL, TEXT }

        companion object {
            /** 默认页：一个链接框，够大多数单文件插件用。 */
            val DEFAULT = Page(
                inputs = listOf(
                    Input(
                        key = "link",
                        label = "分享链接",
                        type = InputType.URL,
                        placeholder = "https://…",
                        required = true,
                    )
                )
            )
        }
    }

    /**
     * 怎么拿到登录态。
     *
     * [Type.WEB] 打开网页让用户自己登录（扫码、账号密码、验证码都走真浏览器），
     * App 在登录完成后从 WebView 的 cookie 桶里收走；
     * [Type.FORM] 由引擎在后台 POST 一次登录接口，直接拿 Set-Cookie。
     *
     * 密码只在 FORM 登录那一刻用，不落盘。
     */
    data class Login(
        val type: Type,
        /** WEB：登录页地址；FORM：登录接口地址。 */
        val url: String,
        /** 收哪些域的 cookie。留空就只认 [url] 自己的域。 */
        val domains: List<String> = emptyList(),
        val method: String = "POST",
        val body: String? = null,
        val headers: Map<String, String> = emptyMap(),
        /** FORM 登录要用户填的字段。 */
        val fields: List<Field> = emptyList(),
        /** 判定登录成功。不填 url 就只看登录响应本身。 */
        val done: Done? = null,
        /** 只是给界面提示「多久可能过期」，不硬卡。 */
        val expiresHint: Int = 0,
        /** 登录页 / 登录请求用哪个 UA。不写就继承插件级的。 */
        val ua: String? = null,
        /**
         * 打开登录页前先清掉交给它的会话。
         *
         * 有些站点一看见 cookie 就跳去"已登录"的页面（夸克会跳 /list），
         * 那种页面往往渲染不出来、看着像白屏。这种站点把 fresh 写成 true，
         * 每次登录都从干净状态开始。默认 false：App 不替插件做主。
         */
        val fresh: Boolean = false,
        /**
         * 登录页加载完后执行的一段 JS。用来点开登录弹层、关掉"下载 App"遮罩、预填账号。
         * 这是插件对登录页唯一的手脚，写清楚自己做了什么。
         */
        val script: String? = null,
        /**
         * 额外要收 cookie 的域。阿里系这种登录走通行证、cookie 落在
         * passport.* / taobao.com 的站点，光靠 [domains] 一条都收不到。
         */
        val cookieDomains: List<String> = emptyList(),
        /**
         * 收 cookie 时是否把「登录过程中访问过的所有域」也算上。默认开。
         * 关掉就只收 [domains] 与 [cookieDomains]。
         */
        val harvestVisited: Boolean = true,
        /**
         * 页面跳到某地址时怎么办。App 只负责"告诉你跳了"，怎么办由插件写在规则里。
         * 按顺序匹配，第一条命中生效；都不命中就正常加载。
         */
        val onNavigate: List<NavRule> = emptyList(),
    ) {

    /**
     * 一条导航规则：地址里含 [match] 就依次执行 [actions]。
     *
     * 每个动作都是原子的，App 不会替你多做一步：
     * 收了会话不等于关页面，关页面也不等于收会话。
     */
    data class NavRule(
        val match: String,
        val actions: List<Action>,
        /** [Action.SCRIPT] 用。 */
        val script: String? = null,
    ) {
        enum class Action {
            /** 把当前页面的 cookie 收进插件会话。不关页面。 */
            HARVEST,

            /** 关掉登录页。不收会话。 */
            CLOSE,

            /** 退回登录页 */
            BACK,

            /** 在页面里执行一段 JS */
            SCRIPT,

            /** 什么都不做，让它正常加载 */
            IGNORE,
        }
    }
        enum class Type { WEB, FORM }

        data class Field(
            val key: String,
            val label: String,
            /** 密码这类字段：输入框打码，且不落盘。 */
            val secret: Boolean = false,
        )

        data class Done(val url: String = "", val contains: String = "")
    }

    /**
     * 一项插件配置。值统一按字符串存，类型只影响渲染方式——
     * 这样存储不用为每种类型开一个字段。
     */
    data class ConfigField(
        val key: String,
        val label: String,
        val type: FieldType,
        val options: List<Option> = emptyList(),
        val default: String = "",
        val desc: String = "",
    ) {
        enum class FieldType { SELECT, SWITCH, TEXT }

        data class Option(val value: String, val label: String)
    }

    /**
     * 一步请求：发一个 HTTP 请求，从响应里提取一段文本。
     */
    data class Step(
        /** 请求地址，支持 `$url`（原始链接）、`$1..$n`（match 分组）、`$名字`（save 存的变量）。 */
        val url: String = "",
        val method: String = "GET",
        /** 额外请求头，值同样支持变量替换。 */
        val headers: Map<String, String> = emptyMap(),
        val body: String? = null,
        /** 从响应里怎么取值。扇出循环里的中间步可以不给。 */
        val extract: Extract? = null,
        /** 把这一步的结果存到变量表里，名字不带 `$`。 */
        val save: String? = null,
        /** 扇出：对一个数组变量逐项跑 [Loop.steps]。有它时 [url] 忽略。 */
        val loop: Loop? = null,
        /** 扇出时每条结果的文件名模板，例如 `$f.name`。留空就从地址里猜。 */
        val name: String? = null,
    ) {
        /**
         * 对一个数组变量的每一项，跑一遍子步骤，产出一条下载地址。
         * [asName] 是循环变量名，子步骤里用 `$asName.字段` 引用当前项。
         */
        data class Loop(
            val over: String,
            val asName: String = "item",
            val steps: List<Step> = emptyList(),
        )
    }

    /**
     * 提取规则。
     * - [Kind.JSON]：[pattern] 是 `a.b.c` 形式的路径，逐级取字段；`[*]` / `*` 表示“这一层全部”。
     * - [Kind.REGEX]：[pattern] 是正则，取 group(1)（没有分组则取整个匹配）。
     * - [Kind.TEXT]：整个响应体（去空白）就是结果。
     *
     * [all] 打开后返回全部匹配；[fields] 非空时把每个元素映射成
     * 「输出名 → 子路径」的记录，供 [Step.loop] 用。
     */
    data class Extract(
        val kind: Kind,
        val pattern: String = "",
        val all: Boolean = false,
        val fields: Map<String, String> = emptyMap(),
    ) {
        enum class Kind { JSON, REGEX, TEXT }
    }

    companion object {
        /** 从 JSON 解析插件；字段缺失或格式错误返回 null，不抛异常。 */
        fun fromJson(o: JSONObject): Plugin? = runCatching {
            val id = o.getString("id").ifBlank { return null }
            val name = o.optString("name", id)
            val type = runCatching {
                Type.valueOf(o.optString("type", "rule").uppercase())
            }.getOrDefault(Type.RULE)
            val webUrl = o.optJSONObject("web")?.optString("url")?.takeIf { it.isNotBlank() }

            // 网页型必须给网址；规则型必须有步骤；代码插件（带 ui 入口）两样都不要
            if (type == Type.WEB && webUrl.isNullOrBlank()) return null

            val uiEntry = o.optString("ui").trim().trimStart('/').takeIf { it.isNotBlank() }
            val stepsArr = o.optJSONArray("steps")
            if (uiEntry == null &&
                type == Type.RULE &&
                (stepsArr == null || stepsArr.length() == 0)
            ) {
                return null
            }

            val steps = if (stepsArr == null) emptyList() else (0 until stepsArr.length()).mapNotNull { i ->
                stepsArr.optJSONObject(i)?.let { parseStep(it) }
            }

            val config = o.optJSONArray("config")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val c = arr.optJSONObject(i) ?: return@mapNotNull null
                    val key = c.optString("key")
                    if (key.isBlank()) return@mapNotNull null
                    val type = runCatching {
                        ConfigField.FieldType.valueOf(
                            c.optString("type", "text").uppercase()
                        )
                    }.getOrDefault(ConfigField.FieldType.TEXT)
                    val opts = c.optJSONArray("options")?.let { os ->
                        (0 until os.length()).mapNotNull { j ->
                            when (val item = os.opt(j)) {
                                is JSONObject -> ConfigField.Option(
                                    value = item.optString("value"),
                                    label = item.optString("label", item.optString("value"))
                                )
                                is String -> ConfigField.Option(item, item)
                                else -> null
                            }
                        }
                    } ?: emptyList()
                    ConfigField(
                        key = key,
                        label = c.optString("label", key),
                        type = type,
                        options = opts,
                        default = c.optString("default"),
                        desc = c.optString("desc"),
                    )
                }
            } ?: emptyList()

            Plugin(
                id = id,
                name = name,
                match = o.optString("match", ""),
                steps = steps,
                enabled = o.optBoolean("enabled", true),
                version = o.optInt("version", 1),
                description = o.optString("description", ""),
                type = type,
                webUrl = webUrl,
                config = config,
                login = parseLogin(o.optJSONObject("login")),
                ua = o.optString("ua").takeIf { it.isNotBlank() },
                page = parsePage(o.optJSONObject("page")),
                ui = uiEntry,
                permissions = o.optJSONArray("permissions")?.let { arr ->
                    (0 until arr.length()).mapNotNull {
                        arr.optString(it).trim().takeIf { s -> s.isNotBlank() }
                    }
                } ?: emptyList(),
                author = o.optString("author").takeIf { it.isNotBlank() },
                homepage = o.optString("homepage").takeIf { it.isNotBlank() },
            )
        }.getOrNull()

        private fun parsePage(p: JSONObject?): Page? {
            if (p == null) return null
            val inputs = p.optJSONArray("inputs")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val key = o.optString("key").trim()
                    if (key.isBlank()) return@mapNotNull null
                    Page.Input(
                        key = key,
                        label = o.optString("label", key),
                        type = runCatching {
                            Page.InputType.valueOf(o.optString("type", "text").uppercase())
                        }.getOrDefault(Page.InputType.TEXT),
                        placeholder = o.optString("placeholder"),
                        required = o.optBoolean("required", false),
                        default = o.optString("default"),
                    )
                }
            } ?: emptyList()
            val action = p.optJSONObject("action")
            val result = p.optJSONObject("result")
            val primary = result?.optJSONObject("primary")
            return Page(
                title = p.optString("title"),
                inputs = inputs,
                actionLabel = action?.optString("label").orEmpty().ifBlank { "解析" },
                resultTitle = result?.optString("title").orEmpty().ifBlank { "共 \$count 个文件" },
                showSize = result?.optBoolean("showSize", true) ?: true,
                multiple = result?.optBoolean("multiple", true) ?: true,
                pushLabel = primary?.optString("label").orEmpty().ifBlank { "推送选中" },
                pushAllLabel = primary?.optString("labelAll").orEmpty().ifBlank { "全部推送" },
            )
        }

        private fun parseLogin(l: JSONObject?): Login? {
            if (l == null) return null
            val url = l.optString("url")
            if (url.isBlank()) return null
            val type = runCatching {
                Login.Type.valueOf(l.optString("type", "web").uppercase())
            }.getOrDefault(Login.Type.WEB)
            val domains = l.optJSONArray("domains")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotBlank() } }
            } ?: emptyList()
            val fields = l.optJSONArray("fields")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val f = arr.optJSONObject(i) ?: return@mapNotNull null
                    val key = f.optString("key").trim()
                    if (key.isBlank()) return@mapNotNull null
                    Login.Field(
                        key = key,
                        label = f.optString("label", key),
                        secret = f.optBoolean("secret", false),
                    )
                }
            } ?: emptyList()
            val done = l.optJSONObject("done")?.let { d ->
                Login.Done(
                    url = d.optString("url"),
                    contains = d.optString("contains"),
                )
            }
            return Login(
                type = type,
                url = url,
                domains = domains,
                method = l.optString("method", "POST").uppercase(),
                body = l.optString("body").takeIf { it.isNotBlank() },
                headers = l.optJSONObject("headers")?.let { h ->
                    h.keys().asSequence().associateWith { k -> h.getString(k) }
                } ?: emptyMap(),
                fields = fields,
                done = done,
                expiresHint = l.optInt("expiresHint", 0),
                ua = l.optString("ua").takeIf { it.isNotBlank() },
                fresh = l.optBoolean("fresh", false),
                script = l.optString("script").takeIf { it.isNotBlank() },
                cookieDomains = l.optJSONArray("cookieDomains")?.let { arr ->
                    (0 until arr.length()).mapNotNull {
                        arr.optString(it).trim().takeIf { v -> v.isNotBlank() }
                    }
                } ?: emptyList(),
                harvestVisited = l.optBoolean("harvestVisited", true),
                onNavigate = l.optJSONArray("onNavigate")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        val r = arr.optJSONObject(i) ?: return@mapNotNull null
                        val m = r.optString("match").trim()
                        if (m.isBlank()) return@mapNotNull null
                        Login.NavRule(
                            match = m,
                            actions = parseActions(r),
                            script = r.optString("script").takeIf { it.isNotBlank() },
                        )
                    }
                } ?: emptyList(),
            )
        }

        /**
         * 动作表。优先读 `actions` 数组；
         * 兼容老写法的单数 `action`（`done` 等价于先收会话再关页面）。
         */
        private fun parseActions(r: JSONObject): List<Login.NavRule.Action> {
            val arr = r.optJSONArray("actions")
            val raw: List<String> = if (arr != null) {
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            } else {
                listOf(r.optString("action", "ignore")).filter { it.isNotBlank() }
            }
            val out = raw.mapNotNull { name ->
                when (name.trim().lowercase()) {
                    "done" -> null // 单独处理，会展开成两个动作
                    else -> runCatching {
                        Login.NavRule.Action.valueOf(name.trim().uppercase())
                    }.getOrNull()
                }
            }.toMutableList()
            if (raw.any { it.trim().equals("done", true) }) {
                out.add(0, Login.NavRule.Action.HARVEST)
                out.add(1, Login.NavRule.Action.CLOSE)
            }
            return out.ifEmpty { listOf(Login.NavRule.Action.IGNORE) }
        }

        private fun parseStep(s: JSONObject): Step? {
            val extractObj = s.optJSONObject("extract")
            val extract = extractObj?.let { e ->
                Extract(
                    kind = runCatching {
                        Extract.Kind.valueOf((e.optString("from") ?: "text").uppercase())
                    }.getOrDefault(Extract.Kind.TEXT),
                    pattern = e.optString("path").ifBlank { e.optString("pattern") },
                    all = e.optBoolean("all", false),
                    fields = (e.optJSONObject("fields") ?: e.optJSONObject("item"))?.let { f ->
                        f.keys().asSequence().associateWith { k -> f.optString(k) }
                    } ?: emptyMap(),
                )
            }
            val loopObj = s.optJSONObject("loop")
            // 子步骤两种写法都认：写在 loop 里面，或和 loop 平级（文档里举的是后者）
            val subSteps = loopObj?.optJSONArray("steps") ?: s.optJSONArray("steps")
            val loop = loopObj?.let { l ->
                Step.Loop(
                    over = l.optString("over").trim().removePrefix("\$"),
                    asName = l.optString("as", "item").trim().removePrefix("\$").ifBlank { "item" },
                    steps = subSteps?.let { arr ->
                        (0 until arr.length()).mapNotNull { i ->
                            arr.optJSONObject(i)?.let { parseStep(it) }
                        }
                    } ?: emptyList(),
                )
            }
            val url = s.optString("url")
            // 一步要么发请求，要么是一个循环，不能什么都没有
            if (url.isBlank() && loop == null) return null
            if (loop != null && (loop.over.isBlank() || loop.steps.isEmpty())) return null
            return Step(
                url = url,
                method = s.optString("method", "GET").uppercase(),
                headers = s.optJSONObject("headers")?.let { h ->
                    h.keys().asSequence().associateWith { k -> h.getString(k) }
                } ?: emptyMap(),
                body = s.optString("body").takeIf { it.isNotBlank() },
                extract = extract,
                save = s.optString("save").trim().removePrefix("\$").takeIf { it.isNotBlank() },
                loop = loop,
                name = s.optString("name").takeIf { it.isNotBlank() },
            )
        }

        fun toJson(p: Plugin): JSONObject = JSONObject().apply {
            put("id", p.id)
            put("name", p.name)
            put("match", p.match)
            put("enabled", p.enabled)
            put("version", p.version)
            put("description", p.description)
            put("type", p.type.name.lowercase())
            if (!p.webUrl.isNullOrBlank()) {
                put("web", JSONObject().put("url", p.webUrl))
            }
            put("steps", JSONArray().apply { p.steps.forEach { put(stepJson(it)) } })
            // config 必须一并写出：落盘和「导出插件」都走这个方法，
            // 漏掉它会让插件的配置项定义在保存后丢失（详情页变空）。
            if (p.config.isNotEmpty()) {
                put("config", JSONArray().apply { p.config.forEach { put(configJson(it)) } })
            }
            p.login?.let { put("login", loginJson(it)) }
            p.ua?.let { put("ua", it) }
            p.page?.let { put("page", pageJson(it)) }
            p.ui?.let { put("ui", it) }
            if (p.permissions.isNotEmpty()) {
                put("permissions", JSONArray().apply { p.permissions.forEach { put(it) } })
            }
            p.author?.let { put("author", it) }
            p.homepage?.let { put("homepage", it) }
        }

        private fun pageJson(pg: Page): JSONObject = JSONObject().apply {
            if (pg.title.isNotBlank()) put("title", pg.title)
            if (pg.inputs.isNotEmpty()) {
                put("inputs", JSONArray().apply {
                    pg.inputs.forEach { i ->
                        put(JSONObject().apply {
                            put("key", i.key)
                            put("label", i.label)
                            put("type", i.type.name.lowercase())
                            if (i.placeholder.isNotBlank()) put("placeholder", i.placeholder)
                            if (i.required) put("required", true)
                            if (i.default.isNotBlank()) put("default", i.default)
                        })
                    }
                })
            }
            put("action", JSONObject().put("label", pg.actionLabel))
            put("result", JSONObject().apply {
                put("title", pg.resultTitle)
                put("showSize", pg.showSize)
                put("multiple", pg.multiple)
                put(
                    "primary",
                    JSONObject().apply {
                        put("label", pg.pushLabel)
                        put("labelAll", pg.pushAllLabel)
                    }
                )
            })
        }

        private fun loginJson(l: Login): JSONObject = JSONObject().apply {
            put("type", l.type.name.lowercase())
            put("url", l.url)
            if (l.domains.isNotEmpty()) {
                put("domains", JSONArray().apply { l.domains.forEach { put(it) } })
            }
            put("method", l.method)
            l.body?.let { put("body", it) }
            if (l.headers.isNotEmpty()) put("headers", JSONObject(l.headers as Map<*, *>))
            if (l.fields.isNotEmpty()) {
                put("fields", JSONArray().apply {
                    l.fields.forEach { f ->
                        put(JSONObject().apply {
                            put("key", f.key)
                            put("label", f.label)
                            if (f.secret) put("secret", true)
                        })
                    }
                })
            }
            l.done?.let { d ->
                put("done", JSONObject().apply {
                    if (d.url.isNotBlank()) put("url", d.url)
                    if (d.contains.isNotBlank()) put("contains", d.contains)
                })
            }
            if (l.expiresHint > 0) put("expiresHint", l.expiresHint)
            l.ua?.let { put("ua", it) }
            if (l.fresh) put("fresh", true)
            l.script?.let { put("script", it) }
            if (l.cookieDomains.isNotEmpty()) {
                put("cookieDomains", JSONArray().apply { l.cookieDomains.forEach { put(it) } })
            }
            if (!l.harvestVisited) put("harvestVisited", false)
            if (l.onNavigate.isNotEmpty()) {
                put("onNavigate", JSONArray().apply {
                    l.onNavigate.forEach { r ->
                        put(JSONObject().apply {
                            put("match", r.match)
                            put("actions", JSONArray().apply { r.actions.forEach { put(it.name.lowercase()) } })
                            r.script?.let { put("script", it) }
                        })
                    }
                })
            }
        }

        private fun stepJson(s: Step): JSONObject = JSONObject().apply {
            if (s.url.isNotBlank()) put("url", s.url)
            put("method", s.method)
            if (s.headers.isNotEmpty()) put("headers", JSONObject(s.headers as Map<*, *>))
            s.body?.let { put("body", it) }
            s.save?.let { put("save", it) }
            s.name?.let { put("name", it) }
            s.extract?.let { e ->
                put("extract", JSONObject().apply {
                    put("from", e.kind.name.lowercase())
                    put(if (e.kind == Extract.Kind.JSON) "path" else "pattern", e.pattern)
                    if (e.all) put("all", true)
                    if (e.fields.isNotEmpty()) {
                        put("fields", JSONObject(e.fields as Map<*, *>))
                    }
                })
            }
            s.loop?.let { l ->
                put("loop", JSONObject().apply {
                    put("over", l.over)
                    put("as", l.asName)
                })
                put("steps", JSONArray().apply { l.steps.forEach { put(stepJson(it)) } })
            }
        }

        private fun configJson(c: ConfigField): JSONObject = JSONObject().apply {
            put("key", c.key)
            put("label", c.label)
            put("type", c.type.name.lowercase())
            if (c.options.isNotEmpty()) {
                put("options", JSONArray().apply {
                    c.options.forEach { o ->
                        put(JSONObject().apply {
                            put("value", o.value)
                            put("label", o.label)
                        })
                    }
                })
            }
            if (c.default.isNotBlank()) put("default", c.default)
            if (c.desc.isNotBlank()) put("desc", c.desc)
        }
    }
}
