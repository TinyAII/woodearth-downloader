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
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = false
                UserAgents.resolve(plugin.ua)?.let { settings.userAgentString = it }

                val bridge = Bridge(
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
                    openLogin = { url, domains, fresh, script, block, answer ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            loginAsk = LoginAsk(url, domains, fresh, script, block, answer)
                        }
                    },
                )
                addJavascriptInterface(bridge, "Native")

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse? = serveLocal(root, entry, request.url.toString())
                }
                webView = this
                loadUrl("https://wd.local/$entry")
            }
        },
        onRelease = { wv ->
            runCatching { wv.removeJavascriptInterface("Native") }
            runCatching { wv.destroy() }
            scope.cancel()
        }
    )

    val ask = loginAsk
    if (ask != null) {
        Dialog(
            onDismissRequest = {
                loginAsk = null
                ask.answer(false)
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
                    block = ask.block,
                    onDone = { cookies ->
                        PluginManager.saveSession(plugin.id, cookies)
                        loginAsk = null
                        ask.answer(true)
                    },
                    onBack = {
                        loginAsk = null
                        ask.answer(false)
                    }
                )
            }
        }
    }
}

/** 一次挂起的登录：JS 那边等着这个 answer。 */
private class LoginAsk(
    val url: String,
    val domains: List<String>,
    val fresh: Boolean,
    val script: String?,
    val block: List<String>,
    val answer: (Boolean) -> Unit,
)

/** 只认 `https://wd.local/`，其余一律放行/拦截交给 WebView 自己（外网请求不会命中这里）。 */
private fun serveLocal(root: File, entry: String, rawUrl: String): WebResourceResponse? {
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
        val shim = "<script>${BRIDGE_SHIM}</script>"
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
private class Bridge(
    private val plugin: Plugin,
    private val scope: CoroutineScope,
    private val deliver: (String, String) -> Unit,
    private val toast: (String) -> Unit,
    /** url / domains / 干净会话 / 注入脚本 / 拦截片段 / 用户是否登录成功 */
    private val openLogin: (String, List<String>, Boolean, String?, List<String>, (Boolean) -> Unit) -> Unit,
) {
    private val permissions = plugin.permissions.map { it.trim().lowercase() }

    @JavascriptInterface
    fun request(id: String, optsJson: String) {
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
    fun download(id: String, optsJson: String) {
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

            val ok = runCatching {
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
            }.isSuccess
            deliver(id, if (ok) "{\"ok\":true}" else err("推送失败"))
        }
    }

    /**
     * 网页登录：打开原生登录页（扫码/账号密码都在里面），登完把 cookie 存进插件会话。
     * 插件只要 `await wd.login.open()`，之后自己的请求就带着登录态了。
     */
    @JavascriptInterface
    fun login(id: String, optsJson: String) {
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
        val block = opts?.optJSONArray("block")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotBlank() } }
        } ?: plugin.login?.block ?: emptyList()
        openLogin(url, domains, fresh, script, block) { ok ->
            deliver(id, if (ok) "{\"ok\":true}" else err("已取消登录"))
        }
    }

    /**
     * 直接把 cookie 写进插件会话。
     *
     * 给「不走网页登录」的插件用：自己调扫码接口轮询到 token，
     * 再用这个把 cookie / 凭据塞进来，后面 wd.request 就带着走了。
     * 入参形如 { "quark.cn": { "__pus": "xxx" } }
     */
    @JavascriptInterface
    fun sessionSetCookies(id: String, json: String) {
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
    fun sessionGet(id: String) {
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
    fun sessionClear(id: String) {
        scope.launch {
            runCatching { PluginManager.clearSession(plugin.id) }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
            }
            deliver(id, "{\"ok\":true}")
        }
    }

    @JavascriptInterface
    fun toast(msg: String) {
        toast(msg)
    }

    @JavascriptInterface
    fun log(msg: String) = android.util.Log.i("PluginJS/", msg)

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
  function call(fn, opts){
    return new Promise(function(resolve, reject){
      var id = 'c' + (++seq) + '_' + Date.now();
      pending[id] = { resolve: resolve, reject: reject };
      try { window.Native[fn](id, JSON.stringify(opts || {})); }
      catch(e) { delete pending[id]; reject(e); }
    });
  }
  window.wd = {
    request: function(o){ return call('request', o); },
    login: {
      open: function(o){ return call('login', o); }
    },
    download: function(o){ return call('download', o); },
    session: {
      clear: function(){ return call('sessionClear', {}); },
      setCookies: function(o){ return call('sessionSetCookies', o); },
      get: function(){ return call('sessionGet', {}); }
    },
    toast: function(m){ try { window.Native.toast(String(m)); } catch(e) {} },
    log: function(m){ try { window.Native.log(String(m)); } catch(e) {} }
  };
})();
"""
