package com.woodearth.downloader.core

import android.content.Context

/**
 * 用户设置。目前只有引擎参数，全部落地在 SharedPreferences。
 * 读的时候统一过一遍 clamp，防止旧版本写入的越界值把引擎带崩。
 */
object Settings {
    private const val FILE = "settings"
    private const val KEY_SEGMENTS = "segments"
    private const val KEY_CONNECTIONS = "connections"
    private const val KEY_SPEED_LIMIT = "speedLimit"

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
}
