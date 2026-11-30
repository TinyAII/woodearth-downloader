package com.woodearth.downloader.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.EngineConfig
import com.woodearth.downloader.core.ProxyMode
import com.woodearth.downloader.core.Settings
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.loadUiPrefs
import com.woodearth.downloader.core.plugin.PluginManager
import com.woodearth.downloader.core.plugin.PluginSessionStore
import com.woodearth.downloader.core.saveUiPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val MB = 1024L * 1024L

// ---------------------------------------------------------------- 下载

@Composable
internal fun DownloadSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val initial = remember { Settings.load(context) }
    var segments by remember { mutableStateOf(initial.segments) }
    var connections by remember { mutableStateOf(initial.connections) }
    var autoCap by remember { mutableStateOf(initial.autoMaxConnections) }
    var speed by remember { mutableStateOf(initial.speedLimit) }
    var maxTasks by remember { mutableStateOf(initial.maxConcurrentTasks) }
    var timeoutMs by remember { mutableStateOf(initial.connectTimeoutMs) }
    var retries by remember { mutableStateOf(initial.retryCount) }
    var conflict by remember { mutableStateOf(initial.onConflict) }
    var prefs by remember { mutableStateOf(loadUiPrefs(context)) }
    var custom by remember { mutableStateOf<Int?>(null) }

    fun persist() {
        TaskManager.applyConfig(
            context,
            EngineConfig.clamp(
                segments = segments,
                connections = connections,
                speedLimit = speed,
                connectTimeoutMs = timeoutMs,
                retryCount = retries,
                onConflict = conflict,
                maxConcurrentTasks = maxTasks,
                wifiOnly = initial.wifiOnly,
                autoMaxConnections = autoCap,
            )
        )
    }

    SettingsPage("下载", onBack) {
        SettingsGroupLabel("分片")
        SettingsRule()
        SettingsTitleWithValue(
            "分片数", "$segments",
            "文件切成多少块。块多则单块小，空闲连接更容易接到活。"
        )
        SettingsChips {
            EngineConfig.PRESETS.forEach { preset ->
                SettingsChip("$preset", segments == preset) {
                    segments = preset
                    persist()
                }
            }
            SettingsChip(
                if (segments in EngineConfig.PRESETS) "自定义" else "$segments",
                segments !in EngineConfig.PRESETS
            ) { custom = 0 }
        }
        SettingsRule()

        SettingsGroupLabel("连接")
        SettingsRule()
        SettingsTitleWithValue(
            "连接数", if (connections == 0) "自动" else "$connections",
            "同时开几条连接。实际并发 = min(连接数, 分片数)。"
        )
        SettingsChips {
            SettingsChip("自动", connections == 0) {
                connections = 0
                persist()
            }
            EngineConfig.PRESETS.forEach { preset ->
                SettingsChip("$preset", connections == preset) {
                    connections = preset
                    persist()
                }
            }
            SettingsChip(
                if (connections == 0 || connections in EngineConfig.PRESETS) "自定义" else "$connections",
                connections != 0 && connections !in EngineConfig.PRESETS
            ) { custom = 1 }
        }
        SettingsRule()
        if (connections == 0) {
            SettingsTitleWithValue(
                "自动上限", "$autoCap 条",
                "自动模式最多加到几条。下载器从 ${EngineConfig.AUTO_START} 条起步，" +
                    "每 2.5 秒看一次速度，还在变快就加一条，连续两轮没提升就停。"
            )
            SettingsChips {
                EngineConfig.AUTO_CAP_PRESETS.forEach { preset ->
                    SettingsChip("$preset", autoCap == preset) {
                        autoCap = preset
                        persist()
                    }
                }
            }
            SettingsRule()
            SettingsNote("服务器给力时会一路加到上限；服务器本来就限流的话，三四轮就停手，不会硬抢。")
        }

        SettingsGroupLabel("限速")
        SettingsRule()
        SettingsTitleWithValue(
            "速度上限", speedText(speed),
            "所有任务共享这一份带宽。只影响新建任务，限速立即生效。"
        )
        SettingsChips {
            EngineConfig.SPEED_PRESETS_MB.map { it * MB }.forEach { preset ->
                SettingsChip(speedText(preset), speed == preset) {
                    speed = preset
                    persist()
                }
            }
            SettingsChip(
                if (speed == 0L || speed % MB == 0L) "自定义" else "${speed / MB}",
                speed != 0L && speed % MB != 0L
            ) { custom = 2 }
        }
        SettingsRule()
        SettingsNote("这两项只影响之后新建的任务；限速立即生效。")

        SettingsGroupLabel("同时下载")
        SettingsRule()
        SettingsTitleWithValue(
            "任务并发", "$maxTasks 个",
            "同时跑几个任务。每个任务自己还开 $connections 条连接，乘起来才是真实占用。"
        )
        SettingsChips {
            EngineConfig.CONCURRENT_PRESETS.forEach { preset ->
                SettingsChip("$preset", maxTasks == preset) {
                    maxTasks = preset
                    persist()
                }
            }
        }
        SettingsRule()

        SettingsGroupLabel("连接质量")
        SettingsRule()
        SettingsTitleWithValue(
            "连接超时", "${timeoutMs / 1000} 秒",
            "建连等多久算失败。网络差可以调大，但失败时要多等一下。"
        )
        SettingsChips {
            EngineConfig.TIMEOUT_PRESETS_S.forEach { preset ->
                SettingsChip("${preset}秒", timeoutMs == preset * 1000) {
                    timeoutMs = preset * 1000
                    persist()
                }
            }
        }
        SettingsRule()
        SettingsTitleWithValue(
            "失败重试", if (retries == 0) "不重试" else "$retries 次",
            "只重试值得重试的：超时、断流、5xx。4xx 不重试，重试也是白等。"
        )
        SettingsChips {
            EngineConfig.RETRY_PRESETS.forEach { preset ->
                SettingsChip(if (preset == 0) "不重试" else "${preset}次", retries == preset) {
                    retries = preset
                    persist()
                }
            }
        }
        SettingsRule()

        SettingsGroupLabel("同名文件")
        SettingsRule()
        SettingsTitleWithValue(
            "冲突时", conflictText(conflict),
            "下载目录里已经有同名文件时怎么办。"
        )
        SettingsChips {
            listOf(0 to "自动改名", 1 to "覆盖", 2 to "跳过").forEach { (value, label) ->
                SettingsChip(label, conflict == value) {
                    conflict = value
                    persist()
                }
            }
        }
        SettingsRule()
        if (conflict == 1) {
            SettingsNote("覆盖只删本应用之前下载的文件。别人的文件删不掉就自动改成加序号。")
        } else if (conflict == 2) {
            SettingsNote("跳过会保留旧文件、丢弃这次下载的内容，任务仍显示完成。")
        } else {
            SettingsNote("自动改名会在文件名后加 (1)、(2)，不会覆盖任何文件。")
        }

        SettingsGroupLabel("完成后")
        SettingsRule()
        SettingsChips {
            listOf(0 to "不做处理", 1 to "发通知", 2 to "打开文件").forEach { (value, label) ->
                SettingsChip(label, prefs.completionAction == value) {
                    prefs = prefs.copy(completionAction = value)
                    saveUiPrefs(context, prefs)
                }
            }
        }
        SettingsRule()
        SettingsValueRow("下载目录", "Download", "系统「下载」目录，可在文件管理器中找到")
    }

    custom?.let { which ->
        val (title, hint, max, value) = when (which) {
            0 -> listOf("分片数", "1-64", "2", "$segments")
            1 -> listOf("连接数", "1-16", "2", "$connections")
            else -> listOf("限速 (MB/s)", "0 表示不限速", "3", "${speed / MB}")
        }
        NumberDialog(
            title = title,
            initial = value,
            hint = hint,
            maxDigits = max.toInt(),
            validate = { n ->
                if (which == 0) n in EngineConfig.RANGE
                else if (which == 1) n in 1..EngineConfig.MAX_VALUE
                else n in 0..999
            },
            onDismiss = { custom = null },
            onConfirm = { n ->
                when (which) {
                    0 -> segments = n
                    1 -> connections = n
                    else -> speed = n * MB
                }
                persist()
                custom = null
            }
        )
    }
}

