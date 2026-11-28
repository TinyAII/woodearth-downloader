package com.woodearth.downloader.core.plugin

import org.json.JSONObject

/**
 * 一个解析插件：把「页面链接」变成「真实可下载地址」。
 *
 * 设计成纯数据（没有代码执行），所以：
 *  - 不需要 JS 引擎，不碰 NDK；
 *  - 插件写坏了最多是不生效，不会把 App 搞崩；
 *  - 规则是脚本的子集，以后要加脚本能力不会推翻这套结构。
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
) {
    enum class Type { RULE, WEB }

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
     * 最后一步提取出来的值就是最终下载地址。
     */
    data class Step(
        /** 请求地址，支持 `$1`（match 的分组）、`$url`（原始链接）、`$prev`（上一步结果）。 */
        val url: String,
        val method: String = "GET",
        /** 额外请求头，值同样支持变量替换。 */
        val headers: Map<String, String> = emptyMap(),
        val body: String? = null,
        /** 从响应里怎么取值。 */
        val extract: Extract,
    )

    /**
     * 提取规则。
     * - [Kind.JSON]：[pattern] 是 `a.b.c` 形式的路径，逐级取字段。
     * - [Kind.REGEX]：[pattern] 是正则，取 group(1)（没有分组则取整个匹配）。
     * - [Kind.TEXT]：整个响应体（去空白）就是结果。
     */
    data class Extract(
        val kind: Kind,
        val pattern: String = "",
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

            // 网页型必须给网址；规则型必须有步骤
            if (type == Type.WEB && webUrl.isNullOrBlank()) return null

            val stepsArr = o.optJSONArray("steps")
            if (type == Type.RULE && (stepsArr == null || stepsArr.length() == 0)) return null

            val steps = if (stepsArr == null) emptyList() else (0 until stepsArr.length()).map { i ->
                val s = stepsArr.getJSONObject(i)
                val ex = s.optJSONObject("extract")
                Step(
                    url = s.getString("url"),
                    method = s.optString("method", "GET").uppercase(),
                    headers = s.optJSONObject("headers")?.let { h ->
                        h.keys().asSequence().associateWith { k -> h.getString(k) }
                    } ?: emptyMap(),
                    body = s.optString("body").takeIf { it.isNotBlank() },
                    extract = Extract(
                        kind = runCatching {
                            Extract.Kind.valueOf(
                                (ex?.optString("from") ?: "text").uppercase()
                            )
                        }.getOrDefault(Extract.Kind.TEXT),
                        pattern = ex?.optString("path")
                            ?: ex?.optString("pattern")
                            ?: "",
                    ),
                )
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
            )
        }.getOrNull()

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
            put(
                "steps",
                org.json.JSONArray().apply {
                    p.steps.forEach { s ->
                        put(
                            JSONObject().apply {
                                put("url", s.url)
                                put("method", s.method)
                                if (s.headers.isNotEmpty()) {
                                    put("headers", JSONObject(s.headers as Map<*, *>))
                                }
                                s.body?.let { put("body", it) }
                                put(
                                    "extract",
                                    JSONObject().apply {
                                        put("from", s.extract.kind.name.lowercase())
                                        put(
                                            if (s.extract.kind == Extract.Kind.JSON) "path" else "pattern",
                                            s.extract.pattern
                                        )
                                    }
                                )
                            }
                        )
                    }
                }
            )
            // config 必须一并写出：落盘和「导出插件」都走这个方法，
            // 漏掉它会让插件的配置项定义在保存后丢失（详情页变空）。
            if (p.config.isNotEmpty()) {
                put(
                    "config",
                    org.json.JSONArray().apply {
                        p.config.forEach { c ->
                            put(
                                JSONObject().apply {
                                    put("key", c.key)
                                    put("label", c.label)
                                    put("type", c.type.name.lowercase())
                                    if (c.options.isNotEmpty()) {
                                        put(
                                            "options",
                                            org.json.JSONArray().apply {
                                                c.options.forEach { o ->
                                                    put(
                                                        JSONObject().apply {
                                                            put("value", o.value)
                                                            put("label", o.label)
                                                        }
                                                    )
                                                }
                                            }
                                        )
                                    }
                                    if (c.default.isNotBlank()) put("default", c.default)
                                    if (c.desc.isNotBlank()) put("desc", c.desc)
                                }
                            )
                        }
                    }
                )
            }
        }
    }
}
