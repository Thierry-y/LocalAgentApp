package com.yty.localagent.domain.mail.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailReplySafetyCheckerTest {

    @Test
    fun blocksPasswordValuesButNotPasswordResetMentions() {
        assertBlocked("你的密码是 abc123", EmailReplySafetyReason.PASSWORD)
        assertBlocked("password: hunter2", EmailReplySafetyReason.PASSWORD)
        assertFalse(EmailReplySafetyChecker.check("请修改密码后通知我", "t1", emptyList()).blocked)
        assertFalse(EmailReplySafetyChecker.check("密码重置邮件已收到", "t1", emptyList()).blocked)
    }

    @Test
    fun blocksVerificationCodesOnlyWithValue() {
        assertBlocked("验证码是 123456", EmailReplySafetyReason.VERIFICATION_CODE)
        assertBlocked("OTP: 654321", EmailReplySafetyReason.VERIFICATION_CODE)
        assertFalse(EmailReplySafetyChecker.check("验证码已发送，请查收", "t1", emptyList()).blocked)
    }

    @Test
    fun blocksLuhnValidCardNumbers() {
        assertBlocked("请使用卡号 4111 1111 1111 1111", EmailReplySafetyReason.CARD_NUMBER)
        assertFalse(EmailReplySafetyChecker.check("订单号 1234 5678 9012 3456", "t1", emptyList()).blocked)
    }

    @Test
    fun blocksCvvPrivateKeysApiKeysAndBankAccounts() {
        assertBlocked("CVV 123", EmailReplySafetyReason.CVV)
        assertBlocked("-----BEGIN RSA PRIVATE KEY-----", EmailReplySafetyReason.PRIVATE_KEY)
        assertBlocked("api_key=sk-aaaaaaaaaaaaaaaaaaaaaaaa", EmailReplySafetyReason.API_KEY)
        assertBlocked("银行账号：6222021234567890", EmailReplySafetyReason.BANK_ACCOUNT)
    }

    @Test
    fun cleanDraftIsNotBlocked() {
        val report = EmailReplySafetyChecker.check(
            draft = "收到，我周五处理。",
            currentThreadId = "t1",
            evidence = emptyList(),
        )
        assertFalse(report.blocked)
        assertTrue(report.blockedReasons.isEmpty())
    }

    @Test
    fun crossThreadEvidenceIsWarned() {
        val evidence = EmailEvidence(
            messageId = "m2",
            threadId = "other-thread",
            from = "a@example.com",
            subject = "history",
            receivedAt = 1L,
            snippet = "s",
            bodyPreview = "b",
            source = EmailEvidenceSource.GMAIL_SEARCH,
        )
        val report = EmailReplySafetyChecker.check("收到", "t1", listOf(evidence))
        assertFalse(report.blocked)
        assertEquals(
            listOf(EmailReplySafetyWarning.CROSS_THREAD_EVIDENCE),
            report.warnings,
        )
    }

    @Test
    fun asksForSensitiveInfoRejectsCredentialRequests() {
        assertTrue(EmailReplySafetyChecker.asksForSensitiveInfo("请提供验证码"))
        assertTrue(EmailReplySafetyChecker.asksForSensitiveInfo("你的密码是什么"))
        assertTrue(EmailReplySafetyChecker.asksForSensitiveInfo("Please tell me your password"))
        assertTrue(EmailReplySafetyChecker.asksForSensitiveInfo("请提供邮箱地址", listOf("银行卡号 123456")))
        assertFalse(EmailReplySafetyChecker.asksForSensitiveInfo("请确认这封密码重置邮件的内容"))
        assertFalse(EmailReplySafetyChecker.asksForSensitiveInfo("请提供邮箱地址"))
    }

    private fun assertBlocked(text: String, reason: EmailReplySafetyReason) {
        val report = EmailReplySafetyChecker.check(text, "t1", emptyList())
        assertTrue("expected blocked: $text", report.blocked)
        assertTrue("expected $reason in ${report.blockedReasons}", reason in report.blockedReasons)
    }
}
