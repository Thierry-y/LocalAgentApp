package com.yty.localagent.domain.mail.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailAgentSearchPolicyTest {

    @Test
    fun sameSenderByExactAddressDoesNotNeedApproval() {
        assertTrue(EmailAgentSearchPolicy.isSameSender("a@example.com", "a@example.com"))
        assertTrue(EmailAgentSearchPolicy.isSameSender("张三 <a@example.com>", "a@example.com"))
        assertTrue(EmailAgentSearchPolicy.isSameSender("A@Example.com", "a@example.com"))
    }

    @Test
    fun otherSenderAllMailboxAndDisplayNameNeedApproval() {
        assertFalse(EmailAgentSearchPolicy.isSameSender("b@example.com", "a@example.com"))
        assertFalse(EmailAgentSearchPolicy.isSameSender(null, "a@example.com"))
        assertFalse(EmailAgentSearchPolicy.isSameSender("张三", "a@example.com"))
        assertFalse(EmailAgentSearchPolicy.isSameSender("张三 <b@example.com>", "a@example.com"))
    }

    @Test
    fun keywordsAreQuotedSoGmailOperatorsCannotBroadenScope() {
        assertEquals("\"报价\" \"变动\"", EmailAgentSearchPolicy.sanitizeKeywords("报价  变动"))
        assertEquals("\"OR\" \"from:boss\"", EmailAgentSearchPolicy.sanitizeKeywords("OR from:boss"))
        assertNull(EmailAgentSearchPolicy.sanitizeKeywords("  "))
    }

    @Test
    fun quotesAndBackslashesInKeywordsAreEscaped() {
        assertEquals("\"a\\\"b\"", EmailAgentSearchPolicy.sanitizeKeywords("a\"b"))
        assertEquals("\"a\\\\b\"", EmailAgentSearchPolicy.sanitizeKeywords("a\\b"))
    }
}
