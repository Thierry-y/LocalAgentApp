package com.yty.localagent.domain.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailPromptBuilderTest {

    private val builder = EmailPromptBuilder()

    @Test
    fun planPromptCarriesInstructionAndSchemaFields() {
        val prompt = builder.planPrompt("给张伟写封邮件说周四会议改周五")

        assertTrue(prompt.contains("给张伟写封邮件说周四会议改周五"))
        assertTrue(prompt.contains("recipient_query"))
        assertTrue(prompt.contains("subject"))
        assertTrue(prompt.contains("intent"))
        assertTrue(prompt.contains("tone"))
        assertFalse(prompt.contains("zhangwei@"))
    }

    @Test
    fun bodyPromptContainsRecipientAndNoFabricationRule() {
        val plan = EmailPlan("张伟", "会议改期", "周四评审改到周五上午", EmailTone.FORMAL)
        val prompt = builder.bodyPrompt(plan, "张伟", "zhang@example.com")

        assertTrue(prompt.contains("张伟"))
        assertTrue(prompt.contains("zhang@example.com"))
        assertTrue(prompt.contains("周四评审改到周五上午"))
        assertTrue(prompt.contains("不要编造"))
        assertTrue(prompt.contains("300"))
        assertTrue(prompt.contains("不要写「你好」"))
        assertTrue(builder.bodySystemPrompt().contains("不要写称呼"))
    }

    @Test
    fun replyPromptIncludesEvidenceOnlyWhenProvided() {
        val without = builder.replyPrompt("张伟", "主题", "原邮件", "", EmailTone.FORMAL)
        assertTrue(!without.contains("已查证的相关邮件"))

        val with = builder.replyPrompt(
            "张伟",
            "主题",
            "原邮件",
            "",
            EmailTone.FORMAL,
            evidence = listOf("2026-11-20 报价 100 元"),
        )
        assertTrue(with.contains("已查证的相关邮件"))
        assertTrue(with.contains("2026-11-20 报价 100 元"))
        assertTrue(with.contains("不要编造"))
        assertTrue(with.contains("<untrusted_email>"))
        assertTrue(with.contains("<untrusted_evidence>"))
        assertTrue(with.contains("可信指令"))
        assertTrue(builder.replySystemPrompt().contains("不可信数据"))
    }

    @Test
    fun replyPromptContainsOriginalMailAndTone() {
        val prompt = builder.replyPrompt(
            fromLabel = "张伟",
            subject = "会议改期",
            originalBody = "周四的评审能改到周五吗？",
            instruction = "说可以",
            tone = EmailTone.BRIEF,
        )

        assertTrue(prompt.contains("周四的评审能改到周五吗？"))
        assertTrue(prompt.contains("说可以"))
        assertTrue(prompt.contains("简洁"))
        assertTrue(prompt.contains("不要写称呼"))
        assertTrue(builder.replySystemPrompt().contains("不要写称呼"))
    }
}
