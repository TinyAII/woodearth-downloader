package com.woodearth.downloader.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.LaunchIntake
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginFetcher
import com.woodearth.downloader.core.plugin.PluginManager
import com.woodearth.downloader.core.plugin.PluginPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 行分隔线。和下载页同一个色值，两页的列表看起来才是一套。 */
private val PluginRowDivider: androidx.compose.ui.graphics.Color
    @androidx.compose.runtime.Composable get() = DividerColor

/**
 * 插件管理页：列表 + 添加。
 * 视觉和下载页对齐——大标题、右上圆形添加入口、扁平列表（无卡片，靠细线分隔）。
 */
@Composable
fun PluginsScreen() {
    val plugins by PluginManager.plugins.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var showSource by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Plugin?>(null) }
    var detail by remember { mutableStateOf<Plugin?>(null) }
    var webPlugin by remember { mutableStateOf<Plugin?>(null) }

    // 插件源整屏
    if (showSource) {
        PluginSourceScreen(onBack = { showSource = false })
        return
    }

    // 内嵌网页优先：它要占满整屏
    val web = webPlugin
    if (web != null) {
        WebPluginScreen(plugin = web, onBack = { webPlugin = null })
        return
    }

    LaunchedEffect(Unit) {
        LaunchIntake.pluginSource.collect { want ->
            if (!want) return@collect
            LaunchIntake.pluginSource.value = false
            showSource = true
        }
    }

    // 外部唤起「添加插件」（深链 / adb / 通知）
    LaunchedEffect(Unit) {
        LaunchIntake.addPlugin.collect { want ->
            if (!want) return@collect
            LaunchIntake.addPlugin.value = false
            showAdd = true
        }
    }
    var autoRepo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        LaunchIntake.pluginRepo.collect { repo ->
            if (repo.isNullOrBlank()) return@collect
            LaunchIntake.pluginRepo.value = null
            autoRepo = repo
            showAdd = true
        }
    }

    // 外部要求打开某个插件的详情（通知 / 深链）
    LaunchedEffect(Unit) {
        LaunchIntake.pluginDetail.collect { id ->
            if (id.isNullOrBlank()) return@collect
            LaunchIntake.pluginDetail.value = null
            // 一律进详情页（静态配置），要「用」插件去工作台
            PluginManager.plugins.value.firstOrNull { it.id == id }?.let { detail = it }
        }
    }

    // 详情优先：进了详情就不画列表
    val opened = detail
    if (opened != null) {
        PluginDetailScreen(
            plugin = opened,
            onBack = { detail = null },
            onToggle = { enabled ->
                PluginManager.setEnabled(opened.id, enabled)
                detail = opened.copy(enabled = enabled)
            },
            onDelete = {
                pendingDelete = opened
                detail = null
            },
            onOpenWeb = { webPlugin = opened }
        )
        return
    }

    val enabledCount = plugins.count { it.enabled }

    Column(Modifier.fillMaxSize()) {
        // 标题 + 右上角添加
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "插件",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
                letterSpacing = (-1).sp,
                modifier = Modifier.weight(1f)
            )
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Accent)
                    .clickable { showAdd = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "添加插件",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // 插件源入口：放在列表上方，别藏在「+」里——第一版藏那儿，老板压根没找到
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Space.page, end = Space.page, bottom = 14.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .clickable { showSource = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Accent.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Storefront,
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "插件源",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextMain
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "官方维护，点开就能装",
                    fontSize = 11.sp,
                    color = TextSub
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = TextSub,
                modifier = Modifier.size(18.dp)
            )
        }

        // 「已安装」+ 计数
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "已安装",
                fontSize = 13.sp,
                color = TextMain,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = if (plugins.isEmpty()) {
                    "0 个"
                } else {
                    "${plugins.size} 个 · $enabledCount 启用"
                },
                fontSize = 11.sp,
                color = TextSub
            )
        }

        Spacer(Modifier.height(8.dp))

        if (plugins.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyHint(
                    icon = Icons.Rounded.Extension,
                    title = "还没有插件",
                    desc = "点右上角 + 添加，支持 GitHub 仓库或本地文件"
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)
            ) {
                itemsIndexed(plugins, key = { _, p -> p.id }) { index, plugin ->
                    PluginRow(
                        plugin = plugin,
                        isLast = index == plugins.lastIndex,
                        // 「管理」管的是配置：点进去看详情（用插件去工作台）
                        onOpen = { detail = plugin },
                        onToggle = { PluginManager.setEnabled(plugin.id, it) }
                    )
                }
            }
        }
    }

    if (showAdd) {
        AddPluginSheet(
            initialRepo = autoRepo,
            onDismiss = {
                showAdd = false
                autoRepo = null
            },
            onOpenSource = { showSource = true }
        )
    }

    val toDelete = pendingDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = CardBg,
            title = { Text("删除插件", fontSize = 17.sp, color = TextMain) },
            text = {
                Text(
                    text = "将移除「${toDelete.name}」。之后这类链接会按普通直链处理。",
                    fontSize = 13.sp,
                    color = TextSub
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    PluginManager.delete(toDelete.id)
                    pendingDelete = null
                }) { Text("删除", fontSize = 13.sp, color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("取消", fontSize = 13.sp, color = TextSub)
                }
            }
        )
    }
}

