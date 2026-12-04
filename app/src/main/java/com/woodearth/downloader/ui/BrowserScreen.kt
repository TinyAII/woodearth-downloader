package com.woodearth.downloader.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.plugin.UserAgents
import kotlinx.coroutines.delay

private const val TAG = "Browser"

/** 首页。空的历史时按返回、或者点首页按钮，都回到这里。 */
private const val HOME_URL = "https://www.bing.com"

/**
 * 电脑版要撑到的布局宽度（CSS px）。
 * 768 是那批「手机上不给下载」站点的门槛值，取 980 是桌面端的常见默认宽度，
 * 能同时满足门槛和布局预期。
 */
private const val DESKTOP_LAYOUT_WIDTH = 980f

/** 判断这个下载该不该接管：文件类才拦，普通网页跳转放行。 */
private val FILE_EXT = listOf(
    "apk", "zip", "rar", "7z", "tar", "gz", "xz", "iso", "img",
    "mp4", "mkv", "avi", "mov", "flv", "webm", "ts", "m3u8",
    "mp3", "flac", "wav", "aac", "m4a",
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
    "exe", "msi", "dmg", "deb", "rpm",
    "epub", "mobi", "ttf", "otf", "woff", "woff2",
)

private fun looksLikeFile(url: String, mime: String?, disposition: String?): Boolean {
    val lower = url.substringBefore('?').lowercase()
    // 链接后缀先看：最可靠，不依赖服务器给的 MIME
    if (FILE_EXT.any { lower.endsWith(".$it") }) return true
    // 服务器说这是附件，基本就是下载
    if (displayion(disposition) == "attachment") return true
    // MIME 兜底：网页、图片、样式这些都放过，别把整站资源拽进队列
    val m = mime.orEmpty().lowercase()
    return m.startsWith("application/") && !m.contains("json") && !m.contains("javascript") &&
        !m.contains("xml")
}

private fun displayion(disposition: String?): String? =
    disposition?.substringBefore(';')?.trim()?.lowercase()

