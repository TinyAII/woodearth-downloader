package com.woodearth.downloader.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 任务总线：进程内单例，持有引擎、持久化与所有任务的运行状态。
 * 界面只读 [tasks] / [speeds] 两个 StateFlow，不直接碰引擎。
 */
object TaskManager {
    /** 速度采样窗口：小于这个间隔的两次回调不重算，避免数字跳。 */
    private const val SPEED_WINDOW_MS = 500L
    /** 曲线采样间隔与保留时长：3 分钟足够看出「卡了一下」还是「一直慢」。 */
    private const val HISTORY_STEP_MS = 1000L
    private const val HISTORY_MAX = 180

    private var engine: DownloadEngine? = null
    private var store: TaskStore? = null
    /** 全局限速器：和引擎共享同一个实例，改设置时直接改它，不用重建引擎。 */
    private val limiter = RateLimiter()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val flags = ConcurrentHashMap<String, AtomicBoolean>()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val lastSample = ConcurrentHashMap<String, Pair<Long, Long>>()

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks

    private val _speeds = MutableStateFlow<Map<String, Long>>(emptyMap())
    val speeds: StateFlow<Map<String, Long>> = _speeds

    /** 速度曲线用的采样点。每个任务一条，约每秒一个，最多保留 3 分钟。 */
    private val _speedHistory = MutableStateFlow<Map<String, List<SpeedSample>>>(emptyMap())
    val speedHistory: StateFlow<Map<String, List<SpeedSample>>> = _speedHistory
    private val histograms = ConcurrentHashMap<String, ArrayDeque<SpeedSample>>()
    private val lastHistAt = ConcurrentHashMap<String, Long>()

    /** 上一次跑之前累计的活跃时长，以及本次开始跑的时刻。 */
    private val activeBase = ConcurrentHashMap<String, Long>()
    private val activeSince = ConcurrentHashMap<String, Long>()

    var downloadDir: File = File("")
        private set

    private var appContext: Context? = null

