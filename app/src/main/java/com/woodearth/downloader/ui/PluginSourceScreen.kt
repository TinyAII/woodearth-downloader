package com.woodearth.downloader.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.plugin.PluginManager
import com.woodearth.downloader.core.plugin.PluginPack
import com.woodearth.downloader.core.plugin.PluginSource
import kotlinx.coroutines.launch

/**
 * 官方插件源：拉清单、列出来、点了就装。
 *
 * 只做官方源——清单在 GitHub 上，改清单用户立刻能看到，不用发版。
 * 第三方源先不开：插件能读网盘 cookie，来源不明的包不能随手让人装。
 */
@Composable
fun PluginSourceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed by PluginManager.plugins.collectAsStateWithLifecycle()

    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<PluginSource.Entry>>(emptyList()) }
    var fromCache by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var countsLoaded by remember { mutableStateOf(false) }
    // 带界面/带能力的插件先弹确认，纯数据插件不弹
    var pending by remember { mutableStateOf<PluginPack.Package?>(null) }

    fun load() {
        // 先拿上次的清单秒开：网络好的时候用户几乎看不到等待，
        // 网络差的时候也不至于对着一片空白转圈。刷新在后台继续做。
        if (entries.isEmpty()) {
            PluginSource.cached(context)?.let { cachedEntries ->
                entries = cachedEntries
                fromCache = true
                loading = false
            }
        }
        loading = entries.isEmpty()
        error = null
        scope.launch {
            PluginSource.fetch(context)
                .onSuccess { snap ->
                    entries = snap.entries
                    fromCache = snap.fromCache
                    loading = false
                    // 数字是附加信息，晚一点到没关系；拿不到就用清单里的快照值
                    val counts = PluginSource.downloadCounts()
                    if (counts.isNotEmpty()) {
                        countsLoaded = true
                        entries = entries.map { e ->
                            val n = counts[fileNameOf(e.url)]
                            if (n == null) e else e.copy(downloads = n)
                        }
                    }
                }
                .onFailure {
                    // 已经有缓存撑着就不弹错误，只在状态行写「离线」
                    if (entries.isEmpty()) error = it.message ?: "加载失败"
                    else fromCache = true
                    loading = false
                }
        }
    }

    fun doInstall(entry: PluginSource.Entry) {
        busyId = entry.id
        scope.launch {
            PluginSource.download(context, entry)
                .onSuccess { pack ->
                    if (PluginSource.needsConfirm(pack)) {
                        // 权限摊开给用户看，装不装他自己定
                        pending = pack
                    } else {
                        PluginSource.installPack(pack)
                            .onSuccess {
                                Toast.makeText(context, "已安装 " + it.name, Toast.LENGTH_SHORT).show()
                            }
                            .onFailure {
                                Toast.makeText(context, it.message ?: "安装失败", Toast.LENGTH_LONG).show()
                            }
                    }
                }
                .onFailure {
                    Toast.makeText(context, it.message ?: "下载失败", Toast.LENGTH_LONG).show()
                }
            busyId = null
        }
    }

    LaunchedEffect(Unit) { load() }



    SettingsPage("插件源", onBack) {
        // 状态行：来源 + 刷新
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.page),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when {
                    fromCache -> "离线 · 显示上次的列表"
                    else -> "官方源 · 装之前会校验文件指纹"
                },
                fontSize = 11.sp,
                color = if (fromCache) Warn else TextSub,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (loading) "加载中…" else "刷新",
                fontSize = 12.sp,
                color = if (loading) TextSub else Accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !loading) { load() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        Spacer(Modifier.height(6.dp))
        SettingsRule()

        when {
            loading && entries.isEmpty() -> {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = Accent,
                        strokeWidth = 2.dp
                    )
                }
            }

            error != null && entries.isEmpty() -> {
                Column(Modifier.padding(horizontal = Space.page, vertical = 40.dp)) {
                    Text(error.orEmpty(), fontSize = 13.sp, color = Danger)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "重试",
                        fontSize = 13.sp,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { load() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            entries.isEmpty() -> {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("源里还没有插件", fontSize = 13.sp, color = TextSub)
                }
            }

            else -> {
                entries.forEach { entry ->
                    val version = installed.firstOrNull { it.id == entry.id }?.version?.toString()
                    val hasNew = version != null && PluginSource.compareVersion(entry.version, version) > 0
                    SourceRow(
                        entry = entry,
                        installedVersion = version,
                        hasUpdate = hasNew,
                        showCounts = countsLoaded,
                        busy = busyId == entry.id,
                        onInstall = { doInstall(entry) }
                    )
                    SettingsRule()
                }
            }
        }

        Spacer(Modifier.height(Space.group))
    }

    pending?.let { pack ->
        PluginPermissionDialog(
            pack = pack,
            onCancel = { pending = null },
            onConfirm = {
                pending = null
                PluginSource.installPack(pack)
                    .onSuccess { Toast.makeText(context, "已安装 ${it.name}", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, it.message ?: "安装失败", Toast.LENGTH_LONG).show() }
            }
        )
    }
}

/** 取地址最后一段当文件名，用它去对 release 里的 asset。 */
private fun fileNameOf(url: String): String =
    url.substringBefore('?').trimEnd('/').substringAfterLast('/')

private fun formatDownloads(n: Int): String = when {
    n >= 10_000 -> (n / 1000).toString() + "k"
    n >= 1_000 -> String.format("%.1fk", n / 1000.0)
    else -> n.toString()
}

@Composable
private fun SourceRow(
    entry: PluginSource.Entry,
    installedVersion: String?,
    hasUpdate: Boolean,
    showCounts: Boolean,
    busy: Boolean,
    onInstall: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.page, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 没有下载图标就先拿首字顶着，保证列表有视觉锚点
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Accent.copy(alpha = 0.09f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = entry.name.take(1),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = Accent
            )
        }
        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entry.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (entry.version.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text("v${entry.version}", fontSize = 10.sp, color = TextSub)
                }
                if (showCounts) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "· " + if (entry.downloads > 0) {
                            formatDownloads(entry.downloads) + " 次下载"
                        } else {
                            "新上架"
                        },
                        fontSize = 10.sp,
                        color = TextSub.copy(alpha = 0.85f)
                    )
                }
            }
            if (entry.desc.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = entry.desc,
                    fontSize = 11.sp,
                    color = TextSub,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 15.sp
                )
            }
            if (entry.author.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(entry.author, fontSize = 10.sp, color = TextSub.copy(alpha = 0.75f))
            }
        }

        Spacer(Modifier.width(10.dp))

        val (label, color, enabled) = when {
            busy -> Triple("安装中", TextSub, false)
            installedVersion == null -> Triple("安装", Accent, true)
            hasUpdate -> Triple("更新", Warn, true)
            else -> Triple("已安装", Done, false)
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(9.dp))
                .background(color.copy(alpha = if (enabled) 1f else 0.10f))
                .then(if (enabled) Modifier.clickable(onClick = onInstall) else Modifier)
                .padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) Color.White else color
            )
        }
    }
}