// ---------------------------------------------------------------- 网络

@Composable
internal fun NetworkSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var proxy by remember { mutableStateOf(Settings.loadProxy(context)) }
    var cfg by remember { mutableStateOf(Settings.load(context)) }

    SettingsPage("网络", onBack) {
        SettingsGroupLabel("移动网络")
        SettingsRule()
        SettingsSwitchRow(
            "仅 Wi-Fi 下载",
            "切到流量时自动暂停，回到 Wi-Fi 自动继续。手动暂停的任务不会被带起来。",
            cfg.wifiOnly
        ) { on ->
            cfg = cfg.copy(wifiOnly = on)
            TaskManager.applyConfig(context, EngineConfig.clamp(
                segments = cfg.segments,
                connections = cfg.connections,
                speedLimit = cfg.speedLimit,
                connectTimeoutMs = cfg.connectTimeoutMs,
                retryCount = cfg.retryCount,
                onConflict = cfg.onConflict,
                maxConcurrentTasks = cfg.maxConcurrentTasks,
                wifiOnly = cfg.wifiOnly,
                autoMaxConnections = cfg.autoMaxConnections,
            ))
        }
        SettingsRule()

        SettingsGroupLabel("全局代理")
        SettingsRule()
        SettingsTitleWithValue(
            "代理方式", proxyText(proxy.mode),
            "新建任务里选「跟随全局」时走这一套。默认直连。"
        )
        SettingsChips {
            listOf(
                ProxyMode.DIRECT to "直连",
                ProxyMode.SYSTEM to "系统代理",
                ProxyMode.CUSTOM to "自定义"
            ).forEach { (mode, label) ->
                SettingsChip(label, proxy.mode == mode) {
                    proxy = proxy.copy(mode = mode)
                    Settings.saveProxy(context, proxy)
                }
            }
        }
        SettingsRule()
        if (proxy.mode == ProxyMode.CUSTOM) {
            androidx.compose.material3.TextField(
                value = proxy.spec,
                onValueChange = {
                    proxy = proxy.copy(spec = it)
                    Settings.saveProxy(context, proxy)
                },
                singleLine = true,
                placeholder = {
                    Text("127.0.0.1:7890", fontSize = 13.sp, color = TextSub.copy(alpha = 0.7f))
                },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = TextMain),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri
                ),
                shape = RoundedCornerShape(13.dp),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    cursorColor = Accent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )
            SettingsNote(
                "支持 http://host:port 与 socks5://host:port；" +
                    "不写端口时 HTTP 默认 8080、SOCKS 默认 1080。"
            )
        } else {
            SettingsNote("当前不走代理。系统代理会读手机的网络设置。")
        }
    }
}

