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
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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

// 统一间距，只用这三级：Sm 8 / Md 12 / Lg 20（对应你说的三种间距）
private val Sm = 8.dp
private val Md = 12.dp
private val Lg = 20.dp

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
 * 长按点到的东西。
 *
 * [link] 是那个链接指向的地址（可能为空），[image] 是图片本身的地址（可能为空）。
 * 图片形式的链接（点图跳到另一页）两个都有，菜单要给两种下载。
 */
private data class LongPressTarget(
    val link: String,
    val image: String,
    val isImage: Boolean,
)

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
    /**
     * WebView 实例的存放处。
     *
     * 浏览器切到别的页签再切回来，页面必须还在——不然用户逛到一半去看下载进度，
     * 回来就回到首页了。所以实例由更上层持有，这里只复用，不再自己销毁。
     */
    webViewSlot: androidx.compose.runtime.MutableState<WebView?>? = null,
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
    // 长按菜单：非 null 时弹出。WebView 的默认长按菜单没法定制，
    // 只能整块接管自己画——否则「保存图片」会走系统下载器，不进我们的队列。
    var longPress by remember { mutableStateOf<LongPressTarget?>(null) }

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
                    // 优先复用上层持有的实例（从别的页签切回来时还是那个页面）
                    val reused = webViewSlot?.value
                    if (reused != null) {
                        // AndroidView 要求返回的 View 没有 parent，先把旧容器里摘掉
                        (reused.parent as? ViewGroup)?.removeView(reused)
                    }
                    val wv = reused ?: WebView(ctx).apply {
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
                    }

                    // 回调必须每次组合都重新绑：它们捕获了当前的 Compose 状态。
                    // 复用旧实例时若沿用旧回调，进度条、长按菜单、提示浮层全都接不上。
                    wv.webViewClient = object : WebViewClient() {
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
                                // 页面里的 window.open 在 WebView 里是空壳窗口，导航会静默失败。
                                // 禁掉之后页面多会退回 location.assign，那条路才拦得住。
                                v?.evaluateJavascript(
                                    "(function(){try{window.open=function(){return null;};}catch(e){}})()",
                                    null
                                )
                            }
                        }

                    wv.webChromeClient = object : WebChromeClient() {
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

                        // 长按接管。返回 true 表示我们吃掉了默认菜单（复制/保存图片）。
                        // 所以菜单里必须自己补上「复制」，不能让用户失去原来的能力。
                    wv.setOnLongClickListener { v ->
                        val wv = v as WebView
                        // 用 hitTestResult，不要用 requestFocusNodeHref——
                        // 后者在长按回调里调用会让 WebView native 层直接 SIGTRAP 崩溃
                        // （jni_android.cc(290)），实测踩过。
                        val hit = wv.hitTestResult
                        val extra = hit.extra.orEmpty()
                        when (hit.type) {
                            WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                                longPress = LongPressTarget(extra, "", false)
                                true
                            }
                            WebView.HitTestResult.IMAGE_TYPE -> {
                                longPress = LongPressTarget("", extra, false)
                                true
                            }
                            // 图片形式的链接：extra 给的是链接地址。
                            // 想同时拿到图片地址得走 requestFocusNodeHref，但那个会崩，不做。
                            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                                longPress = LongPressTarget(extra, "", true)
                                true
                            }
                            // 纯文字、输入框不接管：接管了用户就没法选词复制
                            else -> false
                        }
                    }

                    wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                            android.util.Log.i(TAG, "dl=$url mime=$mimeType")
                            if (url.startsWith("blob:", true) || url.startsWith("data:", true)) {
                                messageOk = false
                                message = "这个链接是网页内部生成的，暂时接不了"
                            } else if (!url.startsWith("http", true)) {
                                messageOk = false
                                message = "不支持的下载地址"
                            } else {
                                handOff(
                                    wv, url, userAgent, mimeType, contentDisposition,
                                    onDone = { messageOk = true; message = "已加入下载" },
                                    onError = { messageOk = false; message = "加入下载失败：$it" }
                                )
                            }
                        }

                    // 首次创建才套 UA；复用实例保留它原来的模式（用户切到电脑版的要记住）
                    if (reused == null) applyUa(wv, desktop)
                    webView = wv
                    webViewSlot?.value = wv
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

        // ---------- 长按菜单 ----------
        // 苹果风格：遮罩淡入 + 卡片自底部上滑，收起时反向。不用瞬间出现。
        AnimatedVisibility(
            visible = longPress != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.fillMaxSize()
        ) {
            // 遮罩：点空白处收起
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { longPress = null }
            )
        }

        val lp = longPress
        AnimatedVisibility(
            visible = lp != null,
            enter = slideInVertically(tween(240)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            if (lp != null) Column(
                Modifier
                    .padding(start = Md, end = Md, bottom = Md)
                    .clip(RoundedCornerShape(Lg))
                    .background(CardBg)
                    // 卡片描边：不用纯白一片，靠边框和背景分开
                    .border(1.dp, DividerColor, RoundedCornerShape(Lg))
                    .padding(vertical = Sm)
            ) {
                if (lp.link.isNotBlank()) {
                    MenuRow(
                        if (lp.isImage) "下载链接指向的文件" else "下载这个文件"
                    ) {
                        handOffUrl(webView, lp.link)
                        longPress = null
                    }
                }
                if (lp.image.isNotBlank()) {
                    MenuRow("下载这张图片") {
                        handOffUrl(webView, lp.image)
                        longPress = null
                    }
                }
                if (lp.link.isNotBlank()) {
                    MenuRow("复制链接") {
                        copyToClipboard(context, lp.link)
                        longPress = null
                        messageOk = true
                        message = "已复制链接"
                    }
                }
                if (lp.image.isNotBlank()) {
                    MenuRow("复制图片地址") {
                        copyToClipboard(context, lp.image)
                        longPress = null
                        messageOk = true
                        message = "已复制图片地址"
                    }
                }
                // 危险/退出项和上面的操作分开，靠一条区分色分隔线
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Md)
                        .height(1.dp)
                        .background(DividerColor)
                )
                MenuRow("取消", danger = true) { longPress = null }
            }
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

    // 切到别的页签只暂停，绝不销毁。
    // 以前这里 destroy() 一刀切：用户去看一眼下载进度再回来，页面和历史全没了。
    // 实例由上层（WebHolder）持有，这里只清掉局部引用。
    DisposableEffect(Unit) {
        onDispose {
            runCatching { webView?.onPause() }
            webView = null
        }
    }

    // 切回来：恢复渲染，并把地址栏、前进后退状态与页面重新对上。
    LaunchedEffect(webView) {
        val wv = webView ?: return@LaunchedEffect
        runCatching { wv.onResume() }
        val real = wv.url
        if (!real.isNullOrBlank() && real != "about:blank") {
            currentUrl = real
            input = real
            syncHistory(wv)
            progress = 100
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

/** 长按菜单里的一行。整行可点，右侧留白多一点，手指不容易点错。 */
@Composable
private fun MenuRow(
    text: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        fontSize = 14.sp,
        color = if (danger) Danger else TextMain,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Lg, vertical = Md)
    )
}

/** 把长按拿到的地址交给下载引擎。UA / Cookie / Referer 都要带，不然直链会 403。 */
private fun handOffUrl(view: WebView?, url: String) {
    if (url.isBlank()) return
    if (url.startsWith("blob:", true) || url.startsWith("data:", true)) {
        android.util.Log.i(TAG, "longpress unsupported scheme: " + url.take(30))
        return
    }
    if (!url.startsWith("http", true)) return
    handOff(view, url)
}

/** 复制到剪贴板。菜单接管了系统长按，复制能力得自己补上。 */
private fun copyToClipboard(context: android.content.Context, text: String) {
    runCatching {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("url", text))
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
