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
    private const val KEY_TIMEOUT = "connectTimeoutMs"
    private const val KEY_RETRY = "retryCount"
    private const val KEY_CONFLICT = "onConflict"
    private const val KEY_MAX_TASKS = "maxConcurrentTasks"
    private const val KEY_WIFI_ONLY = "wifiOnly"
    private const val KEY_AUTO_CAP = "autoMaxConnections"

    fun load(context: Context): EngineConfig {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        // 默认值取自 EngineConfig，不要在这里重复写死数字——
        // 之前就是这里写着 16/8，改了模型默认值却不生效。
        val defaults = EngineConfig()
        return EngineConfig.clamp(
            segments = p.getInt(KEY_SEGMENTS, defaults.segments),
            connections = p.getInt(KEY_CONNECTIONS, defaults.connections),
            speedLimit = p.getLong(KEY_SPEED_LIMIT, defaults.speedLimit),
            connectTimeoutMs = p.getInt(KEY_TIMEOUT, defaults.connectTimeoutMs),
            retryCount = p.getInt(KEY_RETRY, defaults.retryCount),
            onConflict = p.getInt(KEY_CONFLICT, defaults.onConflict),
            maxConcurrentTasks = p.getInt(KEY_MAX_TASKS, defaults.maxConcurrentTasks),
            wifiOnly = p.getBoolean(KEY_WIFI_ONLY, defaults.wifiOnly),
            autoMaxConnections = p.getInt(KEY_AUTO_CAP, defaults.autoMaxConnections),
        )
    }

    fun save(context: Context, config: EngineConfig) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SEGMENTS, config.segments)
            .putInt(KEY_CONNECTIONS, config.connections)
            .putLong(KEY_SPEED_LIMIT, config.speedLimit)
            .putInt(KEY_TIMEOUT, config.connectTimeoutMs)
            .putInt(KEY_RETRY, config.retryCount)
            .putInt(KEY_CONFLICT, config.onConflict)
            .putInt(KEY_MAX_TASKS, config.maxConcurrentTasks)
            .putBoolean(KEY_WIFI_ONLY, config.wifiOnly)
            .putInt(KEY_AUTO_CAP, config.autoMaxConnections)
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

/**
 * 界面与提醒类偏好。和下载参数分开放：这些改完不用重启引擎，
 * 下载参数（分片/连接/限速）要走 TaskManager.applyConfig。
 */
data class UiPrefs(
    /** 下载完成后做什么：0 不管，1 发通知，2 打开文件 */
    val completionAction: Int = 1,
    /** 通知栏显示进度 */
    val notifyProgress: Boolean = true,
    /** 全部完成时提醒 */
    val notifyDone: Boolean = true,
    /** 触感反馈 */
    val haptics: Boolean = true,
    /** 减弱动画 */
    val reduceMotion: Boolean = false,
    /** 启动后停在哪个页签：0 插件，1 下载 */
    val startTab: Int = 0,
    /** 复制链接后回到 App 提示新建任务 */
    val clipboardWatch: Boolean = false,
)

fun loadUiPrefs(context: Context): UiPrefs {
    val p = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
    val d = UiPrefs()
    return UiPrefs(
        completionAction = p.getInt("completionAction", d.completionAction),
        notifyProgress = p.getBoolean("notifyProgress", d.notifyProgress),
        notifyDone = p.getBoolean("notifyDone", d.notifyDone),
        haptics = p.getBoolean("haptics", d.haptics),
        reduceMotion = p.getBoolean("reduceMotion", d.reduceMotion),
        startTab = p.getInt("startTab", d.startTab),
        clipboardWatch = p.getBoolean("clipboardWatch", d.clipboardWatch),
    )
}

fun saveUiPrefs(context: Context, prefs: UiPrefs) {
    context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        .edit()
        .putInt("completionAction", prefs.completionAction)
        .putBoolean("notifyProgress", prefs.notifyProgress)
        .putBoolean("notifyDone", prefs.notifyDone)
        .putBoolean("haptics", prefs.haptics)
        .putBoolean("reduceMotion", prefs.reduceMotion)
        .putInt("startTab", prefs.startTab)
        .putBoolean("clipboardWatch", prefs.clipboardWatch)
        .apply()
}
