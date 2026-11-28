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
) {
    val downloaded: Long get() = segments.sumOf { it.downloaded }

    val progress: Float
        get() = if (totalBytes > 0L) {
            (downloaded.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
        } else 0f

    val doneSegments: Int get() = segments.count { it.done }
}

/** 探测结果：下载前的握手信息。 */
data class ProbeResult(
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
    val connections: Int = 32,
    /** 文件小于这个尺寸不切分：小文件多线程反而更慢。 */
    val minSegmentBytes: Long = 1L * 1024 * 1024,
    /** 全局速度上限，字节/秒；0 = 不限速。 */
    val speedLimit: Long = 0L,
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

        fun clamp(segments: Int, connections: Int, speedLimit: Long = 0L): EngineConfig {
            val s = segments.coerceIn(RANGE)
            val c = connections.coerceIn(RANGE)
            val maxBytes = MAX_SPEED_MB.toLong() * 1024 * 1024
            return EngineConfig(
                segments = s,
                connections = c,
                speedLimit = speedLimit.coerceIn(0L, maxBytes),
            )
        }
    }
}
