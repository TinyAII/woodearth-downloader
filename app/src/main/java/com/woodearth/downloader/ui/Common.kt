package com.woodearth.downloader.ui

import androidx.compose.foundation.background
import com.woodearth.downloader.core.DownloadTask
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.core.TaskStatus

/**
 * 页面顶栏。所有页面共用同一套垂直节奏，切换 tab 时标题不会跳。
 * [statusDot] 为 null 时不画状态点（设置页这类静态页不需要）。
 */
@Composable
fun PageHeader(
    title: String,
    subtitle: String? = null,
    statusDot: Color? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
                letterSpacing = (-0.6).sp
            )
            if (subtitle != null) {
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (statusDot != null) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(statusDot)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(text = subtitle, fontSize = 12.sp, color = TextSub)
                }
            }
        }
        actions()
    }
}

@Composable
fun StatusChip(status: TaskStatus) {
    val (label, color) = when (status) {
        TaskStatus.Running -> "下载中" to Accent
        TaskStatus.Queued -> "排队中" to TextSub
        TaskStatus.Paused -> "已暂停" to Warn
        TaskStatus.Done -> "已完成" to Done
        TaskStatus.Failed -> "失败" to Danger
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.11f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(label, fontSize = 10.sp, color = color, fontWeight = FontWeight.Medium)
    }
}

/** 文件类型色块：用扩展名当标识，比千篇一律的通用图标更容易扫读。 */
@Composable
fun FileTile(fileName: String) {
    val ext = fileName.substringAfterLast('.', "").uppercase()
    val color = when (ext.lowercase()) {
        "mp4", "mkv", "avi", "mov", "webm", "flv" -> Color(0xFF7C5CFF)
        "mp3", "flac", "wav", "m4a", "aac", "ogg" -> Color(0xFFF59E0B)
        "jpg", "jpeg", "png", "gif", "webp", "bmp" -> Color(0xFFEC4899)
        "zip", "rar", "7z", "tar", "gz", "xz" -> Color(0xFF2F6BFF)
        "pdf", "doc", "docx", "txt", "epub", "md" -> Color(0xFF0891B2)
        "apk" -> Color(0xFF12A150)
        "bin", "iso", "img" -> TextSub
        else -> TextSub
    }
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.13f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = ext.ifEmpty { "FILE" }.take(4),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = color,
            letterSpacing = 0.2.sp
        )
    }
}

@Composable
fun EmptyHint(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    desc: String,
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Accent.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Accent,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextMain)
        Spacer(Modifier.height(6.dp))
        Text(desc, fontSize = 12.sp, color = TextSub)
    }
}

/**
 * 分段进度条：一格一段，按已下载比例给蓝色深浅。
 * 列表页用 4dp 细条，详情页用 12dp，同一个组件两处共用。
 */
@Composable
fun SegmentBar(
    task: DownloadTask,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    // 颜色必须在组合上下文里先取好：Canvas 的绘制 lambda 是 DrawScope，
    // 那里读不了 @Composable getter。
    val trackColor = TrackColor
    val accentColor = Accent
    Canvas(modifier.fillMaxWidth().height(height)) {
        val segments = task.segments
        if (segments.isEmpty()) return@Canvas
        val n = segments.size
        // 段太多时间隙会把整条压成虚线，反而像坏了；超过 32 段就不留缝
        val gap = if (n >= 32) 0f else 1.5.dp.toPx()
        val slot = (size.width - gap * (n - 1)) / n
        segments.forEach { seg ->
            val x = seg.index * (slot + gap)
            drawRect(
                color = trackColor,
                topLeft = androidx.compose.ui.geometry.Offset(x, 0f),
                size = androidx.compose.ui.geometry.Size(slot, size.height)
            )
            val ratio = if (seg.length > 0) {
                (seg.downloaded.toFloat() / seg.length).coerceIn(0f, 1f)
            } else 0f
            if (ratio > 0f) {
                drawRect(
                    // 没下完的段淡一些，一眼能分出「完成的」和「正在下的」
                    color = accentColor.copy(alpha = 0.35f + 0.65f * ratio),
                    topLeft = androidx.compose.ui.geometry.Offset(x, 0f),
                    size = androidx.compose.ui.geometry.Size(slot * ratio, size.height)
                )
            }
        }
    }
}

/** 横向选择项。设置页和插件配置共用同一种外观。 */
@Composable
fun SelectChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Accent else TrackColor)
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

/** 数字输入弹窗，设置页和新建下载共用。 */
@Composable
fun NumberDialog(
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
