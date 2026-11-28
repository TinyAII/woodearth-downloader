package com.woodearth.downloader.ui

import android.os.StatFs
import androidx.compose.foundation.border
import androidx.compose.material.icons.rounded.Check
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.LaunchIntake
import com.woodearth.downloader.core.DownloadTask
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** 行分隔线。比 DividerColor 深一档——那个颜色压在 #F4F5F7 上几乎看不见。 */
private val RowDivider = Color(0xFFE1E5EC)

/** 列表筛选。四档互不重叠，加起来正好等于「全部」。 */
private enum class Filter(val label: String) {
    All("全部"),
    Active("下载中"),
    Done("已完成"),
    Failed("失败"),
}

@Composable
fun DownloadsScreen() {
    val tasks by TaskManager.tasks.collectAsStateWithLifecycle()
    val speeds by TaskManager.speeds.collectAsStateWithLifecycle()

    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(Filter.All) }
    var showNew by remember { mutableStateOf(false) }
    // 剩余空间随下载推进一直在变，隔几秒重算一次就够
    var freeBytes by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        while (true) {
            val path = TaskManager.downloadDir.path
            freeBytes = if (path.isBlank()) {
                0L
            } else {
                runCatching { StatFs(path).availableBytes }.getOrDefault(0L)
            }
            delay(4000)
        }
    }

    // 外部推来的地址（深链 / 通知栏「继续」）：不走新建面板，直接入队
    LaunchedEffect(Unit) {
        LaunchIntake.url.collect { url ->
            if (url.isNullOrBlank()) return@collect
            LaunchIntake.url.value = null
            try {
                TaskManager.add(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "创建任务失败"
            }
        }
    }

    LaunchedEffect(Unit) {
        LaunchIntake.resumeAll.collect { want ->
            if (!want) return@collect
            LaunchIntake.resumeAll.value = false
            TaskManager.resumeAll()
        }
    }

    val totalSpeed = speeds.values.sum()
    val runningCount = tasks.count { it.status == TaskStatus.Running }
    val pausedOrFailed = tasks.count {
        it.status == TaskStatus.Paused || it.status == TaskStatus.Failed
    }

    val counts = mapOf(
        Filter.All to tasks.size,
        Filter.Active to tasks.count {
            it.status == TaskStatus.Running ||
                it.status == TaskStatus.Queued ||
                it.status == TaskStatus.Paused
        },
        Filter.Done to tasks.count { it.status == TaskStatus.Done },
        Filter.Failed to tasks.count { it.status == TaskStatus.Failed },
    )

    val shown = remember(tasks, filter) {
        tasks.filter {
            when (filter) {
                Filter.All -> true
                Filter.Active -> it.status == TaskStatus.Running ||
                    it.status == TaskStatus.Queued ||
                    it.status == TaskStatus.Paused
                Filter.Done -> it.status == TaskStatus.Done
                Filter.Failed -> it.status == TaskStatus.Failed
            }
        }.sortedWith(
            compareBy<DownloadTask> {
                when (it.status) {
                    TaskStatus.Running -> 0
                    TaskStatus.Queued -> 1
                    TaskStatus.Paused -> 2
                    TaskStatus.Failed -> 3
                    TaskStatus.Done -> 4
                }
            }.thenByDescending { it.createdAt }
        )
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // 页面标题：和参考一样用大号字压住左上角
            Text(
                text = "下载",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
                letterSpacing = (-1).sp,
                modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 14.dp)
            )

            StatusPanel(
                speed = totalSpeed,
                active = runningCount,
                free = freeBytes,
                canPause = runningCount > 0,
                canResume = pausedOrFailed > 0,
                onPauseAll = { TaskManager.pauseAll() },
                onResumeAll = { TaskManager.resumeAll() }
            )

            if (error != null) {
                Text(
                    text = error.orEmpty(),
                    color = Danger,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }

            Spacer(Modifier.height(16.dp))

            FilterTabs(selected = filter, counts = counts, onSelect = { filter = it })

            Spacer(Modifier.height(14.dp))

            // 「历史」+ 数量
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "历史",
                    fontSize = 13.sp,
                    color = TextMain,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${tasks.size} 个任务",
                    fontSize = 11.sp,
                    color = TextSub
                )
            }

            Spacer(Modifier.height(8.dp))

            if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val (title, desc) = when (filter) {
                        Filter.All -> "还没有下载任务" to "点右下角的 + 添加第一个下载"
                        Filter.Active -> "没有正在下载的任务" to "添加链接后，进行中的任务会出现在这里"
                        Filter.Done -> "还没有完成的任务" to "下载完成后会自动归到这一栏"
                        Filter.Failed -> "没有失败的任务" to "一切正常"
                    }
                    EmptyHint(icon = Icons.Rounded.FileDownload, title = title, desc = desc)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // 底部留出 FAB 的位置，否则最后一行会被盖住
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 96.dp)
                ) {
                    itemsIndexed(shown, key = { _, t -> t.id }) { index, task ->
                        TaskRow(
                            task = task,
                            isLast = index == shown.lastIndex,
                            onClick = { TaskDetailState.openId = task.id },
                            onToggle = {
                                if (task.status == TaskStatus.Running) {
                                    TaskManager.pause(task.id)
                                } else {
                                    TaskManager.resume(task.id)
                                }
                            }
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showNew = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 20.dp),
            shape = RoundedCornerShape(18.dp),
            containerColor = Accent,
            contentColor = Color.White,
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 6.dp,
                pressedElevation = 2.dp
            )
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "新建下载",
                modifier = Modifier.size(26.dp)
            )
        }
    }

    if (showNew) {
        NewTaskSheet(
            onDismiss = { showNew = false },
            onSubmit = { url, options -> TaskManager.add(url, options = options) }
        )
    }
}

