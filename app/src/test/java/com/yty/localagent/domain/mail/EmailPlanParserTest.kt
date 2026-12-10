package com.yty.localagent.domain.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailPlanParserTest {

    private val parser = EmailPlanParser()

    @Test
    fun parsesPlainJson() {
        val plan = parser.parse(
            """{"recipient_query":"张伟","subject":"会议改期","intent":"周四评审改到周五上午","tone":"friendly"}""",
        )

        assertEquals("张伟", plan?.recipientQuery)
        assertEquals("会议改期", plan?.subject)
        assertEquals("周四评审改到周五上午", plan?.intent)
        assertEquals(EmailTone.FRIENDLY, plan?.tone)
    }

    @Test
    fun parsesJsonInsideMarkdownFence() {
        val plan = parser.parse(
            """
            ```json
            {"recipient_query":"li@example.com","subject":"Hi","intent":"say hello","tone":"formal"}
            ```
            """.trimIndent(),
        )
        assertEquals("li@example.com", plan?.recipientQuery)
    }

    @Test
    fun defaultsToneAndSubject() {
        val plan = parser.parse("""{"recipient_query":"张伟","intent":"问候"}""")
        assertEquals("邮件", plan?.subject)
        assertEquals(EmailTone.FORMAL, plan?.tone)
    }

    @Test
    fun acceptsAlternateFieldNames() {
        val plan = parser.parse("""{"to":"a@b.com","content":"thanks","subject":"Re"}""")
        assertEquals("a@b.com", plan?.recipientQuery)
        assertEquals("thanks", plan?.intent)
    }

    @Test
    fun rejectsEmptyPlan() {
        assertNull(parser.parse("""{"recipient_query":"","intent":""}"""))
        assertNull(parser.parse("not json"))
    }

    @Test
    fun truncatesVeryLongFields() {
        val plan = parser.parse(
            """{"recipient_query":"${"a".repeat(200)}","subject":"${"s".repeat(200)}","intent":"x"}""",
        )
        assertTrue(plan!!.recipientQuery.length <= 80)
        assertTrue(plan.subject.length <= 80)
    }
}
