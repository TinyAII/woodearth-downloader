package com.woodearth.downloader.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskOptions
import com.woodearth.downloader.core.update.UpdateCenter

/**
 * 发现新版本时的弹窗。
 *
 * 「立即更新」不是自己去装 APK，而是把安装包丢进我们自己的下载引擎——
 * 下载完成后再由用户点任务安装。这样更新包也走分段/续传/限速那一套，
 * 不必为一件事写两套下载逻辑。
 */
@Composable
fun UpdateDialog() {
    val context = LocalContext.current
    val info by UpdateCenter.info.collectAsStateWithLifecycle()
    val dismissed by UpdateCenter.dismissed.collectAsStateWithLifecycle()
    val current by rememberVersion()

    val target = info ?: return
    if (dismissed && !target.force) return

    AlertDialog(
        onDismissRequest = { if (!target.force) UpdateCenter.dismiss() },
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
            TextButton(
                enabled = target.downloadUrl.isNotBlank(),
                onClick = {
                    TaskManager.submit(
                        url = target.downloadUrl,
                        options = TaskOptions(
                            fileName = "下载器-${target.latestVersion}.apk"
                        ),
                        onDone = {
                            Toast.makeText(
                                context,
                                "安装包已下载，点该任务即可安装",
                                Toast.LENGTH_LONG
                            ).show()
                        },
                        onError = { e ->
                            Toast.makeText(
                                context,
                                "下载失败：${e.message ?: "未知错误"}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    )
                    UpdateCenter.dismiss()
                    Toast.makeText(context, "已加入下载", Toast.LENGTH_SHORT).show()
                }
            ) {
                Text(
                    text = "立即更新",
                    fontSize = 13.sp,
                    color = if (target.downloadUrl.isNotBlank()) Accent else TextSub
                )
            }
        },
        dismissButton = {
            if (!target.force) {
                TextButton(onClick = { UpdateCenter.dismiss() }) {
                    Text("稍后", fontSize = 13.sp, color = TextSub)
                }
            }
        }
    )
}

/** 版本号读一次就够，不必每次重组都问包管理器。 */
@Composable
private fun rememberVersion(): androidx.compose.runtime.State<String> {
    val context = LocalContext.current
    return androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(UpdateCenter.currentVersion(context))
    }
}