/**
 * 一行插件。和下载页的任务行同一套语言：
 * 无卡片、图标 + 名称/元信息 + 右侧开关、行上下细线。
 */
@Composable
private fun PluginRow(
    plugin: Plugin,
    isLast: Boolean,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(PluginRowDivider)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                PluginIcon(plugin = plugin, size = 40.dp, corner = 12.dp, enabled = plugin.enabled)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = plugin.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (plugin.enabled) TextMain else TextSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = pluginMeta(plugin),
                    fontSize = 10.5.sp,
                    color = TextSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = plugin.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = CardBg,
                    checkedTrackColor = Accent,
                    uncheckedThumbColor = CardBg,
                    uncheckedTrackColor = TrackColor,
                    uncheckedBorderColor = Color(0x00000000)
                )
            )
        }
        if (isLast) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(PluginRowDivider)
            )
        }
    }
}

/** 元信息一行说清楚「这是什么插件、指向哪」。原来是灰底盒子里塞正则，太吵。 */
private fun pluginMeta(plugin: Plugin): String = if (plugin.type == Plugin.Type.WEB) {
    val host = runCatching { java.net.URL(plugin.webUrl.orEmpty()).host }.getOrNull()
    "网页 · ${host ?: "未设置地址"}"
} else {
    "规则 · ${plugin.steps.size} 步 · v${plugin.version}"
}