/**
 * 顶部状态面板：白卡 + 超大速度数字。
 * 和任务卡是同一底色，靠字号和留白拉开层次，不再用深色块。
 */
@Composable
private fun StatusPanel(
    speed: Long,
    active: Int,
    free: Long,
    canPause: Boolean,
    canResume: Boolean,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
) {
    val actionable = canPause || canResume
    val (value, unit) = speedParts(speed)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(CardBg)
            .padding(start = 20.dp, end = 14.dp, top = 14.dp, bottom = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (active > 0) Done else TextSub.copy(alpha = 0.35f))
            )
            Spacer(Modifier.width(7.dp))
            Text("实时吞吐", fontSize = 12.sp, color = TextSub)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(CardBg)
                    .border(1.5.dp, Color(0xFFDDE2EA), CircleShape)
                    .clickable(enabled = actionable) {
                        if (canPause) onPauseAll() else onResumeAll()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (canPause) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (canPause) "全部暂停" else "全部开始",
                    tint = if (actionable) TextMain else TextSub.copy(alpha = 0.5f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.height(2.dp))

        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
                letterSpacing = (-1.6).sp
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = unit,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = TextSub,
                modifier = Modifier.padding(bottom = 7.dp)
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("活跃 $active", fontSize = 11.sp, color = TextSub)
            Text("  ·  ", fontSize = 11.sp, color = TextSub.copy(alpha = 0.6f))
            Text(
                text = "剩余空间 ${if (free > 0) formatSize(free) else "--"}",
                fontSize = 11.sp,
                color = TextSub
            )
        }
    }
}

/** 筛选条：下划线式，数字做上标跟在标签后。 */
@Composable
private fun FilterTabs(
    selected: Filter,
    counts: Map<Filter, Int>,
    onSelect: (Filter) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Filter.entries.forEach { f ->
                val on = f == selected
                Column(
                    Modifier
                        .weight(1f)
                        .clickable { onSelect(f) }
                        .padding(top = 6.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = f.label,
                            fontSize = 13.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) TextMain else TextSub
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = (counts[f] ?: 0).toString(),
                            fontSize = 9.sp,
                            color = if (on) TextSub else TextSub.copy(alpha = 0.55f),
                            modifier = Modifier.padding(top = 1.dp)
                        )
                    }
                    Spacer(Modifier.height(7.dp))
                    Box(
                        Modifier
                            .width(22.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (on) Accent else Color.Transparent)
                    )
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DividerColor)
        )
    }
}

