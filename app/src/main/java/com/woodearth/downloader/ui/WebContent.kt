package com.woodearth.downloader.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginManager
import kotlinx.coroutines.delay

private const val TAG = "WebPlugin"

/**
 * 网页型插件的内容区：只有网页本身，不带任何外壳。
 *
 * 下载接管的反馈用**底部浮层**而不是顶部细条——
 * 顶部条容易被网页自己的导航栏淹没，用户根本注意不到。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebContent(
    plugin: Plugin,
    modifier: Modifier = Modifier,
) {
    var progress by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageOk by remember { mutableStateOf(true) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    // 浮层 2.2 秒后自动消失
    LaunchedEffect(message) {
        if (message != null) {
            delay(2200)
            message = null
        }
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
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

            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White),
                factory = { ctx ->
                    // 必须用一层显式 MATCH_PARENT 的容器把 WebView 包起来（原因见下方注释）
                    val host = android.widget.FrameLayout(ctx)
                    val wv = WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        // 去掉 "wv" 标记：不少站点看到这个就走「请下载 App」的分支
                        settings.userAgentString = settings.userAgentString
                            ?.replace("; wv", "")
                            ?.replace(" Version/4.0", "")
                        // 站点的下载靠 window.open + XHR，这两个开关不开会静默失败
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(false)
                        runCatching {
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?,
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                android.util.Log.i(TAG, "shouldOverride url=$target")
                                if (target.startsWith("http", ignoreCase = true) &&
                                    target.contains(".apk", ignoreCase = true)
                                ) {
                                    val cookies = runCatching {
                                        CookieManager.getInstance().getCookie(target)
                                    }.getOrNull()
                                    val headers = buildMap {
                                        put("Referer", view?.url ?: plugin.webUrl.orEmpty())
                                        if (!cookies.isNullOrBlank()) put("Cookie", cookies)
                                    }
                                    TaskManager.submit(
                                        url = target,
                                        headers = headers,
                                        onDone = {
                                            messageOk = true
                                            message = "已加入下载"
                                        },
                                        onError = {
                                            messageOk = false
                                            message = "加入下载失败：${it.message ?: "未知错误"}"
                                        }
                                    )
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                progress = 0
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                progress = 100
                                // 这个站点的下载是 window.open('about:blank') 再往新窗口里导航。
                                // WebView 的新窗口是个空壳，导航静默失败、主窗口无感知。
                                // 禁掉 window.open 后，页面退回 window.location.assign，
                                // 那条路会经过 shouldOverrideUrlLoading，才拦得住。
                                view?.evaluateJavascript(
                                    "(function(){try{window.open=function(){return null;};}catch(e){}})()",
                                    null
                                )
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                                android.util.Log.i(
                                    TAG,
                                    "console[${msg?.messageLevel()}] ${msg?.message()} " +
                                        "(${msg?.sourceId()}:${msg?.lineNumber()})"
                                )
                                return true
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: android.os.Message?,
                            ): Boolean {
                                android.util.Log.i(TAG, "onCreateWindow isDialog=$isDialog gesture=$isUserGesture")
                                return false
                            }
                        }

                        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                            android.util.Log.i(TAG, "downloadListener url=$url mime=$mimeType cd=$contentDisposition")
                            val headers = buildMap {
                                if (!userAgent.isNullOrBlank()) put("User-Agent", userAgent)
                                val cookies = runCatching {
                                    CookieManager.getInstance().getCookie(url)
                                }.getOrNull()
                                if (!cookies.isNullOrBlank()) put("Cookie", cookies)
                                put("Referer", plugin.webUrl.orEmpty())
                            }

                            if (url.startsWith("blob:") || url.startsWith("data:")) {
                                messageOk = false
                                message = "这个链接是网页内部生成的，暂时无法接管"
                            } else if (!url.startsWith("http", ignoreCase = true)) {
                                messageOk = false
                                message = "不支持的下载地址"
                            } else {
                                TaskManager.submit(
                                    url = url,
                                    headers = headers,
                                    onDone = {
                                        messageOk = true
                                        message = "已加入下载"
                                    },
                                    onError = {
                                        messageOk = false
                                        message = "加入下载失败：${it.message ?: "未知错误"}"
                                    }
                                )
                            }
                        }

                        loadUrl(PluginManager.webUrlOf(plugin))
                        webView = this
                    }
                    // ⚠️ 这层容器不是多余的，删掉会让站点自己的弹层全部塌掉。
                    // Compose 的 AndroidView 直接子 View 没有 LayoutParams（等于 wrap_content），
                    // WebView 在这种状态下把「视口高度」算成 0：window.innerHeight 看着是对的，
                    // 但 CSS 的 vh 单位和「高度类」媒体查询全按 0 解析。
                    // 站点用 max-height:85vh 的弹层（比如语言选择、搜索框）就被压成一条缝。
                    // 显式给 MATCH_PARENT 之后 vh 恢复正常。
                    host.addView(
                        wv,
                        android.widget.FrameLayout.LayoutParams(
                            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                            android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    )
                    host
                }
            )
        }

        // 底部浮层：黑底白字胶囊，比顶部细条明显得多
        AnimatedVisibility(
            visible = message != null,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 36.dp),
            enter = fadeIn() + scaleIn(initialScale = 0.9f),
            exit = fadeOut() + scaleOut(targetScale = 0.9f)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (messageOk) Color(0xF01C1F26) else Color(0xF0B3261E),
                shadowElevation = 6.dp
            ) {
                Row(
                    Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(if (messageOk) Color(0xFF34C759) else Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (messageOk) "✓" else "!",
                            fontSize = 11.sp,
                            color = if (messageOk) Color.White else Color(0xFFB3261E),
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = message.orEmpty(),
                        fontSize = 13.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }

    DisposableEffect(plugin.id) {
        onDispose {
            runCatching {
                webView?.stopLoading()
                webView?.destroy()
            }
            webView = null
        }
    }
}
