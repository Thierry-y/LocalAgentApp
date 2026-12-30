package com.yty.localagent.domain.qq

/**
 * 按会话（群/单聊）计的 60 秒滑动窗口。worker 单并发，但网关/测试可能跨线程，
 * 所以加锁；时间由调用方传入，单测可以注入假时钟。
 */
class QqReplyLimiter(
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val windows = HashMap<String, ArrayDeque<Long>>()

    fun allow(key: String, limitPerMinute: Int): Boolean {
        val limit = limitPerMinute.coerceAtLeast(1)
        val current = now()
        val cutoff = current - WINDOW_MS
        synchronized(lock) {
            val window = windows.getOrPut(key) { ArrayDeque() }
            while (window.isNotEmpty() && window.first() <= cutoff) window.removeFirst()
            if (window.size >= limit) return false
            window.addLast(current)
            return true
        }
    }

    fun reset() {
        synchronized(lock) { windows.clear() }
    }

    private companion object {
        const val WINDOW_MS = 60_000L
    }
}
