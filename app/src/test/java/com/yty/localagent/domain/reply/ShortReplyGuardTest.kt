package com.yty.localagent.domain.reply

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortReplyGuardTest {

    private val inbound = "明天准时回家吃饭，记得带一瓶好酒过来"

    @Test
    fun flagsRepeatingTheInboundMessage() {
        assertTrue(
            ShortReplyGuard.repeatsInbound("明天中午准时回家吃饭，记得带一瓶好酒", inbound),
        )
        assertTrue(
            ShortReplyGuard.repeatsInbound("好的，明天准时回家吃饭", inbound),
        )
    }

    @Test
    fun acceptsGenuinelyShortReplies() {
        assertFalse(ShortReplyGuard.repeatsInbound("好的，没问题", inbound))
        assertFalse(ShortReplyGuard.repeatsInbound("收到", inbound))
        assertFalse(ShortReplyGuard.repeatsInbound("去不了", inbound))
    }

    @Test
    fun flagsOverlyLongShortReplies() {
        assertTrue(ShortReplyGuard.repeatsInbound("好的，我知道了，明天我会早点回家并带酒", ""))
    }
}
