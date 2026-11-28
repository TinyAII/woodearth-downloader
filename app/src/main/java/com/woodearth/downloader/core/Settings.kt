package com.woodearth.downloader.core

import android.content.Context

/**
 * 用户设置。引擎参数 + 全局代理，全部落地在 SharedPreferences。
 * 读的时候统一过一遍 clamp，防止旧版本写入的越界值把引擎带崩。
 */
object Settings {
    private const val FILE = "settings"
    private const val KEY_SEGMENTS = "segments"
    private const val KEY_CONNECTIONS = "connections"
    private const val KEY_SPEED_LIMIT = "speedLimit"
    private const val KEY_PROXY_MODE = "proxyMode"
    private const val KEY_PROXY_SPEC = "proxySpec"

    fun load(context: Context): EngineConfig {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        // 默认值取自 EngineConfig，不要在这里重复写死数字——
        // 之前就是这里写着 16/8，改了模型默认值却不生效。
        val defaults = EngineConfig()
        return EngineConfig.clamp(
            segments = p.getInt(KEY_SEGMENTS, defaults.segments),
            connections = p.getInt(KEY_CONNECTIONS, defaults.connections),
            speedLimit = p.getLong(KEY_SPEED_LIMIT, defaults.speedLimit),
        )
    }

    fun save(context: Context, config: EngineConfig) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SEGMENTS, config.segments)
            .putInt(KEY_CONNECTIONS, config.connections)
            .putLong(KEY_SPEED_LIMIT, config.speedLimit)
            .apply()
    }

    /**
     * 全局代理。任务的代理设成「跟随全局」时用的就是这份。
     * 默认直连——不能默认走系统代理，否则有些机型上没配代理反而更慢。
     */
    fun loadProxy(context: Context): GlobalProxy {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val mode = runCatching {
            ProxyMode.valueOf(p.getString(KEY_PROXY_MODE, ProxyMode.DIRECT.name).orEmpty())
        }.getOrDefault(ProxyMode.DIRECT)
        // GLOBAL 对全局设置本身没有意义，遇到当直连处理
        val safe = if (mode == ProxyMode.GLOBAL) ProxyMode.DIRECT else mode
        return GlobalProxy(safe, p.getString(KEY_PROXY_SPEC, "").orEmpty())
    }

    fun saveProxy(context: Context, proxy: GlobalProxy) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROXY_MODE, proxy.mode.name)
            .putString(KEY_PROXY_SPEC, proxy.spec)
            .apply()
    }
}

data class GlobalProxy(
    val mode: ProxyMode = ProxyMode.DIRECT,
    val spec: String = "",
)
