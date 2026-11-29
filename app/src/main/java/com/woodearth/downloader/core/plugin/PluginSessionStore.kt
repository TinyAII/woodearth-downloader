package com.woodearth.downloader.core.plugin

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File

/**
 * 插件的**登录态**：扫码 / 账号密码登录拿到的 cookie，按插件 id 存在
 * `filesDir/sessions/<id>.json`。
 *
 * 放应用私有目录，不上传、不进插件包（导出插件只打包 plugin.json / 图标 / 说明）。
 * 手机被 root 的话这文件是明文可读的——这是 Android 上保存会话的常规做法，
 * 但密码本身**不落盘**，只在登录那一刻用一次。
 */
object PluginSessionStore {

    private const val DIR = "sessions"

    data class Stored(
        /** 域名 → cookie 键值。域名是收 cookie 时的归属域，取 cookie 时按后缀匹配。 */
        val cookies: Map<String, Map<String, String>>,
        val savedAt: Long,
    )

    private var dir: File? = null

    /** 会话变了就 +1，界面靠它刷新「已登录 / 未登录」。 */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    fun init(context: Context) {
        if (dir != null) return
        val d = File(context.filesDir, DIR)
        d.mkdirs()
        dir = d
    }

    fun load(pluginId: String): Stored? {
        val d = dir ?: return null
        val f = File(d, "$pluginId.json")
        if (!f.exists()) return null
        return runCatching {
            val o = JSONObject(f.readText())
            val cookiesObj = o.optJSONObject("cookies") ?: return@runCatching null
            val cookies = cookiesObj.keys().asSequence().associateWith { domain ->
                val bag = cookiesObj.optJSONObject(domain) ?: return@associateWith emptyMap<String, String>()
                bag.keys().asSequence().associateWith { k -> bag.optString(k) }
            }
            if (cookies.isEmpty()) null else Stored(cookies, o.optLong("savedAt", 0L))
        }.getOrNull()
    }

    fun save(pluginId: String, cookies: Map<String, Map<String, String>>) {
        val d = dir ?: return
        if (cookies.isEmpty()) return
        runCatching {
            val o = JSONObject().apply {
                put("savedAt", System.currentTimeMillis())
                put(
                    "cookies",
                    JSONObject().apply {
                        cookies.forEach { (domain, bag) ->
                            put(domain, JSONObject(bag as Map<*, *>))
                        }
                    }
                )
            }
            File(d, "$pluginId.json").writeText(o.toString())
            _version.value++
        }
    }

    fun clear(pluginId: String) {
        val d = dir ?: return
        runCatching {
            File(d, "$pluginId.json").delete()
            _version.value++
        }
    }
}
