package com.woodearth.downloader.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import android.content.Intent
import android.net.Uri
import com.woodearth.downloader.core.plugin.UserAgents
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.woodearth.downloader.core.plugin.Plugin

/**
 * 网页登录：把网盘的登录页原样嵌进来，用户扫码 / 输账号密码 / 过验证码都在这上面走。
 *
 * 点「完成」时从 WebView 的 cookie 桶里把 [Plugin.Login.domains] 这些域的 cookie 收走。
 * 不做「自动检测登录成功」——各站判定方式千奇百怪，让用户看一眼页面自己决定更可靠。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginWebScreen(
    pluginName: String,
    login: Plugin.Login,
    /** 打开前先清掉 WebView 的 cookie。由插件声明（login.fresh / wd.login.open({fresh:true})）。 */
    fresh: Boolean = false,
    /** 加载完执行的一段 JS（点开登录弹层、关遮罩）。不传就用 plugin.json 里的 login.script。 */
    script: String? = login.script,
    /** 导航规则（插件声明的数据）。App 只按规则做事，不自己判断。 */
    rules: List<Plugin.Login.NavRule> = login.onNavigate,
    /** 每次导航都把地址报给调用方（代码插件拿它做策略）。 */
    onNavigateEvent: ((String) -> Unit)? = null,
    /** 把「收会话」和「执行脚本」两个动作交给调用方，让插件能远程触发。 */
    attach: ((() -> Int, (String) -> Unit) -> Unit)? = null,
    /** 登录页要用的 UA。网盘的扫码入口经常只在桌面 UA 下出现。 */
    userAgent: String,
    onDone: (Map<String, Map<String, String>>) -> Unit,
    onBack: () -> Unit,
) {
    var progress by remember { mutableIntStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }

    // 登录过程中到过的所有域。阿里系那种登录走通行证、cookie 落在别的域上，
    // 只按 login.domains 收会一条都拿不到
    val visited = remember { mutableSetOf<String>() }
    val context = androidx.compose.ui.platform.LocalContext.current
    // 页面加载完了但一个字都没有——站点自己渲染失败，用户得知道，也得有出路
    var blank by remember { mutableStateOf(false) }
    var forceMobile by remember { mutableStateOf(false) }

    BackHandler { onBack() }

    /**
     * 收 cookie，返回收到的条数。
     *
     * 以前这里会判「没拿到就报错」，但各站登录方式差太远——
     * 阿里系走通行证，cookie 根本不在 login.domains 上。
     * 现在只负责「收 + 报告收了多少」，成败由插件和用户判断。
     */
    fun harvest(): Int {
        val cookies = harvestCookies(login, visited)
        val count = cookies.values.sumOf { it.size }
        if (count > 0) onDone(cookies)
        return count
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Text("✕", fontSize = 16.sp, color = TextSub)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "登录 · $pluginName",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = webView?.url ?: login.url,
                    fontSize = 10.sp,
                    color = TextSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Accent)
                    .clickable {
                        // 用户点了完成就是他判断好了，App 不拦
                        val n = harvest()
                        if (n == 0) {
                            android.widget.Toast.makeText(
                                context,
                                "没拿到登录 cookie，已关闭；插件那边会显示未登录",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                        // 不管拿没拿到都要关。
                        // 只在 n == 0 时关的话，插件调起的登录页（ScriptPluginScreen）
                        // 永远走不到 ask.finish()，插件收不到条数，页面就卡在那儿
                        // —— 表现就是点了完成没反应。
                        onBack()
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "完成",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White
                )
            }
        }

        if (progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = Accent,
                trackColor = Color.Transparent,
                drawStopIndicator = {}
            )
        }

        Text(
            text = hint ?: "在下面完成登录（扫码或账号密码都行），成功后点右上角「完成」",
            fontSize = 11.sp,
            color = if (hint != null) Danger else TextSub,
            modifier = Modifier
                .fillMaxWidth()
                .background(if (hint != null) Danger.copy(alpha = 0.08f) else Accent.copy(alpha = 0.06f))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            textAlign = TextAlign.Start
        )

        if (blank) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Danger.copy(alpha = 0.08f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("页面没有加载出内容", fontSize = 12.sp, color = Danger)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "可能是站点不支持内嵌浏览器，换个方式试试。",
                        fontSize = 10.5.sp,
                        color = TextSub
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "重试",
                    fontSize = 12.sp,
                    color = Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            blank = false
                            webView?.reload()
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
                Text(
                    text = "手机版",
                    fontSize = 12.sp,
                    color = Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            forceMobile = true
                            blank = false
                            webView?.apply {
                                settings.userAgentString = UserAgents.MOBILE
                                reload()
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
                Text(
                    text = "浏览器",
                    fontSize = 12.sp,
                    color = Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(webView?.url ?: login.url))
                                )
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }

        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadsImagesAutomatically = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    // UA 完全由插件决定：扫码页往往只对桌面 UA 显示二维码
                    settings.userAgentString = if (forceMobile) UserAgents.MOBILE else userAgent

                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                    // 页面要跳去 target 时：把事实报出去，再按插件写的规则办。
                    // 返回 true 表示"这次导航我处理了，别再加载"。
                    val rememberHost: (String?) -> Unit = { u ->
                        runCatching {
                            java.net.URL(u.orEmpty()).host?.lowercase()
                        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { visited.add(it) }
                    }

                    val onNavigateTo: (WebView, String) -> Boolean = { wv, target ->
                        onNavigateEvent?.invoke(target)
                        val rule = rules.firstOrNull { target.contains(it.match, ignoreCase = true) }
                        var stop = false
                        rule?.actions?.forEach { action ->
                            when (action) {
                                Plugin.Login.NavRule.Action.HARVEST -> {
                                    harvest()
                                    stop = true
                                }

                                // 关页面是插件的决定，这里只是执行
                                Plugin.Login.NavRule.Action.CLOSE -> {
                                    onBack()
                                    stop = true
                                }

                                Plugin.Login.NavRule.Action.BACK -> {
                                    wv.loadUrl(login.url)
                                    stop = true
                                }

                                Plugin.Login.NavRule.Action.SCRIPT -> {
                                    rule.script?.let { js -> wv.evaluateJavascript(js, null) }
                                }

                                Plugin.Login.NavRule.Action.IGNORE -> Unit
                            }
                        }
                        stop
                    }

                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            progress = 0
                            rememberHost(url)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            progress = 100
                            // 插件给的一段脚本：点开登录弹层、关掉"下载 App"的遮罩之类
                            if (!script.isNullOrBlank()) {
                                view?.evaluateJavascript(script, null)
                            }
                            // 让 cookie 尽快落盘，点「完成」时读得到
                            runCatching { CookieManager.getInstance().flush() }
                            // 桌面 UA 拿到的往往是电脑版布局（1280 以上宽），
                            // 塞进手机视口就溢出屏幕、看起来像白屏——按内容宽度缩到能看到全貌
                            if (userAgent.contains("Windows NT") || userAgent.contains("Macintosh")) {
                                view?.evaluateJavascript(FIT_TO_SCREEN_JS, null)
                            }
                            // 3 秒后量一下内容：SPA 渲染失败时 body 是空的，
                            // 用户只看到白屏，这里主动把话说清楚
                            view?.postDelayed({
                                view.evaluateJavascript(MEASURE_JS) { res ->
                                    val raw = res?.trim('"').orEmpty()
                                    val text = raw.substringBefore('|').toIntOrNull() ?: 0
                                    val height = raw.substringAfter('|').toIntOrNull() ?: 0
                                    blank = text < 2 && height < 150
                                }
                            }, 3000)
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: android.webkit.WebResourceRequest?,
                        ): Boolean = view?.let { onNavigateTo(it, request?.url?.toString().orEmpty()) } ?: false

                        // SPA 改 hash 不触发上面的回调，只有这个能收到
                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            rememberHost(url)
                            val target = url.orEmpty()
                            if (view != null && !target.equals(login.url, true)) {
                                onNavigateTo(view, target)
                            }
                        }

                        // 资源加载失败/证书错误都记下来：白屏时靠这个查原因
                        override fun onReceivedError(
                            view: WebView?,
                            request: android.webkit.WebResourceRequest?,
                            error: android.webkit.WebResourceError?,
                        ) {
                            android.util.Log.w(
                                "LoginWeb",
                                "error ${request?.url} ${error?.errorCode} ${error?.description}"
                            )
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: android.webkit.WebResourceRequest?,
                            response: android.webkit.WebResourceResponse?,
                        ) {
                            android.util.Log.w(
                                "LoginWeb",
                                "http ${response?.statusCode} ${request?.url}"
                            )
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }

                        // 登录页的 JS 报错是白屏最常见的因，直接打到 logcat
                        override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                            if (msg != null) {
                                android.util.Log.i(
                                    "LoginWeb",
                                    "${msg.messageLevel()} ${msg.message()} @${msg.sourceId()}:${msg.lineNumber()}"
                                )
                            }
                            return true
                        }
                    }
                    webView = this
                    // 把两个动作交出去：插件调 wd.login.done() / wd.login.script() 时用
                    attach?.invoke({ harvest() }, { js -> post { evaluateJavascript(js, null) } })
                    // 只在插件要求 fresh 时清：有些站点看见 cookie 就跳去已登录页面，
                    // 那种页面渲染不出来就成了白屏。App 不替插件做主，默认保持原样。
                    if (fresh) {
                        CookieManager.getInstance().removeAllCookies {
                            runCatching { CookieManager.getInstance().flush() }
                            post { loadUrl(login.url) }
                        }
                    } else {
                        loadUrl(login.url)
                    }
                }
            }
        )
    }
}

