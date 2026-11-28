package com.woodearth.downloader.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.plugin.Plugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 网页型插件：把官方页面直接嵌进来，用户在网页里正常操作，
 * 点下载时由我们接管——这样不用逆向任何接口，网站改版也不影响。
 *
 * 兜底逻辑：拿不到下载地址就让网页自己处理，不跟它抢。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPluginScreen(
    plugin: Plugin,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var progress by remember { mutableIntStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    // 系统返回键：网页能后退就先退网页，退到头才退出页面
    BackHandler(enabled = webView?.canGoBack() == true) {
        webView?.goBack()
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏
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
                Text("←", fontSize = 19.sp, color = TextMain)
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = plugin.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = webView?.url ?: plugin.webUrl.orEmpty(),
                    fontSize = 10.sp,
                    color = TextSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable { webView?.reload() },
                contentAlignment = Alignment.Center
            ) {
                Text("↻", fontSize = 17.sp, color = TextSub)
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

        if (message != null) {
            Text(
                text = message.orEmpty(),
                fontSize = 11.sp,
                color = Accent,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Accent.copy(alpha = 0.08f))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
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
                    // 去掉 "wv" 标记：不少站点看到这个就走「请下载 App」的分支
                    settings.userAgentString = settings.userAgentString
                        ?.replace("; wv", "")
                        ?.replace(" Version/4.0", "")

                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            progress = 0
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            progress = 100
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }
                    }

                    setDownloadListener { url, userAgent, _, _, _ ->
                        handleDownload(url, userAgent, headersFor(url, userAgent), plugin) { tip ->
                            message = tip
                        }
                    }

                    loadUrl(plugin.webUrl.orEmpty())
                    webView = this
                }
            }
        )
    }
}

private fun headersFor(url: String, userAgent: String?): Map<String, String> = buildMap {
    if (!userAgent.isNullOrBlank()) put("User-Agent", userAgent)
    val cookies = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
    if (!cookies.isNullOrBlank()) put("Cookie", cookies)
}

/**
 * 接管网页里的下载。
 * blob: 是网页内存对象，跨进程拿不到，只能如实告诉用户。
 */
private fun handleDownload(
    url: String,
    userAgent: String?,
    headers: Map<String, String>,
    plugin: Plugin,
    report: (String) -> Unit,
) {
    if (url.startsWith("blob:") || url.startsWith("data:")) {
        report("这个链接是网页内部生成的，暂时无法接管")
        return
    }
    if (!url.startsWith("http", ignoreCase = true)) {
        report("不支持的下载地址：${url.take(40)}")
        return
    }

    android.util.Log.i("WebPlugin", "接管下载 $url")

    // 下载监听回调可能不在主线程，交给全局作用域跑，不绑界面生命周期
    TaskManager.submit(
        url = url,
        headers = headers + ("Referer" to (plugin.webUrl ?: "")),
        onDone = { report("已加入下载") },
        onError = { report("加入下载失败：${it.message ?: "未知错误"}") }
    )
}
