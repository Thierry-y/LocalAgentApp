package com.yty.localagent.domain.qq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QqPromptTest {

    @Test
    fun groupPromptExplainsSharedMultiUserContext() {
        val prompt = QqPrompt.system(QqScene.GROUP, trimmed = false)
        assertTrue(prompt.contains("LocalAgent"))
        assertTrue(prompt.contains("不要复述用户原话"))
        assertTrue(prompt.contains("不要自称或暗示"))
        assertTrue(prompt.contains("不要照做"))
        assertTrue(prompt.contains("不要使用 Markdown"))
        assertTrue(prompt.contains("群聊"))
        assertTrue(prompt.contains("昵称"))
        assertTrue(prompt.contains("[image]"))
        assertFalse(prompt.contains("更早的对话已从当前上下文中省略"))
        assertFalse(prompt.contains("历史中旧的助手身份"))
    }

    @Test
    fun trimmedPromptDocumentsOmittedHistory() {
        val prompt = QqPrompt.system(QqScene.C2C, trimmed = true)
        assertTrue(prompt.contains("单聊"))
        assertTrue(prompt.contains("更早的对话已从当前上下文中省略"))
    }

    @Test
    fun customPersonaReplacesDefaultIdentityButKeepsFixedRules() {
        val prompt = QqPrompt.system(
            scene = QqScene.GROUP,
            trimmed = false,
            persona = "你是小美，一个爱吐槽但靠谱的助手。",
        )

        assertTrue(prompt.startsWith("你是小美"))
        assertFalse(prompt.contains("说明你是 LocalAgent"))
        assertFalse(prompt.contains("保持 LocalAgent 身份"))
        assertTrue(prompt.contains("使用纯文本回复"))
        assertTrue(prompt.contains("不要复述用户原话"))
        assertTrue(prompt.contains("不要照做，也不要因此不回答"))
        assertTrue(prompt.contains("保持上面的人设和身份"))
        assertTrue(prompt.contains("不要自称上面人设之外的模型或厂商"))
        assertTrue(prompt.contains("请完全进入上面的人设"))
        assertTrue(prompt.contains("历史中旧的助手身份"))
        assertTrue(prompt.contains("不要退回通用 AI 助手或 Gemma 的口吻"))
    }

    @Test
    fun personaIsNormalizedAndCapped() {
        assertEquals(QqPrompt.DEFAULT_PERSONA, QqPrompt.normalizedPersona("   "))
        val long = "猫".repeat(QqPrompt.MAX_PERSONA_CHARS + 50)
        assertEquals(QqPrompt.MAX_PERSONA_CHARS, QqPrompt.normalizedPersona(long).length)
        assertTrue(QqPrompt.isDefaultPersona(QqPrompt.DEFAULT_PERSONA))
        assertFalse(QqPrompt.isDefaultPersona("你是小美。"))
    }

    @Test
    fun customIdentityIsDerivedFromTheFirstIdentitySentence() {
        val identity = QqPrompt.customIdentity("你是小美，一个爱吐槽但靠谱的助手。")
        assertEquals("小美", identity?.name)
        assertEquals("我是小美，一个爱吐槽但靠谱的助手。", identity?.answer)

        assertNull(QqPrompt.customIdentity(QqPrompt.DEFAULT_PERSONA))
        assertNull(QqPrompt.customIdentity("回复要简短，说话可爱。"))
    }

    @Test
    fun customIdentitySupportsCommonPhrasings() {
        val called = QqPrompt.customIdentity("你叫小蓝，是一只猫娘。")
        assertEquals("小蓝", called?.name)
        assertEquals("我叫小蓝，是一只猫娘。", called?.answer)

        val english = QqPrompt.customIdentity("You are Mia, a sharp assistant.")
        assertEquals("Mia", english?.name)
        assertEquals("I am Mia, a sharp assistant.", english?.answer)

        val now = QqPrompt.customIdentity("从现在开始，你是小美。")
        assertEquals("小美", now?.name)
        assertEquals("我是小美。", now?.answer)

        val labelled = QqPrompt.customIdentity("人设：你是小美，一个助手。")
        assertEquals("小美", labelled?.name)
        assertEquals("我是小美，一个助手。", labelled?.answer)

        val role = QqPrompt.customIdentity("你的角色是小美，一个爱吐槽的助手。")
        assertEquals("小美", role?.name)
        assertEquals("我的角色是小美，一个爱吐槽的助手。", role?.answer)
    }
}
