package com.yty.localagent.domain.reply

import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.domain.summary.ConversationThread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyPromptBuilderTest {

    private val builder = ReplyPromptBuilder()
    private val thread = threadOf("明天下午三点开会，你能来吗？")

    @Test
    fun generatePromptCarriesToneAndConversation() {
        val prompt = builder.generatePrompt(thread, ReplyTone.FORMAL)

        assertTrue(prompt.contains("正式"))
        assertTrue(prompt.contains("工作场景"))
        assertTrue(prompt.contains("明天下午三点开会"))
        assertTrue(prompt.contains("请写一条回复"))
        assertTrue(builder.generatePrompt(thread, ReplyTone.SHORT, "上一版").contains("不要与上一版逐字相同"))
    }

    @Test
    fun courierThreadUsesCourierExamples() {
        val prompt = builder.generatePrompt(threadOf("您的快递已放至菜鸟驿站，请及时领取。"), ReplyTone.FORMAL)

        assertTrue(prompt.contains("快递场景"))
        assertTrue(prompt.contains("我：好的，我尽快去取，谢谢"))
        assertFalse(prompt.contains("家人场景"))
    }

    @Test
    fun familyThreadUsesShortFamilyExamples() {
        val prompt = builder.generatePrompt(threadOf("晚上回家吃饭吗"), ReplyTone.SHORT)

        assertTrue(prompt.contains("家人场景"))
        assertTrue(prompt.contains("我：回去"))
        assertFalse(prompt.contains("快递场景"))
    }

    @Test
    fun familyToneWinsWhenMessageMentionsFamilyAndCourier() {
        val prompt = builder.generatePrompt(threadOf("妈，快递到了"), ReplyTone.FRIENDLY)

        assertTrue(prompt.contains("家人场景"))
        assertFalse(prompt.contains("快递场景"))
    }

    @Test
    fun ambiguousThreadFallsBackToDailyExamples() {
        val prompt = builder.generatePrompt(threadOf("周六一起打球吗？"), ReplyTone.FRIENDLY)

        assertTrue(prompt.contains("日常场景"))
        assertFalse(prompt.contains("工作场景"))
    }

    @Test
    fun toneSelectsMatchingExampleSet() {
        val courier = threadOf("快递放驿站了，记得取")
        val shortPrompt = builder.generatePrompt(courier, ReplyTone.SHORT)
        val formalPrompt = builder.generatePrompt(courier, ReplyTone.FORMAL)

        assertTrue(shortPrompt.contains("我：好的，我去取"))
        assertFalse(formalPrompt.contains("我：好的，我去取"))
        assertTrue(formalPrompt.contains("我：好的，我尽快去取，谢谢"))
    }

    @Test
    fun eachPromptHasFiveDistinctSubScenarioExamples() {
        val scenarios = listOf(
            threadOf("快递放驿站了，记得取"),
            threadOf("明天下午三点开会，你能来吗？"),
            threadOf("晚上回家吃饭吗"),
            threadOf("周六一起打球吗？"),
        )

        scenarios.forEach { thread ->
            ReplyTone.entries.forEach { tone ->
                val inbounds = exampleInbounds(builder.generatePrompt(thread, tone))
                assertEquals("$tone should carry 5 examples: $inbounds", 5, inbounds.size)
                assertEquals("$tone examples should not repeat: $inbounds", inbounds.size, inbounds.distinct().size)
            }
        }
    }

    @Test
    fun expandedExamplesCoverDifferentSubScenarios() {
        assertTrue(
            builder.generatePrompt(threadOf("快递放驿站了，记得取"), ReplyTone.FORMAL)
                .contains("这个件需要退回"),
        )
        assertTrue(
            builder.generatePrompt(thread, ReplyTone.FORMAL)
                .contains("客户临时加了个需求"),
        )
        assertTrue(
            builder.generatePrompt(threadOf("晚上回家吃饭吗"), ReplyTone.FRIENDLY)
                .contains("今天你能去接一下孩子吗"),
        )
        assertTrue(
            builder.generatePrompt(threadOf("周六一起打球吗？"), ReplyTone.SHORT)
                .contains("上次借你的书看完了吗"),
        )
    }

    @Test
    fun promptCarriesSameThreadHistoryWithoutOtherNames() {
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

        val prompt = builder.generatePrompt(threadOfMessages(messages), ReplyTone.FORMAL)

        assertTrue(prompt.contains("历史参考"))
        assertTrue(prompt.contains("我以前发过：张总，收到"))
        assertFalse(prompt.contains("李总"))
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

    @Test
    fun revisePromptAlsoCarriesScenarioExamples() {
        val prompt = builder.revisePrompt(
            thread = threadOf("晚上回家吃饭吗"),
            tone = ReplyTone.FRIENDLY,
            currentDraft = "好的",
            instruction = "说得再亲切一点",
        )

        assertTrue(prompt.contains("家人场景"))
    }

    private fun exampleInbounds(prompt: String): List<String> =
        prompt.lineSequence()
            .filter { it.startsWith("- 对方：") }
            .map { it.removePrefix("- 对方：").substringBefore(" → ") }
            .toList()

    private fun threadOf(body: String): ConversationThread =
        threadOfMessages(listOf(message("m1", type = 1, at = 1000, body = body)))

    private fun threadOfMessages(messages: List<MessageEntity>): ConversationThread {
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
