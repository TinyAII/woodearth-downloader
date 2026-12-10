package com.woodearth.downloader.ui

import android.content.ClipData
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.Icons
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.DownloadTask
import com.woodearth.downloader.core.Downloads
import com.woodearth.downloader.core.ProxyMode
import com.woodearth.downloader.core.SpeedSample
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * 任务详情的入口状态。
 *
 * 和插件工作台一样，详情页要画在 Scaffold 之外才盖得住底部导航，
 * 所以状态放这里、由 AppRoot 渲染。
 */
object TaskDetailState {
    var openId by mutableStateOf<String?>(null)
}

private val HEADER_BG: androidx.compose.ui.graphics.Color
    @androidx.compose.runtime.Composable get() = TrackColor

@Composable
fun TaskDetailScreen() {
    val id = TaskDetailState.openId ?: return
    val tasks by TaskManager.tasks.collectAsStateWithLifecycle()
    val speeds by TaskManager.speeds.collectAsStateWithLifecycle()
    val history by TaskManager.speedHistory.collectAsStateWithLifecycle()

    val task = tasks.firstOrNull { it.id == id }
    if (task == null) {
        // 任务被删了（可能在别的页面删的），自动退出详情
        TaskDetailState.openId = null
        return
    }

    val context = LocalContext.current
    val speed = speeds[id] ?: 0L
    val samples = history[id].orEmpty()
    // 用 rememberSaveable：从外部应用回来时 Activity 可能被重建，
    // 用 remember 会让页签重置、滚动归零，看起来就是「页面往上顶了一下」
    var tab by rememberSaveable(id) { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }

    BackHandler { TaskDetailState.openId = null }

    /*
     * 启动外部应用（打开文件）的那一瞬间窗口会短暂失焦，
     * statusBars 的 inset 在部分 ROM 上会瞬时变成 0 —— 直接 statusBarsPadding()
     * 会让整页往上蹿一下再回来，就是「点一下顶一下」的来源。
     * 这里只记住见过的最大值，不让它往回缩。
     */
    val liveTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var stableTop by remember { mutableStateOf(liveTop) }
    LaunchedEffect(liveTop) {
        if (liveTop > stableTop) stableTop = liveTop
    }

    Surface(Modifier.fillMaxSize(), color = Bg) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = stableTop)
                .navigationBarsPadding()
        ) {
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
                        .clickable { TaskDetailState.openId = null },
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
                    text = "详情",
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
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp)
            ) {
                FileHeader(task)
                ProgressBlock(task, speed)
                ActionRow(
                    task = task,
                    onToggle = {
                        if (task.status == TaskStatus.Running) {
                            TaskManager.pause(task.id)
                        } else {
                            TaskManager.resume(task.id)
                        }
                    },
                    onOpen = {
                        task.publicUri?.let { Downloads.open(context, it, task.fileName) }
                    },
                    onCopy = { copyToClipboard(context, task.url) },
                    onDelete = { confirmDelete = true }
                )
                TabBar(selected = tab, onSelect = { tab = it })

                Spacer(Modifier.height(12.dp))

                when (tab) {
                    0 -> GeneralContent(task)
                    1 -> SpeedContent(task, speed, samples)
                    else -> AdvancedContent(task)
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = CardBg,
            title = { Text("删除任务", fontSize = 17.sp, color = TextMain) },
            text = {
                Text(
                    "从列表移除「${task.fileName}」。已下载的文件不会被删除。",
                    fontSize = 13.sp,
                    color = TextSub
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    TaskManager.remove(task.id)
                    confirmDelete = false
                    TaskDetailState.openId = null
                }) { Text("删除", fontSize = 13.sp, color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("取消", fontSize = 13.sp, color = TextSub)
                }
            }
        )
    }
}

// ---------------------------------------------------------------- 头部

@Composable
private fun FileHeader(task: DownloadTask) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        FileTile(task.fileName)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = task.fileName,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
                letterSpacing = (-0.4).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 23.sp
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(statusColor(task.status))
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${statusLabel(task.status)} · ${schemeOf(task.url)} · ${hostOf(task.url)}",
                    fontSize = 11.sp,
                    color = TextSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 进度

