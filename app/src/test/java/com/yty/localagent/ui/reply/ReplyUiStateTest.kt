package com.yty.localagent.ui.reply

import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.data.db.SendLogEntity
import com.yty.localagent.data.db.SendLogRepository
import com.yty.localagent.domain.summary.ConversationThread
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyUiStateTest {

    @Test
    fun oldSentLogDoesNotBlockReplyToNewInbound() {
        val sentLog = SendLogEntity(
            id = 1,
            threadId = "7",
            address = "+10000000000",
            body = "old reply",
            sentAt = 2_000,
            status = SendLogRepository.STATUS_SENT,
            error = null,
            draftHash = "h",
            partsTotal = 1,
            partsOk = 1,
        )
        val oldThread = thread(latestInboundAt = 1_000)
        val newThread = thread(latestInboundAt = 3_000)

        assertTrue(
            ReplyUiState(thread = oldThread, sendLog = sentLog).sent,
        )
        assertFalse(
            ReplyUiState(thread = newThread, sendLog = sentLog).sent,
        )
    }

    private fun thread(latestInboundAt: Long): ConversationThread {
        val inbound = message("in", type = 1, at = latestInboundAt)
        return ConversationThread(
            threadId = "7",
            address = "+10000000000",
            messages = listOf(inbound),
            latestMessage = inbound,
            latestInbound = inbound,
            latestOutbound = null,
            pendingInbound = listOf(inbound),
            needsReply = true,
            summary = null,
        )
    }

    private fun message(id: String, type: Int, at: Long) = MessageEntity(
        id = id,
        source = "sms",
        threadId = "7",
        sender = "+10000000000",
        body = "body",
        receivedAt = at,
        rawHash = "hash-$id",
        type = type,
        read = true,
        externalId = at,
    )
}
