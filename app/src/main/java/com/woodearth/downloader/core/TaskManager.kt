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
        _tasks.value = store?.load().orEmpty()
        com.woodearth.downloader.core.plugin.PluginManager.init(context)
    }

    /** 用户改了设置：立刻生效于下一个任务，正在跑的不打断（限速则立即作用于在跑的任务）。 */
    fun applyConfig(context: Context, config: EngineConfig) {
        Settings.save(context, config)
        engine?.config = config
        limiter.reconfigure(config.speedLimit)
    }

    /** 新建任务。探测失败会抛出，调用方接住显示错误。 */
    suspend fun add(url: String, headers: Map<String, String> = emptyMap()) {
        val e = engine ?: error("未初始化")
        // 建任务前取一次最新设置：用户刚改完参数就能立刻生效
        appContext?.let { e.config = Settings.load(it) }

        // 先跑插件：命中就换成真实地址，没命中或解析失败都用原链接——
        // 插件是加速器，不能成为下载的前置条件。
        val target = if (headers.isEmpty()) {
            com.woodearth.downloader.core.plugin.PluginManager.resolve(url) ?: url
        } else {
            // 带 Cookie 的链接来自内嵌网页，说明是登录态直链，不再走规则插件
            url
        }

        val probe = e.probe(target, headers)
        val task = e.plan(probe, headers)
        _tasks.update { it + task }
        persist()
        // 先把前台服务拉起来，再开始传输：否则切后台后进程可能被直接回收
        appContext?.let { com.woodearth.downloader.DownloadService.start(it) }
        start(task)
    }

    /**
     * 非挂起入队：给 WebView 的下载回调这类「不在协程里、也不该绑界面生命周期」的场景用。
     * 回调切回主线程执行，方便直接改 UI 状态。
     */
    fun submit(
        url: String,
        headers: Map<String, String> = emptyMap(),
        onDone: () -> Unit = {},
        onError: (Exception) -> Unit = {},
    ) {
        scope.launch {
            try {
                add(url, headers)
                withContext(Dispatchers.Main) { onDone() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onError(e) }
            }
        }
    }

    fun pause(id: String) {
        flags[id]?.set(true)
    }

    fun resume(id: String) {
        val task = _tasks.value.firstOrNull { it.id == id } ?: return
        if (task.status == TaskStatus.Done) return
        if (jobs.containsKey(id)) return
        appContext?.let { com.woodearth.downloader.DownloadService.start(it) }
        start(task)
    }

    /** 只移除任务，不删已下载的文件。 */
    fun remove(id: String) {
        flags[id]?.set(true)
        jobs[id]?.cancel()
        _tasks.update { list -> list.filterNot { it.id == id } }
        _speeds.update { it - id }
        lastSample.remove(id)
        persist()
    }

    private fun start(task: DownloadTask) {
        val e = engine ?: return
        val flag = AtomicBoolean(false)
        flags[task.id] = flag
        val job = scope.launch {
            val running = task.copy(status = TaskStatus.Running)
            _tasks.update { list -> list.map { if (it.id == running.id) running else it } }

            val final = e.run(running, flag) { snapshot ->
                _tasks.update { list -> list.map { if (it.id == snapshot.id) snapshot else it } }
                sampleSpeed(snapshot)
                persistThrottled()
            }

            // 下载完成 → 发布到公共 Download 目录。
            // 复制放在 IO 线程，界面此时已显示"已完成"，只是点开还差一步。
            var result = final
            val ctx = appContext
            if (final.status == TaskStatus.Done && ctx != null && final.publicUri == null) {
                val file = File(downloadDir, final.fileName)
                val uri = withContext(Dispatchers.IO) { Downloads.publish(ctx, file) }
                if (uri != null) result = final.copy(publicUri = uri)
            }

            _tasks.update { list -> list.map { if (it.id == result.id) result else it } }
            sampleSpeed(result)
            flags.remove(task.id)
            jobs.remove(task.id)
            persist()
        }
        jobs[task.id] = job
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