@Composable
private fun ProgressBlock(task: DownloadTask, speed: Long) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        SegmentBar(task = task, height = 12.dp)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                Text(
                    text = String.format(Locale.US, "%.1f", task.progress * 100),
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextMain,
                    letterSpacing = (-1.2).sp
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = "%",
                    fontSize = 15.sp,
                    color = TextSub,
                    modifier = Modifier.padding(bottom = 5.dp)
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${formatSize(task.downloaded)} / ${formatSize(task.totalBytes)}",
                    fontSize = 12.sp,
                    color = TextSub
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (task.status == TaskStatus.Running) "↓ ${formatSpeed(speed)}" else formatSpeed(0L),
                    fontSize = 13.sp,
                    color = if (task.status == TaskStatus.Running) Accent else TextSub,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row {
            Text(
                text = when (task.status) {
                    TaskStatus.Done -> "已完成"
                    TaskStatus.Failed -> "已失败"
                    TaskStatus.Paused -> "已暂停 · 剩余 ${etaText(task, speed)}"
                    else -> "剩余 ${etaText(task, speed)}"
                },
                fontSize = 11.sp,
                color = TextSub
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "并发 ${activeConnections(task)}",
                fontSize = 11.sp,
                color = TextSub
            )
        }
    }
}

// ---------------------------------------------------------------- 操作