/**
 * 从 WebView 的 cookie 桶里收 cookie。
 *
 * 归属规则：谁的后缀最长算谁的（`passport.123pan.com` 的 cookie 归到 `123pan.com`），
 * 这样解析阶段按后缀匹配就能把登录域和接口域串起来。
 */
private fun harvestCookies(
    login: Plugin.Login,
    visited: Set<String> = emptySet(),
): Map<String, Map<String, String>> {
    val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return emptyMap()
    // 没声明域就按登录页的父域收：登录在 passport.x.com、接口在 www.x.com 是最常见的情况，
    // 只按 host 存的话，请求到别的子域就带不上了
    val declared = (login.domains + login.cookieDomains).ifEmpty { listOf(parentDomain(login.url)) }
    // 访问过的域也收：扫码登录常常跳去通行证域，cookie 就落在那里
    val extra = if (login.harvestVisited) visited.flatMap { listOf(it, parentDomain(it)) } else emptyList()
    val domains = (declared + extra).distinct().filter { it.isNotBlank() }
    val targets = buildList {
        add(login.url)
        domains.forEach { add("https://$it/") }
        if (login.harvestVisited) visited.forEach { add("https://$it/") }
    }.distinct()
    val out = mutableMapOf<String, MutableMap<String, String>>()
    for (target in targets) {
        val raw = runCatching { cm.getCookie(target) }.getOrNull()
        if (raw.isNullOrBlank()) continue
        val host = runCatching { java.net.URL(target).host }.getOrNull() ?: continue
        val domain = domains
            .filter { host == it || host.endsWith(".$it") }
            .maxByOrNull { it.length }
            ?: host
        raw.split(";").forEach { part ->
            val pair = part.trim()
            val eq = pair.indexOf('=')
            if (eq <= 0) return@forEach
            val k = pair.substring(0, eq).trim()
            val v = pair.substring(eq + 1).trim()
            if (k.isEmpty() || v.isEmpty()) return@forEach
            out.getOrPut(domain) { mutableMapOf() }[k] = v
        }
    }
    return out.mapValues { (_, bag) -> bag.toMap() }.filterValues { it.isNotEmpty() }
}

