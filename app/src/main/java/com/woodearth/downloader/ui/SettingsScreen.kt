package com.woodearth.downloader.ui

import androidx.compose.foundation.background
import com.woodearth.downloader.core.update.UpdateCenter
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.core.EngineConfig
import com.woodearth.downloader.core.ProxyMode
import com.woodearth.downloader.core.Settings
import com.woodearth.downloader.core.TaskManager

private const val MB = 1024L * 1024L

/** 行分隔线。全站同一个色值。 */
private val SettingsLine = Color(0xFFE1E5EC)

/**
 * 设置页。参数改动即时保存（选完档位就生效），不需要“保存”按钮——
 * 独立页面里再套一层确认是多余的。
 *
 * 视觉和其它页面一致：大标题 + 分组小标签 + 扁平行 + 细线分隔，不用卡片。
 */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val initial = remember { Settings.load(context) }
    var segments by remember { mutableStateOf(initial.segments) }
    var connections by remember { mutableStateOf(initial.connections) }
    var speedLimit by remember { mutableStateOf(initial.speedLimit) }
    var proxy by remember { mutableStateOf(Settings.loadProxy(context)) }
    // 哪个自定义弹窗开着（1 分片 / 2 连接 / 3 限速）
    var showCustom by remember { mutableStateOf<Int?>(null) }

    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.1.0"
    }

    fun persist() {
        TaskManager.applyConfig(
            context,
            EngineConfig.clamp(segments, connections, speedLimit)
        )
    }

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
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 12.dp)
        )

        Column(Modifier.padding(horizontal = 20.dp)) {

            // ------------------------------------------------ 下载
            SectionLabel("下载")
            Line()

            SettingLine(
                title = "分片数",
                desc = "文件切成多少块。块多则单块小，空闲连接更容易接到活。",
                value = "$segments"
            )
            ChipsRow {
                EngineConfig.PRESETS.forEach { preset ->
                    FlatChip("$preset", segments == preset) {
                        segments = preset
                        persist()
                    }
                }
                FlatChip(
                    text = if (segments in EngineConfig.PRESETS) "自定义" else "$segments",
                    selected = segments !in EngineConfig.PRESETS,
                    onClick = { showCustom = CUSTOM_SEG }
                )
            }
            Line()

            SettingLine(
                title = "连接数",
                desc = "同时有几条连接在跑。改的是带宽占用，太多可能被服务端限流。",
                value = "$connections"
            )
            ChipsRow {
                EngineConfig.PRESETS.forEach { preset ->
                    FlatChip("$preset", connections == preset) {
                        connections = preset
                        persist()
                    }
                }
                FlatChip(
                    text = if (connections in EngineConfig.PRESETS) "自定义" else "$connections",
                    selected = connections !in EngineConfig.PRESETS,
                    onClick = { showCustom = CUSTOM_CONN }
                )
            }
            Line()

            SettingLine(
                title = "速度限制",
                desc = "整体下载速度上限，所有任务共享同一个额度。单位 MB/s。",
                value = speedLabel(speedLimit)
            )
            ChipsRow {
                EngineConfig.SPEED_PRESETS_MB.forEach { mb ->
                    FlatChip(
                        text = if (mb == 0) "不限" else "$mb",
                        selected = if (mb == 0) speedLimit <= 0L else speedLimit == mb.toLong() * MB
                    ) {
                        speedLimit = mb.toLong() * MB
                        persist()
                    }
                }
                val isPreset = speedLimit <= 0L ||
                    (speedLimit / MB).toInt() in EngineConfig.SPEED_PRESETS_MB &&
                    speedLimit % MB == 0L
                FlatChip(
                    text = if (isPreset) "自定义" else "${speedLimit / MB}",
                    selected = !isPreset,
                    onClick = { showCustom = CUSTOM_SPEED }
                )
            }
            Line()

            Text(
                text = "实际并发 = min(连接数, 分片数)。这两项只影响之后新建的任务；限速立即生效。",
                fontSize = 11.sp,
                color = TextSub,
                lineHeight = 17.sp,
                modifier = Modifier.padding(vertical = 12.dp)
            )

            // ------------------------------------------------ 网络
            SectionLabel("网络")
            Line()

            SettingLine(
                title = "全局代理",
                desc = "新建任务里选「跟随全局」时走这一套。默认直连。",
                value = proxyLabel(proxy.mode)
            )
            ChipsRow {
                listOf(
                    ProxyMode.DIRECT to "直连",
                    ProxyMode.SYSTEM to "系统代理",
                    ProxyMode.CUSTOM to "自定义"
                ).forEach { (mode, label) ->
                    FlatChip(label, proxy.mode == mode) {
                        proxy = proxy.copy(mode = mode)
                        Settings.saveProxy(context, proxy)
                    }
                }
            }
            if (proxy.mode == ProxyMode.CUSTOM) {
                TextField(
                    value = proxy.spec,
                    onValueChange = {
                        proxy = proxy.copy(spec = it)
                        Settings.saveProxy(context, proxy)
                    },
                    singleLine = true,
                    placeholder = {
                        Text("127.0.0.1:7890", fontSize = 13.sp, color = TextSub.copy(alpha = 0.7f))
                    },
                    textStyle = TextStyle(fontSize = 13.sp, color = TextMain),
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                )
                Text(
                    text = "支持 http://host:port 与 socks5://host:port；不写端口时 HTTP 默认 8080、SOCKS 默认 1080。",
                    fontSize = 11.sp,
                    color = TextSub,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }
            Line()

            // ------------------------------------------------ 关于
            SectionLabel("关于")
            Line()

            SettingLine(title = "版本", value = version)
            Line()
            UpdateLine()
            Line()
            SettingLine(
                title = "下载位置",
                desc = "系统「下载」目录，可在文件管理器中找到",
                value = "Download"
            )
            Line()

            Spacer(Modifier.height(28.dp))
        }
    }

    when (showCustom) {
        CUSTOM_SEG -> NumberDialog(
            title = "自定义分片数",
            initial = segments.toString(),
            hint = "范围 1 – ${EngineConfig.MAX_VALUE}",
            maxDigits = 3,
            validate = { it in EngineConfig.RANGE },
            onDismiss = { showCustom = null },
            onConfirm = {
                segments = it
                persist()
                showCustom = null
            }
        )

        CUSTOM_CONN -> NumberDialog(
            title = "自定义连接数",
            initial = connections.toString(),
            hint = "范围 1 – ${EngineConfig.MAX_VALUE}",
            maxDigits = 3,
            validate = { it in EngineConfig.RANGE },
            onDismiss = { showCustom = null },
            onConfirm = {
                connections = it
                persist()
                showCustom = null
            }
        )

        CUSTOM_SPEED -> NumberDialog(
            title = "自定义限速",
            initial = if (speedLimit > 0) (speedLimit / MB).toString() else "",
            hint = "单位 MB/s，范围 1 – ${EngineConfig.MAX_SPEED_MB}",
            maxDigits = 4,
            validate = { it in 1..EngineConfig.MAX_SPEED_MB },
            onDismiss = { showCustom = null },
            onConfirm = {
                speedLimit = it.toLong() * MB
                persist()
                showCustom = null
            }
        )
    }
}