// ---------------------------------------------------------------- 后台与通知

@Composable
internal fun BackgroundSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var prefs by remember { mutableStateOf(loadUiPrefs(context)) }
    var ignoring by remember { mutableStateOf(isIgnoringBattery(context)) }

    SettingsPage("后台与通知", onBack) {
        SettingsGroupLabel("后台存活")
        SettingsRule()
        SettingsValueRow(
            "电池优化",
            if (ignoring) "已放行" else "受限制",
            if (ignoring) "系统不会在后台掐掉下载" else "息屏一段时间后可能被系统中断",
            valueColor = if (ignoring) Done else Warn
        )
        if (!ignoring) {
            Row2("加入电池优化白名单") {
                runCatching {
                    context.startActivity(
                        Intent(
                            AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                }
            }
        }
        SettingsRule()
        Row2("自启动管理") { openAutoStart(context) }
        SettingsRule()
        SettingsNote(
            "各家系统管得不一样：电池白名单只保证不被休眠杀掉，" +
                "重启后能不能自己起来由「自启动」决定。两项都放开最稳。"
        )

        SettingsGroupLabel("通知")
        SettingsRule()
        SettingsSwitchRow(
            "通知栏显示进度", "下载时在通知栏显示速度和进度", prefs.notifyProgress
        ) { on ->
            prefs = prefs.copy(notifyProgress = on)
            saveUiPrefs(context, prefs)
        }
        SettingsRule()
        SettingsSwitchRow(
            "全部完成时提醒", "所有任务结束时发一条通知", prefs.notifyDone
        ) { on ->
            prefs = prefs.copy(notifyDone = on)
            saveUiPrefs(context, prefs)
        }
        SettingsRule()
        SettingsNote("关掉「通知栏显示进度」后，安卓仍要求下载时挂一条前台服务通知，否则系统会随时终止下载。")
    }
}

private fun isIgnoringBattery(context: android.content.Context): Boolean = runCatching {
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
    pm.isIgnoringBatteryOptimizations(context.packageName)
}.getOrDefault(false)

/** 各家的自启动页都是私有 Activity，跳不过去就退到应用详情页。 */
private fun openAutoStart(context: android.content.Context) {
    val candidates = listOf(
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
    )
    for ((pkg, cls) in candidates) {
        val intent = Intent().setClassName(pkg, cls)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    runCatching {
        context.startActivity(
            Intent(
                AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        )
    }
}

/** 一条可点的动作行，右对齐蓝色文字。 */
@Composable
private fun Row2(label: String, action: String = "去设置", onClick: () -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Space.row),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        Text(label, fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
        Text(action, fontSize = 13.sp, color = Accent, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------- 存储

@Composable
internal fun StorageSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var workSize by remember { mutableStateOf<Long?>(null) }
    var cacheSize by remember { mutableStateOf<Long?>(null) }
    var pluginSize by remember { mutableStateOf<Long?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        scope.launch {
            workSize = withContext(Dispatchers.IO) { sizeOf(workDir(context)) }
            cacheSize = withContext(Dispatchers.IO) { sizeOf(context.cacheDir) }
            pluginSize = withContext(Dispatchers.IO) { sizeOf(File(context.filesDir, "plugins")) }
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { refresh() }

    SettingsPage("存储", onBack) {
        SettingsGroupLabel("占用")
        SettingsRule()
        SettingsValueRow("下载工作目录", workSize?.let(::formatSize) ?: "计算中…", "下载中/待发布的文件暂存在这里")
        SettingsRule()
        SettingsValueRow("插件", pluginSize?.let(::formatSize) ?: "计算中…", "插件自带的界面文件")
        SettingsRule()
        SettingsValueRow("缓存", cacheSize?.let(::formatSize) ?: "计算中…", "网页与临时缓存")
        SettingsRule()

        SettingsGroupLabel("清理")
        SettingsRule()
        Row2("清理下载残留", "清理") {
            scope.launch {
                val freed = withContext(Dispatchers.IO) { cleanWorkDir(context) }
                toast = if (freed > 0) "已清理 ${formatSize(freed)}" else "没有可清理的残留"
                refresh()
            }
        }
        SettingsRule()
        Row2("清理缓存与网页数据", "清理") {
            scope.launch {
                val freed = withContext(Dispatchers.IO) {
                    val before = sizeOf(context.cacheDir)
                    context.cacheDir.deleteRecursively()
                    context.cacheDir.mkdirs()
                    before
                }
                android.webkit.WebView(context).apply {
                    clearCache(true)
                    destroy()
                }
                toast = "已清理 ${formatSize(freed)}"
                refresh()
            }
        }
        SettingsRule()
        SettingsNote("「下载残留」只删工作目录里没有任务引用的文件，正在下和已完成的文件不受影响。")

        toast?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, fontSize = 12.sp, color = Done)
        }
    }
}

private fun workDir(context: android.content.Context): File =
    File(context.getExternalFilesDir(null) ?: context.filesDir, "Download")

private fun sizeOf(dir: File): Long {
    if (!dir.exists()) return 0L
    var total = 0L
    dir.walkTopDown().forEach { f -> if (f.isFile) total += f.length() }
    return total
}

/**
 * 删工作目录里没有任务引用的文件。
 * 任务表里 fileName 可能带重名后缀，所以按"文件名包含"判断，宁可少删不多删。
 */
private fun cleanWorkDir(context: android.content.Context): Long {
    val dir = workDir(context)
    if (!dir.exists()) return 0L
    val names = TaskManager.tasks.value.mapNotNull { it.fileName }.toSet()
    var freed = 0L
    dir.listFiles()?.forEach { f ->
        if (!f.isFile) return@forEach
        val used = names.any { n -> f.name == n || f.name.contains(n) }
        if (!used && f.length() > 0) {
            val len = f.length()
            if (f.delete()) freed += len
        }
    }
    return freed
}

// ---------------------------------------------------------------- 插件

@Composable
internal fun PluginSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val plugins by PluginManager.plugins.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }

    SettingsPage("插件", onBack) {
        SettingsGroupLabel("已装插件")
        SettingsRule()
        if (plugins.isEmpty()) {
            SettingsNote("还没有插件。去「管理」里导入。")
        } else {
            plugins.forEachIndexed { index, plugin ->
                Column3(
                    title = plugin.name,
                    sub = if (plugin.permissions.isEmpty()) {
                        "没有声明额外能力"
                    } else {
                        plugin.permissions.joinToString("、") { permissionText(it) }
                    }
                )
                if (index != plugins.lastIndex) SettingsRule()
            }
        }

        SettingsGroupLabel("会话")
        SettingsRule()
        Row2("清空所有插件的登录状态", "清空") { confirmClear = true }
        SettingsRule()
        SettingsNote("只清登录状态，插件本身和界面不会动。清完需要重新登录。")

        SettingsGroupLabel("开发")
        SettingsRule()
        Row2("插件开发文档", "打开") {
            runCatching {
                context.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://gitee.com/ctsq/woodearth-downloader/blob/main/docs/PLUGIN-SPEC.md")
                    )
                )
            }
        }
        SettingsRule()
        SettingsNote("提示：代码插件的跳转规则、会话清理都在文档里写明。")

        done?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, fontSize = 12.sp, color = Done)
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = CardBg,
            title = { Text("清空所有插件的登录状态？", fontSize = 16.sp, color = TextMain) },
            text = {
                Text(
                    "共 ${plugins.size} 个插件。清完后解析/下载需要重新登录。",
                    fontSize = 13.sp, color = TextSub
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    plugins.forEach { PluginSessionStore.clear(it.id) }
                    confirmClear = false
                    done = "已清空 ${plugins.size} 个插件的登录状态"
                }) { Text("清空", fontSize = 13.sp, color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("取消", fontSize = 13.sp, color = TextSub)
                }
            }
        )
    }
}

