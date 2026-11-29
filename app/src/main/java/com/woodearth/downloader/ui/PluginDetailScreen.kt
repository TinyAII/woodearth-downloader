package com.woodearth.downloader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginManager
import com.woodearth.downloader.core.plugin.PluginSessionStore
import com.woodearth.downloader.core.plugin.UserAgents
import com.woodearth.downloader.core.plugin.PluginPack
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 行分隔线。全站同一个色值。 */
private val DetailLine = Color(0xFFE1E5EC)

/**
 * 插件详情。
 *
 * 插件是纯数据，所以这里不做「编辑器」——想看明白就去读规则，
 * 想改就导出、改完重新导入。少一个编辑器，少一堆坑。
 *
 * 视觉和任务详情页对齐：返回栏 + 扁平信息行 + 细线分隔，不用卡片。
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
    val web = plugin.type == Plugin.Type.WEB
    val scope = rememberCoroutineScope()

    // 登录：网页登录整屏接管，表单登录用对话框
    var showLoginWeb by remember { mutableStateOf(false) }
    var showLoginForm by remember { mutableStateOf(false) }
    var loginValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loginBusy by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<String?>(null) }

    fun copyJson() {
        val text = PluginManager.export(plugin.id) ?: return
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("plugin", text))
        Toast.makeText(context, "插件 JSON 已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }

    // 导出成插件包：系统「保存到」选目录，落一个 .wdplugin
    val exportPack = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PluginPack.MIME)
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法写入这个位置")
                    out.use {
                        PluginPack.write(
                            out = it,
                            plugin = plugin,
                            icon = PluginManager.iconBytes(plugin.id),
                            readme = null,
                        )
                    }
                }
            }
            Toast.makeText(
                context,
                if (result.isSuccess) "插件包已导出"
                else "导出失败：${result.exceptionOrNull()?.message ?: "未知错误"}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // 网页登录：整屏接管，登录完成后从 WebView 收 cookie 落盘
    val login = plugin.login
    if (showLoginWeb && login != null) {
        LoginWebScreen(
            pluginName = plugin.name,
            login = login,
            userAgent = PluginManager.loginUserAgent(plugin),
            onDone = { cookies ->
                PluginManager.saveSession(plugin.id, cookies)
                showLoginWeb = false
                Toast.makeText(context, "登录态已保存", Toast.LENGTH_SHORT).show()
            },
            onBack = { showLoginWeb = false }
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        // 返回栏
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(CardBg)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronLeft,
                    contentDescription = "返回",
                    tint = TextMain,
                    modifier = Modifier.size(24.dp)
                )
            }
            Text(
                text = "插件详情",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextMain,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.size(38.dp))
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(10.dp))

            // ---- 概要：图标 + 名称 + 类型版本
            Row(verticalAlignment = Alignment.CenterVertically) {
                PluginIcon(plugin = plugin, size = 44.dp, corner = 14.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = plugin.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextMain,
                        letterSpacing = (-0.3).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (web) "网页型 · v${plugin.version}" else "${plugin.steps.size} 步解析 · v${plugin.version}",
                        fontSize = 11.sp,
                        color = TextSub
                    )
                }
            }

            if (plugin.description.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = plugin.description,
                    fontSize = 12.sp,
                    color = TextSub,
                    lineHeight = 18.sp
                )
            }

            Spacer(Modifier.height(16.dp))

            // ---- 启用开关 + ID
            Line()
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启用", fontSize = 14.sp, color = TextMain)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (web) "关闭后工作台不再列出这个网页" else "关闭后这类链接按普通直链处理",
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
            Line()

            InfoLine("插件 ID", plugin.id, mono = true)

            // ---- 登录态（只有声明了 login 的插件才有）
            plugin.login?.let { login ->
                val version by PluginSessionStore.version.collectAsStateWithLifecycle()
                val stored = remember(plugin.id, version) { PluginManager.session(plugin.id) }
                val loggedIn = stored != null
                SectionLabel("登录")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (loggedIn) "已登录" else "未登录",
                            fontSize = 14.sp,
                            color = TextMain
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = if (loggedIn) {
                                val t = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                                    .format(java.util.Date(stored?.savedAt ?: 0L))
                                "保存于 $t" + if (login.expiresHint > 0) " · 约 ${login.expiresHint} 天可能过期" else ""
                            } else {
                                "这个站点的分享页要登录才能取到直链"
                            },
                            fontSize = 11.sp,
                            color = TextSub
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (loggedIn) CardBg else Accent)
                            .clickable {
                                if (login.type == Plugin.Login.Type.WEB) {
                                    showLoginWeb = true
                                } else {
                                    loginValues = login.fields.associate { it.key to "" }
                                    loginError = null
                                    showLoginForm = true
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (loggedIn) "重新登录" else "登录",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (loggedIn) TextMain else Color.White
                        )
                    }
                }
                if (loggedIn) {
                    Text(
                        text = "退出登录",
                        fontSize = 12.sp,
                        color = Danger,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { PluginManager.clearSession(plugin.id) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .padding(bottom = 6.dp)
                    )
                }
                InfoLine(
                    "User-Agent",
                    UserAgents.label(login.ua ?: plugin.ua)
                )
                Line()
            }

            // ---- 插件自己的配置
            if (plugin.config.isNotEmpty()) {
                SectionLabel("插件设置")
                PluginConfigSection(plugin)
            }

            // ---- 网页型 / 规则型
            if (web) {
                SectionLabel("网页地址")
                Text(
                    text = plugin.webUrl.orEmpty(),
                    fontSize = 11.sp,
                    color = TextMain,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Line()
                Text(
                    text = "打开后可以直接在网页里操作，网页触发的下载会自动接管到下载器。",
                    fontSize = 11.sp,
                    color = TextSub,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                Line()

                Spacer(Modifier.height(14.dp))

                PillButton(
                    text = "打开网页",
                    icon = Icons.Rounded.OpenInNew,
                    onClick = { onOpenWeb?.invoke() },
                    primary = true
                )
            } else {
                SectionLabel("匹配规则")
                Text(
                    text = plugin.match,
                    fontSize = 11.sp,
                    color = TextMain,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                SectionLabel("解析步骤", trailing = "${plugin.steps.size} 步")
                plugin.steps.forEachIndexed { index, step ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 11.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Accent.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${index + 1}",
                                fontSize = 9.sp,
                                color = Accent,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (step.loop != null) "循环" else step.method,
                                fontSize = 10.sp,
                                color = Accent,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.3.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = step.url.ifBlank {
                                    "遍历 \$${step.loop?.over.orEmpty()} 里每个文件"
                                },
                                fontSize = 11.sp,
                                color = TextMain,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 17.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            step.extract?.let { rule ->
                                Text(
                                    text = "提取 · ${rule.kind.name.lowercase()}" +
                                        if (rule.pattern.isNotBlank()) " · ${rule.pattern}" else "" +
                                        if (rule.all) " · 全部" else "",
                                    fontSize = 10.sp,
                                    color = TextSub,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 15.sp
                                )
                            }
                            if (step.save != null) {
                                Text(
                                    text = "存入变量 \$${step.save}" +
                                        if (step.loop != null) " · ${step.loop.steps.size} 个子步骤" else "",
                                    fontSize = 10.sp,
                                    color = TextSub,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 15.sp
                                )
                            }
                            if (step.headers.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = step.headers.entries.joinToString(" · ") { "${it.key}: ${it.value}" },
                                    fontSize = 10.sp,
                                    color = TextSub,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 15.sp
                                )
                            }
                        }
                    }
                    Line()
                }
            }

            Spacer(Modifier.height(16.dp))

            // ---- 操作
            PillButton(
                text = "导出插件包",
                icon = Icons.Rounded.IosShare,
                primary = true,
                onClick = {
                    exportPack.launch("${plugin.id}-v${plugin.version}${PluginPack.EXT}")
                }
            )
            Spacer(Modifier.height(10.dp))
            PillButton(
                text = "复制 JSON",
                icon = Icons.Rounded.ContentCopy,
                onClick = { copyJson() }
            )
            Spacer(Modifier.height(10.dp))
            PillButton(
                text = "删除插件",
                icon = Icons.Rounded.DeleteOutline,
                tint = Danger,
                onClick = onDelete
            )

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

    // 表单登录：账号密码只在这次请求里用，密码不落盘
    if (showLoginForm && login != null) {
        AlertDialog(
            onDismissRequest = { if (!loginBusy) showLoginForm = false },
            containerColor = CardBg,
            title = {
                Text(
                    text = "登录 · ${plugin.name}",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextMain
                )
            },
            text = {
                Column {
                    login.fields.forEach { field ->
                        Text(field.label, fontSize = 12.sp, color = TextSub)
                        Spacer(Modifier.height(5.dp))
                        TextField(
                            value = loginValues[field.key].orEmpty(),
                            onValueChange = { v ->
                                loginValues = loginValues + (field.key to v)
                                loginError = null
                            },
                            singleLine = true,
                            visualTransformation = if (field.secret) {
                                androidx.compose.ui.text.input.PasswordVisualTransformation()
                            } else {
                                androidx.compose.ui.text.input.VisualTransformation.None
                            },
                            textStyle = TextStyle(fontSize = 14.sp, color = TextMain),
                            shape = RoundedCornerShape(12.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.White,
                                unfocusedContainerColor = Color.White,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                cursorColor = Accent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Text(
                        text = "密码只用于这一次登录，不会保存。",
                        fontSize = 11.sp,
                        color = TextSub
                    )
                    if (loginError != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(loginError.orEmpty(), fontSize = 11.sp, color = Danger)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !loginBusy,
                    onClick = {
                        loginBusy = true
                        loginError = null
                        scope.launch {
                            PluginManager.loginForm(plugin, loginValues)
                                .onSuccess {
                                    showLoginForm = false
                                    loginValues = emptyMap()
                                    Toast.makeText(context, "登录成功", Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { loginError = it.message ?: "登录失败" }
                            loginBusy = false
                        }
                    }
                ) {
                    Text(
                        text = if (loginBusy) "登录中…" else "登录",
                        fontSize = 13.sp,
                        color = Accent
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !loginBusy,
                    onClick = { showLoginForm = false }
                ) {
                    Text("取消", fontSize = 13.sp, color = TextSub)
                }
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
            .background(DetailLine)
    )
}

@Composable
private fun SectionLabel(text: String, trailing: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, fontSize = 12.sp, color = TextSub, modifier = Modifier.weight(1f))
        if (trailing != null) {
            Text(trailing, fontSize = 11.sp, color = TextSub.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String, mono: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(label, fontSize = 12.sp, color = TextSub, modifier = Modifier.width(76.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
            fontSize = 12.sp,
            color = TextMain,
            textAlign = TextAlign.Start,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f)
        )
    }
    Line()
}

/** 通栏按钮：白底、图标 + 文字居中，和任务详情页的「复制下载地址」一个模子。 */
@Composable
private fun PillButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color = TextMain,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (primary) Accent else CardBg)
            .clickable(onClick = onClick)
            .padding(vertical = 15.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (primary) Color.White else tint,
            modifier = Modifier.size(17.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 13.sp,
            color = if (primary) Color.White else tint,
            fontWeight = FontWeight.Medium
        )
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

    Line()

    plugin.config.forEach { field ->
        when (field.type) {
            Plugin.ConfigField.FieldType.SWITCH -> {
                val on = values[field.key]?.equals("true", ignoreCase = true) == true
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(field.label, fontSize = 14.sp, color = TextMain)
                        if (field.desc.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(field.desc, fontSize = 11.sp, color = TextSub)
                        }
                    }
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
                Line()
            }

            Plugin.ConfigField.FieldType.SELECT -> {
                val current = values[field.key] ?: field.default
                val label = field.options.firstOrNull { it.value == current }?.label ?: current
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(field.label, fontSize = 14.sp, color = TextMain)
                        if (field.desc.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(field.desc, fontSize = 11.sp, color = TextSub)
                        }
                    }
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent
                    )
                }
                Row(
                    modifier = Modifier.padding(bottom = 12.dp),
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
                Line()
            }

            Plugin.ConfigField.FieldType.TEXT -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(field.label, fontSize = 14.sp, color = TextMain)
                        if (field.desc.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(field.desc, fontSize = 11.sp, color = TextSub)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = values[field.key] ?: field.default,
                        fontSize = 12.sp,
                        color = TextSub,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Line()
            }
        }
    }
}
