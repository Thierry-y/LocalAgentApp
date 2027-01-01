package com.yty.localagent.domain.qq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QqIdentityGuardTest {

    @Test
    fun rewritesGemmaIdentityOnSelfIntroduction() {
        val rewritten = QqIdentityGuard.maybeRewrite(
            userText = "你好，用一句话介绍你自己",
            reply = "我是 Gemma 4，一个由 Google DeepMind 开发的开放权重大语言模型。",
        )

        assertEquals("我是 LocalAgent，一个在手机上本地部署的 AI Agent。", rewritten)
    }

    @Test
    fun keepsCorrectIdentity() {
        val reply = "我是 LocalAgent，一个在手机上本地部署的 AI Agent。"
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
            "I'm LocalAgent, an AI agent running locally on this phone.",
            QqIdentityGuard.maybeRewrite(
                userText = "what model are you?",
                reply = "I'm Gemma 4 from Google DeepMind.",
            ),
        )
    }

    @Test
    fun rewritesWhenIdentityIsMissingFromAnswer() {
        assertEquals(
            "我是 LocalAgent，一个在手机上本地部署的 AI Agent。",
            QqIdentityGuard.maybeRewrite("你是谁", "我是一个 AI 助手。"),
        )
    }

    @Test
    fun rewritesDeepSeekLeak() {
        assertEquals(
            "我是 LocalAgent，一个在手机上本地部署的 AI Agent。",
            QqIdentityGuard.maybeRewrite("你是谁", "我是 DeepSeek，一个 AI 助手。"),
        )
    }

    @Test
    fun skipsRewriteWhenCustomPersonaHasNoFixedName() {
        val reply = "我是小美，一个爱吐槽但靠谱的助手。"
        assertEquals(
            reply,
            QqIdentityGuard.maybeRewrite("你是谁", reply, identityName = null),
        )
    }

    @Test
    fun recognizesShortAndColloquialIdentityQuestions() {
        assertTrue(QqIdentityGuard.isIdentityQuestion("你谁"))
        assertTrue(QqIdentityGuard.isIdentityQuestion("你到底谁"))
        assertTrue(QqIdentityGuard.isIdentityQuestion("你叫啥名字"))
        assertTrue(QqIdentityGuard.isIdentityQuestion("你是AI吗"))
        assertFalse(QqIdentityGuard.isIdentityQuestion("哪个模型更好"))
        assertFalse(QqIdentityGuard.isIdentityQuestion("推荐什么模型"))
    }

    @Test
    fun rewritesGemmaOnShortIdentityQuestion() {
        val answer = "我是小美，一个爱吐槽但靠谱的助手。"
        assertEquals(
            answer,
            QqIdentityGuard.maybeRewrite(
                userText = "你谁",
                reply = "我是 Gemma 4，一个由 Google DeepMind 开发的大型语言模型。",
                identityName = "小美",
                fallbackAnswer = answer,
            ),
        )
    }

    @Test
    fun rewritesCustomPersonaLeakToDerivedIdentity() {
        val answer = "我是小美，一个爱吐槽但靠谱的助手。"
        assertEquals(
            answer,
            QqIdentityGuard.maybeRewrite(
                userText = "你是谁",
                reply = "我是 Gemma 4，一个由 Google DeepMind 开发的大型语言模型。",
                identityName = "小美",
                fallbackAnswer = answer,
            ),
        )
    }

    @Test
    fun rewritesCustomPersonaIfModelFallsBackToLocalAgent() {
        val answer = "我是小美，一个爱吐槽但靠谱的助手。"
        assertEquals(
            answer,
            QqIdentityGuard.maybeRewrite(
                userText = "你是谁",
                reply = "我是 LocalAgent，一个在手机上本地部署的 AI Agent。",
                identityName = "小美",
                fallbackAnswer = answer,
            ),
        )
    }

    @Test
    fun keepsCustomIdentityAnswer() {
        val answer = "我是小美，一个爱吐槽但靠谱的助手。"
        assertEquals(
            answer,
            QqIdentityGuard.maybeRewrite(
                userText = "你是谁",
                reply = answer,
                identityName = "小美",
                fallbackAnswer = answer,
            ),
        )
    }
}
