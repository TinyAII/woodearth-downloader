package com.woodearth.downloader.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = TextSub,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp)
    )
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
        "bin", "iso", "img" -> Color(0xFF6B7280)
        else -> Color(0xFF6B7280)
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

/** 设置页的分组卡片：一个标题 + 若干行。 */
@Composable
fun SettingGroup(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) SectionTitle(title)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardBg)
                .padding(vertical = 4.dp),
            content = content
        )
    }
}

/** 设置页的一行：左侧标题与说明，右侧可选控件。 */
@Composable
fun SettingRow(
    title: String,
    desc: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, color = TextMain)
                if (desc != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(desc, fontSize = 11.sp, color = TextSub)
                }
            }
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun EmptyHint(glyph: String, title: String, desc: String) {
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
            Text(glyph, fontSize = 26.sp, color = Accent, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(18.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextMain)
        Spacer(Modifier.height(6.dp))
        Text(desc, fontSize = 12.sp, color = TextSub)
    }
}

/** 横向选择项。设置页和插件配置共用同一种外观。 */
@Composable
fun SelectChip(text: String, selected: Boolean, onClick: () -> Unit) {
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
