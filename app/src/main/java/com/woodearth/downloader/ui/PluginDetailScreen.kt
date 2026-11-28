package com.woodearth.downloader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginManager

/**
 * 插件详情：把规则摊开给用户看。
 *
 * 插件是纯数据，所以这里不做「编辑器」——想看明白就去读规则，
 * 想改就导出、改完重新导入。少一个编辑器，少一堆坑。
 */
@Composable
fun PluginDetailScreen(
    plugin: Plugin,
    onBack: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onOpenWeb: (() -> Unit)? = null,
) {
    val context = LocalContext.current

    fun export() {
        val text = PluginManager.export(plugin.id) ?: return
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("plugin", text))
        Toast.makeText(context, "插件 JSON 已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏：返回 + 标题
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Text("←", fontSize = 19.sp, color = TextMain)
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = "插件详情",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextMain
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(12.dp))

            // 概要卡
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardBg)
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Accent.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("⌘", fontSize = 18.sp, color = Accent, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = plugin.name,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextMain
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "v${plugin.version} · " + if (plugin.type == Plugin.Type.WEB) {
                                "网页型"
                            } else {
                                "${plugin.steps.size} 步解析"
                            },
                            fontSize = 11.sp,
                            color = TextSub
                        )
                    }
                    Switch(
                        checked = plugin.enabled,
                        onCheckedChange = onToggle,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = CardBg,
                            checkedTrackColor = Accent,
                            uncheckedThumbColor = CardBg,
                            uncheckedTrackColor = Color(0xFFD5DAE2),
                            uncheckedBorderColor = Color(0x00000000)
                        )
                    )
                }

                if (plugin.description.isNotBlank()) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = plugin.description,
                        fontSize = 12.sp,
                        color = TextSub,
                        lineHeight = 18.sp
                    )
                }

                Spacer(Modifier.height(14.dp))
                Text("插件 ID", fontSize = 11.sp, color = TextSub)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = plugin.id,
                    fontSize = 11.sp,
                    color = TextMain,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(16.dp))

            if (plugin.config.isNotEmpty()) {
                PluginConfigSection(plugin)
                Spacer(Modifier.height(16.dp))
            }

            if (plugin.type == Plugin.Type.WEB) {
                // 网页型：展示网址 + 打开入口
                SectionTitle("网页地址")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardBg)
                        .padding(14.dp)
                ) {
                    Text(
                        text = plugin.webUrl.orEmpty(),
                        fontSize = 11.sp,
                        color = TextMain,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "打开后可以直接在网页里操作，网页触发的下载会自动接管到下载器。",
                        fontSize = 11.sp,
                        color = TextSub,
                        lineHeight = 16.sp
                    )
                }

                Spacer(Modifier.height(12.dp))

                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Accent)
                        .clickable { onOpenWeb?.invoke() }
                        .padding(vertical = 15.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "打开网页",
                        fontSize = 14.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                // 规则型：展示匹配规则与解析步骤
                SectionTitle("匹配规则")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardBg)
                        .padding(14.dp)
                ) {
                    Text(
                        text = plugin.match,
                        fontSize = 11.sp,
                        color = TextMain,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 17.sp
                    )
                }

                Spacer(Modifier.height(16.dp))

                SectionTitle("解析步骤")
                plugin.steps.forEachIndexed { index, step ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(CardBg)
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Accent.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "${index + 1}",
                                    fontSize = 10.sp,
                                    color = Accent,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = step.method,
                                fontSize = 10.sp,
                                color = Accent,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = step.url,
                            fontSize = 11.sp,
                            color = TextMain,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 17.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "提取 · ${step.extract.kind.name.lowercase()}" +
                                if (step.extract.pattern.isNotBlank()) " · ${step.extract.pattern}" else "",
                            fontSize = 10.sp,
                            color = TextSub,
                            fontFamily = FontFamily.Monospace
                        )
                        if (step.headers.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = step.headers.entries.joinToString(" · ") { "${it.key}: ${it.value}" },
                                fontSize = 10.sp,
                                color = TextSub,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }

            Spacer(Modifier.height(8.dp))

            // 操作
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardBg)
                        .clickable { export() }
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("导出 JSON", fontSize = 13.sp, color = Accent, fontWeight = FontWeight.Medium)
                }
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardBg)
                        .clickable { onDelete() }
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("删除插件", fontSize = 13.sp, color = Danger, fontWeight = FontWeight.Medium)
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = "插件只做两件事：匹配链接、按规则发请求取真实地址。它不执行任何代码。",
                fontSize = 11.sp,
                color = TextSub,
                lineHeight = 17.sp
            )

            Spacer(Modifier.height(32.dp))
        }
    }
}

/**
 * 插件自己的配置。改完立刻落盘，网页型插件下次打开就生效。
 * 只渲染 switch / select；text 类型展示当前值，不提供编辑（没有真实需求前不写输入框）。
 */
@Composable
private fun PluginConfigSection(plugin: Plugin) {
    var values by remember(plugin.id) {
        mutableStateOf(PluginManager.loadConfig(plugin))
    }

    fun update(key: String, value: String) {
        values = values + (key to value)
        PluginManager.saveConfig(plugin.id, values)
    }

    SectionTitle("插件设置")
    SettingGroup {
        plugin.config.forEach { field ->
            when (field.type) {
                Plugin.ConfigField.FieldType.SWITCH -> {
                    val on = values[field.key]?.equals("true", ignoreCase = true) == true
                    SettingRow(
                        title = field.label,
                        desc = field.desc.takeIf { it.isNotBlank() },
                        trailing = {
                            Switch(
                                checked = on,
                                onCheckedChange = { update(field.key, it.toString()) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = CardBg,
                                    checkedTrackColor = Accent,
                                    uncheckedThumbColor = CardBg,
                                    uncheckedTrackColor = Color(0xFFD5DAE2),
                                    uncheckedBorderColor = Color(0x00000000)
                                )
                            )
                        }
                    )
                }

                Plugin.ConfigField.FieldType.SELECT -> {
                    val current = values[field.key] ?: field.default
                    val label = field.options.firstOrNull { it.value == current }?.label ?: current
                    SettingRow(
                        title = field.label,
                        desc = field.desc.takeIf { it.isNotBlank() },
                        trailing = {
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = Accent
                            )
                        }
                    )
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        field.options.forEach { option ->
                            SelectChip(
                                text = option.label,
                                selected = option.value == current,
                                onClick = { update(field.key, option.value) }
                            )
                        }
                    }
                }

                Plugin.ConfigField.FieldType.TEXT -> {
                    SettingRow(
                        title = field.label,
                        desc = field.desc.takeIf { it.isNotBlank() },
                        trailing = {
                            Text(
                                text = values[field.key] ?: field.default,
                                fontSize = 12.sp,
                                color = TextSub,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    )
                }
            }
        }
    }
}