    fun init(context: Context) {
        if (engine != null) return
        appContext = context.applicationContext
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "Download")
        dir.mkdirs()
        downloadDir = dir
        val cfg = Settings.load(context)
        limiter.reconfigure(cfg.speedLimit)
        engine = DownloadEngine(dir, cfg, limiter)
        store = TaskStore(File(context.filesDir, "tasks.json"))
        // 自愈：早期探测不查状态码，服务器 403 的错误页被当成 1 字节文件建了任务，
        // 这些任务永远不可能完成，直接标成失败，别让它们赖在「下载中」里
        _tasks.value = store?.load().orEmpty().map { t ->
            if (t.totalBytes <= 1L && t.status != TaskStatus.Done) {
                t.copy(status = TaskStatus.Failed, error = "文件大小异常（服务器拒绝下载）")
            } else t
        }
        com.woodearth.downloader.core.plugin.PluginManager.init(context)
        // 仅 Wi-Fi 下载：切到流量就暂停，回到 Wi-Fi 自动继续
        NetworkGuard.start(context) { onWifi -> onNetworkChanged(onWifi) }
    }

    /** 用户改了设置：立刻生效于下一个任务，正在跑的不打断（限速则立即作用于在跑的任务）。 */
    fun applyConfig(context: Context, config: EngineConfig) {
        Settings.save(context, config)
        engine?.config = config
        limiter.reconfigure(config.speedLimit)
        // 上限调大了就把排队的放出去；刚打开「仅 Wi-Fi」而现在不是 Wi-Fi，就立刻停
        pump()
        onNetworkChanged(NetworkGuard.isWifi(context))
    }

    /**
     * 新建任务。探测失败会抛出，调用方接住显示错误。
     *
     * [headers] 是调用方手上现成的动态请求头（内嵌网页里的 Cookie / Referer / UA），
     * 优先级高于 [options] 里用户手填的那些。
     */
    suspend fun add(
        url: String,
        headers: Map<String, String> = emptyMap(),
        options: TaskOptions = TaskOptions(),
        /** 地址已经是插件解析过的直链时传 false，省掉一次重复解析。 */
        usePlugin: Boolean = true,
        /** 用户已经在确认框里点了「继续下载」，这一条允许走移动数据。 */
        allowMetered: Boolean = false,
    ) {
        val e = engine ?: error("未初始化")
        // 建任务前取一次最新设置：用户刚改完参数就能立刻生效
        appContext?.let { e.config = Settings.load(it) }

        // 这一步必须放在 probe 之前：probe 会真的发请求，
        // 用户在流量下还没确认，一个字节都不该走。
        val ctx = appContext
        if (!allowMetered && ctx != null && e.config.wifiOnly && !NetworkGuard.isWifi(ctx)) {
            throw MeteredNotAllowedException()
        }

        // 「跟随全局」在创建时解析成具体策略，任务从此自带代理配置——
        // 之后改全局代理不会影响已经在排队的任务。
        val opts = resolveGlobalProxy(options)
        val merged = opts.headers() + headers

        // 先跑插件：命中就换成真实地址，没命中或解析失败都用原链接——
        // 插件是加速器，不能成为下载的前置条件。
        // 只有「调用方自己带了动态头」时才跳过：那说明链接已经是登录态直链了。
        val target = if (usePlugin && headers.isEmpty()) {
            com.woodearth.downloader.core.plugin.PluginManager.resolve(url) ?: url
        } else {
            url
        }

        val probe = e.probe(target, merged)
        val task = e.plan(probe, merged, opts).copy(meteredAllowed = allowMetered)
        _tasks.update { it + task }
        persist()
        // 先把前台服务拉起来，再开始传输：否则切后台后进程可能被直接回收
        appContext?.let { com.woodearth.downloader.DownloadService.start(it) }
        start(task)
    }

    private fun resolveGlobalProxy(options: TaskOptions): TaskOptions {
        if (options.proxyMode != ProxyMode.GLOBAL) return options
        val global = appContext?.let { Settings.loadProxy(it) } ?: GlobalProxy()
        return options.copy(proxyMode = global.mode, proxySpec = global.spec)
    }

    /**
     * 非挂起入队：给 WebView 的下载回调这类「不在协程里、也不该绑界面生命周期」的场景用。
     * 回调切回主线程执行，方便直接改 UI 状态。
     */
    fun submit(
        url: String,
        headers: Map<String, String> = emptyMap(),
        options: TaskOptions = TaskOptions(),
        onDone: () -> Unit = {},
        onError: (Exception) -> Unit = {},
    ) {
        scope.launch {
            try {
                add(url, headers, options)
                withContext(Dispatchers.Main) { onDone() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("Submit", "add failed: " + e.message, e)
                withContext(Dispatchers.Main) { onError(e) }
            }
        }
    }

    fun pause(id: String) {
        flags[id]?.set(true)
        // 掐掉连接：阻塞中的 read 不会自己醒，只置标记要等好几秒
        engine?.abort(id)
        android.util.Log.i("Pause", "request $id")
        // 界面先变，别等引擎收尾。引擎返回的 Paused 会覆盖同一个状态，不冲突
        _tasks.update { list ->
            list.map {
                if (it.id == id && it.status == TaskStatus.Running) it.copy(status = TaskStatus.Paused) else it
            }
        }
    }

    /** 全部暂停：只在跑的任务需要停，排队/暂停的本来就不占带宽。 */
    fun pauseAll() {
        _tasks.value.filter { it.status == TaskStatus.Running }.forEach { pause(it.id) }
    }

    /** 全部开始：把暂停的和失败的都拉起来。已完成的不动。 */
    fun resumeAll() {
        _tasks.value
            .filter { it.status == TaskStatus.Paused || it.status == TaskStatus.Failed }
            .forEach { resume(it.id, force = false) }
    }

    /**
     * 开始/继续一个任务。
     *
     * [force] 默认为 true：这是用户亲手点的，直接突破并发上限。
     * 自动恢复（全部继续、从流量回到 Wi-Fi）要传 false，走正常排队，
     * 否则一次拉起一堆，等于把上限废掉。
     */
    fun resume(id: String, force: Boolean = true) {
        val task = _tasks.value.firstOrNull { it.id == id } ?: return
        networkPaused.remove(id)
        if (task.status == TaskStatus.Done) return
        if (jobs.containsKey(id)) return
        appContext?.let { com.woodearth.downloader.DownloadService.start(it) }
        start(task, force = force)
    }

    /**
     * 优先下载：插到队首；如果并发名额已经满了，就让最早开始的那个先让位。
     *
     * 光改队列顺序没用——名额满了它一样起不来，用户点完会觉得没反应。
     */
    fun prioritize(id: String) {
        val task = _tasks.value.firstOrNull { it.id == id } ?: return
        if (task.status == TaskStatus.Done) return
        favored.add(id)
        if (jobs.containsKey(id)) return          // 已经在跑，无需抢

        if (jobs.size < maxConcurrent()) {
            start(task)
            return
        }
        // 名额满：停掉一个「没被优先」的，把位置让出来
        val victim = _tasks.value
            .filter { it.status == TaskStatus.Running && it.id !in favored }
            .minByOrNull { it.createdAt }
        victim?.let { pause(it.id) }
        _tasks.update { list ->
            list.map { if (it.id == id) it.copy(status = TaskStatus.Queued) else it }
        }
        // 等暂停真正落地后再开，交给 pump（job 结束时会被调用）
        jobs.keys.toList().let { if (it.isEmpty()) start(task) }
    }

    /** 改名。工作目录里已经有文件就一起改，已发布到系统下载目录的不动。 */
    fun rename(id: String, newName: String) {
        val task = _tasks.value.firstOrNull { it.id == id } ?: return
        val clean = sanitizeName(newName)
        if (clean.isBlank() || clean == task.fileName) return
        val old = File(downloadDir, task.fileName)
        if (old.exists()) {
            runCatching { old.renameTo(File(downloadDir, clean)) }
        }
        _tasks.update { list ->
            list.map { if (it.id == id) it.copy(fileName = clean) else it }
        }
        persist()
    }

    /**
     * 换下载源：地址变了，分片信息全部作废，按新地址重新探测一次再排队。
     * 已经下好的部分没法复用（不同文件），所以进度从 0 开始。
     */
    suspend fun replaceSource(id: String, url: String) {
        val task = _tasks.value.firstOrNull { it.id == id } ?: return
        val e = engine ?: return
        if (task.status == TaskStatus.Running) pause(id)
        val probe = e.probe(url, task.options.headers(), e.proxyOf(task.options))
        val fresh = e.plan(
            probe,
            task.options.headers(),
            task.options.copy(fileName = task.fileName),
        ).copy(id = task.id, createdAt = task.createdAt)
        favored.remove(id)
        _tasks.update { list -> list.map { if (it.id == id) fresh else it } }
        persist()
        start(fresh)
    }

    /** 连文件一起删：工作目录、系统下载目录、用户指定的 SAF 目录，能删的都删。 */
    fun removeWithFile(id: String) {
        val task = _tasks.value.firstOrNull { it.id == id } ?: return
        val ctx = appContext
        runCatching { File(downloadDir, task.fileName).delete() }

        task.publicUri?.let { uriStr ->
            runCatching {
                ctx?.contentResolver?.delete(android.net.Uri.parse(uriStr), null, null)
            }
        }

        val tree = task.options.saveTreeUri
        if (!tree.isNullOrBlank()) {
            runCatching {
                val treeUri = android.net.Uri.parse(tree)
                val rootId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                val child = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                    treeUri, "$rootId/${task.fileName}"
                )
                android.provider.DocumentsContract.deleteDocument(
                    ctx!!.contentResolver, child
                )
            }
        }
        remove(id)
    }

    private fun sanitizeName(raw: String): String = raw.trim()
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .take(120)

    /** 只移除任务，不删已下载的文件。 */
    fun remove(id: String) {
        drop(id)
        persist()
    }

    /**
     * 清掉所有**已结束**的任务记录（完成 / 失败）。
     * 正在下载、排队、暂停的任务一律不动，磁盘上的文件也一个不删。
     * @return 清掉的条数
     */
    fun clearFinished(): Int {
        val victims = _tasks.value.filter {
            it.status == TaskStatus.Done || it.status == TaskStatus.Failed
        }
        if (victims.isEmpty()) return 0
        victims.forEach { drop(it.id) }
        persist()
        return victims.size
    }

    /** 把一条任务的运行时痕迹全部抹掉，但不落盘——批量删的时候由调用方统一 persist。 */
    private fun drop(id: String) {
        favored.remove(id)
        flags[id]?.set(true)
        jobs[id]?.cancel()
        _tasks.update { list -> list.filterNot { it.id == id } }
        _speeds.update { it - id }
        lastSample.remove(id)
        histograms.remove(id)
        lastHistAt.remove(id)
        activeBase.remove(id)
        activeSince.remove(id)
        _speedHistory.update { it - id }
    }

    /** 只在 Wi-Fi 下下载时，被网络切换暂停的任务。内存里记，不写进存档。 */
    private val networkPaused = mutableSetOf<String>()

    /** 用户点过「优先下载」的任务：排队时插到最前面。 */
    private val favored = mutableSetOf<String>()

    private fun maxConcurrent(): Int = engine?.config?.maxConcurrentTasks ?: 2

    private fun start(task: DownloadTask, force: Boolean = false) {
        val e = engine ?: return
        // 同时跑几个要设上限：每个任务自己还开 connections 条连接，
        // 5 个任务 × 32 连接 = 160 条，手机和服务器都受不了。
        // 但用户亲手点了「开始」就是明确意图——这一条直接给名额，
        // 哪怕暂时超过上限，也不该出现「点了没反应」。
        if (!force && jobs.size >= maxConcurrent()) {
            android.util.Log.i("Queue", "queued ${task.id} jobs=${jobs.size} max=${maxConcurrent()}")
            _tasks.update { list ->
                list.map {
                    if (it.id == task.id && it.status != TaskStatus.Running) {
                        it.copy(status = TaskStatus.Queued)
                    } else it
                }
            }
            return
        }
        val flag = AtomicBoolean(false)
        flags[task.id] = flag
        // 计时从「真正开始跑」算，排队和暂停的时间不计入
        activeBase.putIfAbsent(task.id, task.activeMillis)
        activeSince[task.id] = System.currentTimeMillis()
        val job = scope.launch {
            val running = task.copy(status = TaskStatus.Running)
            _tasks.update { list -> list.map { if (it.id == running.id) running else it } }

            val final = e.run(running, flag) { snapshot ->
                val snap = snapshot.copy(activeMillis = activeNow(task.id, snapshot.activeMillis))
                _tasks.update { list -> list.map { if (it.id == snap.id) snap else it } }
                sampleSpeed(snap)
                persistThrottled()
            }

            // 这一轮跑完了（成功 / 暂停 / 失败都算），把时长定死
            val elapsed = activeNow(task.id, final.activeMillis)
            activeBase[task.id] = elapsed
            activeSince.remove(task.id)

            // 下载完成 → 发布到公共 Download 目录。
            // 复制放在 IO 线程，界面此时已显示"已完成"，只是点开还差一步。
            var result = final.copy(activeMillis = elapsed)
            val ctx = appContext
            if (final.status == TaskStatus.Done && ctx != null && final.publicUri == null) {
                val file = File(downloadDir, final.fileName)
                val uri = withContext(Dispatchers.IO) {
                    val tree = final.options.saveTreeUri
                    // 用户指定了目录就存到那里；失败退回公共 Download，别把文件弄丢
                    if (!tree.isNullOrBlank()) {
                        Downloads.publishToTree(ctx, file, tree) ?: Downloads.publish(ctx, file, engine?.config?.onConflict ?: 0)
                    } else {
                        Downloads.publish(ctx, file, engine?.config?.onConflict ?: 0)
                    }
                }
                if (uri != null) result = result.copy(publicUri = uri)
            }

            _tasks.update { list -> list.map { if (it.id == result.id) result else it } }
            sampleSpeed(result)
            flags.remove(task.id)
            jobs.remove(task.id)
            persist()
            pump()
        }
        jobs[task.id] = job
    }

    /** 有空位就把最早排队的拉起来（按创建时间，先来先跑）。 */
    private fun pump() {
        while (jobs.size < maxConcurrent()) {
            android.util.Log.i("Queue", "pump jobs=${jobs.size} max=${maxConcurrent()}")
            val next = _tasks.value
                .filter { it.status == TaskStatus.Queued && !jobs.containsKey(it.id) }
                .minWithOrNull(
                    compareByDescending<DownloadTask> { it.id in favored }
                        .thenBy { it.createdAt }
                ) ?: return
            start(next)
        }
    }

    /**
     * 网络变化时被调用。返回是否动过任务。
     *
     * 只处理「因为没 Wi-Fi 而暂停」的任务，用户自己暂停的一条都不碰——
     * 否则回到 Wi-Fi 会把用户故意停下的任务全拉起来。
     */
    fun onNetworkChanged(onWifi: Boolean) {
        val wifiOnly = engine?.config?.wifiOnly ?: false
        if (!wifiOnly) return
        if (!onWifi) {
            _tasks.value
                .filter { it.status == TaskStatus.Running && !it.meteredAllowed }
                .forEach {
                    networkPaused.add(it.id)
                    pause(it.id)
                }
        } else {
            val back = networkPaused.toList()
            networkPaused.clear()
            back.forEach { id ->
                val t = _tasks.value.firstOrNull { it.id == id } ?: return@forEach
                if (t.status == TaskStatus.Paused) resume(id, force = false)
            }
        }
    }

    /** 用户手动开始/暂停时，把它从「网络暂停」名单里摘掉，避免自动恢复时打架。 */
    fun forgetNetworkPause(id: String) {
        networkPaused.remove(id)
    }

    /** 当前累计活跃时长：上次累计 + 本轮已经跑了多久。 */
    private fun activeNow(id: String, fallback: Long): Long {
        val base = activeBase[id] ?: 0L
        val since = activeSince[id] ?: return maxOf(base, fallback)
        return base + (System.currentTimeMillis() - since)
    }

    private fun sampleSpeed(task: DownloadTask) {
        if (task.status != TaskStatus.Running) {
            _speeds.update { it - task.id }
            lastSample.remove(task.id)
            return
        }
        val now = System.currentTimeMillis()
        val prev = lastSample[task.id]
        if (prev == null) {
            lastSample[task.id] = task.downloaded to now
            return
        }
        val dt = now - prev.second
        if (dt < SPEED_WINDOW_MS) return
        val delta = (task.downloaded - prev.first).coerceAtLeast(0)
        val speed = if (dt > 0) delta * 1000 / dt else 0L
        lastSample[task.id] = task.downloaded to now
        _speeds.update { it + (task.id to speed) }
        recordHistory(task.id, speed, now)
    }

    /**
     * 速度曲线采样。界面上看的是「每秒一个点」，而 [sampleSpeed] 每 500ms 就会来一次，
     * 所以这里再节流一道：同一秒内只记第一个点，避免曲线抖动成毛刺。
     */
    private fun recordHistory(id: String, speed: Long, now: Long) {
        val lastAt = lastHistAt[id] ?: 0L
        if (now - lastAt < HISTORY_STEP_MS) return
        lastHistAt[id] = now
        val deque = histograms.getOrPut(id) { ArrayDeque() }
        deque.addLast(SpeedSample(now, speed))
        while (deque.size > HISTORY_MAX) deque.removeFirst()
        _speedHistory.update { it + (id to deque.toList()) }
    }

    private var lastPersistAt = 0L

    /**
     * 下载过程中定期落盘。进程被系统杀掉时不会走收尾逻辑，
     * 不这样做元数据就停在任务创建那一刻，续传等于从头。
     * 3 秒的窗口意味着最多重下几秒的数据，换取不为每个缓冲区写盘。
     */
    private fun persistThrottled() {
        val now = System.currentTimeMillis()
        if (now - lastPersistAt < 3000L) return
        lastPersistAt = now
        persist()
    }

    private fun persist() {
        val s = store ?: return
        val snapshot = _tasks.value
        scope.launch(Dispatchers.IO) { s.save(snapshot) }
    }
}


/**
 * 「仅 Wi-Fi」开着、当前是移动数据、用户还没确认时抛出。
 * 界面接到就弹一次确认框；用户点「继续下载」后，带 allowMetered=true 再调一次 add。
 *
 * 这个异常必须在 probe 之前抛，否则探测那一步已经把流量用掉了。
 */
class MeteredNotAllowedException : Exception("需要确认是否使用移动数据")
