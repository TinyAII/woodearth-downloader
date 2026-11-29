package com.woodearth.downloader.core.plugin

/**
 * 插件的 User-Agent 取值。
 *
 * 为什么需要它：网盘登录页在手机 UA 下经常直接把页面换成「请下载 App」，
 * 扫码入口根本不出现；换成桌面 UA 才会给二维码。规则步骤里可以逐个 headers 写，
 * 但登录页是 WebView，写不了，所以统一在这里解析。
 *
 * 插件里写 `"ua": "pc"` / `"ua": "mobile"` 走预设，写别的就当成原始 UA 原样使用。
 */
object UserAgents {

    /** 现在的安卓 Chrome（去掉 wv 标记，免得站点判定成内嵌浏览器）。 */
    const val MOBILE =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0 Mobile Safari/537.36"

    /** 桌面 Chrome / Windows。 */
    const val PC =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Safari/537.36"

    /** 解析插件声明；返回 null 表示「不指定，用默认」。 */
    fun resolve(declared: String?): String? {
        val raw = declared?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return when (raw.lowercase()) {
            "pc", "desktop" -> PC
            "mobile", "android" -> MOBILE
            else -> raw
        }
    }

    /** 给界面看的短标签。 */
    fun label(declared: String?): String {
        val raw = declared?.trim().orEmpty()
        return when {
            raw.isEmpty() -> "默认（手机）"
            raw.equals("pc", true) || raw.equals("desktop", true) -> "PC"
            raw.equals("mobile", true) || raw.equals("android", true) -> "手机"
            else -> "自定义"
        }
    }
}