/**
 * 添加插件面板。
 *
 * 两条路：GitHub 仓库（取 plugin.json），或本地 .json 文件。
 * 警示文案按真实风险写：插件是纯数据、不执行代码，风险不在「搞坏 App」，
 * 而在「它会代你发请求」——所以重点是来源可信，不是权限。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPluginSheet(
    initialRepo: String? = null,
    onDismiss: () -> Unit,
    onOpenSource: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var input by remember { mutableStateOf(initialRepo.orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 代码插件安装前要先把权限摊开给用户看
    var pendingPack by remember { mutableStateOf<PluginPack.Package?>(null) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            error = null
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                }
                if (text.isNullOrBlank()) {
                    error = "文件为空或无法读取"
                } else {
                    PluginManager.import(text)
                        .onSuccess { onDismiss() }
                        .onFailure { error = it.message ?: "导入失败" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "读取文件失败"
            } finally {
                loading = false
            }
        }
    }

    // 插件包（.wdplugin）：zip 里含 plugin.json，可能还带图标
    val packPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            error = null
            try {
                val read = withContext(Dispatchers.IO) { PluginPack.read(context, uri) }
                read.onSuccess { pack ->
                    // 纯数据插件直接装；带界面/权限的（代码插件）先让用户看权限再装
                    if (pack.plugin.ui != null || pack.plugin.permissions.isNotEmpty()) {
                        pendingPack = pack
                    } else {
                        PluginManager.import(pack)
                            .onSuccess { onDismiss() }
                            .onFailure { error = it.message ?: "导入失败" }
                    }
                }.onFailure { error = it.message ?: "插件包无法识别" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "读取插件包失败"
            } finally {
                loading = false
            }
        }
    }

    fun install(repo: String) {
        val raw = repo.trim()
        if (raw.isEmpty() || loading) return
        scope.launch {
            loading = true
            error = null
            try {
                val text = PluginFetcher.fetch(raw).getOrThrow()
                PluginManager.import(text)
                    .onSuccess { onDismiss() }
                    .onFailure { error = it.message ?: "插件格式不正确" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "下载插件失败"
            } finally {
                loading = false
            }
        }
    }

    // 外部指定了仓库：进来就直接装，省掉再点一次
    LaunchedEffect(initialRepo) {
        if (!initialRepo.isNullOrBlank()) install(initialRepo)
    }

    ModalBottomSheet(
        onDismissRequest = { if (!loading) onDismiss() },
        sheetState = sheetState,
        containerColor = Bg
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp)
        ) {
            Text(
                text = "添加插件",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
                letterSpacing = (-0.4).sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "插件包是 .wdplugin（zip 里装 plugin.json，可带图标），也可以直接粘 JSON。插件不执行任何代码。",
                fontSize = 12.sp,
                color = TextSub
            )

            Spacer(Modifier.height(14.dp))

            // 最推荐的路：官方源，点两下就装完，不用自己找地址
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color.White)
                    .clickable {
                        onDismiss()
                        onOpenSource()
                    }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Accent.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Storefront,
                        contentDescription = null,
                        tint = Accent,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("从插件源安装", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain)
                    Spacer(Modifier.height(2.dp))
                    Text("官方维护，点开就能装", fontSize = 11.sp, color = TextSub)
                }
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = TextSub,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.height(14.dp))

            Text("GitHub 仓库", fontSize = 12.sp, color = TextSub)
            Spacer(Modifier.height(6.dp))
            TextField(
                value = input,
                onValueChange = {
                    input = it
                    error = null
                },
                singleLine = true,
                placeholder = {
                    Text("owner/repo", fontSize = 13.sp, color = TextSub.copy(alpha = 0.7f))
                },
                textStyle = TextStyle(fontSize = 14.sp, color = TextMain),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                shape = RoundedCornerShape(13.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    cursorColor = Accent
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))

            // 插件包优先：正常分发都走这个，自己写的 JSON 才走下面那条
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color.White)
                    .clickable(enabled = !loading) {
                        error = null
                        packPicker.launch(
                            arrayOf("application/zip", "application/octet-stream", "*/*")
                        )
                    }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "从插件包导入",
                    fontSize = 13.sp,
                    color = TextMain,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = ".wdplugin",
                    fontSize = 12.sp,
                    color = Accent,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(8.dp))

            // 本地文件：白底整行，和上面输入框同一套形状
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color.White)
                    .clickable(enabled = !loading) {
                        error = null
                        picker.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "从 JSON 文件导入",
                    fontSize = 13.sp,
                    color = TextMain,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "选择文件",
                    fontSize = 12.sp,
                    color = Accent,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(14.dp))

            // 风险提示
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(WarnBg)
                    .border(1.dp, WarnBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = Warn,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "请确认插件来源可信。插件会代你发起网络请求，" +
                        "来源不明的插件可能把你的链接泄露给第三方，或解析到非预期的地址。" +
                        "我们只校验格式，不审查内容。",
                    fontSize = 11.sp,
                    color = WarnText,
                    lineHeight = 16.sp
                )
            }

            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Text(error.orEmpty(), fontSize = 11.sp, color = Danger)
            }

            // 代码插件装之前摊开权限：装完再后悔的成本比读一遍高得多
            pendingPack?.let { pack ->
                PluginPermissionDialog(
                    pack = pack,
                    onCancel = { pendingPack = null },
                    onConfirm = {
                        pendingPack = null
                        scope.launch {
                            loading = true
                            withContext(Dispatchers.IO) { PluginManager.import(pack) }
                                .onSuccess { onDismiss() }
                                .onFailure { error = it.message ?: "导入失败" }
                            loading = false
                        }
                    }
                )
            }

            Spacer(Modifier.height(16.dp))

            Button(
                onClick = { install(input) },
                enabled = input.isNotBlank() && !loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Accent,
                    contentColor = Color.White,
                    disabledContainerColor = TrackColor,
                    disabledContentColor = TextSub
                )
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Text("安装", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 把 permissions 里的写法翻成人话。 */
internal fun permissionText(cap: String): String {
    val c = cap.trim()
    val lower = c.lowercase()
    return when {
        lower.startsWith("request:") -> {
            val target = c.substringAfter(':').trim()
            when (target) {
                "*" -> "访问任意网络地址"
                else -> "访问 $target"
            }
        }

        lower == "download" -> "把文件推送到下载列表"
        lower == "login" -> "打开站点登录页，拿到登录状态"
        lower == "clipboard" -> "读写剪贴板"
        lower == "session" -> "记住该插件的登录状态（Cookie）"
        else -> c
    }
}
