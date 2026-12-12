@file:Suppress("UNUSED_PARAMETER")

package com.woodearth.downloader.ui

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.MeteredNotAllowedException
import com.woodearth.downloader.core.TaskOptions
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginEngine
import com.woodearth.downloader.core.plugin.PluginManager
import com.woodearth.downloader.core.plugin.UserAgents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL

/**
 * 代码插件的运行器：把插件包里的 `ui/` 目录当站点跑起来。
 *
 * 为什么走 shouldInterceptRequest 而不是 file://：
 * file:// 没有正经来源，fetch 和相对路径都别扭；这里伪装成 `https://wd.local/`，
 * 页面里的相对引用、localStorage 都正常，同时**任何外部请求都出不去**——
 * 插件要联网只能调 `wd.request`，由原生代发，绕开 CORS 也顺便能做权限控制。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ScriptPluginScreen(plugin: Plugin) {
    val entry = plugin.ui ?: return
    val root = PluginManager.uiDir(plugin.id)
    if (root == null) {
        Column(Modifier.fillMaxSize()) {
            androidx.compose.material3.Text(
                text = "插件界面文件没找到，重新导入一次插件包试试",
                modifier = Modifier.padding(24.dp),
                fontSize = 12.sp,
                color = TextSub,
            )
        }
        return
    }

    val scope = remember(plugin.id) { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    var webView by remember(plugin.id) { mutableStateOf<WebView?>(null) }
    // JS 调 wd.login.open 时挂在这里，等用户登完再回答它
    var loginAsk by remember(plugin.id) { mutableStateOf<LoginAsk?>(null) }

    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White),
        factory = { ctx ->
            // 和 WebContent 一样：AndroidView 的直接子 View 没有 LayoutParams（等于 wrap_content），
            // WebView 会把视口高度算成 0，页面加载完再撑开。这一撑一塌会把顶栏挤掉重排，
            // 表现就是「横杠先出现、消失、页面出来后再回来」。
            val host = android.widget.FrameLayout(ctx)
            val wv = WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = false
                UserAgents.resolve(plugin.ua)?.let { settings.userAgentString = it }

                // 每次进页面换一个新口令：上一个页面（哪怕是同一个插件的）拿到的旧口令立刻作废
            val bridgeNonce = java.util.UUID.randomUUID().toString().replace("-", "")
            // 桥方法跑在 JavaBridge 线程上，那里**不能**碰 WebView（会抛
            // "All WebView methods must be called on the same thread"）。
            // 所以页面地址由 UI 线程写进这个原子变量，桥线程只读它。
            val pageUrlRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val bridge = Bridge(
                nonce = bridgeNonce,
                pageUrl = { pageUrlRef.get() },
                    plugin = plugin,
                    scope = scope,
                    deliver = { id, json ->
                        val script = "window.__wd&&window.__wd.done(" +
                            JSONObject.quote(id) + "," + JSONObject.quote(json) + ")"
                        post { evaluateJavascript(script, null) }
                    },
                    toast = { msg ->
                        post { android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show() }
                    },
                    openLogin = { url, domains, fresh, script, nav, answer ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            loginAsk = LoginAsk(url, domains, fresh, script, nav, answer)
                        }
                    },
                    currentLogin = { loginAsk },
                    evalJs = { js -> post { evaluateJavascript(js, null) } },
                    closeLogin = {
                        android.os.Handler(android.os.Looper.getMainLooper()).post { loginAsk = null }
                    },
                )
                addJavascriptInterface(bridge, "Native")

                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        pageUrlRef.set(url)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageUrlRef.set(url)
                    }

                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        pageUrlRef.set(url)
                    }

                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse? =
                        serveLocal(root, entry, request.url.toString(), bridgeNonce)
                }
                webView = this
                loadUrl("https://wd.local/$entry")
            }
            host.addView(
                wv,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            host
        },
        onRelease = { view ->
            // 根节点换成了容器，真正的 WebView 在它下面
            val child = (view as? android.view.ViewGroup)?.getChildAt(0) as? WebView
            child?.let {
                runCatching { it.removeJavascriptInterface("Native") }
                runCatching { it.destroy() }
            }
            scope.cancel()
        }
    )

    val ask = loginAsk
    if (ask != null) {
        Dialog(
            onDismissRequest = {
                loginAsk = null
                ask.finish()
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                LoginWebScreen(
                    pluginName = plugin.name,
                    login = Plugin.Login(
                        type = Plugin.Login.Type.WEB,
                        url = ask.url,
                        domains = ask.domains,
                    ),
                    userAgent = PluginManager.loginUserAgent(plugin),
                    fresh = ask.fresh,
                    script = ask.script,
                    // 收到会话就存下来，但**不关页面**：关不关是插件的决定
                    onDone = { cookies ->
                        PluginManager.saveSession(plugin.id, cookies)
                        ask.harvested = cookies.values.sumOf { it.size }
                    },
                    onBack = {
                        loginAsk = null
                        ask.finish()
                    },
                    // 页面跳到哪了 —— 只上报事实，怎么办由插件决定
                    onNavigateEvent = { url -> ask.onNavigate(url) },
                    // 让桥那边能"完成"和"执行脚本"：这两件事由插件触发
                    attach = { harvest, runScript ->
                        ask.harvest = harvest
                        ask.runScript = runScript
                    }
                )
            }
        }
    }
}

/**
 * 一次挂起的登录。App 只做三件事：把页面跳转报给插件、按插件要求收会话、关闭。
 * 什么时候算登录成功、跳走了要不要退回，全由插件决定。
 */
