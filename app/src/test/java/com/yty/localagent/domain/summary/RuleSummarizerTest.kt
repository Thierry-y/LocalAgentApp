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
        val result = rules.summarize(message("您的验证码是 123456，5 分钟内有效，请勿泄露。"))

        assertEquals(SummaryCategory.VERIFICATION, result?.category)
        assertTrue(result?.summary?.contains("123456") == true)
        assertEquals(false, result?.actionRequired)
        assertEquals("", result?.suggestedReply)
    }

    @Test
    fun detectsStrongMarketingMessages() {
        val result = rules.summarize(message("限时优惠，全场 8 折，回复 TD 退订。"))

        assertEquals(SummaryCategory.MARKETING, result?.category)
        assertEquals(false, result?.actionRequired)
    }

    @Test
    fun leavesNormalMessagesForTheModel() {
        assertNull(rules.summarize(message("明天下午三点开会，记得带电脑。")))
    }

    private fun message(body: String) = MessageEntity(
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
}
