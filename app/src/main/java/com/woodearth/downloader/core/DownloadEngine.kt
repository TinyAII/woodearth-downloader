package com.woodearth.downloader.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReference

/**
 * HTTP/HTTPS 分段下载引擎。
 *
 * 工作方式：
 *  1. 探测（Range: bytes=0-0）拿总大小、是否支持分段、重定向后的最终地址与文件名；
 *  2. 按 [connectionCount] 切分字节区间，每段一个协程，用 FileChannel 的**定位写**并发落盘
 *     （write(buffer, position) 是 pread 语义，多线程同时写同一文件的不同区间是安全的）；
 *  3. 每段的进度存在 AtomicLongArray，界面读快照；断点续传时从 start+downloaded 续；
 *  4. 不支持 Range 的服务器退化成单线程。
 */
class DownloadEngine(
    private val saveDir: File,
    /** 可变：用户改设置后，下一个任务立刻按新参数跑（已在跑的任务不受影响）。 */
    var config: EngineConfig = EngineConfig(),
    /** 全局限速器：所有任务、所有连接共享同一个额度。 */
    private val limiter: RateLimiter = RateLimiter(),
) {
    companion object {
        private const val BUFFER = 64 * 1024
        /** UI 节流：每读完 64KB 就回调一次太密，合并到 ~7 帧/秒。 */
        private const val UI_THROTTLE_MS = 150L
        private const val MAX_RETRY = 3
        private const val CONNECT_TIMEOUT = 20_000
        private const val READ_TIMEOUT = 30_000
    }

    /** 探测，失败抛 IOException。[headers] 会带上 Cookie / Referer 这些站点登录态。 */
    suspend fun probe(
        url: String,
        headers: Map<String, String> = emptyMap(),
        proxy: Proxy? = null,
    ): ProbeResult = withContext(Dispatchers.IO) {
        // 探测一律用 GET + Range:0-0。
        //
        // 以前是先发 HEAD，拿不到再补一次 Range——一批站点直接废掉：
        // 有的服务器禁止 HEAD（回 403），有的把 HEAD 302 指回自己形成死循环
        // （HttpURLConnection 跟到第 20 次就抛 "Too many follow-up requests"）。
        // 同一个地址用 GET 却完全正常。多花一次请求，换来不误判。
        val conn = open(url, headers, proxy)
        conn.setRequestProperty("Range", "bytes=0-0")
        var code = 0
        var contentRange: String? = null
        try {
            conn.connect()
            code = conn.responseCode
            contentRange = conn.getHeaderField("Content-Range")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            conn.disconnect()
            throw if (e is java.net.ProtocolException) {
                IOException("这个地址跳转异常（服务器反复跳回自己），换个地址或链接试试", e)
            } else {
                e
            }
        }

        if (code >= 400) {
            conn.disconnect()
            throw HttpStatusException(code, "服务器拒绝：HTTP $code")
        }

        val finalUrl = conn.url.toString()
        // 206 且带 Content-Range 才算真支持分段
        val rangeOk = code == HttpURLConnection.HTTP_PARTIAL && contentRange != null
        var length = -1L
        if (rangeOk) {
            // Content-Range: bytes 0-0/12345 → 取斜杠后面的总长度
            length = contentRange!!.substringAfterLast('/', "").trim().toLongOrNull() ?: -1L
        }
        if (length <= 0) {
            // 不支持分段（整份返回 200）时，Content-Length 就是总长
            length = conn.contentLengthLong
        }
        val name = fileNameFrom(finalUrl, conn.getHeaderField("Content-Disposition"))

        // 只要响应头，正文一个字节都不读：不支持 Range 的服务器会准备传整个文件
        conn.disconnect()

        if (length <= 0) {
            throw IOException("无法确定文件大小，可能是不支持直接下载的页面")
        }

        ProbeResult(
            url = finalUrl,
            fileName = name?.takeIf { it.isNotBlank() } ?: "download-${System.currentTimeMillis()}",
            totalBytes = length,
            supportsRange = rangeOk,
        )
    }

    /** 按探测结果切分任务。[options] 里的分片/连接数/重命名会覆盖全局设置。 */
    fun plan(
        probe: ProbeResult,
        headers: Map<String, String> = emptyMap(),
        options: TaskOptions = TaskOptions(),
    ): DownloadTask {
        val wantedSegments = options.segments ?: config.segments
        val segments = buildSegments(probe.totalBytes, probe.supportsRange, wantedSegments)
        return DownloadTask(
            // 用 UUID 而不是时间戳：同一毫秒内建两个任务会撞 id，
            // 列表用 id 当 key，撞了就会张冠李戴
            id = java.util.UUID.randomUUID().toString(),
            url = probe.url,
            fileName = uniqueName(fileNameOf(probe, options)),
            totalBytes = probe.totalBytes,
            status = TaskStatus.Queued,
            segments = segments,
            supportsRange = probe.supportsRange,
            createdAt = System.currentTimeMillis(),
            requestHeaders = headers,
            // 把实际生效的分片/连接数写死进任务：任务从此自包含，
            // 之后再改全局设置也不会让一个半成品任务的参数前后不一致。
            options = options.copy(
                segments = segments.size,
                connections = options.connections ?: config.connections,
            ),
        )
    }

    /**
     * 用户填了重命名就用它，但没写扩展名时补上原名的扩展名——
     * 用户输入「我的视频」不该得到一个没有后缀、点不开的文件。
     */
    private fun fileNameOf(probe: ProbeResult, options: TaskOptions): String {
        val raw = options.fileName.trim()
        val serverName = sanitize(probe.fileName)
        if (raw.isEmpty()) return serverName
        val cleaned = sanitize(raw)
        if (cleaned.contains('.')) return cleaned
        val ext = serverName.substringAfterLast('.', "")
        return if (ext.isBlank()) cleaned else "$cleaned.$ext"
    }

    /** 同名文件已存在就加序号：否则两个任务会往同一个文件里写，互相破坏。 */
    private fun uniqueName(base: String): String {
        if (!File(saveDir, base).exists()) return base
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val ext = if (dot > 0) base.substring(dot) else ""
        var i = 1
        while (File(saveDir, "$stem ($i)$ext").exists()) {
            i++
        }
        return "$stem ($i)$ext"
    }

    private fun buildSegments(total: Long, rangeOk: Boolean, wanted: Int): List<Segment> {
        if (!rangeOk || total <= config.minSegmentBytes) {
            return listOf(Segment(0, 0L, total - 1))
        }
        // 段数不能多于「总大小 / 最小段」：否则每段太小，握手成本盖过并行收益
        val maxBySize = (total / config.minSegmentBytes).toInt().coerceAtLeast(1)
        val count = minOf(wanted.coerceAtLeast(1), maxBySize)
        val chunk = total / count
        return (0 until count).map { i ->
            val start = i * chunk
            val end = if (i == count - 1) total - 1 else (start + chunk - 1)
            Segment(index = i, start = start, end = end)
        }
    }

    /**
     * 执行下载。返回最终快照；过程中每个缓冲区都回调一次 [onUpdate]。
     * [cancel] 置 true 时尽快停下，已下载的部分保留，供续传。
     */
    suspend fun run(
        initial: DownloadTask,
        cancel: AtomicBoolean,
        onUpdate: (DownloadTask) -> Unit,
    ): DownloadTask = withContext(Dispatchers.IO) {
        val target = File(saveDir, initial.fileName)
        target.parentFile?.mkdirs()

        val progress = AtomicLongArray(initial.segments.size).apply {
            initial.segments.forEach { set(it.index, it.downloaded) }
        }
        val current = AtomicReference(initial.copy(status = TaskStatus.Running))

        var lastPublishAt = 0L
        fun publishNow() {
            val base = current.get()
            val snapshot = base.copy(
                segments = base.segments.map { seg ->
                    seg.copy(downloaded = progress.get(seg.index))
                },
                // 已经点了暂停就别再往界面上推 Running，否则会闪回「下载中」
                status = if (cancel.get()) TaskStatus.Paused else base.status
            )
            current.set(snapshot)
            onUpdate(snapshot)
        }
        fun publish() {
            val now = System.currentTimeMillis()
            if (now - lastPublishAt < UI_THROTTLE_MS) return
            lastPublishAt = now
            publishNow()
        }

        FileChannel.open(
            target.toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        ).use { channel ->
            // 不做预分配：FileChannel 的定位写会自动扩展文件。
            // 也绝不能用 truncate——续传时磁盘上已有上次下载的数据，
            // 清掉会让「元数据记着 49%」和「文件其实是空的」对不上，续完就是一个坏文件。

            publish()
            // 分片排成队列，连接数就是并发槽位：槽满即排队，一块下完立刻接下一块。
            // 这样 segments 和 connections 才是两个独立的量——不是"段数=连接数"。
            // 连接数优先用任务自己的（新建下载里可以单独指定），没填才用全局。
            val wantedConnections = initial.options.connections ?: config.connections
            // 0 表示自动：先开几条，跑起来看服务器给不给力，给力就继续加
            val auto = wantedConnections <= 0
            val cap = config.autoMaxConnections.coerceIn(2, 64)
            val startAt = if (auto) minOf(com.woodearth.downloader.core.EngineConfig.AUTO_START, cap)
            else wantedConnections.coerceAtLeast(1)
            // 自动模式要能后来加连接，闸门上限必须是 cap，初始只放 startAt 个。
            // 写成 Semaphore(startAt) 的话，adjustConnections 里第一次 release 就抛
            // IllegalStateException("The number of released permits cannot be greater than 4")
            // ——kotlinx 的 release 不允许超过构造时的许可总数。
            val gate = if (auto) Semaphore(cap, cap - startAt) else Semaphore(startAt)
            val proxy = proxyOf(initial.options)
            val result = coroutineScope {
                // 自动加连接：下载期间一直在测「再加一条还有没有用」。
                val adjust = if (auto) {
                    launch { adjustConnections(gate, startAt, cap, progress) }
                } else {
                    null
                }
                val segResults = initial.segments
                    .filterNot { it.done }
                    .map { seg ->
                        async {
                            gate.withPermit {
                                runCatching {
                                    fetchSegment(initial, seg, channel, progress, cancel, proxy, ::publish)
                                }
                            }
                        }
                    }
                    .awaitAll()
                // 分段全下完就立刻收掉探测协程。
                // coroutineScope 会等所有子协程，不取消的话它还要把
                // 2.5 秒一轮的窗口睡完（小文件要连睡两三轮），
                // 表现就是「几 KB 的图都要在 99% 卡好几秒，然后突然完成」。
                adjust?.cancel()
                segResults
            }

            val failure = result.firstOrNull { it.isFailure }?.exceptionOrNull()
            val cancelled = cancel.get()

            val finished = current.get().copy(
                segments = initial.segments.map { seg ->
                    seg.copy(downloaded = progress.get(seg.index))
                }
            )

            if (cancelled) android.util.Log.i("Pause", "settled ${initial.id}")
            val outcome = when {
                // 暂停优先：abort 掐断连接必然抛异常，不能记成失败
                cancelled -> finished.copy(status = TaskStatus.Paused)
                failure != null -> finished.copy(status = TaskStatus.Failed, error = failure.message ?: "下载失败")
                finished.segments.all { it.done } -> {
                    // 分段都报完成，但磁盘上未必真有这么多字节：服务器回了错误页、
                    // 或者被中间设备改写，长度对得上内容却是坏的。
                    // 这里核一次文件大小，对不上就当失败，别把一个坏文件标成「已完成」。
                    val onDisk = runCatching { target.length() }.getOrDefault(-1L)
                    if (finished.totalBytes > 0 && onDisk != finished.totalBytes) {
                        android.util.Log.w(
                            "Verify",
                            "size mismatch id=" + initial.id + " expect=" + finished.totalBytes + " actual=" + onDisk
                        )
                        finished.copy(
                            status = TaskStatus.Failed,
                            error = "文件不完整（磁盘 ${onDisk} 字节，应为 ${finished.totalBytes} 字节），可重下"
                        )
                    } else {
                        finished.copy(status = TaskStatus.Done)
                    }
                }
                else -> finished.copy(status = TaskStatus.Paused)
            }
            android.util.Log.i(
                "DlSeg",
                "settle id=${initial.id.take(8)} status=${outcome.status} " +
                    "onDisk=${runCatching { target.length() }.getOrDefault(-1L)}/${initial.totalBytes} " +
                    "segments=${outcome.segments.count { it.done }}/${outcome.segments.size}"
            )
            outcome.also {
                current.set(it)
                onUpdate(it)
            }
        }
    }

    /**
     * 自动模式：按目标服务器的实际表现逐级加连接。
     *
     * 判据只有一个——**加完之后整体吞吐有没有真的变快**。
     * 每 2.5 秒看一次窗口，比上一轮快 10% 以上就再加一条，
     * 连续两轮没提升就收手（说明已经到了这台服务器的上限）。
     *
     * 只加不减：备用的 8 条连接让我们有能力判断"再加还有没有用"，
     * 但退回去既省不了多少资源，又会让进度曲线难看。
     */
    private suspend fun adjustConnections(
        gate: Semaphore,
        startAt: Int,
        cap: Int,
        progress: AtomicLongArray,
    ) {
        fun bytes(): Long {
            var sum = 0L
            for (i in 0 until progress.length()) sum += progress.get(i)
            return sum
        }

        val windowMs = 2_500L
        var permits = startAt
        var lastBytes = bytes()
        var lastSpeed = 0.0
        var flat = 0

        while (permits < cap && kotlinx.coroutines.currentCoroutineContext().isActive) {
            kotlinx.coroutines.delay(windowMs)
            if (!kotlinx.coroutines.currentCoroutineContext().isActive) return
            val now = bytes()
            val speed = (now - lastBytes).toDouble() / (windowMs / 1000.0)
            lastBytes = now

            if (speed <= 0.0) return          // 完全没进展，加连接也没用
            if (lastSpeed == 0.0) {           // 第一窗只当基准
                lastSpeed = speed
                continue
            }
            if (speed > lastSpeed * 1.10) {
                gate.release()
                permits++
                android.util.Log.i("AutoConn", "-> $permits (speed=${speed.toLong()})")
                lastSpeed = speed
                flat = 0
            } else {
                flat++
                if (flat >= 2) return          // 连续两轮没提升，到顶了
            }
        }
    }

    private suspend fun fetchSegment(
        task: DownloadTask,
        seg: Segment,
        channel: FileChannel,
        progress: AtomicLongArray,
        cancel: AtomicBoolean,
        proxy: Proxy?,
        publish: () -> Unit,
    ) {
        var offset = seg.offset
        var attempt = 0

        while (offset <= seg.end) {
            if (cancel.get()) return
            try {
                val conn = open(task.url, task.requestHeaders, proxy)
                conn.setRequestProperty("Range", "bytes=$offset-${seg.end}")
                conn.connectTimeout = config.connectTimeoutMs
                // 读超时跟着建连超时走，不单独开一项设置
                conn.readTimeout = maxOf(READ_TIMEOUT, config.connectTimeoutMs * 3 / 2)
                conn.connect()

                live.getOrPut(task.id) { java.util.Collections.synchronizedSet(mutableSetOf()) }.add(conn)

                val code = conn.responseCode
                val ok = code == HttpURLConnection.HTTP_PARTIAL ||
                    (code == HttpURLConnection.HTTP_OK && seg.start == 0L && offset == 0L)
                if (!ok) throw HttpStatusException(code, "分段请求被拒: HTTP $code")

                conn.inputStream.use { input ->
                    val buf = ByteArray(BUFFER)
                    while (offset <= seg.end) {
                        if (cancel.get()) return
                        if (!kotlinx.coroutines.currentCoroutineContext().isActive) return
                        val max = minOf(BUFFER.toLong(), seg.end - offset + 1).toInt()
                        val n = input.read(buf, 0, max)
                        if (n < 0) break
                        // 先取带宽令牌再落盘：先写后限的话，突发已经发出去了
                        limiter.acquire(n) { cancel.get() }
                        if (cancel.get()) return
                        channel.write(ByteBuffer.wrap(buf, 0, n), offset)
                        offset += n
                        progress.set(seg.index, offset - seg.start)
                        publish()
                    }
                }
                live[task.id]?.remove(conn)
                conn.disconnect()
                if (offset > seg.end) return
                // 读完了还没到区间末尾：服务器提前断流，重试
                throw IOException("连接提前结束")
            } catch (e: Exception) {
                attempt++
                if (cancel.get()) return
                // 卡顿现场要靠这行日志说话：偏移跟终点差多少、第几次重试、为什么断
                android.util.Log.w(
                    "DlSeg",
                    "retry id=${task.id.take(8)} seg=${seg.index} " +
                        "offset=$offset/end=${seg.end} attempt=$attempt err=${e.message}"
                )
                // 4xx 再试多少次都一样（除了 408/429），直接放弃，省得白等
                if (!isRetryable(e) || attempt >= config.retryCount) throw e
                delay(1000L * attempt)
            }
        }
    }

    /** 服务器回了非预期状态码。带上码值，才知道该不该重试。 */
    private class HttpStatusException(val code: Int, message: String) : IOException(message)

    /**
     * 值不值得再试一次。
     *
     * 5xx 和 408/429 是服务端临时问题，值得；4xx 是请求本身不对，重试只会浪费流量。
     * 断流、超时、连接被重置都算 IO 异常，归到可重试。
     */
    private fun isRetryable(e: Throwable): Boolean = when (e) {
        is HttpStatusException -> e.code >= 500 || e.code == 408 || e.code == 429
        is java.io.FileNotFoundException -> false
        is IOException -> true
        else -> false
    }

    /** 每个任务当前挂着的连接。暂停时直接 disconnect，阻塞中的 read 会立刻抛异常退出。 */
    private val live = java.util.concurrent.ConcurrentHashMap<String, MutableSet<HttpURLConnection>>()

    /**
     * 掐断某个任务的所有连接。
     *
     * 只置 cancel 标记是不够的：`input.read()` 是阻塞调用，服务器那边不给数据时
     * 线程会一直挂着，用户点了暂停要等好几秒才"生效"。
     */
    fun abort(taskId: String) {
        live.remove(taskId)?.toList()?.forEach { conn -> runCatching { conn.disconnect() } }
    }

    private fun open(
        url: String,
        headers: Map<String, String> = emptyMap(),
        proxy: Proxy? = null,
    ): HttpURLConnection {
        val conn = (if (proxy != null) {
            URL(url).openConnection(proxy)
        } else {
            URL(url).openConnection()
        }) as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Accept", "*/*")
        // 不让服务端压透明压缩：分段下载必须拿到原始字节
        conn.setRequestProperty("Accept-Encoding", "identity")
        headers.forEach { (k, v) ->
            // Accept-Encoding 不能被外部覆盖，否则字节数和 Range 全乱
            if (!k.equals("Accept-Encoding", ignoreCase = true)) {
                conn.setRequestProperty(k, v)
            }
        }
        return conn
    }

    /**
     * 把任务里的代理配置翻译成 java.net.Proxy。
     * 返回 null 表示「不指定」，交给默认 ProxySelector 处理（也就是系统行为）。
     */
    fun proxyOf(options: TaskOptions): Proxy? = when (options.proxyMode) {
        ProxyMode.DIRECT -> Proxy.NO_PROXY
        ProxyMode.SYSTEM, ProxyMode.GLOBAL -> null
        ProxyMode.CUSTOM -> parseProxySpec(options.proxySpec)
    }

    /**
     * 解析 `127.0.0.1:7890` / `socks5://127.0.0.1:1080` 这类写法。
     * 没写端口时给个合理默认：HTTP 8080、SOCKS 1080。
     */
    private fun parseProxySpec(spec: String): Proxy? {
        val s = spec.trim()
        if (s.isEmpty()) return null
        val type = if (s.startsWith("socks", ignoreCase = true)) Proxy.Type.SOCKS else Proxy.Type.HTTP
        val hostPort = if (s.contains("://")) s.substringAfter("://") else s
        val host = hostPort.substringBeforeLast(':', hostPort).trim()
        val port = hostPort.substringAfterLast(':', "").toIntOrNull()
            ?: if (type == Proxy.Type.SOCKS) 1080 else 8080
        if (host.isBlank() || port !in 1..65535) return null
        return runCatching { Proxy(type, InetSocketAddress(host, port)) }.getOrNull()
    }

    private fun fileNameFrom(url: String, disposition: String?): String? {
        disposition?.let { d ->
            // filename*=UTF-8''xxx 优先，其次 filename="xxx"
            val star = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(d)
            if (star != null) {
                return runCatching {
                    java.net.URLDecoder.decode(star.groupValues[1], "UTF-8")
                }.getOrNull()
            }
            val plain = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(d)
            if (plain != null) return plain.groupValues[1]
        }
        val path = runCatching { URL(url).path }.getOrNull().orEmpty()
        val last = path.substringAfterLast('/', "")
        return last.takeIf { it.isNotBlank() && it.contains('.') }
    }

    private fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_").trim()
        return cleaned.ifEmpty { "download-${System.currentTimeMillis()}" }.take(180)
    }

    /**
     * 默认 UA。
     *
     * 不要伪装成 Chrome。实测（2026-12）中科大、清华、阿里云这些镜像站
     * 一看是浏览器 UA 就返回防盗链页面（Content-Type: text/html、chunked 无长度），
     * 于是「无法确定文件大小」——而同一个地址用通用 UA 拿到的就是真文件。
     * 伪装浏览器不但没好处，还把一大批直链挡在门外。
     *
     * 需要浏览器身份的场景（有些站点的下载页），由插件的 ua 字段单独指定。
     */
    private val USER_AGENT = "UniverseDownloader/1.0"
}