@Composable
private fun ActionRow(
    task: DownloadTask,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    val running = task.status == TaskStatus.Running
    val canOpen = task.status == TaskStatus.Done && task.publicUri != null
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ActionButton(
            label = if (running) "暂停" else "继续",
            icon = if (running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            primary = true,
            enabled = task.status != TaskStatus.Done,
            onClick = onToggle,
            modifier = Modifier.weight(1f)
        )
        ActionButton(
            label = "打开",
            icon = Icons.Rounded.FolderOpen,
            enabled = canOpen,
            onClick = onOpen,
            modifier = Modifier.weight(1f)
        )
        ActionButton(
            label = "复制地址",
            icon = Icons.Rounded.ContentCopy,
            enabled = true,
            onClick = onCopy,
            modifier = Modifier.weight(1f)
        )
        ActionButton(
            label = "删除",
            icon = Icons.Rounded.DeleteOutline,
            enabled = true,
            onClick = onDelete,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val bg = when {
        primary && enabled -> Accent
        else -> CardBg
    }
    val fg = when {
        !enabled -> TextSub.copy(alpha = 0.4f)
        primary -> Color.White
        else -> TextMain
    }
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(19.dp)
        )
        Spacer(Modifier.height(5.dp))
        Text(label, fontSize = 11.sp, color = fg, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------- 分页

private val TAB_LABELS = listOf("常规", "速度", "高级")

@Composable
private fun TabBar(selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(HEADER_BG)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        TAB_LABELS.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) CardBg else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    color = if (on) TextMain else TextSub,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 常规

@Composable
private fun GeneralContent(task: DownloadTask) {
    val context = LocalContext.current
    val doneBytes = task.segments.filter { it.done }.sumOf { it.length }
    val partialBytes = task.segments.filter { !it.done && it.downloaded > 0 }
        .sumOf { it.downloaded }
    val pendingBytes = (task.totalBytes - doneBytes - partialBytes).coerceAtLeast(0)

    val doneSegs = task.segments.count { it.done }
    val partialSegs = task.segments.count { !it.done && it.downloaded > 0 }

    val time = remember(task.createdAt) {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(task.createdAt))
    }

    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Accent.copy(alpha = 0.1f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    schemeOf(task.url),
                    fontSize = 10.sp,
                    color = Accent,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = hostOf(task.url),
                fontSize = 12.sp,
                color = TextMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(10.dp))

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardBg)
                .padding(vertical = 18.dp)
        ) {
            Text(
                text = "分段构成",
                fontSize = 12.sp,
                color = TextSub,
                modifier = Modifier.padding(start = 18.dp)
            )
            Spacer(Modifier.height(14.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(180.dp),
                contentAlignment = Alignment.Center
            ) {
                DonutChart(
                    parts = listOf(
                        doneBytes to Accent,
                        partialBytes to Accent.copy(alpha = 0.42f),
                        pendingBytes to TRACK
                    ),
                    modifier = Modifier.size(180.dp)
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = formatSize(task.downloaded),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextMain,
                        letterSpacing = (-0.6).sp
                    )
                    Spacer(Modifier.height(2.dp))
                    Text("已下载", fontSize = 11.sp, color = TextSub)
                }
            }

            Spacer(Modifier.height(16.dp))

            LegendRow("已完成", doneSegs, doneBytes, task.totalBytes, Accent)
            LegendRow("进行中", partialSegs, partialBytes, task.totalBytes, Accent.copy(alpha = 0.42f))
            // 剩下的是「进行中那几段还没下完的余量」，不是还没开工的分片，
            // 所以这里不给段数，避免出现「0 段却占 6%」这种自相矛盾的读法
            LegendRow("未下载", null, pendingBytes, task.totalBytes, TRACK)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = "全部数据来自单一源站，本引擎不做多源加速",
            fontSize = 11.sp,
            color = TextSub,
            modifier = Modifier.padding(start = 4.dp)
        )

        Spacer(Modifier.height(10.dp))

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardBg)
        ) {
            InfoRow("状态", statusLabel(task.status))
            InfoRow("大小", formatSize(task.totalBytes))
            InfoRow("已下载", "${formatSize(task.downloaded)} · ${formatProgress(task.progress)}")
            InfoRow("开始时间", time)
            InfoRow("路径", readablePath(task), mono = true)
            InfoRow("链路", proxyLabel(task), divider = false)
        }

        Spacer(Modifier.height(12.dp))

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardBg)
                .clickable { copyToClipboard(context, task.url) }
                .padding(vertical = 15.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = null,
                tint = TextMain,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "复制下载地址",
                fontSize = 13.sp,
                color = TextMain,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun DonutChart(parts: List<Pair<Long, Color>>, modifier: Modifier) {
    val total = parts.sumOf { it.first }
    // 同上：Canvas 内读不了 @Composable getter
    val track = TRACK
    Canvas(modifier) {
        val stroke = 18.dp.toPx()
        val inset = stroke / 2f
        val arcSize = androidx.compose.ui.geometry.Size(
            size.width - stroke,
            size.height - stroke
        )
        if (total <= 0L) {
            drawArc(
                color = track,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke)
            )
            return@Canvas
        }
        var start = -90f
        parts.forEach { (bytes, color) ->
            if (bytes <= 0L) return@forEach
            val sweep = 360f * bytes / total
            drawArc(
                color = color,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke)
            )
            start += sweep
        }
    }
}

@Composable
private fun LegendRow(
    label: String,
    segments: Int?,
    bytes: Long,
    total: Long,
    color: Color,
) {
    val pct = if (total > 0) bytes * 100.0 / total else 0.0
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(9.dp))
        Text(label, fontSize = 12.sp, color = TextMain)
        if (segments != null) {
            Spacer(Modifier.width(6.dp))
            Text(segments.toString() + " 段", fontSize = 11.sp, color = TextSub)
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = String.format(Locale.US, "%.0f%%", pct),
            fontSize = 12.sp,
            color = TextSub
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = formatSize(bytes),
            fontSize = 12.sp,
            color = TextMain,
            modifier = Modifier.width(64.dp),
            textAlign = TextAlign.End
        )
    }
}