/**
 * 普通浏览器页：地址栏 + 网页。
 *
 * 和插件里的 WebContent 是两套东西，别合并——
 * 那边网址由插件给定、Referer 用插件主页；
 * 这边网址由用户输入、Referer 必须是**当前页面**，否则一批站点直接 403。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    modifier: Modifier = Modifier,
    initialUrl: String = "",
    startDesktop: Boolean = false,
) {
    val context = LocalContext.current
    var progress by remember { mutableIntStateOf(0) }
    var input by remember { mutableStateOf(initialUrl) }
    var currentUrl by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var messageOk by remember { mutableStateOf(true) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    // 桌面模式。有些下载页只在电脑 UA 下才露出来（手机 UA 一律推「请下载 App」）
    var desktop by remember { mutableStateOf(startDesktop) }
    // 网页历史状态。WebView 的 canGoBack 不会自动触发重组，必须自己记一份
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        if (message != null) {
            delay(2400)
            message = null
        }
    }

    // 地址栏跟随页面跳转，但不在用户输入过程中覆盖他的字
    fun syncUrl(wv: WebView?) {
        val real = wv?.url.orEmpty()
        if (real.isNotBlank() && real != "about:blank") {
            currentUrl = real
            input = real
        }
    }

    // WebView 的历史变化不会自动让 Compose 重组，得手动把两个布尔量刷一遍
    fun syncHistory(wv: WebView?) {
        canBack = wv?.canGoBack() == true
        canForward = wv?.canGoForward() == true
    }

    // initialUrl 可能在 WebView 建好之后才传进来（外部投递的网址晚一步到），
    // 所以要监听它，不能只在 factory 里读一次。
    LaunchedEffect(initialUrl, webView) {
        val wv = webView ?: return@LaunchedEffect
        if (initialUrl.isBlank()) return@LaunchedEffect
        val target = normalize(initialUrl)
        if (wv.url != target) {
            input = target
            currentUrl = target
            wv.loadUrl(target)
        }
    }

    // 系统返回键先给网页历史用。这是手机上最自然的返回方式——
    // 用户不看导航条也会按返回键，退不动了才应该退出页面。
    BackHandler(enabled = canBack) {
        webView?.goBack()
        webView?.let { syncHistory(it); syncUrl(it) }
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            PageHeader(title = "浏览器", subtitle = "看到什么就下什么，不用复制链接")

            // 地址栏
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardBg)
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                ) {
                    if (input.isBlank()) {
                        Text("输入网址或搜索", fontSize = 13.sp, color = TextSub.copy(alpha = 0.7f))
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 13.sp, color = TextMain),
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                            imeAction = androidx.compose.ui.text.input.ImeAction.Go
                        ),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onGo = {
                                val target = normalize(input)
                                if (target.isNotBlank()) {
                                    webView?.loadUrl(target)
                                    input = target
                                }
                                // 收起键盘由系统处理，这里不强行清焦点
                            }
                        )
                    )
                }

                Spacer(Modifier.width(10.dp))

                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(CardBg),
                    contentAlignment = Alignment.Center
                ) {
                    if (currentUrl.isNotBlank()) {
                        Icon(
                            Icons.Outlined.Refresh, "刷新",
                            tint = TextSub,
                            modifier = Modifier.size(20.dp).clickable { webView?.reload() }
                        )
                    } else {
                        Icon(
                            Icons.Outlined.Close, "清空",
                            tint = TextSub,
                            modifier = Modifier.size(20.dp).clickable { input = "" }
                        )
                    }
                }
            }

            // ---------- 导航条：后退 / 前进 / 刷新 / 首页 ----------
            // 手机浏览器没有这几个按钮就没法用：钻进两三层页面后，用户只能杀 App。
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NavButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    label = "后退",
                    enabled = canBack,
                    onClick = {
                        webView?.goBack()
                        webView?.let { syncHistory(it); syncUrl(it) }
                    }
                )
                NavButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowForward,
                    label = "前进",
                    enabled = canForward,
                    onClick = {
                        webView?.goForward()
                        webView?.let { syncHistory(it); syncUrl(it) }
                    }
                )
                NavButton(
                    icon = Icons.Outlined.Refresh,
                    label = "刷新",
                    enabled = currentUrl.isNotBlank(),
                    onClick = { webView?.reload() }
                )
                NavButton(
                    icon = Icons.Outlined.Home,
                    label = "首页",
                    enabled = true,
                    onClick = {
                        webView?.loadUrl(HOME_URL)
                        input = HOME_URL
                    }
                )
                NavButton(
                    icon = if (desktop) Icons.Outlined.Computer else Icons.Outlined.Smartphone,
                    label = if (desktop) "电脑版" else "手机版",
                    enabled = true,
                    active = desktop,
                    onClick = {
                        val next = !desktop
                        desktop = next
                        webView?.let { wv ->
                            applyUa(wv, next)
                            // 立刻按新 UA 重载：不重载的话用户点了没反应，会以为坏了
                            wv.reload()
                        }
                    }
                )
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = Accent,
                    trackColor = Color.Transparent,
                    drawStopIndicator = {}
                )
            }

            AndroidView(
                modifier = Modifier.fillMaxSize().background(Color.White),
                factory = { ctx ->
                    // 显式 MATCH_PARENT 容器：Compose 直接子 View 没有 LayoutParams 时，
                    // WebView 会把视口高度算成 0，vh 单位和高度媒体查询全失效。
                    val host = FrameLayout(ctx)
                    val wv = WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = false
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(false)
                        runCatching {
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                android.util.Log.i(TAG, "nav=$target")

                                // 非 http(s) 的 scheme：baiduboxapp:// / alipays:// / weixin:// 之类。
                                // 不拦住的话 WebView 会把它当普通地址加载，整页变成
                                // "ERR_UNKNOWN_URL_SCHEME" 错误页，用户就回不去了。
                                // 交给系统去唤起对应 App；唤不起就静默忽略，页面保持原样。
                                if (target.isNotBlank() && !target.startsWith("http", true)) {
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent(
                                                android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse(target)
                                            )
                                        )
                                    }
                                    return true
                                }

                                if (looksLikeFile(target, request?.requestHeaders?.get("Accept"), null)) {
                                    handOff(
                                        view, target,
                                        onDone = { messageOk = true; message = "已加入下载" },
                                        onError = { messageOk = false; message = "加入下载失败：$it" }
                                    )
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(v: WebView?, url: String?, icon: Bitmap?) {
                                progress = 5
                            }

                            override fun onPageFinished(v: WebView?, url: String?) {
                                progress = 100
                                syncUrl(v)
                                syncHistory(v)
                                // TEMP_VP：读回真实视口宽度，验证桌面模式是否真的撑到 768+
                                v?.evaluateJavascript(
                                    "(function(){return 'w='+window.innerWidth+' ua='+(navigator.userAgent.indexOf('Windows')>-1?'PC':'MOBILE');})()"
                                ) { r -> android.util.Log.i("Vp", "desktop=$desktop $r") }

                                // 页面里的 window.open 在 WebView 里是空壳窗口，导航会静默失败。
                                // 禁掉之后页面多会退回 location.assign，那条路才拦得住。
                                v?.evaluateJavascript(
                                    "(function(){try{window.open=function(){return null;};}catch(e){}})()",
                                    null
                                )
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(v: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onCreateWindow(
                                v: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?,
                            ): Boolean = false
                        }

                        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                            android.util.Log.i(TAG, "dl=$url mime=$mimeType")
                            if (url.startsWith("blob:", true) || url.startsWith("data:", true)) {
                                messageOk = false
                                message = "这个链接是网页内部生成的，暂时接不了"
                            } else if (!url.startsWith("http", true)) {
                                messageOk = false
                                message = "不支持的下载地址"
                            } else {
                                handOff(
                                    this, url, userAgent, mimeType, contentDisposition,
                                    onDone = { messageOk = true; message = "已加入下载" },
                                    onError = { messageOk = false; message = "加入下载失败：$it" }
                                )
                            }
                        }

                        applyUa(this, desktop)
                        webView = this
                    }
                    host.addView(
                        wv,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    host
                },
                update = { /* 不需要重建 */ }
            )
        }

        // 底部浮层：顶部细条容易被网页自己的导航栏淹没
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Row(
                Modifier
                    .padding(bottom = 24.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (messageOk) Done.copy(alpha = 0.95f) else Danger.copy(alpha = 0.95f))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(message.orEmpty(), fontSize = 13.sp, color = Color.White)
            }
        }
    }

    // 页面切走时把 WebView 停掉，别在后台继续跑 JS
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webView?.stopLoading()
                webView?.loadUrl("about:blank")
                webView?.destroy()
            }
            webView = null
        }
    }
}

