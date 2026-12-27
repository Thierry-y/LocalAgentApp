package com.yty.localagent.data.gmail

import org.junit.Assert.assertEquals
import org.junit.Test

class GmailReplyStateTest {

    @Test
    fun unreadInboxMailWithoutSentReplyNeedsReply() {
        val messages = listOf(
            parsed("m1", 1000L, setOf("INBOX", "UNREAD")),
        )
        assertEquals(mapOf("m1" to true), GmailReplyState.compute(messages))
    }

    @Test
    fun readInboxMailWithoutSentReplyStillNeedsReply() {
        val messages = listOf(
            parsed("m1", 1000L, setOf("INBOX")),
        )
        assertEquals(mapOf("m1" to true), GmailReplyState.compute(messages))
    }

    @Test
    fun laterSentMessageMarksEarlierInboundAsHandled() {
        val messages = listOf(
            parsed("m1", 1000L, setOf("INBOX")),
            parsed("s1", 2000L, setOf("SENT")),
        )
        assertEquals(mapOf("m1" to false, "s1" to false), GmailReplyState.compute(messages))
    }

    @Test
    fun newInboundAfterSentNeedsReply() {
        val messages = listOf(
            parsed("m1", 1000L, setOf("INBOX")),
            parsed("s1", 2000L, setOf("SENT")),
            parsed("m2", 3000L, setOf("INBOX")),
        )
        assertEquals(
            mapOf("m1" to false, "s1" to false, "m2" to true),
            GmailReplyState.compute(messages),
        )
    }

    @Test
    fun nonInboxMailIsNotPending() {
        val messages = listOf(
            parsed("m1", 1000L, setOf("CATEGORY_PROMOTIONS")),
        )
        assertEquals(mapOf("m1" to false), GmailReplyState.compute(messages))
    }

    @Test
    fun sentMailIsNeverPending() {
        val messages = listOf(
            parsed("s1", 1000L, setOf("SENT", "INBOX")),
        )
        assertEquals(mapOf("s1" to false), GmailReplyState.compute(messages))
    }

    private fun parsed(id: String, date: Long, labels: Set<String>) = ParsedEmail(
        id = id,
        threadId = "t1",
        rfcMessageId = "<$id@example.com>",
        references = null,
        from = MailAddress("a@example.com", "A"),
        toAddresses = "me@example.com",
        subject = "subject",
        snippet = "snippet",
        bodyText = "body",
        receivedAt = date,
        unread = "UNREAD" in labels,
        labelIds = labels.toList(),
    )
}
