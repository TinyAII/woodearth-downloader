package com.woodearth.downloader.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 全局令牌桶限速。所有任务、所有连接共用同一个额度——
 * 这样「限 5 MB/s」就是整体 5 MB/s，而不是每个任务各 5 MB/s（那样多开任务等于没限）。
 *
 * [bytesPerSecond] = 0 表示不限速，此时直接放行，连锁都不碰（不限速是常态，不该有额外开销）。
 *
 * 桶容量取 1 秒的量：允许短时突发（比如一轮 8 个连接同时写），
 * 又不会攒出几秒钟的额度突然倾泻。
 */
class RateLimiter {

    @Volatile
    var bytesPerSecond: Long = 0L

    private val mutex = Mutex()
    private var tokens: Double = 0.0
    private var lastRefillNanos: Long = System.nanoTime()

    /**
     * 取走 [bytes] 个令牌，不够就等到够。
     *
     * [cancelled] 每 50ms 问一次：暂停时不能再傻等令牌——
     * 限速 1MB/s 时等 64KB 要 60ms 还看不出来，但队列排到几秒的时候就明显了。
     */
    suspend fun acquire(bytes: Int, cancelled: () -> Boolean = { false }) {
        val rate = bytesPerSecond
        if (rate <= 0L) return

        while (true) {
            if (cancelled()) return
            val waitMs = mutex.withLock {
                refill(rate)
                if (tokens >= bytes) {
                    tokens -= bytes
                    0L
                } else {
                    val need = bytes - tokens
                    ((need * 1000.0) / rate).toLong().coerceAtLeast(1L)
                }
            }
            if (waitMs == 0L) return
            // 等待放在锁外：等的时候别的连接还能进来取令牌，不会互相堵死。
            // 切成小片，每片之后问一次是否已暂停。
            var left = waitMs
            while (left > 0) {
                if (cancelled()) return
                val slice = minOf(left, 50L)
                delay(slice)
                left -= slice
            }
        }
    }

    private fun refill(rate: Long) {
        val now = System.nanoTime()
        val elapsedSec = (now - lastRefillNanos) / 1_000_000_000.0
        if (elapsedSec <= 0.0) return
        lastRefillNanos = now
        tokens = (tokens + elapsedSec * rate).coerceAtMost(rate.toDouble())
    }

    /** 改限速值时把桶清空，避免旧额度让新限制短暂失效。 */
    fun reconfigure(newBytesPerSecond: Long) {
        bytesPerSecond = newBytesPerSecond
        tokens = 0.0
        lastRefillNanos = System.nanoTime()
    }
}
