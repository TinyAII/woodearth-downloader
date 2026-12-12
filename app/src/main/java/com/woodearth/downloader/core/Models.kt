package com.woodearth.downloader.core

/**
 * 一个分片：文件中 [start, end] 的字节区间（闭区间）。
 * [downloaded] 是已经落盘的字节数（从 start 起算），断点续传时从 start+downloaded 继续。
 */
data class Segment(
    val index: Int,
    val start: Long,
    val end: Long,
    val downloaded: Long = 0L,
) {
    val length: Long get() = (end - start + 1).coerceAtLeast(0)
    val offset: Long get() = start + downloaded
    val done: Boolean get() = downloaded >= length
}

enum class TaskStatus { Queued, Running, Paused, Done, Failed }

/** 代理策略。[GLOBAL] 表示跟随设置里的全局代理，创建任务时会被解析成下面三种之一。 */
enum class ProxyMode { GLOBAL, DIRECT, SYSTEM, CUSTOM }

/**
 * 单个任务的定制参数。全部可选——留空就用全局设置，
 * 这样「新建下载」不开高级选项时行为和以前完全一致。
 */
data class TaskOptions(
    /** 重命名。空 = 用服务端给的文件名。 */
    val fileName: String = "",
    /** null = 跟随全局设置。 */
    val segments: Int? = null,
    val connections: Int? = null,
    val proxyMode: ProxyMode = ProxyMode.GLOBAL,
    /** `host:port` 或 `socks5://host:port`，仅 [ProxyMode.CUSTOM] 时有意义。 */
    val proxySpec: String = "",
    val cookie: String = "",
    val referer: String = "",
    val extraHeaders: Map<String, String> = emptyMap(),
    /** SAF 目录树；null = 公共 Download（MediaStore）。 */
    val saveTreeUri: String? = null,
) {
    /** 合成这批配置对应的请求头。外部的动态头（网页里的 Cookie）会在此基础上覆盖。 */
    fun headers(): Map<String, String> = buildMap {
        if (cookie.isNotBlank()) put("Cookie", cookie.trim())
        if (referer.isNotBlank()) put("Referer", referer.trim())
        extraHeaders.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) put(k.trim(), v.trim())
        }
    }
}

/**
 * 一次下载任务。不可变快照——引擎每推进一步就生成新实例，界面拿到新对象直接渲染。
 */
