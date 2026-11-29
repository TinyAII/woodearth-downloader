package com.woodearth.downloader.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginManager
import com.woodearth.downloader.core.plugin.PluginSessionStore
import kotlinx.coroutines.launch

/**
 * 插件的登录入口：状态 + 登录/重新登录 + 退出登录。
 *
 * 网页登录和表单登录都在**这里**打开（全屏 Dialog / 对话框），
 * 所以插件页和详情页都能直接用，不需要「跳到别的页面去登录」。
 */
@Composable
fun PluginLoginSection(plugin: Plugin) {
    val login = plugin.login ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val version by PluginSessionStore.version.collectAsStateWithLifecycle()
    val stored = remember(plugin.id, version) { PluginManager.session(plugin.id) }
    val loggedIn = stored != null

    var showWeb by remember { mutableStateOf(false) }
    var showForm by remember { mutableStateOf(false) }
    var values by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = if (loggedIn) "已登录" else "未登录",
                fontSize = 13.5.sp,
                color = TextMain
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (loggedIn) {
                    val t = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                        .format(java.util.Date(stored?.savedAt ?: 0L))
                    "保存于 $t" + if (login.expiresHint > 0) " · 约 ${login.expiresHint} 天可能过期" else ""
                } else {
                    "这个站点要登录才能取到文件"
                },
                fontSize = 11.sp,
                color = TextSub
            )
        }
        Spacer(Modifier.width(10.dp))
        if (loggedIn) {
            Text(
                text = "退出",
                fontSize = 12.sp,
                color = TextSub,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { PluginManager.clearSession(plugin.id) }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
            Spacer(Modifier.width(4.dp))
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (loggedIn) CardBg else Accent)
                .clickable {
                    if (login.type == Plugin.Login.Type.WEB) {
                        showWeb = true
                    } else {
                        values = login.fields.associate { it.key to "" }
                        error = null
                        showForm = true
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

    // 网页登录：全屏盖住，登录完点「完成」收 cookie
    if (showWeb) {
        Dialog(
            onDismissRequest = { showWeb = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                LoginWebScreen(
                    pluginName = plugin.name,
                    login = login,
                    fresh = login.fresh,
                    userAgent = PluginManager.loginUserAgent(plugin),
                    onDone = { cookies ->
                        PluginManager.saveSession(plugin.id, cookies)
                        showWeb = false
                        Toast.makeText(context, "登录态已保存", Toast.LENGTH_SHORT).show()
                    },
                    onBack = { showWeb = false }
                )
            }
        }
    }

    // 表单登录：密码只用一次，不落盘
    if (showForm) {
        AlertDialog(
            onDismissRequest = { if (!busy) showForm = false },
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
                            value = values[field.key].orEmpty(),
                            onValueChange = { v ->
                                values = values + (field.key to v)
                                error = null
                            },
                            singleLine = true,
                            visualTransformation = if (field.secret) {
                                PasswordVisualTransformation()
                            } else {
                                VisualTransformation.None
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
                    Text("密码只用于这一次登录，不会保存。", fontSize = 11.sp, color = TextSub)
                    if (error != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(error.orEmpty(), fontSize = 11.sp, color = Danger)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            PluginManager.loginForm(plugin, values)
                                .onSuccess {
                                    showForm = false
                                    values = emptyMap()
                                    Toast.makeText(context, "登录成功", Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { error = it.message ?: "登录失败" }
                            busy = false
                        }
                    }
                ) {
                    Text(if (busy) "登录中…" else "登录", fontSize = 13.sp, color = Accent)
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showForm = false }) {
                    Text("取消", fontSize = 13.sp, color = TextSub)
                }
            }
        )
    }
}
