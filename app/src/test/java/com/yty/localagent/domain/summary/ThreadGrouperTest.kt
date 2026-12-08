package com.yty.localagent.domain.summary

import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.data.db.ThreadSummaryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadGrouperTest {

    @Test
    fun openThreadHasPendingInboundAndFreshSummary() {
        val inbound = message("m1", type = 1, at = 1_000)
        val outbound = message("m2", type = 2, at = 2_000)
        val latestInbound = message("m3", type = 1, at = 3_000)
        val summary = summary(threadId = "7", lastMessageId = "m3")

        val threads = ThreadGrouper.group(
            messages = listOf(latestInbound, outbound, inbound),
            summaries = mapOf("7" to summary),
        )

        assertEquals(1, threads.size)
        val thread = threads.single()
        assertTrue(thread.needsReply)
        assertEquals(listOf("m3"), thread.pendingInbound.map { it.id })
        assertTrue(thread.summaryVisible)
        assertEquals("+10000000000", thread.address)
    }

    @Test
    fun replyClosesThreadAndHidesSummary() {
        val inbound = message("m1", type = 1, at = 1_000)
        val outbound = message("m2", type = 2, at = 2_000)

        val thread = ThreadGrouper.group(
            messages = listOf(outbound, inbound),
            summaries = mapOf("7" to summary(threadId = "7", lastMessageId = "m1")),
        ).single()

        assertFalse(thread.needsReply)
        assertTrue(thread.pendingInbound.isEmpty())
        assertFalse(thread.summaryVisible)
    }

    @Test
    fun localSentLogClosesThreadEvenWithoutProviderOutbox() {
        val inbound = message("m1", type = 1, at = 1_000)

        val thread = ThreadGrouper.group(
            messages = listOf(inbound),
            summaries = emptyMap(),
            lastLocalReplyAtByThread = mapOf("7" to 2_000L),
        ).single()

        assertFalse(thread.needsReply)
        assertTrue(thread.pendingInbound.isEmpty())
    }

    @Test
    fun newMessageMakesOldSummaryStale() {
        val inbound = message("m1", type = 1, at = 1_000)
        val newer = message("m2", type = 1, at = 2_000)

        val thread = ThreadGrouper.group(
            messages = listOf(inbound, newer),
            summaries = mapOf("7" to summary(threadId = "7", lastMessageId = "m1")),
        ).single()

        assertTrue(thread.needsReply)
        assertFalse(thread.summaryFresh)
        assertTrue(thread.summaryPending)
    }

    private fun message(id: String, type: Int, at: Long) = MessageEntity(
        id = id,
        source = "sms",
        threadId = "7",
        sender = if (type == 1) "+10000000000" else "+10000000001",
        body = "body-$id",
        receivedAt = at,
        rawHash = "hash-$id",
        type = type,
        read = true,
        externalId = at,
    )

    private fun summary(threadId: String, lastMessageId: String) = ThreadSummaryEntity(
        threadId = threadId,
        summary = "s",
        keyPoints = "a\nb",
        actionRequired = true,
        deadline = null,
        category = "work",
        urgency = "medium",
        model = "test",
        createdAt = 1L,
        lastMessageId = lastMessageId,
        lastMessageAt = 1L,
    )
}
