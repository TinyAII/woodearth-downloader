package com.woodearth.downloader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.update.UpdateCenter
import com.woodearth.downloader.core.update.UpdateInstaller
import java.util.Locale

/**
 * 发现新版本时的弹窗。
 *
 * 「立即更新」= 自己下载安装包、校验完**直接拉起系统安装器**，
 * 不往下载列表里塞任务，也不发通知——更新是应用自己的事，
 * 混进用户的下载任务里只会让人困惑「我没下这个啊」。
 */
@Composable
fun UpdateDialog() {
    val context = LocalContext.current
    val info by UpdateCenter.info.collectAsStateWithLifecycle()
    val dismissed by UpdateCenter.dismissed.collectAsStateWithLifecycle()
    val current by rememberVersion()
    val state by UpdateInstaller.state.collectAsStateWithLifecycle()

    val target = info ?: return

    // 用户去系统设置开「安装未知应用」，或者从安装器取消回来，都要能自动接上。
    // 这个观察必须放在下面那个 return 之前：安装器在前台时弹窗不画，
    // 但它得继续挂着，否则用户取消安装回来就没人把状态拨回来了。
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, target) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                UpdateInstaller.onHostResume(context)
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    // 安装器已经顶上来了，别让弹窗盖在它后面晃
    if (state is UpdateInstaller.State.Installing) return
    if (dismissed && !target.force) return

    val downloading = state as? UpdateInstaller.State.Downloading
    val failed = state as? UpdateInstaller.State.Failed
    val needPermission = state is UpdateInstaller.State.NeedPermission
    // 强制更新时不许关：下载中也不给「稍后」，避免留下装了一半的状态
    val canDismiss = !target.force

    fun dismiss() {
        if (downloading != null) UpdateInstaller.cancel()
        if (canDismiss) UpdateCenter.dismiss()
    }

    AlertDialog(
        onDismissRequest = { dismiss() },
        containerColor = CardBg,
        title = {
            Text(
                text = if (target.force) "需要更新到 ${target.latestVersion}"
                else "发现新版本 ${target.latestVersion}",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextMain
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "当前版本 $current",
                    fontSize = 12.sp,
                    color = TextSub
                )
                if (target.publishTime.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "发布于 ${target.publishTime}",
                        fontSize = 12.sp,
                        color = TextSub
                    )
                }
                if (target.notes.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = target.notes,
                        fontSize = 13.sp,
                        color = TextMain,
                        lineHeight = 19.sp
                    )
                }

                if (downloading != null) {
                    Spacer(Modifier.height(16.dp))
                    DownloadProgress(downloading)
                }

                if (needPermission) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "需要先允许「安装未知应用」，下载完才能装上。",
                        fontSize = 12.sp,
                        color = Warn,
                        lineHeight = 18.sp
                    )
                }

                if (failed != null) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "更新失败：${failed.message}",
                        fontSize = 12.sp,
                        color = Danger,
                        lineHeight = 18.sp
                    )
                }

                if (target.force) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "这个版本是强制更新，需要升级后才能继续使用。",
                        fontSize = 12.sp,
                        color = Warn,
                        lineHeight = 18.sp
                    )
                }

                if (target.downloadUrl.isBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "服务端还没给出安装包地址，暂时无法下载。",
                        fontSize = 12.sp,
                        color = Danger,
                        lineHeight = 18.sp
                    )
                }
            }
        },
        confirmButton = {
            val label = when {
                downloading != null -> "取消下载"
                needPermission -> "去开启"
                failed != null -> "重试"
                else -> "立即更新"
            }
            TextButton(
                enabled = downloading != null || target.downloadUrl.isNotBlank(),
                onClick = {
                    when {
                        downloading != null -> UpdateInstaller.cancel()
                        needPermission -> UpdateInstaller.openPermissionSettings(context)
                        else -> UpdateInstaller.start(context, target)
                    }
                }
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    color = if (downloading != null || target.downloadUrl.isNotBlank()) Accent else TextSub
                )
            }
        },
        dismissButton = {
            if (canDismiss) {
                TextButton(onClick = { dismiss() }) {
                    Text("稍后", fontSize = 13.sp, color = TextSub)
                }
            }
        }
    )
}

@Composable
private fun DownloadProgress(state: UpdateInstaller.State.Downloading) {
    val known = state.total > 0
    val fraction = if (known) {
        (state.received.toFloat() / state.total.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Column {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "正在下载安装包",
                fontSize = 12.sp,
                color = TextMain
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = if (known) {
                    String.format(
                        Locale.US, "%d%%  %s / %s",
                        (fraction * 100).toInt(),
                        formatSize(state.received),
                        formatSize(state.total)
                    )
                } else {
                    formatSize(state.received)
                },
                fontSize = 12.sp,
                color = TextSub
            )
        }
        Spacer(Modifier.height(7.dp))
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = Accent,
            trackColor = TrackColor
        )
    }
}

/** 版本号读一次就够，不必每次重组都问包管理器。 */
@Composable
private fun rememberVersion(): androidx.compose.runtime.State<String> {
    val context = LocalContext.current
    return remember { androidx.compose.runtime.mutableStateOf(UpdateCenter.currentVersion(context)) }
}
