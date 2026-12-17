package com.yty.localagent.data.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MailSearchQueryBuilderTest {

    @Test
    fun buildsStructuredGmailQuery() {
        val request = MailSearchQueryBuilder.build(
            MailSearchQuery(
                query = "报价 变动",
                from = "张伟",
                subject = "季度报价",
                after = "2026-11-01",
                before = "2026-12-01",
                limit = 3,
            ),
        )
        assertEquals(
            "from:\"张伟\" subject:\"季度报价\" after:2026/11/01 before:2026/12/01 报价 变动",
            request.gmailQuery,
        )
        assertEquals(3, request.limit)
    }

    @Test
    fun clampsLimit() {
        assertEquals(5, MailSearchQueryBuilder.build(MailSearchQuery(query = "x", limit = 99)).limit)
        assertEquals(1, MailSearchQueryBuilder.build(MailSearchQuery(query = "x", limit = 0)).limit)
        assertEquals(1, MailSearchQueryBuilder.build(MailSearchQuery(query = "x", limit = -2)).limit)
    }

    @Test
    fun escapesQuotesInSenderAndSubject() {
        val request = MailSearchQueryBuilder.build(
            MailSearchQuery(from = "a\"b", subject = "c\\d"),
        )
        assertTrue(request.gmailQuery.contains("from:\"a\\\"b\""))
        assertTrue(request.gmailQuery.contains("subject:\"c\\\\d\""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptySearch() {
        MailSearchQueryBuilder.build(MailSearchQuery())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadDate() {
        MailSearchQueryBuilder.build(MailSearchQuery(query = "x", after = "2026/11/01"))
    }

    @Test
    fun datesAreConvertedToGmailSyntax() {
        val request = MailSearchQueryBuilder.build(
            MailSearchQuery(after = "2026-12-01", before = "2026-12-31"),
        )
        assertEquals("after:2026/12/01 before:2026/12/31", request.gmailQuery)
    }
}
