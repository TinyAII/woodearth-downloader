package com.woodearth.downloader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskStatus
import com.woodearth.downloader.core.DownloadTask
import kotlinx.coroutines.launch

/**
 * 长按任务行弹出的操作面板。
 *
 * 每个动作都只在能用时才给：已完成的任务不显示「暂停」「换源」，
 * 还没发布到下载目录的不显示「打开所在文件夹」——这些判断放在一处理，
 * 免得列表页和详情页各写一份还写得不一样。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskActionSheet(task: DownloadTask, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var renaming by remember { mutableStateOf(false) }
    var changingSource by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    val done = task.status == TaskStatus.Done
    val running = task.status == TaskStatus.Running

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CardBg,
        dragHandle = null,
    ) {
        Column(Modifier.padding(bottom = 18.dp)) {
            // 标题区：文件名 + 大小，确认自己按的是哪一条
            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 12.dp)) {
                Text(
                    text = task.fileName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (task.totalBytes > 0) {
                        "${formatSize(task.downloaded)} / ${formatSize(task.totalBytes)}"
                    } else {
                        formatSize(task.downloaded)
                    },
                    fontSize = 11.sp,
                    color = TextSub
                )
            }
            SettingsRule()

            if (!done) {
                SheetAction(
                    icon = if (running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    label = if (running) "暂停下载" else "继续下载",
                ) {
                    if (running) TaskManager.pause(task.id) else TaskManager.resume(task.id)
                    onDismiss()
                }
                if (!running) {
                    SheetAction(Icons.Rounded.PriorityHigh, "优先下载") {
                        TaskManager.prioritize(task.id)
                        toast("已插到队列最前")
                        onDismiss()
                    }
                }
            }

            SheetAction(Icons.Rounded.DriveFileRenameOutline, "重命名") {
                renaming = true
            }

            if (!done) {
                SheetAction(Icons.Rounded.SwapHoriz, "更换下载源") {
                    changingSource = true
                }
            }

            SheetAction(Icons.Rounded.ContentCopy, "复制下载地址") {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("下载地址", task.url))
                toast("已复制")
                onDismiss()
            }

            SheetAction(Icons.Rounded.Share, "分享链接") {
                runCatching {
                    context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, task.url)
                            },
                            "分享下载链接"
                        )
                    )
                }
                onDismiss()
            }

            if (!task.publicUri.isNullOrBlank()) {
                SheetAction(Icons.Rounded.FolderOpen, "打开所在文件夹") {
                    openDownloadFolder(context, task)
                    onDismiss()
                }
            }

            SheetAction(Icons.Rounded.Delete, "删除", danger = true) {
                deleting = true
            }
        }
    }

    if (renaming) {
        TextInputDialog(
            title = "重命名",
            initial = task.fileName,
            hint = "文件名",
            onDismiss = {
                renaming = false
                onDismiss()
            },
            onConfirm = { name ->
                TaskManager.rename(task.id, name)
                renaming = false
                onDismiss()
            }
        )
    }

    if (changingSource) {
        TextInputDialog(
            title = "更换下载源",
            initial = task.url,
            hint = "新的下载地址",
            keyboardType = KeyboardType.Uri,
            note = "换了地址就要从头下，已下载的部分作废。",
            onDismiss = {
                changingSource = false
                onDismiss()
            },
            onConfirm = { url ->
                changingSource = false
                onDismiss()
                if (!url.startsWith("http")) {
                    toast("地址要以 http 开头")
                } else {
                    scope.launch {
                        runCatching { TaskManager.replaceSource(task.id, url) }
                            .onFailure { toast(it.message ?: "换源失败") }
                    }
                }
            }
        )
    }

    if (deleting) {
        DeleteTaskDialog(
            task = task,
            onCancel = {
                deleting = false
                onDismiss()
            },
            onTaskOnly = {
                TaskManager.remove(task.id)
                deleting = false
                onDismiss()
            },
            onTaskAndFile = {
                TaskManager.removeWithFile(task.id)
                deleting = false
                onDismiss()
            }
        )
    }
}

@Composable
private fun SheetAction(
    icon: ImageVector,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (danger) Danger else TextMain
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(
                    if (danger) Danger.copy(alpha = 0.08f) else Color(0xFFF0F2F6)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 15.sp, color = tint)
    }
}

/** 删除时的三个选择。自己画，因为要三个按钮，AlertDialog 只有两个。 */
@Composable
internal fun DeleteTaskDialog(
    task: DownloadTask,
    onCancel: () -> Unit,
    onTaskOnly: () -> Unit,
    onTaskAndFile: () -> Unit,
) {
    val hasFile = task.publicUri != null || task.status == TaskStatus.Done
    val unfinished = task.status == TaskStatus.Running ||
        task.status == TaskStatus.Queued ||
        task.status == TaskStatus.Paused
    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(CardBg)
                .padding(20.dp)
        ) {
            Text("删除这个任务？", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = TextMain)
            Spacer(Modifier.height(8.dp))
            Text(
                text = task.fileName,
                fontSize = 12.sp,
                color = TextSub,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = buildString {
                    if (unfinished) append("还没下完，删除会中断这次下载。\n")
                    append(
                        if (hasFile) "「删除任务和文件」会把已经下的文件一起删掉，无法恢复。"
                        else "这个任务还没有文件产出，两个选项效果一样。"
                    )
                },
                fontSize = 11.sp,
                color = TextSub,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(16.dp))

            DialogButton("删除任务和文件", Danger, onTaskAndFile)
            Spacer(Modifier.height(8.dp))
            DialogButton("仅删除任务", TextMain, onTaskOnly)
            Spacer(Modifier.height(8.dp))
            DialogButton("取消", TextSub, onCancel)
        }
    }
}