data class DownloadTask(
    val id: String,
    val url: String,
    val fileName: String,
    val totalBytes: Long,
    val status: TaskStatus,
    val segments: List<Segment>,
    val supportsRange: Boolean,
    val createdAt: Long,
    val error: String? = null,
    /** 完成后发布到公共 Download 目录得到的 content:// 地址；null = 还在私有目录。 */
    val publicUri: String? = null,
    /**
     * 请求时要带上的头（Cookie / Referer / User-Agent）。
     * 内嵌网页里点出来的下载链接通常依赖站点登录态，不带这些会 403。
     */
    val requestHeaders: Map<String, String> = emptyMap(),
    /** 建任务时用户指定的那些参数，续传/重试要照用，所以跟着任务走。 */
    val options: TaskOptions = TaskOptions(),
    /**
     * 用户已经确认「就用移动数据下这个」。网络变化时不跟着暂停，
     * 否则刚点了确认、切一下网络又被停掉，确认就白点了。
     */
    val meteredAllowed: Boolean = false,
    /**
     * 真正在传输的累计毫秒数。暂停、等待、App 被杀掉的时间都不算——
     * 用 (now - createdAt) 当用时会把「暂停了 20 分钟」也算进去，平均速度会低得离谱。
     */
    val activeMillis: Long = 0L,
) {
    val downloaded: Long get() = segments.sumOf { it.downloaded }

    val progress: Float
        get() = if (totalBytes > 0L) {
            (downloaded.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
        } else 0f

    val doneSegments: Int get() = segments.count { it.done }
}

/** 速度曲线上的一个采样点。 */
data class SpeedSample(val at: Long, val bytesPerSec: Long)

/** 探测结果：下载前的握手信息。 */data class ProbeResult(
    val url: String,
    val fileName: String,
    val totalBytes: Long,
    val supportsRange: Boolean,
)

/**
 * 引擎参数。这里刻意把「分几块」和「同时开几条」拆成两个独立的量：
 *
 * - [segments]：文件切成多少块。改的是**粒度**——块越多，单块越小，
 *   空闲连接越容易接到活；但块太多会让服务端请求变碎。
 * - [connections]：同时有几条连接在跑。改的是**带宽占用**。
 *
 * 两者关系：始终有 `segments` 个块在排队，[connections] 个槽位消费它们。
 * 所以 connections > segments 时实际并发会被压到 segments（块不够分），
 * 这是正确行为，不是缺陷。
 */
data class EngineConfig(
    val segments: Int = 32,
    /**
     * 每次下几个连接。**0 表示自动**：从 4 条起步，按目标服务器的实际表现逐级加。
     *
     * 默认给 0（自动），不是 32。以前默认 32，结果是**自动调节逻辑形同不存在**
     * （只有 <=0 才走 adjustConnections），每个任务一上来就开 32 条连接，
     * 服务器直接把这个 IP 当异常访问限流——实测吞吐掉到 0.09 MB/s，
     * 而同一台手机单连接能跑 10.5 MB/s。慢的根源在这里，不在网络。
     */
    val connections: Int = 0,
    /** 自动模式下最多加到几条。 */
    val autoMaxConnections: Int = 16,
    /** 文件小于这个尺寸不切分：小文件多线程反而更慢。 */
    val minSegmentBytes: Long = 1L * 1024 * 1024,
    /** 全局速度上限，字节/秒；0 = 不限速。 */
    val speedLimit: Long = 0L,
    /** 建连超时。读取超时按它的 1.5 倍算，不单独开一项。 */
    val connectTimeoutMs: Int = 20_000,
    /** 单个分段最多重试几次。0 = 不重试。 */
    val retryCount: Int = 3,
    /** 同名文件策略：0 改名，1 覆盖，2 跳过。 */
    val onConflict: Int = 0,
    /** 同时跑几个任务。每个任务还会各开 connections 条连接，别把它当小事。 */
    val maxConcurrentTasks: Int = 2,
    /** 只用 Wi-Fi 下载。默认开：开始前挡一次，中途切到流量也会暂停。 */
    val wifiOnly: Boolean = true,
) {
    companion object {
        /** 常用档位。0 和 1 这种极端值不给预设，但自定义里仍然可以填。 */
        val PRESETS = listOf(8, 16, 32, 64)

        /** 自定义上限。再高手机也撑不住（句柄数、内存、服务端限流）。 */
        const val MAX_VALUE = 512

        val RANGE = 1..MAX_VALUE

        /** 限速档位，单位 MB/s；0 表示不限速。 */
        val SPEED_PRESETS_MB = listOf(0, 1, 2, 5, 10)

        /** 自定义限速上限（MB/s）。 */
        const val MAX_SPEED_MB = 1024

        /** 超时档位（秒）。太短的握手都来不及，太长卡住等很久。 */
        val TIMEOUT_PRESETS_S = listOf(10, 20, 30)

        /** 重试档位。 */
        val RETRY_PRESETS = listOf(0, 3, 5)

        /** 同时任务数档位。 */
        val CONCURRENT_PRESETS = listOf(1, 2, 3, 5)

        /** 自动模式的上限档位。引擎侧的钳制范围是 2..64，这里不能超出。 */
        val AUTO_CAP_PRESETS = listOf(8, 16, 24, 32, 64)

        /** 自动上限的合法范围，和 DownloadEngine 里的 coerceIn 保持一致。 */
        val AUTO_CAP_RANGE = 2..64

        /** 同时下载任务数的上限。每个任务还会各开连接，乘起来才是真实占用。 */
        const val MAX_TASKS = 16

        /** 自动模式起步连接数。 */
        const val AUTO_START = 4

        fun clamp(
            segments: Int,
            connections: Int,
            speedLimit: Long = 0L,
            connectTimeoutMs: Int = 20_000,
            retryCount: Int = 3,
            onConflict: Int = 0,
            maxConcurrentTasks: Int = 2,
            wifiOnly: Boolean = false,
            autoMaxConnections: Int = 16,
        ): EngineConfig {
            val s = segments.coerceIn(RANGE)
            val c = connections.coerceIn(0, MAX_VALUE)
            val maxBytes = MAX_SPEED_MB.toLong() * 1024 * 1024
            return EngineConfig(
                segments = s,
                connections = c.coerceIn(0, MAX_VALUE),
                speedLimit = speedLimit.coerceIn(0L, maxBytes),
                connectTimeoutMs = connectTimeoutMs.coerceIn(5_000, 60_000),
                retryCount = retryCount.coerceIn(0, 5),
                onConflict = onConflict.coerceIn(0, 2),
                // 以前钳到 5，自定义填多少都会被压回去，等于白填。
                maxConcurrentTasks = maxConcurrentTasks.coerceIn(1, MAX_TASKS),
                wifiOnly = wifiOnly,
                autoMaxConnections = autoMaxConnections.coerceIn(2, 64),
            )
        }
    }
}
