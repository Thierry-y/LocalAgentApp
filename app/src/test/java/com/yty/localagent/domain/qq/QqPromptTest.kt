package com.yty.localagent.domain.qq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    }

    @Test
    fun personaIsNormalizedAndCapped() {
        assertEquals(QqPrompt.DEFAULT_PERSONA, QqPrompt.normalizedPersona("   "))
        val long = "猫".repeat(QqPrompt.MAX_PERSONA_CHARS + 50)
        assertEquals(QqPrompt.MAX_PERSONA_CHARS, QqPrompt.normalizedPersona(long).length)
        assertTrue(QqPrompt.isDefaultPersona(QqPrompt.DEFAULT_PERSONA))
        assertFalse(QqPrompt.isDefaultPersona("你是小美。"))
    }
}
