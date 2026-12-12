package com.woodearth.downloader.ui

import android.os.StatFs
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.material.icons.rounded.Check
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.LaunchIntake
import com.woodearth.downloader.core.DownloadTask
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskOptions
import com.woodearth.downloader.core.MeteredNotAllowedException
import com.woodearth.downloader.core.TaskStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 行分隔线。比 DividerColor 深一档——那个颜色压在 #F4F5F7 上几乎看不见。 */
private val RowDivider: androidx.compose.ui.graphics.Color
    @androidx.compose.runtime.Composable get() = DividerColor

/**
 * 左滑露出的删除区宽度。
 * 40dp 的按钮 + 12dp 间隙：划开后红按钮正好落在完成圈原来的位置，两者不重叠。
 */
private val DeleteActionWidth = 52.dp

/**
 * 行内上下留白。必须和 [TaskRow] 里的数字一致，删除按钮才能和行尾的完成圈
 * 落在同一根水平轴上——否则会差半个分段条的高度（实测差 6.5dp，很显眼）。
 */
private val RowTopInset = 14.dp   // 顶部分割线 1 + Row 上内边距 13
private val RowBottomInset = 27.dp // Row 下内边距 10 + SegmentBar 4 + 其下间距 13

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
    // 长按后要操作的任务 id
    var menuTask by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(Filter.All) }
    var showNew by remember { mutableStateOf(false) }
    // 左滑后露出删除按钮的那一行（同时只允许一行打开）
    var openedRow by remember { mutableStateOf<String?>(null) }
    // 待确认：清理历史 / 删除进行中的任务
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<DownloadTask?>(null) }
    // 剩余空间随下载推进一直在变，隔几秒重算一次就够
    var freeBytes by remember { mutableStateOf(0L) }

    val scope = rememberCoroutineScope()

    // 列表一往上滚，顶部那张大卡就收成一行：只留速度和活跃数。
    // 用 offset 而不是 index 判断，短列表滚不动时它一直是 0，不会误收。
    val listState = rememberLazyListState()
    val statusCollapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 32
        }
    }
    // 流量下点了下载、等用户确认的那一条：(地址, 参数, 是否还要跑插件)
    var pendingMetered by remember { mutableStateOf<Triple<String, TaskOptions, Boolean>?>(null) }

    // 多选。长按任务或点顶部「多选」进入；退出时清空选择。
    var multi by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 批量删除要确认，且区分「只删记录」和「连文件一起删」
    var confirmBatch by remember { mutableStateOf(false) }

    fun toggleSelected(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    // 多选时按返回先退出多选，不直接退出页面
    BackHandler(enabled = multi) {
        multi = false
        selected = emptySet()
    }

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
            android.util.Log.i("Intake", "collect url=$url")
            LaunchIntake.url.value = null
            try {
                TaskManager.add(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: MeteredNotAllowedException) {
                // 流量下不直接开始，先把这一条挂起来等确认
                pendingMetered = Triple(url, TaskOptions(), true)
            } catch (e: Exception) {
                android.util.Log.e("Intake", "add failed", e)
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

    // 长按图标选「新建任务」：直接弹出面板，不用再点一次加号
    LaunchedEffect(Unit) {
        LaunchIntake.newTask.collect { want ->
            if (!want) return@collect
            LaunchIntake.newTask.value = false
            showNew = true
        }
    }

    // collect 会一直挂着，不能和别的 collect 写在同一个 LaunchedEffect 里
    LaunchedEffect(Unit) {
        LaunchIntake.pauseAll.collect { want ->
            if (!want) return@collect
            android.util.Log.i("Pause", "pauseAll requested")
            LaunchIntake.pauseAll.value = false
            TaskManager.pauseAll()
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

    // 「清理」只针对已结束的记录
    val finishedCount = tasks.count {
        it.status == TaskStatus.Done || it.status == TaskStatus.Failed
    }

    // 换筛选就收起所有已经划开的行，免得残留一个红块在别处
    LaunchedEffect(filter) { openedRow = null }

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
            // 页面标题：和参考一样用大号字压住左上角。
            // 多选时标题换成「已选 N 项」，右边给全选/取消。
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (multi) "已选 ${selected.size} 项" else "下载",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextMain,
                    letterSpacing = (-1).sp
                )
                Spacer(Modifier.weight(1f))
                if (multi) {
                    val allIds = shown.map { it.id }.toSet()
                    Text(
                        text = if (selected.size == allIds.size && allIds.isNotEmpty()) "取消全选" else "全选",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                selected = if (selected.size == allIds.size) emptySet() else allIds
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "完成",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSub,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { multi = false; selected = emptySet() }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                } else if (shown.isNotEmpty()) {
                    Text(
                        text = "多选",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { multi = true; selected = emptySet() }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }

            StatusPanel(
                collapsed = statusCollapsed,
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

            // 「历史」+ 数量 + 清理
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
                if (finishedCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "·",
                        fontSize = 11.sp,
                        color = TextSub
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "清理",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { confirmClear = true }
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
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
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    // 底部留出 FAB 的位置，否则最后一行会被盖住
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 96.dp)
                ) {
                    itemsIndexed(shown, key = { _, t -> t.id }) { index, task ->
                        val checked = task.id in selected
                        val row: @Composable () -> Unit = {
                            TaskRow(
                                task = task,
                                isLast = index == shown.lastIndex,
                                selecting = multi,
                                checked = checked,
                                onClick = {
                                    when {
                                        // 多选时点行 = 切换选中
                                        multi -> toggleSelected(task.id)
                                        // 点正在划开的这一行 = 收回，不进详情
                                        openedRow == task.id -> openedRow = null
                                        else -> {
                                            openedRow = null
                                            TaskDetailState.openId = task.id
                                        }
                                    }
                                },
                                onLongClick = {
                                    if (multi) {
                                        toggleSelected(task.id)
                                    } else {
                                        // 长按直接进多选并选中这一行
                                        multi = true
                                        selected = setOf(task.id)
                                        openedRow = null
                                    }
                                },
                                onToggle = {
                                    if (task.status == TaskStatus.Running) {
                                        TaskManager.pause(task.id)
                                    } else {
                                        TaskManager.resume(task.id)
                                    }
                                },
                                onToggleCheck = { toggleSelected(task.id) },
                                onMore = { menuTask = task.id },
                            )
                        }
                        // 多选时不套左滑：行本身要用来切换选中，滑动会和点击打架
                        if (multi) {
                            Box(Modifier.fillMaxWidth()) { row() }
                        } else {
                            SwipeRevealRow(
                                open = openedRow == task.id,
                                onOpenChange = { open ->
                                    openedRow = if (open) task.id else null
                                },
                                onDelete = {
                                    openedRow = null
                                    // 一律确认：已完成的文件也是用户辛苦下的，不能划一下就没了
                                    confirmDelete = task
                                },
                            ) { row() }
                        }
                    }
                }
            }
        }

        menuTask?.let { id ->
            tasks.firstOrNull { it.id == id }?.let { task ->
                TaskActionSheet(task = task, onDismiss = { menuTask = null })
            }
        }

        // 多选时底部换成批量操作栏，FAB 让位（此时不该新建任务）
        if (multi) {
            val picked = tasks.filter { it.id in selected }
            val canPause = picked.any {
                it.status == TaskStatus.Running || it.status == TaskStatus.Queued
            }
            val canResume = picked.any {
                it.status == TaskStatus.Paused || it.status == TaskStatus.Failed
            }
            val hasSelection = picked.isNotEmpty()

            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardBg)
                    .border(1.dp, DividerColor, RoundedCornerShape(16.dp))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BatchAction(
                    label = "暂停",
                    icon = Icons.Rounded.Pause,
                    enabled = canPause,
                    onClick = {
                        picked.forEach { if (it.status != TaskStatus.Paused) TaskManager.pause(it.id) }
                        multi = false
                        selected = emptySet()
                    }
                )
                BatchAction(
                    label = "继续",
                    icon = Icons.Rounded.PlayArrow,
                    enabled = canResume,
                    onClick = {
                        picked.forEach { TaskManager.resume(it.id) }
                        multi = false
                        selected = emptySet()
                    }
                )
                BatchAction(
                    label = "删除",
                    icon = Icons.Rounded.DeleteOutline,
                    enabled = hasSelection,
                    danger = true,
                    onClick = { confirmBatch = true }
                )
            }
        } else {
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

        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                containerColor = CardBg,
                title = {
                    Text(
                        text = "清理历史记录",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextMain
                    )
                },
                text = {
                    Text(
                        text = "会移除 $finishedCount 条已结束的任务记录（完成 / 失败）。" +
                            "正在下载和暂停的任务不受影响，磁盘上的文件也不会删。",
                        fontSize = 13.sp,
                        color = TextSub,
                        lineHeight = 19.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClear = false
                        openedRow = null
                        TaskManager.clearFinished()
                    }) {
                        Text("清理", fontSize = 13.sp, color = Danger)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClear = false }) {
                        Text("取消", fontSize = 13.sp, color = TextSub)
                    }
                }
            )
        }

        confirmDelete?.let { task ->
            DeleteTaskDialog(
                task = task,
                onCancel = { confirmDelete = null },
                onTaskOnly = {
                    confirmDelete = null
                    openedRow = null
                    TaskManager.remove(task.id)
                },
                onTaskAndFile = {
                    confirmDelete = null
                    openedRow = null
                    TaskManager.removeWithFile(task.id)
                }
            )
        }

        pendingMetered?.let { (mUrl, mOpts, mPlugin) ->
            AlertDialog(
                onDismissRequest = { pendingMetered = null },
                containerColor = CardBg,
                title = {
                    Text(
                        text = "当前不是 Wi-Fi",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextMain
                    )
                },
                text = {
                    Text(
                        text = "设置里开了「仅 Wi-Fi 下载」。这条会走移动数据，确认继续？",
                        fontSize = 13.sp,
                        color = TextSub,
                        lineHeight = 19.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        pendingMetered = null
                        scope.launch {
                            try {
                                TaskManager.add(
                                    mUrl,
                                    options = mOpts,
                                    usePlugin = mPlugin,
                                    allowMetered = true
                                )
                            } catch (e: Exception) {
                                error = e.message ?: "创建任务失败"
                            }
                        }
                    }) {
                        Text("继续下载", fontSize = 13.sp, color = Danger)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingMetered = null }) {
                        Text("取消", fontSize = 13.sp, color = TextSub)
                    }
                }
            )
        }

        if (confirmBatch) {
            val count = selected.size
            AlertDialog(
                onDismissRequest = { confirmBatch = false },
                containerColor = CardBg,
                title = {
                    Text(
                        text = "删除 $count 项任务",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextMain
                    )
                },
                text = {
                    Text(
                        text = "正在下载的会先停下来。" +
                            "「只删记录」保留磁盘上的文件，「连文件删除」会一起清掉。",
                        fontSize = 13.sp,
                        color = TextSub,
                        lineHeight = 19.sp
                    )
                },
                confirmButton = {
                    Row {
                        TextButton(onClick = {
                            selected.forEach { TaskManager.removeWithFile(it) }
                            confirmBatch = false
                            multi = false
                            selected = emptySet()
                        }) {
                            Text("连文件删除", fontSize = 13.sp, color = Danger)
                        }
                        TextButton(onClick = {
                            selected.forEach { TaskManager.remove(it) }
                            confirmBatch = false
                            multi = false
                            selected = emptySet()
                        }) {
                            Text("只删记录", fontSize = 13.sp, color = Danger)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmBatch = false }) {
                        Text("取消", fontSize = 13.sp, color = TextSub)
                    }
                }
            )
        }
    }

    if (showNew) {
        NewTaskSheet(
            onDismiss = { showNew = false },
            onResolve = { link ->
                com.woodearth.downloader.core.plugin.PluginManager.resolveAll(link)
            },
            // 地址已经是解析后的直链，别再跑一遍插件
            onSubmit = { url, options ->
                try {
                    TaskManager.add(url, options = options, usePlugin = false)
                } catch (e: MeteredNotAllowedException) {
                    showNew = false
                    pendingMetered = Triple(url, options, false)
                }
            }
        )
    }
}

