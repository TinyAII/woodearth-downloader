package com.woodearth.downloader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置页的三种间距，全站只认这三个数。
 *
 * 之前每个设置项自己写 padding，改一处要翻十处，间距永远对不齐。
 */
internal object Space {
    /** 页面左右留白 */
    val page = 20.dp

    /** 组与组之间 */
    val group = 26.dp

    /** 行内上下 */
    val row = 13.dp
}

internal val SettingsDivider: androidx.compose.ui.graphics.Color
    @androidx.compose.runtime.Composable get() = DividerColor

/** 子页骨架：返回箭头 + 标题 + 可滚动内容。 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = Space.page, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "返回",
                    tint = TextMain,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = title,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
                letterSpacing = (-0.8).sp
            )
        }

        Column(Modifier.padding(horizontal = Space.page)) {
            content()
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** 分组小标签。 */
@Composable
internal fun SettingsGroupLabel(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = TextSub,
        letterSpacing = 0.4.sp,
        modifier = Modifier.padding(top = Space.group, bottom = 8.dp)
    )
}

/** 组内的细线。 */
@Composable
internal fun SettingsRule() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(0.7.dp)
            .background(SettingsDivider)
    )
}

/** 首页的父项：标题 + 值摘要 + 箭头。 */
@Composable
internal fun SettingsNavRow(
    title: String,
    value: String? = null,
    desc: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick)
            .padding(vertical = Space.row),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = TextMain)
            if (desc != null) {
                Spacer(Modifier.height(3.dp))
                Text(desc, fontSize = 11.sp, color = TextSub, lineHeight = 16.sp)
            }
        }
        if (value != null) {
            Text(
                text = value,
                fontSize = 13.sp,
                color = TextSub,
                modifier = Modifier.padding(start = 10.dp)
            )
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = TextSub.copy(alpha = 0.55f),
            modifier = Modifier
                .padding(start = 4.dp)
                .size(18.dp)
        )
    }
}

/** 纯展示行：标题 + 值，不可点。 */
@Composable
internal fun SettingsValueRow(
    title: String,
    value: String,
    desc: String? = null,
    valueColor: Color? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Space.row),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = TextMain)
            if (desc != null) {
                Spacer(Modifier.height(3.dp))
                Text(desc, fontSize = 11.sp, color = TextSub, lineHeight = 16.sp)
            }
        }
        Text(
            text = value,
            fontSize = 13.sp,
            color = valueColor ?: TextSub,
            fontWeight = if (valueColor != null) FontWeight.Medium else FontWeight.Normal,
            modifier = Modifier.padding(start = 10.dp)
        )
    }
}

/** 开关行。 */
@Composable
internal fun SettingsSwitchRow(
    title: String,
    desc: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = TextMain)
            if (desc != null) {
                Spacer(Modifier.height(3.dp))
                Text(desc, fontSize = 11.sp, color = TextSub, lineHeight = 16.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = CardBg,
                checkedTrackColor = Accent,
                uncheckedThumbColor = CardBg,
                uncheckedTrackColor = TrackColor,
                uncheckedBorderColor = Color(0x00000000)
            )
        )
    }
}

/** 说明文字。 */
@Composable
internal fun SettingsNote(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = TextSub,
        lineHeight = 17.sp,
        modifier = Modifier.padding(top = 6.dp, bottom = Space.row)
    )
}

/** 只有标题和说明。右侧的值由 chips 自己表达，不再重复一遍。 */
@Composable
internal fun SettingsTitle(title: String, desc: String? = null) {
    Column(Modifier.padding(top = 4.dp)) {
        Text(title, fontSize = 15.sp, color = TextMain)
        if (desc != null) {
            Spacer(Modifier.height(3.dp))
            Text(desc, fontSize = 11.sp, color = TextSub, lineHeight = 16.sp)
        }
    }
}

/** 选项行（分片数/连接数这类）。 */
@Composable
internal fun SettingsTitleWithValue(title: String, value: String, desc: String? = null) {
    Column(Modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 15.sp, color = TextMain, modifier = Modifier.weight(1f))
            Text(value, fontSize = 13.sp, color = Accent, fontWeight = FontWeight.Medium)
        }
        if (desc != null) {
            Spacer(Modifier.height(3.dp))
            Text(desc, fontSize = 11.sp, color = TextSub, lineHeight = 16.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsChips(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.padding(top = 8.dp, bottom = Space.row),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        content()
    }
}

/** 圆角选项片。选中是浅蓝底 + 蓝字，不靠纯色块压人。 */
@Composable
internal fun SettingsChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Accent.copy(alpha = 0.10f) else TrackColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (selected) Accent else TextSub,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
        )
    }
}

/** 按压时轻微压暗，苹果那种"有反馈但很轻"的手感。 */
@Composable
internal fun Modifier.pressable(onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    return this
        .background(if (pressed) Color(0x0A000000) else Color.Transparent)
        .clickable(interactionSource = interaction, indication = null, onClick = onClick)
}
