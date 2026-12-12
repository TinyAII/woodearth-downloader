package com.woodearth.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.graphics.Color as AndroidColor
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.ui.Accent
import com.woodearth.downloader.ui.Bg
import com.woodearth.downloader.ui.BrowserScreen
import com.woodearth.downloader.ui.CardBg
import com.woodearth.downloader.ui.LocalDarkTheme
import com.woodearth.downloader.ui.DownloadsScreen
import com.woodearth.downloader.ui.PluginDrawer
import com.woodearth.downloader.ui.PluginWorkspaceScreen
import com.woodearth.downloader.ui.PluginsScreen
import com.woodearth.downloader.core.update.UpdateCenter
import com.woodearth.downloader.ui.UpdateDialog
import com.woodearth.downloader.ui.SettingsScreen
import com.woodearth.downloader.ui.TaskDetailScreen
import com.woodearth.downloader.ui.TextMain
import com.woodearth.downloader.ui.TextSub
import com.woodearth.downloader.ui.WorkspaceState
import com.woodearth.downloader.core.TaskManager
import kotlinx.coroutines.flow.MutableStateFlow

/** 外部推进来的下载地址（深链 / adb / 分享），UI 消费后置空。 */
object LaunchIntake {
    val url = MutableStateFlow<String?>(null)
    /** 外部要求恢复所有暂停任务（通知栏“全部继续”也走这里）。 */
    val resumeAll = MutableStateFlow(false)
    /** 外部要求打开插件源（深链 / 通知 / 测试）。 */
    val pluginSource = MutableStateFlow(false)

    /** 外部要求暂停全部（通知栏「全部暂停」）。 */
    val pauseAll = MutableStateFlow(false)
    /** 外部要求直接打开「添加插件」对话框。 */
    val addPlugin = MutableStateFlow(false)
    /** 外部指定的插件仓库，打开对话框后自动填入并安装。 */
    val pluginRepo = MutableStateFlow<String?>(null)
    /** 外部要求打开某个插件的详情页（插件 id）。 */
    val pluginDetail = MutableStateFlow<String?>(null)
    /** 外部要求直接弹出「新建任务」面板（长按图标的快捷菜单）。 */
    val newTask = MutableStateFlow(false)
    /** 外部要求浏览器直接打开某网址（深链 / 测试）。 */
    val browseUrl = MutableStateFlow<String?>(null)
    /** 测试用：以电脑版打开。 */
    val desktop = MutableStateFlow(false)
}

