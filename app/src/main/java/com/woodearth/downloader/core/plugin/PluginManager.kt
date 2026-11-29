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
        PluginSessionStore.init(context)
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
        val obj = runCatching { JSONObject(text) }
            .getOrElse { return Result.failure(IllegalArgumentException("不是合法的 JSON：${it.message}")) }
        val plugin = Plugin.fromJson(obj)
            ?: return Result.failure(IllegalArgumentException("缺少必填字段（id / match / steps）"))
        return validate(plugin).mapCatching { persist(it, null) }
    }

    /** 导入一个插件包（.wdplugin）。包里的 icon.png 和代码插件界面一并落盘。 */
    fun import(pack: PluginPack.Package): Result<Plugin> {
        val plugin = pack.plugin
        return validate(plugin).mapCatching {
            // 先清掉上一版的界面文件，避免删了文件还残留旧东西
            if (pack.uiFiles.isNotEmpty()) writeUi(plugin.id, pack.uiFiles) else clearUi(plugin.id)
            persist(it, pack.icon)
        }
    }

    /** 代码插件的界面目录；没有时返回 null。 */
    fun uiDir(id: String): File? {
        val d = dir ?: return null
        return File(d, id).takeIf { it.isDirectory }
    }

    /** 导出代码插件时，把界面文件原样读出来塞回包里。 */
    fun uiFiles(id: String): Map<String, ByteArray> {
        val root = uiDir(id) ?: return emptyMap()
        return runCatching {
            root.walkTopDown()
                .filter { it.isFile }
                .take(40)
                .associate { it.relativeTo(root).path.replace('\\', '/') to it.readBytes() }
        }.getOrDefault(emptyMap())
    }

    private fun writeUi(id: String, files: Map<String, ByteArray>) {
        val d = dir ?: return
        val root = File(d, id)
        clearUi(id)
        root.mkdirs()
        files.forEach { (rel, data) ->
            if (rel.contains("..")) return@forEach
            val target = File(root, rel)
            target.parentFile?.mkdirs()
            runCatching { target.writeBytes(data) }
        }
    }

    private fun clearUi(id: String) {
        val d = dir ?: return
        runCatching { File(d, id).deleteRecursively() }
    }

    /** 只做校验，不落盘。规则型和网页型的必填项不一样，分开判。 */
    private fun validate(plugin: Plugin): Result<Plugin> {
        if (plugin.id.isBlank()) {
            return Result.failure(IllegalArgumentException("插件缺少 id"))
        }
        if (plugin.type == Plugin.Type.WEB) {
            if (plugin.webUrl.isNullOrBlank()) {
                return Result.failure(IllegalArgumentException("网页型插件必须有 web.url"))
            }
        } else {
            // 代码插件（带 ui 入口）自己写逻辑，不需要 steps；
            // 只有纯规则插件才必须有 steps 和合法 match。
            if (plugin.ui != null) {
                // 代码插件靠 JS 自己判断链接，match 可以空；写了就校验一下
                if (plugin.match.isNotBlank()) {
                    runCatching { Regex(plugin.match) }.onFailure {
                        return Result.failure(IllegalArgumentException("match 正则无效：${it.message}"))
                    }
                }
                return Result.success(plugin)
            }
            // 之前这里不分类型一律卡掉，导致「网页型插件导出的 JSON 再也导不回来」。
            if (plugin.steps.isEmpty()) {
                return Result.failure(IllegalArgumentException("规则型插件的 steps 不能为空"))
            }
            try {
                Regex(plugin.match)
            } catch (e: Exception) {
                return Result.failure(IllegalArgumentException("match 正则无效：${e.message}"))
            }
        }
        return Result.success(plugin)
    }

    /** 写进 `filesDir/plugins/`：一个 `<id>.json`，有图标时再加一个 `<id>.icon.png`。 */
    private fun persist(plugin: Plugin, icon: ByteArray?): Plugin {
        val d = dir ?: throw IllegalStateException("插件目录未初始化")
        File(d, "${plugin.id}.json").writeText(Plugin.toJson(plugin).toString(2))
        val iconFile = File(d, "${plugin.id}.icon.png")
        if (icon == null || icon.isEmpty()) {
            // 重新导入一个没图标的版本时，别留着上一版的旧图标
            if (iconFile.exists()) iconFile.delete()
        } else {
            iconFile.writeBytes(icon)
        }
        reload()
        return plugin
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
        File(d, "$id.icon.png").delete()
        clearUi(id)
        reload()
    }

    fun export(id: String): String? {
        val p = _plugins.value.firstOrNull { it.id == id } ?: return null
        return Plugin.toJson(p).toString(2)
    }

    /** 插件的图标文件；没带图标的插件返回 null，界面回落到默认图标。 */
    fun iconFile(id: String): File? {
        val d = dir ?: return null
        return File(d, "$id.icon.png").takeIf { it.exists() && it.length() > 0 }
    }

    /** 导出用的原始图标字节。 */
    fun iconBytes(id: String): ByteArray? =
        runCatching { iconFile(id)?.readBytes() }.getOrNull()

    /**
     * 跑一遍插件解析。没匹配或解析失败都返回空列表，
     * 调用方据此回退到「原始链接直接下载」——插件不该成为下载的前置阻塞。
     *
     * 返回的可能是**多条**（网盘分享页里好几个文件），单文件插件就是一条。
     */
    suspend fun resolveAll(
        url: String,
        /** 页面上填的额外参数（提取码之类），会盖过插件里存的配置值。 */
        extra: Map<String, String> = emptyMap(),
    ): List<PluginEngine.ResolvedFile> {
        val match = PluginEngine.match(_plugins.value, url) ?: return emptyList()
        // 有登录态就带上，网盘这类站点不给 cookie 连列表都拿不到
        val seed = PluginSessionStore.load(match.plugin.id)?.cookies ?: emptyMap()
        val ua = UserAgents.resolve(match.plugin.ua)
        val config = loadConfig(match.plugin) + extra
        return PluginEngine.resolveAll(match, url, config, seed, ua)
    }

    /** 只要第一条地址的老接口。 */
    suspend fun resolve(url: String): String? = resolveAll(url).firstOrNull()?.url

    /** 找出会处理这个链接的插件（给界面提示用）。 */
    fun matchedPlugin(url: String): Plugin? = PluginEngine.match(_plugins.value, url)?.plugin

    // ---------- 登录态 ----------

    fun session(pluginId: String): PluginSessionStore.Stored? = PluginSessionStore.load(pluginId)

    fun saveSession(pluginId: String, cookies: Map<String, Map<String, String>>) {
        PluginSessionStore.save(pluginId, cookies)
    }

    fun clearSession(pluginId: String) {
        PluginSessionStore.clear(pluginId)
    }

    /** 表单登录：跑一次登录接口，成功后把 cookie 存下来。密码不保存。 */
    suspend fun loginForm(plugin: Plugin, values: Map<String, String>): Result<Unit> {
        val login = plugin.login ?: return Result.failure(IllegalStateException("这个插件没声明登录"))
        val ua = UserAgents.resolve(login.ua) ?: UserAgents.resolve(plugin.ua)
        return PluginEngine.loginForm(login, values, ua).map { cookies ->
            PluginSessionStore.save(plugin.id, cookies)
        }
    }

    /** 登录页（网页登录）该用哪个 UA。 */
    fun loginUserAgent(plugin: Plugin): String {
        val login = plugin.login
        return UserAgents.resolve(login?.ua)
            ?: UserAgents.resolve(plugin.ua)
            ?: UserAgents.MOBILE
    }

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
