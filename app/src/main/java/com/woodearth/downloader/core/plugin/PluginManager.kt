package com.woodearth.downloader.core.plugin

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File

/**
 * 插件仓库：一个插件一个 JSON 文件，放在 `filesDir/plugins/`。
 *
 * 用文件而不是数据库，是因为插件本来就该是「可读、可改、可分享的文本」——
 * 用户能从别人那里复制一段 JSON 粘进来，也能导出给别人。
 */
object PluginManager {

    private const val DIR = "plugins"

    private val _plugins = MutableStateFlow<List<Plugin>>(emptyList())
    val plugins: StateFlow<List<Plugin>> = _plugins

    private var dir: File? = null

    fun init(context: Context) {
        if (dir != null) return
        val d = File(context.filesDir, DIR)
        d.mkdirs()
        dir = d
        reload()
    }

    private fun reload() {
        val d = dir ?: return
        _plugins.value = (d.listFiles() ?: emptyArray())
            .filter { it.isFile && it.extension == "json" }
            .mapNotNull { f ->
                runCatching { Plugin.fromJson(JSONObject(f.readText())) }.getOrNull()
            }
            .sortedBy { it.name }
    }

    /** 导入一段插件 JSON 文本。格式/正则有问题会返回明确的错误说明。 */
    fun import(text: String): Result<Plugin> {
        val d = dir ?: return Result.failure(IllegalStateException("插件目录未初始化"))
        val obj = runCatching { JSONObject(text) }
            .getOrElse { return Result.failure(IllegalArgumentException("不是合法的 JSON：${it.message}")) }
        val plugin = Plugin.fromJson(obj)
            ?: return Result.failure(IllegalArgumentException("缺少必填字段（id / match / steps）"))
        try {
            Regex(plugin.match)
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("match 正则无效：${e.message}"))
        }
        if (plugin.steps.isEmpty()) {
            return Result.failure(IllegalArgumentException("steps 不能为空"))
        }
        runCatching {
            File(d, "${plugin.id}.json").writeText(Plugin.toJson(plugin).toString(2))
        }.onFailure {
            return Result.failure(IOException("写入失败：${it.message}"))
        }
        reload()
        return Result.success(plugin)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val d = dir ?: return
        val p = _plugins.value.firstOrNull { it.id == id } ?: return
        runCatching {
            File(d, "$id.json").writeText(Plugin.toJson(p.copy(enabled = enabled)).toString(2))
        }
        reload()
    }

    fun delete(id: String) {
        val d = dir ?: return
        File(d, "$id.json").delete()
        reload()
    }

    fun export(id: String): String? {
        val p = _plugins.value.firstOrNull { it.id == id } ?: return null
        return Plugin.toJson(p).toString(2)
    }

    /**
     * 跑一遍插件解析。没匹配或解析失败都返回 null，
     * 调用方据此回退到「原始链接直接下载」——插件不该成为下载的前置阻塞。
     */
    suspend fun resolve(url: String): String? {
        val match = PluginEngine.match(_plugins.value, url) ?: return null
        return PluginEngine.resolve(match, url, loadConfig(match.plugin))
    }

    /** 找出会处理这个链接的插件（给界面提示用）。 */
    fun matchedPlugin(url: String): Plugin? = PluginEngine.match(_plugins.value, url)?.plugin

    // ---------- 插件配置 ----------

    /**
     * 读出插件当前的配置值。没存过的项用插件声明的 default 兜底，
     * 所以插件作者改默认值后，没手动改过的用户会自动跟上。
     */
    fun loadConfig(plugin: Plugin): Map<String, String> {
        val d = dir ?: return plugin.config.associate { it.key to it.default }
        val saved = runCatching {
            val f = File(d, "${plugin.id}.config.json")
            if (!f.exists()) {
                emptyMap<String, String>()
            } else {
                val o = JSONObject(f.readText())
                o.keys().asSequence().associateWith { k -> o.optString(k) }
            }
        }.getOrDefault(emptyMap())
        return plugin.config.associate { field ->
            field.key to (saved[field.key] ?: field.default)
        }
    }

    fun saveConfig(pluginId: String, values: Map<String, String>) {
        val d = dir ?: return
        runCatching {
            File(d, "$pluginId.config.json").writeText(JSONObject(values as Map<*, *>).toString(2))
        }
    }

    /** 把模板里的 `{key}` 换成配置值。没有值的占位符原样保留，方便排查。 */
    fun applyConfig(template: String, values: Map<String, String>): String {
        var out = template
        values.forEach { (k, v) -> out = out.replace("{$k}", v) }
        return out
    }

    /** 网页型插件最终要打开的地址（已套用配置）。 */
    fun webUrlOf(plugin: Plugin): String =
        applyConfig(plugin.webUrl.orEmpty(), loadConfig(plugin))
}

private typealias IOException = java.io.IOException
