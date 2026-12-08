package com.yty.localagent.domain.summary

import com.yty.localagent.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleSummarizerTest {

    private val rules = RuleSummarizer()

    @Test
    fun extractsVerificationCodeWithoutModel() {
        val result = rules.summarize(thread("您的验证码是 123456，5 分钟内有效，请勿泄露。"))

        assertEquals(SummaryCategory.VERIFICATION, result?.category)
        assertTrue(result?.summary?.contains("123456") == true)
        assertEquals(false, result?.actionRequired)
    }

    @Test
    fun extractsEnglishVerificationCode() {
        val result = rules.summarize(thread("[Transocks]854004 is your verification code."))

        assertEquals(SummaryCategory.VERIFICATION, result?.category)
        assertTrue(result?.summary?.contains("854004") == true)
        assertEquals(SummaryUrgency.HIGH, result?.urgency)
        assertEquals(false, result?.actionRequired)
    }

    @Test
    fun detectsStrongMarketingMessages() {
        val result = rules.summarize(thread("限时优惠，全场 8 折，回复 TD 退订。"))

        assertEquals(SummaryCategory.MARKETING, result?.category)
        assertEquals(false, result?.actionRequired)
    }

    @Test
    fun leavesNormalMessagesForTheModel() {
        assertNull(rules.summarize(thread("明天下午三点开会，记得带电脑。")))
    }

    private fun thread(body: String): ConversationThread {
        val message = MessageEntity(
            id = "sms:test",
            source = "sms",
            threadId = "1",
            sender = "+10000000000",
            body = body,
            receivedAt = 1_700_000_000_000L,
            rawHash = "test",
            type = 1,
            read = true,
            externalId = 1L,
        )
        return ConversationThread(
            threadId = "1",
            address = "+10000000000",
            messages = listOf(message),
            latestMessage = message,
            latestInbound = message,
            latestOutbound = null,
            pendingInbound = listOf(message),
            needsReply = true,
            summary = null,
        )
    }
}