private class LoginAsk(
    val url: String,
    val domains: List<String>,
    val fresh: Boolean,
    val script: String?,
    /** 插件页面的导航回调（推给 JS）。 */
    val onNavigate: (String) -> Unit,
    /** 结果回调：>=0 是收到的 cookie 条数，-1 表示被取消。 */
    val answer: (Int) -> Unit,
) {
    /** 由 LoginWebScreen 注入：收 cookie 并回传。 */
    var harvest: (() -> Int)? = null

    /** 由 LoginWebScreen 注入：在当前页面执行 JS。 */
    var runScript: ((String) -> Unit)? = null

    /** 收到了多少条 cookie。App 不判断成败，只报数。 */
    var harvested = 0

    /** 用户/插件主动关闭（不是"完成"）。 */
    var cancelled = false

    private var finished = false

    fun finish() {
        if (finished) return
        finished = true
        answer(if (cancelled) -1 else harvested)
    }
}

/** 只认 `https://wd.local/`，其余一律放行/拦截交给 WebView 自己（外网请求不会命中这里）。 */
private fun serveLocal(
    root: File,
    entry: String,
    rawUrl: String,
    nonce: String,
): WebResourceResponse? {
    val url = runCatching { URL(rawUrl) }.getOrNull() ?: return null
    if (url.host != "wd.local") return null
    var path = url.path?.trimStart('/').orEmpty()
    if (path.isBlank()) path = entry
    if (path.contains("..")) return null
    val file = File(root, path)
    if (!file.isFile) return null

    val mime = when (file.extension.lowercase()) {
        "html", "htm" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "svg" -> "image/svg+xml"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    // 首页在 <head> 里塞一段桥的垫片，作者的页面不用 include 任何东西
    val bytes = if (path == entry && mime == "text/html") {
        val html = runCatching { file.readText() }.getOrNull() ?: return null
        // 口令必须比垫片先落地：垫片里 call() 读的就是它
        val shim = "<script>window.__wdNonce='$nonce';</script><script>${BRIDGE_SHIM}</script>"
        val injected = when {
            html.contains("<head>", true) -> html.replaceFirst(Regex("<head>", RegexOption.IGNORE_CASE), "<head>$shim")
            html.contains("<head ", true) -> html.replaceFirst(Regex("<head\\b", RegexOption.IGNORE_CASE), "<head>$shim")
            else -> shim + html
        }
        injected.toByteArray(Charsets.UTF_8)
    } else {
        runCatching { file.readBytes() }.getOrNull() ?: return null
    }

    val charset = if (mime.startsWith("text/") || mime.contains("json") || mime.contains("javascript")) {
        "utf-8"
    } else {
        null
    }
    return WebResourceResponse(mime, charset, ByteArrayInputStream(bytes))
}

/**
 * 桥。JS 侧拿到的是 Promise，原生侧做完再回调 `window.__wd.done(id, json)`。
 * 所有能力都要插件在 `permissions` 里声明，没声明直接拒绝。
 */
/**
 * JS 桥。
 *
 * 铁律：这里的每个 @JavascriptInterface 方法都必须是 `(id: String, optsJson: String)` 两个参数。
 * JS 侧的 call() 永远传两个参数，少一个就 NoSuchMethod，能力直接失效（踩过一次）。
 * 只有 [toast] / [log] 例外，它们是垫片里直接调的。
 */
private class Bridge(
    private val plugin: Plugin,
    /**
     * 每次打开插件页现生成的随机串，只注入到我们自己的页面里。
     *
     * 没有它，WebView 里任何一个脚本（插件自己、它引的第三方库、它跳过去的远程页面）
     * 都能直接调 Native.*，App 无法分辨调用是谁发起的。
     */
    private val nonce: String,
    /** 当前页面地址，用来确认调用确实来自插件自己的页面。 */
    private val pageUrl: () -> String?,
    private val scope: CoroutineScope,
    private val deliver: (String, String) -> Unit,
    private val toast: (String) -> Unit,
    /** url / domains / 干净会话 / 注入脚本 / 导航回调 / 结果回调 */
    private val openLogin: (String, List<String>, Boolean, String?, (String) -> Unit, (Int) -> Unit) -> Unit,
    /** 当前打开的登录会话（给 done / close / script 用）。 */
    private val currentLogin: () -> LoginAsk?,
    /** 往插件页面里执行一段 JS（推导航事件用）。 */
    private val evalJs: (String) -> Unit,
    /** 关掉登录页（插件主动 close / done 时）。 */
    private val closeLogin: () -> Unit,
) {
    private val permissions = plugin.permissions.map { it.trim().lowercase() }

    /** 两个条件都满足才放行：口令对得上，而且当前页面还是插件自己的页面。 */
    private fun accept(token: String): Boolean {
        val url = pageUrl().orEmpty()
        val ok = token == nonce && url.startsWith("https://wd.local/")
        if (!ok) {
            android.util.Log.w(
                "Nonce",
                "rejected: token=${token.take(6)} expect=${nonce.take(6)} url=$url"
            )
        }
        return ok
    }

    @JavascriptInterface
    fun request(token: String, id: String, optsJson: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        scope.launch {
            val opts: JSONObject = runCatching { JSONObject(optsJson) }.getOrNull()
                ?: return@launch deliver(id, err("参数不是合法 JSON"))
            val url: String = opts.optString("url").orEmpty()
            if (url.isBlank()) return@launch deliver(id, err("缺少 url"))
            if (!allowRequest(url)) return@launch deliver(id, err("插件没有声明 $url 的请求权限"))

            val seed = PluginManager.session(plugin.id)?.cookies ?: emptyMap()
            val headers = opts.optJSONObject("headers")?.let { h ->
                h.keys().asSequence().associateWith { k -> h.optString(k) }
            } ?: emptyMap()
            val method = opts.optString("method", "GET")
            val body = opts.optString("body").takeIf { it.isNotBlank() }

            val res = PluginEngine.fetch(seed, url, method, headers, body)
                ?: return@launch deliver(id, err("请求失败（网络或地址有问题）"))

            // 顺手把这次的 cookie 存回去：插件自己 POST 登录也能记住登录态
            if (res.cookies.isNotEmpty() && res.cookies != seed) {
                PluginManager.saveSession(plugin.id, res.cookies)
            }
            deliver(
                id,
                JSONObject().apply {
                    put("ok", true)
                    put("status", res.status)
                    put("body", res.body)
                    put("url", res.url)
                }.toString()
            )
        }
    }

    @JavascriptInterface
    fun download(token: String, id: String, optsJson: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        if (!permissions.contains("download")) {
            deliver(id, err("插件没有声明 download 权限"))
            return
        }
        scope.launch {
            val opts: JSONObject = runCatching { JSONObject(optsJson) }.getOrNull()
                ?: return@launch deliver(id, err("参数不是合法 JSON"))
            val url: String = opts.optString("url").orEmpty()
            if (url.isBlank()) return@launch deliver(id, err("缺少 url"))
            val name: String = opts.optString("name").takeIf { it.isNotBlank() }.orEmpty()
            val headers = opts.optJSONObject("headers")?.let { h ->
                h.keys().asSequence().associateWith { k -> h.optString(k) }
            } ?: emptyMap()

            val result = runCatching {
                // 插件没自己给 Cookie 就补上会话里的——网盘直链离开登录态就是 403
                val sessionCookie = PluginEngine.cookieHeader(
                    PluginManager.session(plugin.id)?.cookies ?: emptyMap(),
                    url,
                )
                TaskManager.add(
                    url = url,
                    options = TaskOptions(
                        fileName = name,
                        cookie = headers["Cookie"] ?: sessionCookie.orEmpty(),
                        referer = headers["Referer"].orEmpty(),
                        extraHeaders = headers.filterKeys {
                            !it.equals("Cookie", true) && !it.equals("Referer", true)
                        },
                    ),
                    usePlugin = false,
                )
            }
            deliver(id, result.fold(
                onSuccess = { "{\"ok\":true}" },
                onFailure = { e ->
                    err(if (e is MeteredNotAllowedException) {
                        "仅 Wi-Fi 下载已开启，当前不是 Wi-Fi"
                    } else {
                        "推送失败"
                    })
                },
            ))
        }
    }

    /**
     * 网页登录：打开原生登录页（扫码/账号密码都在里面），登完把 cookie 存进插件会话。
     * 插件只要 `await wd.login.open()`，之后自己的请求就带着登录态了。
     */
    @JavascriptInterface
    fun login(token: String, id: String, optsJson: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        if (!permissions.contains("login")) {
            deliver(id, err("插件没有声明 login 权限"))
            return
        }
        val opts = runCatching { JSONObject(optsJson) }.getOrNull()
        val url = opts?.optString("url").orEmpty().ifBlank { plugin.login?.url.orEmpty() }
        if (url.isBlank()) {
            deliver(id, err("缺少登录页地址"))
            return
        }
        val domains = opts?.optJSONArray("domains")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } ?: plugin.login?.domains ?: emptyList()
        val fresh = opts?.optBoolean("fresh", false) ?: plugin.login?.fresh ?: false
        val script = opts?.optString("script")?.takeIf { it.isNotBlank() } ?: plugin.login?.script
        openLogin(url, domains, fresh, script, { target -> pushNavigate(target) }) { count ->
            // 报了条数，自己判断够不够；关掉页面本身不算失败
            deliver(id, "{\"ok\":true,\"cookies\":${if (count < 0) 0 else count}}")
        }
    }

    /** 收会话：把当前页面的 cookie 存进插件会话。**不关页面**。 */
    @JavascriptInterface
    fun loginHarvest(token: String, id: String, optsJson: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        if (!permissions.contains("login")) {
            deliver(id, err("插件没有声明 login 权限"))
            return
        }
        val n = currentLogin()?.harvest?.invoke() ?: 0
        deliver(id, "{\"ok\":true,\"cookies\":$n}")
    }

    /** 关页面。收没收会话由插件自己负责，App 不代做。 */
    @JavascriptInterface
    fun loginClose(token: String, id: String, optsJson: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        currentLogin()?.apply { cancelled = true }?.finish()
        closeLogin()
        deliver(id, "{\"ok\":true}")
    }

    @JavascriptInterface
    fun loginScript(token: String, id: String, optsJson: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        val js = runCatching { JSONObject(optsJson).optString("js") }.getOrDefault("")
        if (js.isBlank()) return deliver(id, err("脚本为空"))
        currentLogin()?.runScript?.let { run -> run(js) }
        deliver(id, "{\"ok\":true}")
    }

    /** 把导航地址推给插件页面（window.__wd.loginNav(url)）。 */
    private fun pushNavigate(url: String) {
        evalJs("window.__wd&&window.__wd.loginNav(" + JSONObject.quote(url) + ")")
    }

    /**
     * 直接把 cookie 写进插件会话。
     *
     * 给「不走网页登录」的插件用：自己调扫码接口轮询到 token，
     * 再用这个把 cookie / 凭据塞进来，后面 wd.request 就带着走了。
     * 入参形如 { "quark.cn": { "__pus": "xxx" } }
     */
    @JavascriptInterface
    fun sessionSetCookies(token: String, id: String, json: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        if (!permissions.contains("session")) {
            deliver(id, err("插件没有声明 session 权限"))
            return
        }
        scope.launch {
            val ok = runCatching {
                val root = JSONObject(json)
                val bag = root.keys().asSequence().associateWith { domain ->
                    val o = root.optJSONObject(domain) ?: return@associateWith emptyMap<String, String>()
                    o.keys().asSequence().associateWith { key -> o.optString(key) }
                        .filterValues { it.isNotBlank() }
                }.filterValues { it.isNotEmpty() }
                if (bag.isEmpty()) throw IllegalArgumentException("没有可写的 cookie")
                val merged = (PluginManager.session(plugin.id)?.cookies ?: emptyMap())
                    .toMutableMap()
                bag.forEach { (domain, cookies) ->
                    val dst = merged.getOrPut(domain) { emptyMap() }.toMutableMap()
                    dst.putAll(cookies)
                    merged[domain] = dst
                }
                PluginManager.saveSession(plugin.id, merged)
                true
            }.getOrDefault(false)
            deliver(id, if (ok) "{\"ok\":true}" else err("写入失败"))
        }
    }

    /** 读回当前会话里存的 cookie。 */
    @JavascriptInterface
    fun sessionGet(token: String, id: String, optsJson: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        if (!permissions.contains("session")) {
            deliver(id, err("插件没有声明 session 权限"))
            return
        }
        val bag = PluginManager.session(plugin.id)?.cookies ?: emptyMap()
        val root = JSONObject()
        bag.forEach { (domain, cookies) -> root.put(domain, JSONObject(cookies as Map<*, *>)) }
        deliver(id, JSONObject().put("ok", true).put("cookies", root).toString())
    }

    /**
     * 清掉这个插件自己的会话（保存的 cookie + WebView 那份）。
     * 默认不动会话；插件要"干净地重新登录"时自己调。
     */
    @JavascriptInterface
    fun sessionClear(token: String, id: String, optsJson: String) {
        if (!accept(token)) {
            deliver(id, err("调用来源校验失败"))
            return
        }
        scope.launch {
            runCatching { PluginManager.clearSession(plugin.id) }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
            }
            deliver(id, "{\"ok\":true}")
        }
    }

    @JavascriptInterface
    fun toast(token: String, msg: String) {
        if (!accept(token)) return
        toast(msg)
    }

    @JavascriptInterface
    fun log(token: String, msg: String) {
        if (!accept(token)) return
        android.util.Log.i("PluginJS/", msg)
    }

    private fun allowRequest(url: String): Boolean {
        val host = runCatching { URL(url).host.lowercase() }.getOrNull() ?: return false
        return permissions.any { p ->
            if (!p.startsWith("request:")) return@any false
            val rule = p.removePrefix("request:").trim()
            rule == "*" || rule == host ||
                (rule.startsWith("*.") && host.endsWith(rule.substring(1))) ||
                (rule.startsWith(".") && host.endsWith(rule))
        }
    }

    private fun err(message: String): String =
        JSONObject().put("ok", false).put("error", message).toString()
}