// ---------------------------------------------------------------- 组件

@Composable
private fun Line() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(SettingsLine)
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = TextSub,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)
    )
}

/** 一行设置：标题 + 说明在左，当前值靠右。 */
@Composable
private fun SettingLine(
    title: String,
    desc: String? = null,
    value: String,
    valueColor: Color = Accent,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(top = 12.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = TextMain)
            if (desc != null) {
                Spacer(Modifier.height(3.dp))
                Text(desc, fontSize = 11.sp, color = TextSub, lineHeight = 16.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor
        )
    }
}

/** 「检查更新」一行：右侧实时显示状态，点一下重新查。 */
@Composable
private fun UpdateLine() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val info by UpdateCenter.info.collectAsStateWithLifecycle()
    val checking by UpdateCenter.checking.collectAsStateWithLifecycle()
    val checked by UpdateCenter.checked.collectAsStateWithLifecycle()
    val error by UpdateCenter.error.collectAsStateWithLifecycle()

    val (text, color) = when {
        checking -> "检查中…" to TextSub
        info != null -> "v${info?.latestVersion} 可更新" to Accent
        error != null -> "检查失败" to Danger
        checked -> "已是最新" to TextSub
        else -> "点此检查" to TextSub
    }

    SettingLine(
        title = "检查更新",
        desc = "打开 App 时会自动查一次，这里可以手动重查",
        value = text,
        valueColor = color,
        onClick = {
            if (!checking) scope.launch { UpdateCenter.check(context) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipsRow(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        content()
    }
}

/** 比全站 SelectChip 更窄一档：一行要塞 5–6 个档位。 */
@Composable
private fun FlatChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Accent else Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (selected) Color.White else TextMain,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

private fun speedLabel(bytes: Long): String =
    if (bytes <= 0L) "不限" else "${bytes / MB} MB/s"

private fun proxyLabel(mode: ProxyMode): String = when (mode) {
    ProxyMode.SYSTEM -> "系统代理"
    ProxyMode.CUSTOM -> "自定义"
    else -> "直连"
}

private const val CUSTOM_SEG = 1
private const val CUSTOM_CONN = 2
private const val CUSTOM_SPEED = 3
