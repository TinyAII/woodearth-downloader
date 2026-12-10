package com.woodearth.downloader.ui

import com.woodearth.downloader.ThemeState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.ProxyMode
import com.woodearth.downloader.core.Settings
import com.woodearth.downloader.core.loadUiPrefs
import com.woodearth.downloader.core.plugin.PluginManager

/** 设置页：首页只放分类，点进去才是具体项。 */
private enum class SettingsTab(val title: String) {
    APPEARANCE("外观"),
    DOWNLOAD("下载"),
    NETWORK("网络"),
    BACKGROUND("后台与通知"),
    STORAGE("存储"),
    PLUGIN("插件"),
    GENERAL("通用"),
    ABOUT("关于"),
}

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val engine = remember { Settings.load(context) }
    val proxy = remember { Settings.loadProxy(context) }
    val prefs = remember { loadUiPrefs(context) }
    val plugins by PluginManager.plugins.collectAsStateWithLifecycle()
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull().orEmpty()
    }

    var page by remember { mutableStateOf<SettingsTab?>(null) }

    BackHandler(enabled = page != null) { page = null }

    // 苹果那套：子页从右侧滑入，返回时滑回去。减弱动画时直接切。
    val duration = if (prefs.reduceMotion) 0 else 260
    val forward = duration == 0

    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (forward) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else if (targetState != null) {
                (slideInHorizontally(tween(duration)) { it / 4 } + fadeIn(tween(duration)))
                    .togetherWith(fadeOut(tween(duration / 2)))
            } else {
                (fadeIn(tween(duration / 2)) + slideInHorizontally(tween(duration)) { -it / 4 })
                    .togetherWith(slideOutHorizontally(tween(duration)) { it / 3 } + fadeOut(tween(duration)))
            }
        },
        label = "settings",
    ) { current ->
        when (current) {
            null -> Home(
                version = version,
                engineLabel = buildString {
                    append("${engine.segments} 片 · ")
                    append(if (engine.connections == 0) "自动" else "${engine.connections} 连")
                    append(" · ")
                    append(speedText(engine.speedLimit))
                },
                proxyLabel = proxyText(proxy.mode),
                pluginCount = plugins.size,
                notifyOn = prefs.notifyProgress,
                onOpen = { page = it },
            )

            SettingsTab.APPEARANCE -> AppearanceSettingsPage(onBack = { page = null })
            SettingsTab.DOWNLOAD -> DownloadSettingsPage(onBack = { page = null })
            SettingsTab.NETWORK -> NetworkSettingsPage(onBack = { page = null })
            SettingsTab.BACKGROUND -> BackgroundSettingsPage(onBack = { page = null })
            SettingsTab.STORAGE -> StorageSettingsPage(onBack = { page = null })
            SettingsTab.PLUGIN -> PluginSettingsPage(onBack = { page = null })
            SettingsTab.GENERAL -> GeneralSettingsPage(onBack = { page = null })
            SettingsTab.ABOUT -> AboutSettingsPage(onBack = { page = null })
        }
    }
}

@Composable
private fun Home(
    version: String,
    engineLabel: String,
    proxyLabel: String,
    pluginCount: Int,
    notifyOn: Boolean,
    onOpen: (SettingsTab) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = "设置",
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            color = TextMain,
            letterSpacing = (-1).sp,
            modifier = Modifier.padding(start = Space.page, top = 14.dp, bottom = 6.dp)
        )

        Column(Modifier.padding(horizontal = Space.page)) {
            SettingsGroupLabel("外观")
            SettingsRule()
            SettingsNavRow(
                "主题",
                value = when (ThemeState.mode.value) {
                    1 -> "浅色"
                    2 -> "深色"
                    else -> "跟随系统"
                }
            ) { onOpen(SettingsTab.APPEARANCE) }

            SettingsGroupLabel("下载")
            SettingsRule()
            SettingsNavRow("下载参数", value = engineLabel) { onOpen(SettingsTab.DOWNLOAD) }
            SettingsRule()
            SettingsNavRow("网络", value = proxyLabel) { onOpen(SettingsTab.NETWORK) }
            SettingsRule()
            SettingsNavRow(
                "后台与通知",
                value = if (notifyOn) "通知开启" else "通知关闭",
                desc = "锁屏、息屏后继续下载"
            ) { onOpen(SettingsTab.BACKGROUND) }

            SettingsGroupLabel("数据")
            SettingsRule()
            SettingsNavRow("存储", desc = "占用、缓存与残留") { onOpen(SettingsTab.STORAGE) }
            SettingsRule()
            SettingsNavRow("插件", value = "$pluginCount 个") { onOpen(SettingsTab.PLUGIN) }

            SettingsGroupLabel("应用")
            SettingsRule()
            SettingsNavRow("通用", desc = "触感、动画、启动页") { onOpen(SettingsTab.GENERAL) }
            SettingsRule()
            SettingsNavRow("关于", value = "v$version") { onOpen(SettingsTab.ABOUT) }

            Spacer(Modifier.height(32.dp))
        }
    }
}

internal fun speedText(limit: Long): String =
    if (limit <= 0L) "不限速" else "${limit / (1024L * 1024L)} MB/s"

internal fun proxyText(mode: ProxyMode): String = when (mode) {
    ProxyMode.DIRECT -> "直连"
    ProxyMode.SYSTEM -> "系统代理"
    ProxyMode.CUSTOM -> "自定义"
    ProxyMode.GLOBAL -> "直连"
}