/**
 * 套用 User-Agent。
 *
 * 桌面 UA 还要顺带把「桌面渲染」几个开关打开，否则页面会按手机视口渲染，
 * 显示成局部放大的一小块，看着像坏了。
 * 关掉桌面模式时要把这些开关复原，不能留在桌面状态里。
 */
private fun applyUa(wv: WebView, desktopMode: Boolean) {
    val s = wv.settings
    if (desktopMode) {
        s.userAgentString = UserAgents.PC
        s.setSupportZoom(true)
        // 有些站点（playzip.net 这类）判的是 window.innerWidth < 768，压根不看 UA。
        // 只换 UA 它们照样弹「Please use your PC to download」。
        //
        // 页面的 viewport meta 是 width=device-width，所以 innerWidth 一直等于设备宽度
        // （手机约 400dp），永远到不了 768。运行时改 meta 浏览器不认，
        // 唯一的办法是反算初始缩放：CSS 视口宽度 = 物理宽度 / 缩放比。
        // 想得到 980 的桌面宽度，缩放比就该是 (设备宽 / 980) * 100。
        val dm = wv.resources.displayMetrics
        // setInitialScale 的百分比是按**物理像素**算的，不是 dp：
        // CSS 视口宽度 = widthPixels / (scale / 100)。
        // 用 dp 算过一次，结果 1080/(393/980)=2700，页面被撑到 2702。实测踩过这个坑。
        val target = DESKTOP_LAYOUT_WIDTH
        val scale = ((dm.widthPixels.toFloat() / target) * 100).toInt().coerceIn(5, 400)
        // 关掉 wideViewport，让缩放比真正决定视口宽度；两个都开反而会互相覆盖
        s.useWideViewPort = false
        s.loadWithOverviewMode = false
        wv.setInitialScale(scale)
    } else {
        s.userAgentString = UserAgents.MOBILE
            // 去掉 wv 标记：不少站点看到这个就判定成内嵌浏览器，直接推「请下载 App」
            .replace("; wv", "")
            .replace(" Version/4.0", "")
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setSupportZoom(true)
        // 复位：不清掉的话从电脑版切回手机版，页面还是缩小的
        wv.setInitialScale(0)
    }
}

/** 导航条上的一个按钮。置灰等于不可点，用户一眼看出「没得退了」。 */
@Composable
private fun NavButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    /** 开关型按钮（比如「电脑版」）用它标出当前是否生效。 */
    active: Boolean = false,
) {
    Column(
        Modifier
            .width(58.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = when {
                !enabled -> TextSub.copy(alpha = 0.35f)
                active -> Accent
                else -> TextMain
            },
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = when {
                !enabled -> TextSub.copy(alpha = 0.35f)
                active -> Accent
                else -> TextSub
            }
        )
    }
}

/** 把下载交给下载引擎。UA 用**页面自己的** UA——直链很多是绑 UA 的，换掉了会 403。 */
private fun handOff(
    view: WebView?,
    url: String,
    userAgent: String? = null,
    mime: String? = null,
    disposition: String? = null,
    onDone: () -> Unit = {},
    onError: (String) -> Unit = {},
) {
    val ua = userAgent ?: view?.settings?.userAgentString
    val cookies = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
    val headers = buildMap {
        if (!ua.isNullOrBlank()) put("User-Agent", ua)
        if (!cookies.isNullOrBlank()) put("Cookie", cookies)
        // Referer 必须是当前页面，不是插件主页
        val ref = view?.url
        if (!ref.isNullOrBlank()) put("Referer", ref)
    }
    android.util.Log.i(TAG, "handOff $url ua=${ua?.take(24)} mime=$mime cd=$disposition")
    TaskManager.submit(
        url = url,
        headers = headers,
        onDone = onDone,
        onError = { onError(it.message ?: "未知错误") }
    )
}

/** 补全协议：用户可能只输 `example.com`，也可能直接输搜索词。 */
private fun normalize(raw: String): String {
    val t = raw.trim()
    if (t.isEmpty()) return ""
    if (t.startsWith("http://", true) || t.startsWith("https://", true)) return t
    // 看着像域名就补 https，否则交给搜索引擎
    val looksDomain = Regex("^[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}(/.*)?$").matches(t)
    return if (looksDomain) "https://$t" else "https://www.bing.com/search?q=" + java.net.URLEncoder.encode(t, "UTF-8")
}
