package com.woodearth.downloader.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.core.Downloads
import com.woodearth.downloader.core.EngineConfig
import com.woodearth.downloader.core.ProxyMode
import com.woodearth.downloader.core.Settings
import com.woodearth.downloader.core.TaskOptions
import com.woodearth.downloader.core.plugin.PluginEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 新建下载面板。
 *
 * 只有链接是必填的，其余全部可选——默认值就是全局设置，
 * 所以「只想下个文件」的人填个链接点确定就完事，不会被一堆参数挡住。
 * 分片数、连接数、高级项各自独立折叠，互不牵连。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewTaskSheet(
    onDismiss: () -> Unit,
    /** 先跑一遍插件拿结果；命中多文件时这里会返回多条。 */
    onResolve: suspend (String) -> List<PluginEngine.ResolvedFile> = { emptyList() },
    onSubmit: suspend (String, TaskOptions) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val global = remember { Settings.load(context) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var url by remember { mutableStateOf("") }
    var rename by remember { mutableStateOf("") }
    var segments by remember { mutableStateOf<Int?>(null) }
    var connections by remember { mutableStateOf<Int?>(null) }
    var segOpen by remember { mutableStateOf(false) }
    var connOpen by remember { mutableStateOf(false) }
    var proxyMode by remember { mutableStateOf(ProxyMode.GLOBAL) }
    var proxySpec by remember { mutableStateOf("") }
    var cookie by remember { mutableStateOf("") }
    var referer by remember { mutableStateOf("") }
    var headerText by remember { mutableStateOf("") }
    var treeUri by remember { mutableStateOf<String?>(null) }
    var treeLabel by remember { mutableStateOf<String?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 插件解析出多个文件时，这里非空 —— 界面切成勾选页
    var picking by remember { mutableStateOf<List<PluginEngine.ResolvedFile>>(emptyList()) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 拿到长期读写权限，否则下次冷启动写不进去
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        treeUri = uri.toString()
        treeLabel = Downloads.treeName(context, uri.toString())
    }

    fun optionsFor(fileName: String, session: Map<String, String>): TaskOptions = TaskOptions(
        fileName = fileName,
        segments = segments,
        connections = connections,
        proxyMode = proxyMode,
        proxySpec = proxySpec.trim(),
        // 插件会话里带出来的 Cookie / Referer 用来补空缺；用户手填的优先
        cookie = cookie.trim().ifBlank { session["Cookie"].orEmpty() },
        referer = referer.trim().ifBlank { session["Referer"].orEmpty() },
        // 插件声明的 UA 也要一路带到下载请求，网盘直链常校验它；手填的请求头仍然优先
        extraHeaders = (session["User-Agent"]?.let { mapOf("User-Agent" to it) } ?: emptyMap()) +
            parseHeaders(headerText),
        saveTreeUri = treeUri
    )

    fun submit() {
        val link = url.trim()
        if (link.isEmpty() || busy) return
        if (!link.startsWith("http://", true) && !link.startsWith("https://", true)) {
            error = "只支持 http / https 链接"
            return
        }
        error = null
        busy = true
        scope.launch {
            try {
                val found = onResolve(link)
                if (found.size <= 1) {
                    val one = found.firstOrNull()
                    onSubmit(
                        one?.url ?: link,
                        optionsFor(
                            rename.trim().ifBlank { one?.name.orEmpty() },
                            one?.headers ?: emptyMap()
                        )
                    )
                    onDismiss()
                } else {
                    // 一个分享里有好几个文件：先让用户挑，别一股脑全下
                    picking = found
                    chosen = found.map { it.url }.toSet()
                    busy = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "创建任务失败"
                busy = false
            }
        }
    }

    fun confirmPick() {
        val picked = picking.filter { it.url in chosen }
        if (picked.isEmpty() || busy) return
        error = null
        busy = true
        scope.launch {
            var failed = 0
            try {
                picked.forEach { file ->
                    runCatching {
                        onSubmit(
                            file.url,
                            optionsFor(file.name, file.headers).copy(fileName = file.name)
                        )
                    }.onFailure { failed++ }
                }
                if (failed > 0) {
                    error = "有 $failed 个文件没建成"
                    busy = false
                } else {
                    onDismiss()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "创建任务失败"
                busy = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Bg
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            if (picking.isEmpty()) {
            Text(
                text = "新建下载",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
                letterSpacing = (-0.4).sp
            )
            Spacer(Modifier.height(14.dp))

            Field(
                label = "下载链接",
                value = url,
                onChange = {
                    url = it
                    error = null
                },
                placeholder = "https://example.com/file.zip",
                minLines = 2,
                keyboardType = KeyboardType.Uri
            )

            Field(
                label = "重命名",
                value = rename,
                onChange = { rename = it },
                placeholder = "留空则用文件名"
            )

            Spacer(Modifier.height(2.dp))

            // 分片数、连接数各自一行、各自折叠
            CollapsibleSection(
                title = "分片数",
                value = segments?.toString() ?: "跟随全局 ${global.segments}",
                open = segOpen,
                onToggle = { segOpen = !segOpen }
            ) {
                OverrideChips(value = segments, onChange = { segments = it })
            }

            Spacer(Modifier.height(8.dp))

            CollapsibleSection(
                title = "连接数",
                value = connections?.toString() ?: "跟随全局 ${global.connections}",
                open = connOpen,
                onToggle = { connOpen = !connOpen }
            ) {
                OverrideChips(value = connections, onChange = { connections = it })
            }

            Spacer(Modifier.height(8.dp))

            StorageRow(
                label = treeLabel ?: "系统「下载」目录",
                chosen = treeUri != null,
                onPick = { picker.launch(null) },
                onClear = {
                    treeUri = null
                    treeLabel = null
                }
            )

            Spacer(Modifier.height(8.dp))

            CollapsibleSection(
                title = "高级选项",
                value = null,
                open = advanced,
                onToggle = { advanced = !advanced }
            ) {
                Text("任务代理", fontSize = 12.sp, color = TextSub)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        ProxyMode.GLOBAL to "跟随全局",
                        ProxyMode.DIRECT to "直连",
                        ProxyMode.SYSTEM to "系统代理",
                        ProxyMode.CUSTOM to "自定义"
                    ).forEach { (mode, label) ->
                        SelectChip(
                            text = label,
                            selected = proxyMode == mode,
                            onClick = { proxyMode = mode }
                        )
                    }
                }
                if (proxyMode == ProxyMode.CUSTOM) {
                    Spacer(Modifier.height(10.dp))
                    Field(
                        label = "代理地址",
                        value = proxySpec,
                        onChange = { proxySpec = it },
                        placeholder = "127.0.0.1:7890 或 socks5://127.0.0.1:1080",
                        keyboardType = KeyboardType.Uri
                    )
                }

                Spacer(Modifier.height(6.dp))
                Field(
                    label = "Cookie",
                    value = cookie,
                    onChange = { cookie = it },
                    placeholder = "cookie 原文，一般不用填",
                    minLines = 2
                )
                Field(
                    label = "来源页",
                    value = referer,
                    onChange = { referer = it },
                    placeholder = "https://example.com/page",
                    keyboardType = KeyboardType.Uri
                )
                Field(
                    label = "自定义请求头",
                    value = headerText,
                    onChange = { headerText = it },
                    placeholder = "每行一个，例如：\nAuthorization: Bearer xxx",
                    minLines = 3
                )
            }

            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error.orEmpty(), fontSize = 12.sp, color = Danger)
            }

            Spacer(Modifier.height(18.dp))

            Button(
                onClick = { submit() },
                enabled = url.isNotBlank() && !busy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Accent,
                    contentColor = Color.White,
                    disabledContainerColor = Color(0xFFE6E9EF),
                    disabledContentColor = Color(0xFFA4ABB8)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Text("开始下载", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(24.dp))
            } else {
                // ---- 多文件：勾选要下哪些
                Text(
                    text = "选择文件",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextMain,
                    letterSpacing = (-0.4).sp
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "这个分享里有 ${picking.size} 个文件，已选 ${chosen.size} 个",
                        fontSize = 12.sp,
                        color = TextSub,
                        modifier = Modifier.weight(1f)
                    )
                    val allPicked = chosen.size == picking.size
                    Text(
                        text = if (allPicked) "取消全选" else "全选",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                chosen = if (allPicked) emptySet()
                                else picking.map { it.url }.toSet()
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))

                picking.forEach { file ->
                    val checked = file.url in chosen
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .clickable {
                                chosen = if (checked) chosen - file.url else chosen + file.url
                            }
                            .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = {
                                chosen = if (checked) chosen - file.url else chosen + file.url
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = Accent,
                                uncheckedColor = Color(0xFFC6CBD4),
                                checkmarkColor = Color.White
                            )
                        )
                        Spacer(Modifier.width(4.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = file.name.ifBlank { "未命名文件" },
                                fontSize = 13.sp,
                                color = TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val size = file.size ?: 0L
                            if (size > 0) {
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = formatSize(size),
                                    fontSize = 10.5.sp,
                                    color = TextSub
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                if (error != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(error.orEmpty(), fontSize = 12.sp, color = Danger)
                }

                Spacer(Modifier.height(14.dp))

                Button(
                    onClick = { confirmPick() },
                    enabled = chosen.isNotEmpty() && !busy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Accent,
                        contentColor = Color.White,
                        disabledContainerColor = Color(0xFFE6E9EF),
                        disabledContentColor = Color(0xFFA4ABB8)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Text(
                            text = "下载 ${chosen.size} 个文件",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Text(
                    text = "返回修改链接",
                    fontSize = 12.sp,
                    color = TextSub,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) {
                            picking = emptyList()
                            chosen = emptySet()
                            error = null
                        }
                        .padding(vertical = 12.dp),
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * 一行标题 + 右侧当前值 + 展开/收起，点整行切换。
 * 展开后的内容留在同一块白底里，看起来是一个控件而不是两个。
 */
@Composable
private fun CollapsibleSection(
    title: String,
    value: String?,
    open: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                color = TextMain,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.weight(1f))
            if (value != null) {
                Text(text = value, fontSize = 12.sp, color = TextSub)
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = if (open) "收起" else "展开",
                fontSize = 12.sp,
                color = Accent,
                fontWeight = FontWeight.Medium
            )
        }
        if (open) {
            Column(
                Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                content = content
            )
        }
    }
}

/** 存储位置：整行可点，选中后多一行「清除」。 */
@Composable
private fun StorageRow(
    label: String,
    chosen: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onPick)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "存储位置",
                fontSize = 14.sp,
                color = TextMain,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = label,
                fontSize = 12.sp,
                color = if (chosen) Accent else TextSub,
                maxLines = 1,
                modifier = Modifier.padding(end = 8.dp)
            )
            Text(
                text = if (chosen) "更换" else "选择",
                fontSize = 12.sp,
                color = Accent,
                fontWeight = FontWeight.Medium
            )
        }
        if (chosen) {
            Text(
                text = "清除，改回系统「下载」目录",
                fontSize = 11.sp,
                color = TextSub,
                modifier = Modifier
                    .clickable(onClick = onClear)
                    .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
            )
        }
    }
}

/**
 * 一个输入块：标签在上、输入框在下。
 * 全用同一套形状和字号，一屏里几个字段才不会显得零散。
 */
@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    minLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text(label, fontSize = 12.sp, color = TextSub)
        Spacer(Modifier.height(6.dp))
        TextField(
            value = value,
            onValueChange = onChange,
            placeholder = {
                Text(placeholder, fontSize = 13.sp, color = TextSub.copy(alpha = 0.7f))
            },
            textStyle = TextStyle(fontSize = 14.sp, color = TextMain),
            minLines = minLines,
            singleLine = minLines == 1,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = keyboardType
            ),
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
    }
}

/** 「跟随全局 / 8 / 16 / 32 / 64 / 自定义」，null 表示跟随全局。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverrideChips(
    value: Int?,
    onChange: (Int?) -> Unit,
) {
    var showCustom by remember { mutableStateOf(false) }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MiniChip(
            text = "跟随全局",
            selected = value == null,
            onClick = { onChange(null) }
        )
        EngineConfig.PRESETS.forEach { preset ->
            MiniChip(
                text = "$preset",
                selected = value == preset,
                onClick = { onChange(preset) }
            )
        }
        val isPreset = value == null || value in EngineConfig.PRESETS
        MiniChip(
            text = if (isPreset) "自定义" else "$value",
            selected = !isPreset,
            onClick = { showCustom = true }
        )
    }

    if (showCustom) {
        NumberDialog(
            title = "自定义数值",
            initial = value?.toString().orEmpty(),
            hint = "范围 1 – ${EngineConfig.MAX_VALUE}",
            maxDigits = 3,
            validate = { it in EngineConfig.RANGE },
            onDismiss = { showCustom = false },
            onConfirm = {
                onChange(it)
                showCustom = false
            }
        )
    }
}

/** 比 SelectChip 更窄一档：6 个选项要塞进一行。 */
@Composable
private fun MiniChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Accent else Color(0xFFF1F3F6))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (selected) Color.White else TextMain,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

/** 一行一个 `Key: Value`。空行和没有冒号的行直接忽略，不打断用户。 */
private fun parseHeaders(text: String): Map<String, String> =
    text.lineSequence().mapNotNull { line ->
        val i = line.indexOf(':')
        if (i <= 0) return@mapNotNull null
        val k = line.substring(0, i).trim()
        val v = line.substring(i + 1).trim()
        if (k.isEmpty() || v.isEmpty()) null else k to v
    }.toMap()