@Composable
private fun Column3(title: String, sub: String) {
    androidx.compose.foundation.layout.Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Space.row)
    ) {
        Text(title, fontSize = 15.sp, color = TextMain)
        Spacer(Modifier.height(3.dp))
        Text(sub, fontSize = 11.sp, color = TextSub, lineHeight = 16.sp)
    }
}

// ---------------------------------------------------------------- 通用

@Composable
internal fun GeneralSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var prefs by remember { mutableStateOf(loadUiPrefs(context)) }
    var confirmReset by remember { mutableStateOf(false) }

    fun save(next: com.woodearth.downloader.core.UiPrefs) {
        prefs = next
        saveUiPrefs(context, next)
    }

    SettingsPage("通用", onBack) {
        SettingsGroupLabel("手感")
        SettingsRule()
        SettingsSwitchRow("触感反馈", "操作时给轻微震动", prefs.haptics) {
            save(prefs.copy(haptics = it))
        }
        SettingsRule()
        SettingsSwitchRow("减弱动画", "关掉页面切换动画，追求最快", prefs.reduceMotion) {
            save(prefs.copy(reduceMotion = it))
        }
        SettingsRule()

        SettingsGroupLabel("行为")
        SettingsRule()
        SettingsSwitchRow(
            "剪贴板提示", "复制链接后回到 App，提示新建任务", prefs.clipboardWatch
        ) { save(prefs.copy(clipboardWatch = it)) }
        SettingsRule()
        SettingsTitleWithValue("启动页", if (prefs.startTab == 0) "插件" else "下载")
        SettingsChips {
            listOf(0 to "插件", 1 to "下载").forEach { (value, label) ->
                SettingsChip(label, prefs.startTab == value) {
                    save(prefs.copy(startTab = value))
                }
            }
        }
        SettingsRule()
        SettingsNote("改启动页后下次打开生效。")

        SettingsGroupLabel("危险操作")
        SettingsRule()
        Box4("重置所有设置") { confirmReset = true }
        SettingsRule()
        SettingsNote("恢复默认设置。不会删除任务、下载的文件和插件。")
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = CardBg,
            title = { Text("重置所有设置？", fontSize = 16.sp, color = TextMain) },
            text = { Text("下载参数、网络、通知、通用偏好都会回到默认。任务和文件不动。", fontSize = 13.sp, color = TextSub) },
            confirmButton = {
                TextButton(onClick = {
                    context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
                        .edit().clear().apply()
                    context.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
                        .edit().clear().apply()
                    prefs = loadUiPrefs(context)
                    confirmReset = false
                }) { Text("重置", fontSize = 13.sp, color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text("取消", fontSize = 13.sp, color = TextSub)
                }
            }
        )
    }
}

