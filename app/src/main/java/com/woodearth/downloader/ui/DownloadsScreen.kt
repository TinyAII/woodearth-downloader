package com.woodearth.downloader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.LaunchIntake
import com.woodearth.downloader.core.DownloadTask
import com.woodearth.downloader.core.Downloads
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions

@Composable
fun DownloadsScreen() {
    val tasks by TaskManager.tasks.collectAsStateWithLifecycle()
    val speeds by TaskManager.speeds.collectAsStateWithLifecycle()

    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<DownloadTask?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 外部推来的地址：直接建任务，省掉手输。
    // 用 collect 而不是把地址当 key——清空地址会改变 key，反过来取消正在执行的 add。
    LaunchedEffect(Unit) {
        LaunchIntake.url.collect { url ->
            if (url.isNullOrBlank()) return@collect
            LaunchIntake.url.value = null
            busy = true
            error = null
            try {
                TaskManager.add(url)
                input = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "创建任务失败"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        LaunchIntake.resumeAll.collect { want ->
            if (!want) return@collect
            LaunchIntake.resumeAll.value = false
            TaskManager.tasks.value
                .filter { it.status == TaskStatus.Paused }
                .forEach { TaskManager.resume(it.id) }
        }
    }

    fun submit() {
        val url = input.trim()
        if (url.isEmpty() || busy) return
        busy = true
        error = null
        scope.launch {
            try {
                TaskManager.add(url)
                input = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "创建任务失败"
            } finally {
                busy = false
            }
        }
    }

    val active = tasks.filter { it.status != TaskStatus.Done }
    val done = tasks.filter { it.status == TaskStatus.Done }
    val totalSpeed = speeds.values.sum()
    val running = tasks.count { it.status == TaskStatus.Running }

    Column(Modifier.fillMaxSize()) {
        PageHeader(
            title = "下载",
            subtitle = when {
                running > 0 -> "${formatSpeed(totalSpeed)} · $running 个任务进行中"
                tasks.isNotEmpty() -> "${tasks.size} 个任务 · 暂无进行中"
                else -> "还没有任务"
            },
            statusDot = when {
                running > 0 -> Done
                tasks.isNotEmpty() -> TextSub.copy(alpha = 0.5f)
                else -> TextSub.copy(alpha = 0.35f)
            }
        )

        AddBar(
            value = input,
            busy = busy,
            onValueChange = {
                input = it
                error = null
            },
            onSubmit = { submit() }
        )

        if (error != null) {
            Text(
                text = error.orEmpty(),
                color = Danger,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }

        Spacer(Modifier.height(4.dp))

        if (tasks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyHint(
                    glyph = "↓",
                    title = "还没有下载任务",
                    desc = "粘贴一个链接，开始第一次下载"
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (active.isNotEmpty()) {
                    item(key = "h-active") { SectionTitle("进行中 · ${active.size}") }
                    items(active, key = { it.id }) { task ->
                        TaskCard(
                            task = task,
                            speed = speeds[task.id] ?: 0L,
                            onToggle = {
                                if (task.status == TaskStatus.Running) {
                                    TaskManager.pause(task.id)
                                } else {
                                    TaskManager.resume(task.id)
                                }
                            },
                            onRemove = { pendingDelete = task },
                            onOpen = {
                                val uri = task.publicUri
                                if (task.status == TaskStatus.Done && uri != null) {
                                    Downloads.open(context, uri, task.fileName)
                                }
                            }
                        )
                    }
                }
                if (done.isNotEmpty()) {
                    item(key = "h-done") { SectionTitle("已完成 · ${done.size}") }
                    items(done, key = { it.id }) { task ->
                        TaskCard(
                            task = task,
                            speed = 0L,
                            onToggle = {},
                            onRemove = { pendingDelete = task },
                            onOpen = {
                                val uri = task.publicUri
                                if (uri != null) Downloads.open(context, uri, task.fileName)
                            }
                        )
                    }
                }
            }
        }
    }

    val toDelete = pendingDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = CardBg,
            title = { Text("删除任务", fontSize = 17.sp, color = TextMain) },
            text = {
                Text(
                    text = "从列表移除「${toDelete.fileName}」。已下载的文件不会被删除。",
                    fontSize = 13.sp,
                    color = TextSub
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    TaskManager.remove(toDelete.id)
                    pendingDelete = null
                }) { Text("删除", fontSize = 13.sp, color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("取消", fontSize = 13.sp, color = TextSub)
                }
            }
        )
    }
}

/** 输入区：输入框和按钮装进同一个容器，视觉上是一件东西，而不是两个控件拼起来。 */
@Composable
private fun AddBar(
    value: String,
    busy: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(CardBg)
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = TextStyle(fontSize = 14.sp, color = TextMain),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onSubmit() }),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) {
                        Text("粘贴下载链接", fontSize = 14.sp, color = TextSub.copy(alpha = 0.8f))
                    }
                    inner()
                }
            }
        )
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = onSubmit,
            enabled = value.isNotBlank() && !busy,
            shape = RoundedCornerShape(13.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Accent,
                contentColor = Color.White,
                disabledContainerColor = Color(0xFFE6E9EF),
                disabledContentColor = Color(0xFFA4ABB8)
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
            modifier = Modifier.height(40.dp)
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = Color.White
                )
            } else {
                Text("下载", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/**
 * 任务卡。信息分三层：谁（图标 + 文件名）、到哪了（进度 + 速度）、能干什么（操作）。
 * 不画阴影、不做动画——层次靠间距和字重撑起来。
 */
@Composable
private fun TaskCard(
    task: DownloadTask,
    speed: Long,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                FileTile(task.fileName)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = task.fileName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextMain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = metaText(task, speed),
                        fontSize = 11.sp,
                        color = TextSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                StatusChip(task.status)
            }

            if (task.status != TaskStatus.Done) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { task.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = when (task.status) {
                        TaskStatus.Running -> Accent
                        TaskStatus.Failed -> Danger
                        TaskStatus.Paused -> Warn
                        else -> TextSub
                    },
                    trackColor = TrackColor,
                    drawStopIndicator = {}
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (task.status == TaskStatus.Done) {
                        formatSize(task.totalBytes)
                    } else {
                        "${formatSize(task.downloaded)} / ${formatSize(task.totalBytes)}"
                    },
                    fontSize = 11.sp,
                    color = TextSub
                )
                Spacer(Modifier.weight(1f))
                if (task.status != TaskStatus.Done) {
                    TextButton(
                        onClick = onToggle,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Text(
                            text = if (task.status == TaskStatus.Running) "暂停" else "继续",
                            fontSize = 12.sp,
                            color = Accent
                        )
                    }
                }
                TextButton(
                    onClick = onRemove,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Text("删除", fontSize = 12.sp, color = TextSub)
                }
            }
        }
    }
}

private fun metaText(task: DownloadTask, speed: Long): String = buildString {
    when (task.status) {
        TaskStatus.Done -> {
            append("已完成")
            append(" · ")
            append(formatProgress(task.progress))
        }
        TaskStatus.Failed -> {
            append("失败")
            if (!task.error.isNullOrBlank()) {
                append(" · ")
                append(task.error)
            }
        }
        TaskStatus.Paused -> {
            append("已暂停 · ")
            append(formatProgress(task.progress))
        }
        else -> {
            append(formatProgress(task.progress))
            if (speed > 0) {
                append(" · ")
                append(formatSpeed(speed))
            }
        }
    }
    if (task.segments.size > 1 && task.status != TaskStatus.Done) {
        append(" · ")
        append("${task.doneSegments}/${task.segments.size} 段")
    }
}