// ---------------------------------------------------------------- 速度

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedContent(task: DownloadTask, speed: Long, samples: List<SpeedSample>) {
    // 只算真正在传输的时间：把暂停/被杀掉的那段算进来，平均速度会低到没有参考价值
    val elapsedMs = task.activeMillis
    val elapsedSec = elapsedMs / 1000
    // 已完成按总大小算，其余按已下载算：不然完成的那一刻平均速度会掉一半
    val avg = if (elapsedMs > 0) {
        val bytes = if (task.status == TaskStatus.Done) task.totalBytes else task.downloaded
        bytes * 1000 / elapsedMs
    } else 0L
    val peak = samples.maxOfOrNull { it.bytesPerSec } ?: 0L
    var expanded by rememberSaveable(task.id) { mutableStateOf(false) }

    Column(Modifier.padding(horizontal = 16.dp)) {
        // ---- 四格统计
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardBg)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatCell("速度", formatSpeed(speed), Modifier.weight(1f), highlight = true)
            StatDivider()
            StatCell("平均速度", formatSpeed(avg), Modifier.weight(1f))
            StatDivider()
            StatCell("峰值速度", formatSpeed(peak), Modifier.weight(1f))
            StatDivider()
            StatCell("下载用时", etaShort(elapsedSec), Modifier.weight(1f))
        }

        Spacer(Modifier.height(10.dp))

        // ---- 曲线
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardBg)
                .padding(14.dp)
        ) {
            if (samples.size < 2) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "数据还不够画曲线\n开始下载几秒后会出图",
                        fontSize = 12.sp,
                        color = TextSub,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp
                    )
                }
            } else {
                val maxV = axisMax(samples)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    SpeedChart(
                        samples = samples,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 2.dp)
                    )
                    // 刻度直接压在图上（和参考一致），另开一列会把图挤窄
                    Column(
                        Modifier
                            .align(Alignment.TopStart)
                            .height(150.dp)
                            .padding(top = 1.dp, bottom = 1.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        AxisLabel(formatSpeed(maxV))
                        AxisLabel(formatSpeed(maxV / 2))
                        AxisLabel("0")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    Text("开始", fontSize = 10.sp, color = TextSub)
                    Spacer(Modifier.weight(1f))
                    Text(etaShort(elapsedSec), fontSize = 10.sp, color = TextSub)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ---- 分段详情
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardBg)
                .padding(14.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${runningThreads(task)}/${task.segments.size} 线程并发下载",
                    fontSize = 12.sp,
                    color = TextMain
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (expanded) "收起分段详情" else "显示分段详情",
                    fontSize = 12.sp,
                    color = TextMain,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.width(3.dp))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = TextSub,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.height(12.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                task.segments.forEach { seg ->
                    val ratio = if (seg.length > 0) {
                        (seg.downloaded.toFloat() / seg.length).coerceIn(0f, 1f)
                    } else 0f
                    Box(
                        Modifier
                            .size(width = 16.dp, height = 10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                when {
                                    seg.done -> SEG_DONE
                                    ratio > 0f -> SEG_PARTIAL
                                    else -> SEG_IDLE
                                }
                            )
                    )
                }
            }

            if (expanded) {
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    SegHeader("#", 26.dp)
                    SegHeader("状态", 58.dp)
                    SegHeader("已下载", null)
                    SegHeader("大小", 66.dp, alignEnd = true)
                }
                Spacer(Modifier.height(6.dp))
                task.segments.forEach { seg ->
                    val ratio = if (seg.length > 0) {
                        (seg.downloaded.toFloat() / seg.length).coerceIn(0f, 1f)
                    } else 0f
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${seg.index + 1}",
                            fontSize = 11.sp,
                            color = TextSub,
                            modifier = Modifier.width(26.dp)
                        )
                        Text(
                            text = when {
                                seg.done -> "已完成"
                                ratio > 0f -> "下载中"
                                else -> "未开始"
                            },
                            fontSize = 11.sp,
                            color = when {
                                seg.done -> TextMain
                                ratio > 0f -> Accent
                                else -> TextSub
                            },
                            modifier = Modifier.width(58.dp)
                        )
                        Box(
                            Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(TrackColor)
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(ratio)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(SEG_DONE)
                            )
                        }
                        Text(
                            text = formatSize(seg.length),
                            fontSize = 11.sp,
                            color = TextMain,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(66.dp)
                        )
                    }
                }
            }
        }
    }
}

/** 正在跑的线程数：暂停/完成时是 0，和参考里「0/34」的读法一致。 */
private fun runningThreads(task: DownloadTask): Int =
    if (task.status == TaskStatus.Running) activeConnections(task) else 0

