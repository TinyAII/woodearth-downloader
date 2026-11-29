package com.woodearth.downloader.ui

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskOptions
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginEngine
import com.woodearth.downloader.core.plugin.PluginManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 插件的操作页面：填链接（和提取码）→ 解析 → 勾文件 → 推送下载。
 *
 * 页面完全由 [Plugin.Page] 描述：没声明就用 [Plugin.Page.DEFAULT]（一个链接框）。
 * 解析逻辑仍然在插件规则里，这里只负责把填的值喂进去、把结果摆出来。
 */
@Composable
fun PluginPageScreen(
    plugin: Plugin,
    /** 独立打开时传返回；嵌在工作台里传 null，顶栏由工作台自己画。 */
    onBack: (() -> Unit)? = null,
    onDetail: (() -> Unit)? = null,
) {
    val page = plugin.page ?: Plugin.Page.DEFAULT
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var values by remember(plugin.id, page) {
        mutableStateOf(page.inputs.associate { it.key to it.default })
    }
    var resolving by remember { mutableStateOf(false) }
    var pushing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<List<PluginEngine.ResolvedFile>>(emptyList()) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var parsed by remember { mutableStateOf(false) }

    val linkKey = page.inputs.firstOrNull { it.type == Plugin.Page.InputType.URL }?.key ?: "link"
    val link = values[linkKey].orEmpty().trim()
    val needLogin = plugin.login != null && PluginManager.session(plugin.id) == null

    /** 推送一批：逐条建任务，会话头（Cookie / Referer / UA）一起带上。 */
    fun startPush(list: List<PluginEngine.ResolvedFile>) {
        if (list.isEmpty() || pushing) return
        pushing = true
        scope.launch {
            try {
                list.forEach { file ->
                    TaskManager.add(
                        url = file.url,
                        options = TaskOptions(
                            fileName = file.name,
                            cookie = file.headers["Cookie"].orEmpty(),
                            referer = file.headers["Referer"].orEmpty(),
                            extraHeaders = file.headers["User-Agent"]
                                ?.let { mapOf("User-Agent" to it) }
                                ?: emptyMap(),
                        ),
                        usePlugin = false,
                    )
                }
                Toast.makeText(context, "已推送 ${list.size} 个到下载列表", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "推送失败：${e.message ?: "未知错误"}"
            } finally {
                pushing = false
            }
        }
    }

    fun resolve() {
        if (resolving) return
        val missing = page.inputs.firstOrNull { it.required && values[it.key].orEmpty().isBlank() }
        if (missing != null) {
            error = "请填写${missing.label}"
            return
        }
        if (!link.startsWith("http://", true) && !link.startsWith("https://", true)) {
            error = "链接要以 http:// 或 https:// 开头"
            return
        }
        error = null
        resolving = true
        scope.launch {
            try {
                val extra = values.filterKeys { it != linkKey }
                val found = PluginManager.resolveAll(link, extra)
                files = found
                chosen = found.map { it.url }.toSet()
                parsed = true
                if (found.isEmpty()) error = "没解析出文件：可能链接不对，或者需要登录"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "解析失败"
            } finally {
                resolving = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏只在独立打开时画；嵌在工作台里用工作台那条
        if (onBack != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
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
                        imageVector = Icons.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = TextMain,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = page.title.ifBlank { plugin.name },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (onDetail != null) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onDetail() }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text("详情", fontSize = 12.sp, color = TextSub)
                    }
                }
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            if (needLogin) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Accent.copy(alpha = 0.06f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "这个站点需要登录才能取到文件",
                        fontSize = 11.5.sp,
                        color = TextSub,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "去登录",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent,
                        modifier = Modifier
                            .clickable(enabled = onDetail != null) { onDetail?.invoke() }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            page.inputs.forEach { input ->
                Text(
                    text = input.label,
                    fontSize = 12.sp,
                    color = TextSub,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                TextField(
                    value = values[input.key].orEmpty(),
                    onValueChange = { v ->
                        values = values + (input.key to v)
                        error = null
                    },
                    placeholder = {
                        if (input.placeholder.isNotBlank()) {
                            Text(input.placeholder, fontSize = 13.sp, color = TextSub.copy(alpha = 0.7f))
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 14.sp, color = TextMain),
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (input.type == Plugin.Page.InputType.URL) {
                            KeyboardType.Uri
                        } else {
                            KeyboardType.Text
                        }
                    ),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = CardBg,
                        unfocusedContainerColor = CardBg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = Accent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                )
            }

            if (error != null) {
                Text(
                    text = error.orEmpty(),
                    fontSize = 12.sp,
                    color = Danger,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }

            Button(
                onClick = { resolve() },
                enabled = !resolving,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Accent,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
            ) {
                if (resolving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Text(page.actionLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (files.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = page.resultTitle.replace("\$count", files.size.toString()),
                        fontSize = 12.sp,
                        color = TextSub,
                        modifier = Modifier.weight(1f)
                    )
                    if (page.multiple) {
                        val all = chosen.size == files.size
                        Text(
                            text = if (all) "取消全选" else "全选",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    chosen = if (all) emptySet() else files.map { it.url }.toSet()
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))

                files.forEach { file ->
                    val checked = file.url in chosen
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CardBg)
                            .clickable {
                                if (!page.multiple) return@clickable
                                chosen = if (checked) chosen - file.url else chosen + file.url
                            }
                            .padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (page.multiple) {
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
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = file.name.ifBlank { "未命名文件" },
                                fontSize = 13.sp,
                                color = TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val size = file.size ?: 0L
                            if (page.showSize && size > 0) {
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

                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (page.multiple) {
                        Button(
                            onClick = { startPush(files.filter { it.url in chosen }) },
                            enabled = chosen.isNotEmpty() && !pushing,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Accent,
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFFE6E9EF),
                                disabledContentColor = Color(0xFFA4ABB8)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Text(
                                text = if (chosen.isEmpty()) page.pushLabel
                                else "${page.pushLabel} ${chosen.size} 个",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Button(
                            onClick = { startPush(files) },
                            enabled = !pushing,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CardBg,
                                contentColor = TextMain
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Text(page.pushAllLabel, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    } else {
                        Button(
                            onClick = { startPush(files) },
                            enabled = !pushing,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Accent,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        ) {
                            Text("推送下载", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (!parsed) {
                Spacer(Modifier.height(22.dp))
                Text(
                    text = "把分享链接粘上来，点「${page.actionLabel}」，这里会列出里面的文件。",
                    fontSize = 11.5.sp,
                    color = TextSub,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Start
                )
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}
