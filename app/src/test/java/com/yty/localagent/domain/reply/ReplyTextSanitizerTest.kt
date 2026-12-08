package com.yty.localagent.domain.reply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyTextSanitizerTest {

    @Test
    fun stripsQuotesAndReplyPrefix() {
        assertEquals("好的，我周四过去。", ReplyTextSanitizer.sanitize("回复：\"好的，我周四过去。\""))
        assertEquals("收到", ReplyTextSanitizer.sanitize("“收到”"))
    }

    @Test
    fun stripsCodeFence() {
        assertEquals("明天见", ReplyTextSanitizer.sanitize("```text\n明天见\n```"))
    }

    @Test
    fun blankReturnsNull() {
        assertNull(ReplyTextSanitizer.sanitize("   \n  "))
    }
}