@Composable
private fun StatDivider() {
    Box(
        Modifier
            .width(1.dp)
            .height(26.dp)
            .background(DividerColor)
    )
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier, highlight: Boolean = false) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (highlight) Accent else TextMain,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 10.sp, color = TextSub)
    }
}

@Composable
private fun AxisLabel(text: String) {
    Text(text = text, fontSize = 9.sp, color = TextSub)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.SegHeader(
    text: String,
    width: androidx.compose.ui.unit.Dp? = null,
    alignEnd: Boolean = false,
) {
    Text(
        text = text,
        fontSize = 10.sp,
        color = TextSub,
        textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
        modifier = if (width == null) Modifier.weight(1f) else Modifier.width(width)
    )
}

/**
 * 纵轴上限取 90 分位而不是峰值。
 * 64 条连接刚建立时会有一两秒的缓冲突发（远高于稳态），按峰值归一化会把
 * 后面整条曲线压成贴着底边的一条直线，什么都看不出来。
 */
private fun axisMax(samples: List<SpeedSample>): Long {
    if (samples.isEmpty()) return 1L
    val sorted = samples.map { it.bytesPerSec }.sorted()
    val idx = ((sorted.size - 1) * 0.9).toInt().coerceIn(0, sorted.lastIndex)
    return sorted[idx].coerceAtLeast(1L)
}

@Composable
private fun SpeedChart(samples: List<SpeedSample>, modifier: Modifier) {
    val maxV = axisMax(samples).toFloat()
    // 绘制 lambda 是 DrawScope，读不了 @Composable getter，先取好
    val accent = Accent
    val grid = DividerColor
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val dash = PathEffect.dashPathEffect(floatArrayOf(3f, 5f))
        // 点线网格（参考里就是虚线，实线会抢走折线的视觉重心）
        for (i in 0..2) {
            val y = h * i / 2f
            drawLine(
                color = grid,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1f,
                pathEffect = dash
            )
        }
        if (samples.size < 2) return@Canvas
        val stepX = w / (samples.size - 1)
        val points = samples.mapIndexed { i, s ->
            val ratio = (s.bytesPerSec / maxV).coerceIn(0f, 1f)
            Offset(i * stepX, h - ratio * (h * 0.9f))
        }

        val line = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        val area = Path().apply {
            addPath(line)
            lineTo(points.last().x, h)
            lineTo(points.first().x, h)
            close()
        }

        drawPath(
            path = area,
            brush = Brush.verticalGradient(
                listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.02f))
            )
        )
        drawPath(
            path = line,
            color = accent,
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
        drawCircle(accent, radius = 3.5.dp.toPx(), center = points.last())
    }
}

// ---------------------------------------------------------------- 高级

/**
 * 高级页就是「这个任务到底是什么」的原始信息，五行，不重排、不加工。
 * 状态/进度那些在常规页已经有了，这里不再重复。
 */
@Composable
private fun AdvancedContent(task: DownloadTask) {
    val saveDir = task.options.saveTreeUri ?: TaskManager.downloadDir.absolutePath

    Column(Modifier.padding(horizontal = 16.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(CardBg)
        ) {
            InfoRow("任务 ID", task.id, mono = true, alignStart = true)
            InfoRow("协议", "${schemeOf(task.url)} · ${hostOf(task.url)}")
            InfoRow("地址", task.url, mono = true, alignStart = true)
            InfoRow("保存目录", saveDir, mono = true, alignStart = true)
            InfoRow("大小", "${groupedBytes(task.totalBytes)} B", divider = false)
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    mono: Boolean = false,
    alignStart: Boolean = false,
    divider: Boolean = true,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text(label, fontSize = 12.sp, color = TextSub, modifier = Modifier.width(76.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                text = value,
                fontSize = 12.sp,
                color = TextMain,
                // 长值（地址、路径）左对齐才读得顺；短值靠右，和参考一致
                textAlign = if (alignStart) TextAlign.Start else TextAlign.End,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                lineHeight = 17.sp,
                modifier = Modifier.weight(1f)
            )
        }
        if (divider) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp)
                    .height(1.dp)
                    .background(DividerColor)
            )
        }
    }
}