@Composable
private fun StatusPanel(
    collapsed: Boolean,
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

    // 列表往上翻的时候收成一行，滚回顶部再展开。
    // 同一个位置做淡入淡出 + 轻微上滑，高度由 SizeTransform 过渡，不会跳。
    AnimatedContent(
        targetState = collapsed,
        transitionSpec = {
            (fadeIn(tween(200)) + slideInVertically { -it / 8 })
                .togetherWith(fadeOut(tween(140)))
                .using(SizeTransform(clip = false))
        },
        label = "status-panel",
    ) { mini ->
        if (mini) {
            // 收起态：一行，只留速度和活跃数
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardBg)
                    .padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (active > 0) Done else TextSub.copy(alpha = 0.35f))
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = value,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextMain,
                    letterSpacing = (-0.5).sp
                )
                Spacer(Modifier.width(3.dp))
                Text(text = unit, fontSize = 11.sp, color = TextSub)
                Spacer(Modifier.weight(1f))
                Text(text = "活跃 $active", fontSize = 11.sp, color = TextSub)
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .border(1.2.dp, DividerColor, CircleShape)
                        .clickable(enabled = actionable) {
                            if (canPause) onPauseAll() else onResumeAll()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (canPause) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (canPause) "全部暂停" else "全部开始",
                        tint = if (actionable) TextMain else TextSub.copy(alpha = 0.5f),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        } else {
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
                            .border(1.5.dp, DividerColor, CircleShape)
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
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggle: () -> Unit,
    onToggleCheck: () -> Unit,
    onMore: () -> Unit,
) {
    val running = task.status == TaskStatus.Running
    // 不套卡片：任务行直接落在页面底色上，靠上下两条细线隔开
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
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
            // 多选模式下左侧换成勾选圈：不铺整块高亮，只动这一个圆圈
            if (selecting) {
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(if (checked) Accent else TrackColor)
                        .border(
                            width = if (checked) 0.dp else 1.dp,
                            // 边框不能用 DividerColor：深色下它和背景几乎同色，
                            // 未选中的圈会整片看不见。用次文字的半透明，两边都有轮廓。
                            color = TextSub.copy(alpha = 0.32f),
                            shape = CircleShape
                        )
                        .clickable(onClick = onToggleCheck),
                    contentAlignment = Alignment.Center
                ) {
                    if (checked) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "已选中",
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
            }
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
            // 多选时行尾整块都不放按钮：点行本身就是切换选中。
            // 尤其是 rowActionButton 对进行中的任务是「暂停」，留着会被误触。
            if (!selecting) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onMore),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = "更多操作",
                        tint = TextSub,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                RowActionButton(task = task, onToggle = onToggle)
            } else {
                Spacer(Modifier.width(40.dp))
            }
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
 * 多选时底部操作栏里的一个动作。不可用时压暗，但仍占位，避免按钮位置跳动。
 */
