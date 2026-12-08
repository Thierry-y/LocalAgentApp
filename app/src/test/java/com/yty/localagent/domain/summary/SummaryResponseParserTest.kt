package com.yty.localagent.domain.summary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryResponseParserTest {

    private val parser = SummaryResponseParser()

    @Test
    fun parsesStructuredSummaryArray() {
        val raw = """
            ```json
            {"summaries":[
              {"index":0,"summary":"周六停水检修","key_points":["9:00-12:00 停水","提前储水"],"action_required":true,"deadline":"2026-12-07T09:00:00+01:00","category":"personal","urgency":"medium","suggested_reply":"收到，我会提前储水。"},
              {"index":1,"summary":"验证码 123456","key_points":["验证码 123456"],"action_required":false,"deadline":"","category":"verification","urgency":"high","suggested_reply":""}
            ]}
            ```
        """.trimIndent()

        val result = parser.parse(raw)

        assertEquals(2, result.byIndex.size)
        val first = result.byIndex[0]!!
        assertEquals("周六停水检修", first.summary)
        assertEquals(listOf("9:00-12:00 停水", "提前储水"), first.keyPoints)
        assertTrue(first.actionRequired)
        assertNotNull(first.deadline)
        assertEquals(SummaryCategory.PERSONAL, first.category)
        assertEquals(SummaryUrgency.MEDIUM, first.urgency)
        assertEquals(1, result.byIndex[1]!!.keyPoints.size)
    }

    @Test
    fun malformedJsonReturnsEmpty() {
        val result = parser.parse("not json at all")
        assertTrue(result.byIndex.isEmpty())
    }

    @Test
    fun invalidItemsAreSkipped() {
        val raw = """{"summaries":[{"index":0,"summary":"","category":"work"},{"index":1,"summary":"ok","category":"unknown","urgency":"weird"}]}"""
        val result = parser.parse(raw)

        assertEquals(1, result.byIndex.size)
        assertEquals(SummaryCategory.OTHER, result.byIndex[1]!!.category)
        assertEquals(SummaryUrgency.MEDIUM, result.byIndex[1]!!.urgency)
    }

    @Test
    fun deadlineSanitizerRejectsHallucinatedDeadline() {
        val deadline = DeadlineParser.parse("2026-12-07T09:00:00+01:00")
        assertNotNull(deadline)

        assertEquals(deadline, DeadlineSanitizer.sanitize("明天上午 9 点停水", deadline))
        assertNull(DeadlineSanitizer.sanitize("这是一条普通消息，没有时间", deadline))
    }
}
