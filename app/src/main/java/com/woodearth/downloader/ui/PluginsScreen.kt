package com.woodearth.downloader.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginFetcher
import com.woodearth.downloader.core.plugin.PluginManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 插件页：列表 + 添加。
 * 添加支持两条路——GitHub 仓库地址，或本地 JSON 文件。
 */
@Composable
fun PluginsScreen() {
    val plugins by PluginManager.plugins.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Plugin?>(null) }
    var detail by remember { mutableStateOf<Plugin?>(null) }
    var webPlugin by remember { mutableStateOf<Plugin?>(null) }

    // 内嵌网页优先：它要占满整屏
    val web = webPlugin
    if (web != null) {
        WebPluginScreen(plugin = web, onBack = { webPlugin = null })
        return
    }

    // 外部唤起「添加插件」（深链 / adb / 通知）
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.woodearth.downloader.LaunchIntake.addPlugin.collect { want ->
            if (!want) return@collect
            com.woodearth.downloader.LaunchIntake.addPlugin.value = false
            showAdd = true
        }
    }
    var autoRepo by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.woodearth.downloader.LaunchIntake.pluginRepo.collect { repo ->
            if (repo.isNullOrBlank()) return@collect
            com.woodearth.downloader.LaunchIntake.pluginRepo.value = null
            autoRepo = repo
            showAdd = true
        }
    }

    // 外部要求打开某个插件的详情（通知 / 深链）
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.woodearth.downloader.LaunchIntake.pluginDetail.collect { id ->
            if (id.isNullOrBlank()) return@collect
            com.woodearth.downloader.LaunchIntake.pluginDetail.value = null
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

    Column(Modifier.fillMaxSize()) {
        PageHeader(
            title = "管理",
            subtitle = when {
                plugins.isEmpty() -> "添加、启用或删除插件"
                else -> "${plugins.count { it.enabled }} / ${plugins.size} 个已启用"
            }
        ) {
            TextButton(onClick = { showAdd = true }) {
                Text("添加", fontSize = 13.sp, color = Accent, fontWeight = FontWeight.Medium)
            }
        }

        if (plugins.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyHint(
                    glyph = "+",
                    title = "还没有插件",
                    desc = "点右上角添加，支持 GitHub 仓库或本地文件"
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(plugins, key = { it.id }) { plugin ->
                    PluginCard(
                        plugin = plugin,
                        // 管理页点任何插件都先进详情（静态配置页）——
                        // 「运行插件」是工作台的事，这里只负责配置
                        onOpen = { detail = plugin },
                        onToggle = { PluginManager.setEnabled(plugin.id, it) },
                        onDelete = { pendingDelete = plugin }
                    )
                }
            }
        }
    }

    if (showAdd) {
        AddPluginDialog(
            initialRepo = autoRepo,
            onDismiss = {
                showAdd = false
                autoRepo = null
            }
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

@Composable
private fun PluginCard(
    plugin: Plugin,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = plugin.name,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (plugin.enabled) TextMain else TextSub
                    )
                    if (plugin.description.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = plugin.description,
                            fontSize = 11.sp,
                            color = TextSub,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                androidx.compose.material3.Switch(
                    checked = plugin.enabled,
                    onCheckedChange = onToggle,
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedThumbColor = CardBg,
                        checkedTrackColor = Accent,
                        uncheckedThumbColor = CardBg,
                        uncheckedTrackColor = Color(0xFFD5DAE2),
                        uncheckedBorderColor = Color(0x00000000)
                    )
                )
            }

            Spacer(Modifier.height(10.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFF6F7F9))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = plugin.match,
                    fontSize = 10.sp,
                    color = TextSub,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${plugin.steps.size} 步 · v${plugin.version}",
                    fontSize = 10.sp,
                    color = TextSub
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Text("删除", fontSize = 12.sp, color = TextSub)
                }
            }
        }
    }
}

/**
 * 添加插件。
 *
 * 两条路：
 *  - GitHub：填 `owner/repo`，从仓库根目录取 plugin.json；
 *  - 本地：直接选 .json 文件，不用手输内容。
 *
 * 警示文案按真实风险写：插件是纯数据、不执行代码，风险不在「搞坏 App」，
 * 而在「它会代你发请求」——所以重点是来源可信，不是权限。
 */
@Composable
private fun AddPluginDialog(
    initialRepo: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var input by remember { mutableStateOf(initialRepo.orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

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
    androidx.compose.runtime.LaunchedEffect(initialRepo) {
        if (!initialRepo.isNullOrBlank()) install(initialRepo)
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (!loading) onDismiss() }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(CardBg)
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            // 标题 + 右上角关闭
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "添加插件",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextMain,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !loading) { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", fontSize = 15.sp, color = TextSub)
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "输入 GitHub 仓库地址，或从本地文件导入。",
                fontSize = 12.sp,
                color = TextSub
            )

            Spacer(Modifier.height(14.dp))

            // 输入框
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFF6F7F9))
                    .padding(horizontal = 14.dp, vertical = 13.dp)
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        error = null
                    },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 13.sp,
                        color = TextMain
                    ),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Accent),
                    decorationBox = { inner ->
                        Box {
                            if (input.isEmpty()) {
                                Text(
                                    "例如 owner/repo",
                                    fontSize = 13.sp,
                                    color = TextSub.copy(alpha = 0.75f)
                                )
                            }
                            inner()
                        }
                    }
                )
            }

            Spacer(Modifier.height(10.dp))

            // 本地文件入口：整块可点，直接开系统文件选择器
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFF1F3F6))
                    .clickable(enabled = !loading) {
                        error = null
                        picker.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "从本地文件导入",
                    fontSize = 13.sp,
                    color = Accent,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(14.dp))

            // 风险提示：文案按真实风险写（插件是数据，风险在「代你发请求」）
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFFFF8E8))
                    .border(1.dp, Color(0xFFF3E3BC), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text("⚠", fontSize = 12.sp, color = Color(0xFFB7791F))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "请确认插件来源可信。插件会代你发起网络请求，" +
                        "来源不明的插件可能把你的链接泄露给第三方，或解析到非预期的地址。" +
                        "我们只校验格式，不审查内容。",
                    fontSize = 11.sp,
                    color = Color(0xFF8A6630),
                    lineHeight = 16.sp
                )
            }

            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Text(error.orEmpty(), fontSize = 11.sp, color = Danger)
            }

            Spacer(Modifier.height(16.dp))

            // 通栏主按钮
            Button(
                onClick = { install(input) },
                enabled = input.isNotBlank() && !loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Accent,
                    contentColor = Color.White,
                    disabledContainerColor = Color(0xFFE6E9EF),
                    disabledContentColor = Color(0xFFA4ABB8)
                )
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Text("安装", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