@Composable
private fun Box4(label: String, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Space.row),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        Text(label, fontSize = 15.sp, color = Danger, modifier = Modifier.weight(1f))
    }
}

// ---------------------------------------------------------------- 关于

@Composable
internal fun AboutSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull().orEmpty()
    }
    var status by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    SettingsPage("关于", onBack) {
        SettingsGroupLabel("版本")
        SettingsRule()
        SettingsValueRow("当前版本", "v$version")
        SettingsRule()
        Row2(if (checking) "检查中…" else "检查更新", "检查") {
            checking = true
            scope.launch {
                status = runCatching {
                    com.woodearth.downloader.core.update.UpdateCenter.check(context)
                }.fold(
                    onSuccess = { info -> if (info != null) "发现新版本 ${info.latestVersion}" else "已是最新版本" },
                    onFailure = { "检查失败：${it.message ?: "网络不通"}" }
                )
                checking = false
            }
        }
        SettingsRule()
        SettingsValueRow("更新渠道", "stable")
        SettingsRule()
        status?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, fontSize = 12.sp, color = TextSub)
        }

        SettingsGroupLabel("来源")
        SettingsRule()
        Row2("开源地址", "打开") {
            runCatching {
                context.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://gitee.com/ctsq/woodearth-downloader")
                    )
                )
            }
        }
        SettingsRule()
        SettingsValueRow("设备", "${Build.MANUFACTURER} ${Build.MODEL}", "排查问题时有用")
    }
}

internal fun conflictText(value: Int): String = when (value) {
    1 -> "覆盖"
    2 -> "跳过"
    else -> "自动改名"
}
