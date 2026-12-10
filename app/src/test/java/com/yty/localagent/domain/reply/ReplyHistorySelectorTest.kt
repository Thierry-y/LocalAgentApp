package com.yty.localagent.domain.reply

import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.domain.summary.ConversationThread
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyHistorySelectorTest {

    private val selector = ReplyHistorySelector()

    @Test
    fun selectsEarlierMessageRelevantToCurrentInbound() {
        val messages = mutableListOf<MessageEntity>()
        messages += message("old", type = 1, at = 1000, body = "上次说的快递柜在几号楼？")
        repeat(10) { index ->
            messages += message(
                id = "fill-$index",
                type = if (index % 2 == 0) 2 else 1,
                at = 1100L + index,
                body = "好的",
            )
        }
        messages += message("current", type = 1, at = 2000, body = "快递柜的取件码是多少")

        val history = selector.select(threadOf(messages))

        assertTrue(history.earlierMessages.any { it.body.contains("快递柜") })
    }

    @Test
    fun dropsSensitiveHistory() {
        val messages = mutableListOf<MessageEntity>()
        messages += message("code", type = 1, at = 1000, body = "验证码 123456")
        messages += message("bank", type = 1, at = 1001, body = "银行卡 6222 1234")
        messages += message("safe", type = 1, at = 1002, body = "明天见")
        repeat(8) { index ->
            messages += message("fill-$index", type = 2, at = 1100L + index, body = "好的")
        }
        messages += message("current", type = 1, at = 2000, body = "明天见")

        val history = selector.select(threadOf(messages))

        assertFalse(history.earlierMessages.any { it.body.contains("验证码") || it.body.contains("银行卡") })
        assertFalse(history.pastReplies.any { it.contains("123456") || it.contains("6222") })
    }

    @Test
    fun dropsHistoricalReplyWithAnotherPersonsHonorific() {
        val messages = listOf(
            message("li", type = 2, at = 1000, body = "李总那边我问过了"),
            message("zhang", type = 2, at = 1001, body = "张总，收到"),
            message("f1", type = 1, at = 1002, body = "好的"),
            message("f2", type = 2, at = 1003, body = "嗯"),
            message("f3", type = 1, at = 1004, body = "收到"),
            message("r1", type = 1, at = 1200, body = "张总，明天的会改到十点"),
            message("r2", type = 2, at = 1201, body = "收到"),
            message("r3", type = 1, at = 1202, body = "好的"),
            message("r4", type = 2, at = 1203, body = "嗯"),
            message("r5", type = 1, at = 1204, body = "行"),
            message("r6", type = 2, at = 1205, body = "好"),
            message("r7", type = 1, at = 1206, body = "OK"),
            message("current", type = 1, at = 2000, body = "明天见"),
        )

        val history = selector.select(threadOf(messages))

        assertTrue(history.pastReplies.contains("张总，收到"))
        assertFalse(history.pastReplies.any { it.contains("李总") })
    }

    @Test
    fun capsHistoryItems() {
        val messages = mutableListOf<MessageEntity>()
        repeat(20) { index ->
            messages += message(
                id = "old-$index",
                type = if (index % 2 == 0) 1 else 2,
                at = 1000L + index,
                body = "快递柜的取件码是多少 $index",
            )
        }
        messages += message("current", type = 1, at = 2000, body = "快递柜的取件码是多少")

        val history = selector.select(threadOf(messages))

        assertTrue(history.earlierMessages.size <= 3)
        assertTrue(history.pastReplies.size <= 2)
    }

    @Test
    fun shortThreadHasNoHistory() {
        val messages = listOf(
            message("a", type = 1, at = 1000, body = "在吗"),
            message("b", type = 2, at = 1001, body = "在"),
            message("c", type = 1, at = 1002, body = "晚上吃饭吗"),
        )

        assertTrue(selector.select(threadOf(messages)).isEmpty)
    }

    private fun threadOf(messages: List<MessageEntity>): ConversationThread {
        val sorted = messages.sortedBy { it.receivedAt }
        val latest = sorted.last()
        val latestInbound = sorted.lastOrNull { it.type == 1 }
        val latestOutbound = sorted.lastOrNull { it.type == 2 }
        val pending = sorted.filter { message ->
            message.type == 1 && (latestOutbound == null || message.receivedAt > latestOutbound.receivedAt)
        }
        return ConversationThread(
            threadId = "7",
            address = "+10000000000",
            messages = sorted,
            latestMessage = latest,
            latestInbound = latestInbound,
            latestOutbound = latestOutbound,
            pendingInbound = pending,
            needsReply = pending.isNotEmpty(),
            summary = null,
        )
    }

    private fun message(id: String, type: Int, at: Long, body: String) = MessageEntity(
        id = id,
        source = "sms",
        threadId = "7",
        sender = if (type == 1) "+10000000000" else "+10000000001",
        body = body,
        receivedAt = at,
        rawHash = "hash-$id",
        type = type,
        read = true,
        externalId = at,
    )
}
