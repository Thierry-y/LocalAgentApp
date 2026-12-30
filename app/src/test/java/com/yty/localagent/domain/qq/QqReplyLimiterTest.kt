package com.yty.localagent.domain.qq

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QqReplyLimiterTest {

    @Test
    fun limitsPerConversationAndSlidesWindow() {
        var now = 1_000L
        val limiter = QqReplyLimiter { now }

        assertTrue(limiter.allow("group:g1", 2))
        assertTrue(limiter.allow("group:g1", 2))
        assertFalse(limiter.allow("group:g1", 2))

        // 另一个会话独立计数。
        assertTrue(limiter.allow("c2c:u1", 1))
        assertFalse(limiter.allow("c2c:u1", 1))

        now += 60_001L
        assertTrue(limiter.allow("group:g1", 2))
    }

    @Test
    fun zeroLimitIsTreatedAsOne() {
        var now = 1_000L
        val limiter = QqReplyLimiter { now }
        assertTrue(limiter.allow("group:g1", 0))
        assertFalse(limiter.allow("group:g1", 0))
    }
}