@Composable
private fun DialogButton(text: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFF4F5F8))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 14.sp, color = color, fontWeight = FontWeight.Medium)
    }
}

/** 一个输入框的小弹窗，重命名和换源都用它。 */
@Composable
private fun TextInputDialog(
    title: String,
    initial: String,
    hint: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    note: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(CardBg)
                .padding(20.dp)
        ) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = TextMain)
            Spacer(Modifier.height(14.dp))
            TextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text(hint, fontSize = 13.sp, color = TextSub.copy(alpha = 0.7f)) },
                textStyle = TextStyle(fontSize = 13.sp, color = TextMain),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color(0xFFF4F5F8),
                    unfocusedContainerColor = Color(0xFFF4F5F8),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = Accent
                ),
                modifier = Modifier.fillMaxWidth()
            )
            if (note != null) {
                Spacer(Modifier.height(8.dp))
                Text(note, fontSize = 11.sp, color = Warn, lineHeight = 16.sp)
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("取消", fontSize = 13.sp, color = TextSub) }
                TextButton(onClick = { if (text.isNotBlank()) onConfirm(text.trim()) }) {
                    Text("确定", fontSize = 13.sp, color = Accent)
                }
            }
        }
    }
}

/**
 * 打开文件所在的文件夹。
 *
 * Android 没有「按路径打开文件夹」的标准 intent。先试 DocumentsUI 的目录，
 * 不行就退回「直接打开这个文件」——用户拿到的至少是同一个位置。
 */
private fun openDownloadFolder(context: android.content.Context, task: DownloadTask) {
    val dir = runCatching {
        Uri.parse("content://com.android.externalstorage.documents/document/primary:Download")
    }.getOrNull()

    if (dir != null) {
        val ok = runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(dir, "vnd.android.document/directory")
                }
            )
        }.isSuccess
        if (ok) return
    }

    val uri = task.publicUri
    if (!uri.isNullOrBlank()) {
        val opened = com.woodearth.downloader.core.Downloads.open(
            context, uri, task.fileName
        )
        if (!opened) {
            Toast.makeText(context, "找不到能打开这个位置的应用", Toast.LENGTH_SHORT).show()
        }
    }
}
