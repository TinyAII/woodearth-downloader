package com.woodearth.downloader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.core.EngineConfig
import com.woodearth.downloader.core.Settings
import com.woodearth.downloader.core.TaskManager

private const val MB = 1024L * 1024L

/**
 * 设置页。参数改动即时保存（选完档位就生效），不需要“保存”按钮——
 * 独立页面里再套一层确认是多余的。
 */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val initial = remember { Settings.load(context) }
    var segments by remember { mutableStateOf(initial.segments) }
    var connections by remember { mutableStateOf(initial.connections) }
    var speedLimit by remember { mutableStateOf(initial.speedLimit) }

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
        PageHeader(title = "设置")

        Column(Modifier.padding(horizontal = 20.dp)) {

            SettingGroup(title = "下载") {
                SettingRow(
                    title = "分片数",
                    desc = "文件切成多少块。块多则单块小，空闲连接更容易接到活。"
                ) {
                    Text(
                        "$segments",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent
                    )
                }
                ValueChips(
                    value = segments,
                    presets = EngineConfig.PRESETS,
                    onChange = {
                        segments = it
                        persist()
                    }
                )

                SettingRow(
                    title = "连接数",
                    desc = "同时有几条连接在跑。改的是带宽占用，太多可能被服务端限流。"
                ) {
                    Text(
                        "$connections",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent
                    )
                }
                ValueChips(
                    value = connections,
                    presets = EngineConfig.PRESETS,
                    onChange = {
                        connections = it
                        persist()
                    }
                )

                SettingRow(
                    title = "速度限制",
                    desc = "整体下载速度上限，所有任务共享同一个额度。"
                ) {
                    Text(
                        text = speedLabel(speedLimit),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent
                    )
                }
                SpeedChips(
                    value = speedLimit,
                    onChange = {
                        speedLimit = it
                        persist()
                    }
                )

                Text(
                    text = "实际并发 = min(连接数, 分片数)。分片与连接改动只影响之后新建的任务；限速立即生效。",
                    fontSize = 11.sp,
                    color = TextSub,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp)
                )
            }

            Spacer(Modifier.height(16.dp))

            SettingGroup(title = "关于") {
                SettingRow(
                    title = "版本",
                    trailing = { Text("0.1.0", fontSize = 13.sp, color = TextSub) }
                )
                SettingRow(
                    title = "下载位置",
                    desc = "系统「下载」目录，可在文件管理器中找到",
                    trailing = { Text("Download", fontSize = 13.sp, color = TextSub) }
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun speedLabel(bytes: Long): String =
    if (bytes <= 0L) "不限" else "${bytes / MB} MB/s"

/**
 * 档位选择：预设几个常用值，最后一个「自定义」点开输入框。
 * 当前值不在预设里时，自定义那颗直接显示实际数值，用户一眼能看出自己设的是多少。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValueChips(
    value: Int,
    presets: List<Int>,
    onChange: (Int) -> Unit,
) {
    var showCustom by remember { mutableStateOf(false) }
    val isPreset = value in presets

    FlowRow(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        presets.forEach { preset ->
            Chip(
                text = "$preset",
                selected = value == preset,
                onClick = { onChange(preset) }
            )
        }
        Chip(
            text = if (isPreset) "自定义" else "$value",
            selected = !isPreset,
            onClick = { showCustom = true }
        )
    }

    if (showCustom) {
        CustomNumberDialog(
            title = "自定义数值",
            initial = value.toString(),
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

/** 限速档位，值以 MB/s 展示，内部存字节。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedChips(
    value: Long,
    onChange: (Long) -> Unit,
) {
    var showCustom by remember { mutableStateOf(false) }
    val presetsMb = EngineConfig.SPEED_PRESETS_MB
    val valueMb = value / MB
    val isPreset = value <= 0L || valueMb * MB == value && valueMb.toInt() in presetsMb

    FlowRow(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        presetsMb.forEach { mb ->
            Chip(
                text = if (mb == 0) "不限" else "$mb MB",
                selected = (mb == 0 && value <= 0L) || (mb > 0 && value == mb.toLong() * MB),
                onClick = { onChange(mb.toLong() * MB) }
            )
        }
        Chip(
            text = if (isPreset) "自定义" else "$valueMb MB",
            selected = !isPreset && value > 0L,
            onClick = { showCustom = true }
        )
    }

    if (showCustom) {
        CustomNumberDialog(
            title = "自定义限速",
            initial = if (valueMb > 0) valueMb.toString() else "",
            hint = "单位 MB/s，范围 1 – ${EngineConfig.MAX_SPEED_MB}",
            maxDigits = 4,
            validate = { it in 1..EngineConfig.MAX_SPEED_MB },
            onDismiss = { showCustom = false },
            onConfirm = { mb ->
                onChange(mb.toLong() * MB)
                showCustom = false
            }
        )
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Accent else Color(0xFFF1F3F6))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            color = if (selected) Color.White else TextMain,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun CustomNumberDialog(
    title: String,
    initial: String,
    hint: String,
    maxDigits: Int,
    validate: (Int) -> Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val parsed = text.toIntOrNull()
    val valid = parsed != null && validate(parsed)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        title = { Text(title, fontSize = 17.sp, color = TextMain) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        text = input.filter { it.isDigit() }.take(maxDigits)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = text.isNotEmpty() && !valid,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = hint,
                    fontSize = 11.sp,
                    color = if (text.isNotEmpty() && !valid) Danger else TextSub
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (parsed != null) onConfirm(parsed) },
                enabled = valid
            ) {
                Text("确定", fontSize = 13.sp, color = if (valid) Accent else TextSub)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", fontSize = 13.sp, color = TextSub)
            }
        }
    )
}