class MainActivity : ComponentActivity() {

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onDestroy() {
        // 浏览器实例是进程级持有的，Activity 真要销毁时得放掉，不然整页 WebView 跟着泄漏。
        // 只在 isChangingConfigurations 为 false 时清理，转屏之类的重建不要误杀。
        if (!isChangingConfigurations) {
            runCatching {
                WebHolder.slot.value?.destroy()
            }
            WebHolder.slot.value = null
        }
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        TaskManager.init(this)
        intake(intent)
        askNotificationPermissionOnce()
        // 先把存下来的主题读进 ThemeState，首帧就是对的，不会先亮一下再变暗
        runCatching {
            val saved = com.woodearth.downloader.core.loadUiPrefs(this)
            ThemeState.mode.value = saved.themeMode
        }

        setContent {
            val dark = when (ThemeState.mode.value) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            // 系统栏图标要跟着底色翻：深色底下用亮图标，否则黑字压黑底看不见
            SideEffect {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT
                    ) { dark },
                    navigationBarStyle = SystemBarStyle.auto(
                        AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT
                    ) { dark },
                )
            }
            CompositionLocalProvider(LocalDarkTheme provides dark) {
                MaterialTheme(colorScheme = appColorScheme(dark)) {
                    AppRoot(
                        initialTab = intent?.getIntExtra("tab", -1)
                            ?.takeIf { it >= 0 }
                            ?: com.woodearth.downloader.core.loadUiPrefs(this).startTab
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intake(intent)
    }

    private fun intake(i: Intent?) {
        // 图片/视频/音频分享进来：不是下载，直接存到下载目录就完事
        if (i?.action == Intent.ACTION_SEND) {
            val stream: android.net.Uri? =
                if (Build.VERSION.SDK_INT >= 33) {
                    i.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    i.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            android.util.Log.i("Intake", "SEND type=${i.type} stream=$stream")
            if (stream != null) {
                saveSharedFile(stream, i.type)
                return
            }
            // 有的调用方（adb / 部分脚本）把 Uri 当纯字符串塞进来，这里兜一下。
            // 真实分享（微信、相册）给的是正经 Uri，走上面那条。
            val raw = i.getStringExtra(Intent.EXTRA_STREAM)
            if (!raw.isNullOrBlank() &&
                (raw.startsWith("content://") || raw.startsWith("file://"))
            ) {
                saveSharedFile(android.net.Uri.parse(raw), i.type)
                return
            }
        }

        // 从浏览器「分享」进来的不是一条干净的地址，是整段文案
        // （"3.07 复制打开抖音… https://v.douyin.com/xxx"），所以要从里面抠链接出来。
        val url = i?.getStringExtra("url")
            ?: i?.dataString
            ?: firstUrlIn(i?.getStringExtra(Intent.EXTRA_TEXT))
        android.util.Log.i("Intake", "action=${i?.action} data=${i?.data} url=$url")
        if (!url.isNullOrBlank()) LaunchIntake.url.value = url
        if (i?.getBooleanExtra("resumeAll", false) == true) LaunchIntake.resumeAll.value = true
        if (i?.getBooleanExtra("pauseAll", false) == true) LaunchIntake.pauseAll.value = true
        if (i?.getBooleanExtra("pluginSource", false) == true) LaunchIntake.pluginSource.value = true
        if (i?.getBooleanExtra("addPlugin", false) == true) LaunchIntake.addPlugin.value = true
        if (i?.getBooleanExtra("newTask", false) == true) LaunchIntake.newTask.value = true
        i?.getStringExtra("browseUrl")?.takeIf { it.isNotBlank() }
            ?.let { LaunchIntake.browseUrl.value = it }
        if (i?.getBooleanExtra("browseDesktop", false) == true) LaunchIntake.desktop.value = true
        i?.getStringExtra("pluginRepo")?.takeIf { it.isNotBlank() }?.let {
            LaunchIntake.pluginRepo.value = it
        }
        i?.getStringExtra("pluginId")?.takeIf { it.isNotBlank() }?.let {
            LaunchIntake.pluginDetail.value = it
        }
    }

    /**
     * 把别的 App 分享过来的文件存进下载目录。
     *
     * 这不是下载，所以不走引擎：读 content:// 的流，落到私有目录，再按普通下载完成的方式
     * 发布到公共 Download/宇宙下载器。文件大时耗时，放后台线程。
     */
    private fun saveSharedFile(uri: android.net.Uri, mime: String?) {
        val dir = com.woodearth.downloader.core.TaskManager.downloadDir
        if (dir.path.isBlank()) {
            Toast.makeText(this, "下载目录还没准备好，稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "正在保存…", Toast.LENGTH_SHORT).show()
        Thread {
            val name = displayNameOf(uri)
                ?: ("shared_" + System.currentTimeMillis() + extOfMime(mime))
            val tmp = java.io.File(dir, name)
            val result = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out) }
                } ?: throw java.io.IOException("读不到分享的文件")
                com.woodearth.downloader.core.Downloads.publish(
                    this, tmp, com.woodearth.downloader.core.Downloads.CONFLICT_RENAME
                )
            }
            runOnUiThread {
                if (result.isSuccess && result.getOrNull() != null) {
                    Toast.makeText(this, "已保存：$name", Toast.LENGTH_SHORT).show()
                } else {
                    android.util.Log.e("Intake", "save failed: $name", result.exceptionOrNull())
                    Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /** 分享过来的文件在对方 App 里的显示名。拿不到就由调用方兜底起名。 */
    private fun displayNameOf(uri: android.net.Uri): String? = runCatching {
        contentResolver.query(
            uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** 没有显示名时，按 MIME 给个后缀，免得存下来的文件打不开。 */
    private fun extOfMime(mime: String?): String = when {
        mime == null -> ""
        mime.startsWith("image/") -> "." + mime.removePrefix("image/").substringAfterLast('/')
        mime.startsWith("video/") -> "." + mime.removePrefix("video/").substringAfterLast('/')
        mime.startsWith("audio/") -> "." + mime.removePrefix("audio/").substringAfterLast('/')
        else -> ""
    }

    /**
     * 从分享文案里挑第一个 http(s) 链接。没有就返回 null，让上层按「没带地址」处理。
     */
    private fun firstUrlIn(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return Regex("""https?://[^\s"'<>]+""").find(text)?.value
    }

    /**
     * 通知权限只问一次。不给也能下载（服务照跑），只是看不见进度条通知。
     * 拒绝后不再骚扰——重复弹窗是很多下载器最招人烦的地方。
     */
    private fun askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        if (prefs.getBoolean("notif_asked", false)) return
        prefs.edit().putBoolean("notif_asked", true).apply()
        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * 主题状态。
 *
 * 放在文件级是为了让设置页改了主题能立刻反映到整个界面——
 * 设置页自己读 SharedPreferences，外层 MaterialTheme 读这里，
 * 中间没有别的通路，改一个 mutableState 就够了。
 */
object ThemeState {
    /** 0 跟随系统，1 浅色，2 深色。和 UiPrefs.themeMode 同义。 */
    val mode = mutableStateOf(0)
}

private data class Tab(val icon: ImageVector, val label: String)

/**
 * Material3 默认配色是紫色，会让滑杆、按钮这些没显式指定颜色的控件跑偏。全局统一成品牌蓝。
 *
 * 必须写成 @Composable 函数而不是顶层 val：Palette 里的颜色现在是按主题取的 getter，
 * 在非组合上下文里读不到。
 */
@androidx.compose.runtime.Composable
private fun appColorScheme(dark: Boolean) = if (dark) {
    darkColorScheme(
        primary = Accent,
        onPrimary = Color.White,
        primaryContainer = Accent.copy(alpha = 0.16f),
        onPrimaryContainer = Accent,
        secondary = Accent,
        background = Bg,
        onBackground = TextMain,
        surface = CardBg,
        onSurface = TextMain,
        surfaceVariant = CardBg,
        onSurfaceVariant = TextSub,
    )
} else {
    lightColorScheme(
        primary = Accent,
        onPrimary = Color.White,
        primaryContainer = Accent.copy(alpha = 0.1f),
        onPrimaryContainer = Accent,
        secondary = Accent,
        background = Bg,
        onBackground = TextMain,
        surface = CardBg,
        onSurface = TextMain,
        surfaceVariant = CardBg,
        onSurfaceVariant = TextSub,
    )
}

/**
 * 浏览器 WebView 的存放处。
 *
 * 放在文件级而不是页面里：页签切走时组合会销毁，实例跟着没了，
 * 用户逛到一半去看一眼下载进度、回来就回到首页。实例留在这里，页面和历史都还在。
 * 进程退出或 Activity 真正销毁时由 onDestroy 清掉。
 */
object WebHolder {
    val slot = androidx.compose.runtime.mutableStateOf<android.webkit.WebView?>(null)
}

private val TABS = listOf(
    // 插件工作在第一位：这个 App 的主线是「用插件」，下载只是它的结果
    Tab(Icons.Outlined.Extension, "插件"),
    // 浏览器紧挨着插件：它和「插件」同属「去找文件」，下载是「文件正在来」
    Tab(Icons.Outlined.Public, "浏览器"),
    Tab(Icons.Outlined.Download, "下载"),
    Tab(Icons.Outlined.Widgets, "管理"),
    Tab(Icons.Outlined.Settings, "设置"),
)

/**
 * 应用骨架：底部三个页签 + 内容区。
 * 页面自己画顶栏（标题随页签变化），这样每页可以带自己的状态行，
 * 不用把不同页的副标题塞进一个共用的顶栏。
 */
@Composable
private fun AppRoot(initialTab: Int = 0) {
    var tab by remember { mutableIntStateOf(initialTab.coerceIn(0, TABS.lastIndex)) }

    // 剪贴板提示：只在回到前台时看一次，记住上次问过的，避免反复弹
    val clipCtx = androidx.compose.ui.platform.LocalContext.current
    val appPrefs = remember { com.woodearth.downloader.core.loadUiPrefs(clipCtx) }
    val view = androidx.compose.ui.platform.LocalView.current
    var clipboardAsk by remember { mutableStateOf<String?>(null) }
    var lastClipboard by remember { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            if (!com.woodearth.downloader.core.loadUiPrefs(clipCtx).clipboardWatch) {
                return@LifecycleEventObserver
            }
            val cm = clipCtx.getSystemService(android.content.ClipboardManager::class.java)
            val text = cm?.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.text
                ?.toString()
                ?.trim()
                .orEmpty()
            if (!text.startsWith("http://") && !text.startsWith("https://")) {
                return@LifecycleEventObserver
            }
            if (text == lastClipboard) return@LifecycleEventObserver
            lastClipboard = text
            clipboardAsk = text
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // 启动查一次更新。接口规范要求静默处理，失败不弹窗。
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { UpdateCenter.check(ctx) }

    // 外部分享/深链带了地址：切到下载页。
    // 不切的话，App 会停在用户上次开着的页面（插件页/设置页），
    // 地址虽然进了队列，但界面上什么变化都看不到 —— 比不接分享还让人困惑。
    LaunchedEffect(Unit) {
        LaunchIntake.url.collect { url ->
            if (!url.isNullOrBlank()) tab = 2
        }
    }
    LaunchedEffect(Unit) {
        LaunchIntake.newTask.collect { want -> if (want) tab = 2 }
    }

    // 抽屉只在插件页有意义；切到别的页签时收起，避免从「管理插件」回来时它还盖着
    LaunchedEffect(tab) {
        if (tab != 0) WorkspaceState.drawerOpen = false
    }

    // 抽屉画在 Scaffold **之后**（同一个 Box 里更后绘制 = 更上层），
    // 这样遮罩才能连底部导航栏一起压暗，不会出现「内容黑了、导航栏还白着」的割裂感。
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Bg,
            bottomBar = {
                NavigationBar(containerColor = CardBg, tonalElevation = 0.dp) {
                    TABS.forEachIndexed { index, item ->
                        NavigationBarItem(
                            selected = tab == index,
                            onClick = {
                                if (appPrefs.haptics) {
                                    runCatching {
                                        view.performHapticFeedback(
                                            android.view.HapticFeedbackConstants.KEYBOARD_TAP
                                        )
                                    }
                                }
                                tab = index
                            },
                            icon = {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label,
                                    modifier = Modifier.padding(1.dp)
                                )
                            },
                            label = { Text(item.label, fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Accent,
                                selectedTextColor = Accent,
                                unselectedIconColor = TextSub,
                                unselectedTextColor = TextSub,
                                indicatorColor = Accent.copy(alpha = 0.1f)
                            )
                        )
                    }
                }
            }
        ) { inner ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(inner)
            ) {
                when (tab) {
                    0 -> PluginWorkspaceScreen(
                        onManagePlugins = { tab = 3 },
                        // 工作台只管用；配置在「管理」里，切过去并打开详情
                        onOpenDetail = { plugin ->
                            LaunchIntake.pluginDetail.value = plugin.id
                            tab = 3
                        }
                    )

                    1 -> {
                        var browserUrl by remember { mutableStateOf("") }
                        LaunchedEffect(Unit) {
                            LaunchIntake.browseUrl.collect { u ->
                                if (u.isNullOrBlank()) return@collect
                                browserUrl = u
                                LaunchIntake.browseUrl.value = null
                            }
                        }
                        BrowserScreen(
                            initialUrl = browserUrl,
                            startDesktop = LaunchIntake.desktop.value,
                            webViewSlot = WebHolder.slot
                        )
                    }
                    2 -> DownloadsScreen()
                    3 -> PluginsScreen()
                    else -> SettingsScreen()
                }
            }
        }

        PluginDrawer(onManagePlugins = { tab = 3 })

        // 任务详情盖在最上层（含底部导航），所以和抽屉一样画在 Scaffold 之后
        TaskDetailScreen()

        // 更新弹窗在最顶上
        UpdateDialog()
    }
}