package com.yty.localagent.domain.reply

import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.domain.summary.ConversationThread
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyPromptBuilderTest {

    private val builder = ReplyPromptBuilder()
    private val thread = ConversationThread(
        threadId = "7",
        address = "+10000000000",
        messages = listOf(message("m1", type = 1, at = 1000, body = "明天下午三点开会，你能来吗？")),
        latestMessage = message("m1", type = 1, at = 1000, body = "明天下午三点开会，你能来吗？"),
        latestInbound = message("m1", type = 1, at = 1000, body = "明天下午三点开会，你能来吗？"),
        latestOutbound = null,
        pendingInbound = listOf(message("m1", type = 1, at = 1000, body = "明天下午三点开会，你能来吗？")),
        needsReply = true,
        summary = null,
    )

    @Test
    fun generatePromptCarriesToneAndConversation() {
        val prompt = builder.generatePrompt(thread, ReplyTone.FORMAL)

        assertTrue(prompt.contains("正式"))
        assertTrue(prompt.contains("明天下午三点开会"))
        assertTrue(prompt.contains("请写一条回复"))
        assertTrue(builder.generatePrompt(thread, ReplyTone.SHORT, "上一版").contains("不要与上一版逐字相同"))
    }

    @Test
    fun revisePromptCarriesCurrentDraftAndInstruction() {
        val prompt = builder.revisePrompt(
            thread = thread,
            tone = ReplyTone.SHORT,
            currentDraft = "好的，我尽量。",
            instruction = "说我周四才能去",
        )

        assertTrue(prompt.contains("好的，我尽量。"))
        assertTrue(prompt.contains("说我周四才能去"))
        assertTrue(prompt.contains("必须执行"))
        assertTrue(prompt.contains("不能原样返回当前草稿"))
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