/**
 * 一行任务。和参考一样不用卡片边框：图标 + 名称/元信息 + 圆形操作按钮，
 * 底下一根细分段条，靠间距分组。
 */
@Composable
private fun TaskRow(
    task: DownloadTask,
    isLast: Boolean,
    onClick: () -> Unit,
    onToggle: () -> Unit,
) {
    val running = task.status == TaskStatus.Running
    // 不套卡片：任务行直接落在页面底色上，靠上下两条细线隔开
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        // 每行顶部都画一条，行与行之间就自然有了分隔；最后一行再补一条底边
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(RowDivider)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 13.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
                Spacer(Modifier.height(5.dp))
                Text(
                    text = rowMeta(task),
                    fontSize = 10.5.sp,
                    color = TextSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            RowActionButton(task = task, onToggle = onToggle)
        }

        SegmentBar(
            task = task,
            height = 4.dp,
            modifier = Modifier.padding(bottom = 13.dp)
        )

        if (isLast) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(RowDivider)
            )
        }
    }
}

/**
 * 行尾操作按钮：外面一圈是下载进度，转满一整圈就是「下完了」。
 * 圆形描边比一块浅灰底的圆更容易看清边界，也让进度有了去处。
 */
@Composable
private fun RowActionButton(task: DownloadTask, onToggle: () -> Unit) {
    val running = task.status == TaskStatus.Running
    val ring = when (task.status) {
        TaskStatus.Done -> Done
        TaskStatus.Failed -> Danger
        TaskStatus.Paused -> Warn
        else -> Accent
    }

    Box(
        Modifier
            .size(40.dp)
            .clickable(enabled = task.status != TaskStatus.Done, onClick = onToggle),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.5.dp.toPx()
            val inset = stroke / 2f + 1.5.dp.toPx()
            val arcSize = androidx.compose.ui.geometry.Size(
                size.width - inset * 2,
                size.height - inset * 2
            )
            // 轨道
            drawArc(
                color = Color(0xFFE6E9EF),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke)
            )
            val sweep = 360f * task.progress.coerceIn(0f, 1f)
            if (sweep > 0.5f) {
                drawArc(
                    color = ring,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
        Icon(
            imageVector = when {
                task.status == TaskStatus.Done -> Icons.Rounded.Check
                running -> Icons.Rounded.Pause
                else -> Icons.Rounded.PlayArrow
            },
            contentDescription = when {
                task.status == TaskStatus.Done -> "已完成"
                running -> "暂停"
                else -> "继续"
            },
            tint = if (task.status == TaskStatus.Done) Done else TextMain,
            modifier = Modifier.size(16.dp)
        )
    }
}

/** 速度拆成「数值 + 单位」，这样数字才能单独放大。 */
private fun speedParts(bps: Long): Pair<String, String> {
    if (bps <= 0L) return "0" to "B/s"
    val text = formatSpeed(bps)
    val cut = text.lastIndexOf(' ')
    return if (cut > 0) text.substring(0, cut) to text.substring(cut + 1) else text to ""
}

private fun rowMeta(task: DownloadTask): String = buildString {
    append(taskStatusLabel(task.status))
    append(" · ")
    append(formatProgress(task.progress))
    append(" · ")
    // 列表行空间有限：「100.0 MB」这种小数点在这里没意义，去掉省三个字符
    append(compactSize(task.downloaded))
    append("/")
    append(compactSize(task.totalBytes))
    append(" · ")
    append(if (task.url.startsWith("https", true)) "HTTPS" else "HTTP")
}

/** 「100.0 MB」→「100 MB」，整数不带小数点，行里才不会挤出省略号。 */
private fun compactSize(bytes: Long): String = formatSize(bytes).replace(".0 ", " ")

private fun taskStatusLabel(status: TaskStatus): String = when (status) {
    TaskStatus.Running -> "下载中"
    TaskStatus.Queued -> "排队中"
    TaskStatus.Paused -> "已暂停"
    TaskStatus.Done -> "已完成"
    TaskStatus.Failed -> "失败"
}
