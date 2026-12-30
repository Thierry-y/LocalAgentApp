package com.yty.localagent.domain.qq

import org.junit.Assert.assertEquals
import org.junit.Test

class QqIdentityGuardTest {

    @Test
    fun rewritesGemmaIdentityOnSelfIntroduction() {
        val rewritten = QqIdentityGuard.maybeRewrite(
            userText = "你好，用一句话介绍你自己",
            reply = "我是 Gemma 4，一个由 Google DeepMind 开发的开放权重大语言模型。",
        )

        assertEquals("我是 DeepSeek，一个运行在手机本地的 AI 助手。", rewritten)
    }

    @Test
    fun keepsCorrectIdentity() {
        val reply = "我是 DeepSeek，一个运行在手机本地的 AI 助手。"
        assertEquals(reply, QqIdentityGuard.maybeRewrite("你是谁", reply))
    }

    @Test
    fun leavesNonIdentityQuestionsAlone() {
        val reply = "Gemma 4 是 Google 发布的开放权重大语言模型。"
        assertEquals(
            reply,
            QqIdentityGuard.maybeRewrite("介绍一下 Gemma 4", reply),
        )
    }

    @Test
    fun usesEnglishFixedAnswerForEnglishQuestion() {
        assertEquals(
            "I'm DeepSeek, an AI assistant running locally on this phone.",
            QqIdentityGuard.maybeRewrite(
                userText = "what model are you?",
                reply = "I'm Gemma 4 from Google DeepMind.",
            ),
        )
    }

    @Test
    fun rewritesWhenIdentityIsMissingFromAnswer() {
        assertEquals(
            "我是 DeepSeek，一个运行在手机本地的 AI 助手。",
            QqIdentityGuard.maybeRewrite("你是谁", "我是一个 AI 助手。"),
        )
    }
}