@Composable
private fun BatchAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> TextSub.copy(alpha = 0.38f)
        danger -> Danger
        else -> TextMain
    }
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(text = label, fontSize = 12.sp, color = tint)
    }
}

/**
 * 行尾操作按钮：外面一圈是下载进度，转满一整圈就是「下完了」。
 * 圆形描边比一块浅灰底的圆更容易看清边界，也让进度有了去处。
 */
@Composable
private fun RowActionButton(task: DownloadTask, onToggle: () -> Unit) {
    val running = task.status == TaskStatus.Running
    // Canvas 的绘制 lambda 是 DrawScope，读不了 @Composable getter，先取好
    val track = TrackColor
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
                color = track,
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

/**
 * 左滑露出「删除」按钮。
 *
 * 不用 SwipeToDismiss：那个是一划就删，手抖就没了。
 * 这里划开后会停住，再由用户点一下按钮——删除这种动作值得多一次确认。
 * 同一时刻只允许一行打开，由调用方的 openedRow 统一管。
 */
@Composable
private fun SwipeRevealRow(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    val widthPx = with(LocalDensity.current) { DeleteActionWidth.toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(open, widthPx) {
        offset.animateTo(if (open) -widthPx else 0f, tween(180))
    }

    Box(Modifier.fillMaxWidth()) {
        // 背景层：不铺红色色块，只留一个淡红圆按钮。
        // 上下内边距对齐 TaskRow 的正文区、靠右到边，圆心就和行尾完成圈同轴。
        Box(
            Modifier
                .matchParentSize()
                .padding(top = RowTopInset, bottom = RowBottomInset),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Danger.copy(alpha = 0.12f))
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除任务",
                    tint = Danger,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        // 内容层：必须不透明，否则滑开时红块会透出来
        Box(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .background(Bg)
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        scope.launch {
                            offset.snapTo((offset.value + delta).coerceIn(-widthPx, 0f))
                        }
                    },
                    onDragStopped = { velocity ->
                        // 甩得快按方向定；慢慢拖按有没有过半定
                        val shouldOpen =
                            if (abs(velocity) > 700f) velocity < 0
                            else offset.value < -widthPx / 2
                        offset.animateTo(if (shouldOpen) -widthPx else 0f, tween(160))
                        onOpenChange(shouldOpen)
                    }
                )
        ) {
            content()
        }
    }
}