// ---------------------------------------------------------------- 工具

private val TRACK: androidx.compose.ui.graphics.Color
    @androidx.compose.runtime.Composable get() = TrackColor
private val SEG_DONE: androidx.compose.ui.graphics.Color
    @androidx.compose.runtime.Composable get() = TextSub
private val SEG_PARTIAL: androidx.compose.ui.graphics.Color
    @androidx.compose.runtime.Composable get() = TextSub
private val SEG_IDLE: androidx.compose.ui.graphics.Color
    @androidx.compose.runtime.Composable get() = DividerColor

private fun statusLabel(s: TaskStatus): String = when (s) {
    TaskStatus.Running -> "下载中"
    TaskStatus.Queued -> "排队中"
    TaskStatus.Paused -> "已暂停"
    TaskStatus.Done -> "已完成"
    TaskStatus.Failed -> "失败"
}

@Composable
private fun statusColor(s: TaskStatus): Color = when (s) {
    TaskStatus.Running -> Accent
    TaskStatus.Queued -> TextSub
    TaskStatus.Paused -> Warn
    TaskStatus.Done -> Done
    TaskStatus.Failed -> Danger
}

/**
 * 路径读给用户看的，不是给程序看的。
 * MediaStore 发布出来的是 content://media/external/downloads/1000024534 这种，
 * 直接甩出来没人看得懂——它其实就是「下载」目录下的那个文件。
 */
private fun readablePath(task: DownloadTask): String {
    val uri = task.publicUri ?: return "${TaskManager.downloadDir.absolutePath}/${task.fileName}"
    return if (uri.contains("/media/")) {
        "Download/${task.fileName}"
    } else {
        // SAF 自选目录：只知道是用户挑的某个目录，具体位置由系统记着
        uri
    }
}

/**
 * 实际能开起来的连接数。
 * 连接再多也没有意义——未完成的分段比连接少时，多出来的槽位是空的。
 * 不写成「活跃连接」是因为这是按配置推算的上限，不是实测值。
 */
private fun activeConnections(task: DownloadTask): Int {
    if (task.status == TaskStatus.Done) return 0
    val configured = task.options.connections ?: task.segments.size
    val unfinished = task.segments.count { !it.done }
    return minOf(configured, unfinished).coerceAtLeast(0)
}

private fun schemeOf(url: String): String =
    if (url.startsWith("https", true)) "HTTPS" else "HTTP"

/** 精确字节数，带千分位：高级页要看的是「到底多少字节」，不是「1.0 GB」。 */
private fun groupedBytes(bytes: Long): String = String.format(Locale.US, "%,d", bytes)

private fun hostOf(url: String): String =
    runCatching { java.net.URL(url).host }.getOrDefault("").ifBlank { "-" }

private fun proxyLabel(task: DownloadTask): String = when (task.options.proxyMode) {
    ProxyMode.DIRECT -> "直连"
    ProxyMode.SYSTEM -> "系统代理"
    ProxyMode.GLOBAL -> "跟随全局"
    ProxyMode.CUSTOM -> task.options.proxySpec.ifBlank { "自定义" }
}

/** 剩余时间。速度算不出来时不要编一个数字出来。 */
private fun etaText(task: DownloadTask, speed: Long): String {
    if (task.status == TaskStatus.Done) return "已完成"
    if (speed <= 0L) return "--"
    val remain = (task.totalBytes - task.downloaded).coerceAtLeast(0)
    val secs = remain / speed
    return etaShort(secs)
}

private fun etaShort(seconds: Long): String = when {
    seconds <= 0 -> "--"
    seconds < 60 -> "$seconds 秒"
    seconds < 3600 -> "${seconds / 60} 分钟"
    else -> "${seconds / 3600} 小时 ${(seconds % 3600) / 60} 分"
}

private fun copyToClipboard(context: Context, text: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("url", text))
    }
}