/** 塞进页面 head 的垫片：把回调包成 Promise，作者只用 `wd.request(...)`。 */
private const val BRIDGE_SHIM = """
(function(){
  if (window.wd) return;
  // 口令由 App 在注入垫片之前写进 window.__wdNonce，页面脚本读不到别人的
  var pending = {}, seq = 0;
  window.__wd = {
    done: function(id, json){
      var p = pending[id];
      if (!p) return;
      delete pending[id];
      var data;
      try { data = JSON.parse(json); } catch(e) { return p.reject(new Error('bad json')); }
      if (data && data.ok) p.resolve(data); else p.reject(new Error((data && data.error) || '调用失败'));
    }
  };
  var T = window.__wdNonce || '';
  function call(fn, opts){
    return new Promise(function(resolve, reject){
      var id = 'c' + (++seq) + '_' + Date.now();
      pending[id] = { resolve: resolve, reject: reject };
      try { window.Native[fn](T, id, JSON.stringify(opts || {})); }
      catch(e) { delete pending[id]; reject(e); }
    });
  }
  var loginNav = null;
  window.__wd.loginNav = function(url){ try { loginNav && loginNav(url); } catch(e) {} };
  window.wd = {
    request: function(o){ return call('request', o); },
    login: {
      open: function(o){ return call('login', o); },
      onNavigate: function(cb){ loginNav = cb; },
      harvest: function(){ return call('loginHarvest', {}); },
      close: function(){ return call('loginClose', {}); },
      script: function(js){ return call('loginScript', { js: String(js) }); }
    },
    download: function(o){ return call('download', o); },
    session: {
      clear: function(){ return call('sessionClear', {}); },
      setCookies: function(o){ return call('sessionSetCookies', o); },
      get: function(){ return call('sessionGet', {}); }
    },
    toast: function(m){ try { window.Native.toast(T, String(m)); } catch(e) {} },
    log: function(m){ try { window.Native.log(T, String(m)); } catch(e) {} }
  };
})();
"""