/** `passport.123pan.com` → `123pan.com`；本来就是裸域就原样返回。 */
private fun parentDomain(url: String): String {
    val host = runCatching { java.net.URL(url).host }.getOrNull().orEmpty()
    if (host.isBlank()) return host
    val parts = host.split('.')
    return if (parts.size <= 2) host else parts.takeLast(2).joinToString(".")
}

/**
 * 把溢出的桌面版页面缩到屏宽。
 *
 * 只在内容比视口宽时动手，正常手机版页面不受影响；
 * 缩小后仍可双指放大看细节。
 */
private const val FIT_TO_SCREEN_JS = """
(function () {
  try {
    var doc = document.documentElement;
    var body = document.body;
    var wide = Math.max(doc.scrollWidth, body ? body.scrollWidth : 0);
    var view = window.innerWidth;
    if (wide > view + 16) {
      var z = (view / wide).toFixed(3);
      if (body) body.style.zoom = z;
    }
  } catch (e) {}
})();
"""

/** 量页面里到底有没有东西：正文字符数 + 滚动高度。 */
private const val MEASURE_JS = """
(function () {
  try {
    var b = document.body;
    if (!b) return '0|0';
    var t = (b.innerText || '').trim().length;
    var h = b.scrollHeight || 0;
    return t + '|' + h;
  } catch (e) { return '0|0'; }
})();
"""
