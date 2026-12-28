package com.yty.localagent.domain.mail.agent

import com.yty.localagent.data.db.GmailMessageEntity
import com.yty.localagent.data.gmail.GmailAgentMailSource
import com.yty.localagent.data.gmail.GmailHistoryResult
import com.yty.localagent.data.gmail.MailSearchQuery
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 防注入的硬边界测试：这些断言不依赖模型是否听话。
 */
class GmailEmailAgentToolboxTest {

    @Test
    fun crossSenderSearchNeedsApprovalAndRejectionNeverSearches() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val interaction = FakeInteraction(clock, approve = false)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        val outcome = toolbox.execute(
            EmailAgentToolNames.SEARCH_MAIL,
            mapOf("query" to "报价", "from" to "boss@example.com"),
        )

        val approval = interaction.approvals.single()
        assertEquals("boss@example.com", approval.from)
        assertTrue(approval.query.contains("from:\"boss@example.com\""))
        assertTrue(approval.query.contains("\"报价\""))
        assertTrue(source.searchQueries.isEmpty())
        assertTrue(outcome.json.contains("拒绝"))
    }

    @Test
    fun allMailboxSearchWithoutFromNeedsApproval() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val interaction = FakeInteraction(clock, approve = false)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        val outcome = toolbox.execute(
            EmailAgentToolNames.SEARCH_MAIL,
            mapOf("query" to "报价"),
        )

        assertEquals(null, interaction.approvals.single().from)
        assertTrue(source.searchQueries.isEmpty())
        assertTrue(outcome.json.contains("拒绝"))
    }

    @Test
    fun everyCrossSenderSearchAsksAgain() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val interaction = FakeInteraction(clock, approve = true)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        repeat(2) {
            toolbox.execute(
                EmailAgentToolNames.SEARCH_MAIL,
                mapOf("query" to "报价", "from" to "boss@example.com"),
            )
        }

        assertEquals(2, interaction.approvals.size)
        assertEquals(2, source.searchQueries.size)
    }

    @Test
    fun sameSenderSearchSkipsApprovalAndQuotesKeywords() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val interaction = FakeInteraction(clock, approve = false)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        toolbox.execute(
            EmailAgentToolNames.SEARCH_MAIL,
            mapOf("query" to "报价 OR from:boss", "from" to "sender@example.com"),
        )

        assertTrue(interaction.approvals.isEmpty())
        val query = source.searchQueries.single()
        assertEquals("\"报价\" \"OR\" \"from:boss\"", query.query)
        assertTrue(query.from == "sender@example.com")
    }

    @Test
    fun unapprovedThreadIdIsRejectedWithoutReading() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val toolbox = toolbox(source, FakeInteraction(clock), clock)
        toolbox.prefetch(message())
        val threadCallsAfterPrefetch = source.threadIds.size

        val outcome = toolbox.execute(
            EmailAgentToolNames.GET_THREAD,
            mapOf("thread_id" to "t-other"),
        )

        assertEquals(threadCallsAfterPrefetch, source.threadIds.size)
        assertTrue(outcome.json.contains("未被授权"))
    }

    @Test
    fun unapprovedMessageIdIsRejectedWithoutReading() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val toolbox = toolbox(source, FakeInteraction(clock), clock)
        toolbox.prefetch(message())

        val outcome = toolbox.execute(
            EmailAgentToolNames.GET_MAIL,
            mapOf("id" to "m-other"),
        )

        assertTrue(source.mailIds.isEmpty())
        assertTrue(outcome.json.contains("未被授权"))
    }

    @Test
    fun approvedSearchResultsExtendReadScope() = runBlocking {
        val source = FakeMailSource()
        source.searchMessages = listOf(
            message(id = "m2", threadId = "t2", fromAddress = "boss@example.com"),
            message(id = "m3", threadId = "t3", fromAddress = "boss@example.com"),
        )
        source.threads["t2"] = listOf(
            message(id = "m2", threadId = "t2", fromAddress = "boss@example.com"),
        )
        source.mails["m3"] = message(id = "m3", threadId = "t3", fromAddress = "boss@example.com")
        val clock = FakeClock()
        val interaction = FakeInteraction(clock, approve = true)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        val before = toolbox.execute(
            EmailAgentToolNames.GET_THREAD,
            mapOf("thread_id" to "t2"),
        )
        assertTrue(before.json.contains("未被授权"))

        toolbox.execute(
            EmailAgentToolNames.SEARCH_MAIL,
            mapOf("query" to "报价", "from" to "boss@example.com"),
        )

        val thread = toolbox.execute(
            EmailAgentToolNames.GET_THREAD,
            mapOf("thread_id" to "t2"),
        )
        assertFalse(thread.json.contains("未被授权"))
        val mail = toolbox.execute(
            EmailAgentToolNames.GET_MAIL,
            mapOf("id" to "m3"),
        )
        assertTrue(source.mailIds.contains("m3"))
        assertFalse(mail.json.contains("未被授权"))
    }

    @Test
    fun displayNameSearchNeedsApproval() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val interaction = FakeInteraction(clock, approve = false)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        val outcome = toolbox.execute(
            EmailAgentToolNames.SEARCH_MAIL,
            mapOf("query" to "报价", "from" to "发件人"),
        )

        assertEquals(1, interaction.approvals.size)
        assertTrue(source.searchQueries.isEmpty())
        assertTrue(outcome.json.contains("拒绝"))
    }

    @Test
    fun autoApprovedSearchDropsResultsFromOtherAddresses() = runBlocking {
        val source = FakeMailSource()
        source.searchMessages = listOf(
            message(id = "m2", threadId = "t2"),
            message(id = "m3", threadId = "t3", fromAddress = "other@example.com"),
        )
        val clock = FakeClock()
        val interaction = FakeInteraction(clock, approve = false)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        val outcome = toolbox.execute(
            EmailAgentToolNames.SEARCH_MAIL,
            mapOf("query" to "报价", "from" to "sender@example.com"),
        )

        assertTrue(interaction.approvals.isEmpty())
        assertTrue(outcome.json.contains("m2"))
        assertFalse(outcome.json.contains("m3"))
        assertTrue(toolbox.execute(
            EmailAgentToolNames.GET_MAIL,
            mapOf("id" to "m3"),
        ).json.contains("未被授权"))
        assertFalse(toolbox.execute(
            EmailAgentToolNames.GET_MAIL,
            mapOf("id" to "m2"),
        ).json.contains("未被授权"))
    }

    @Test
    fun approvalTimeIsReportedAsUserWait() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val interaction = FakeInteraction(clock, approve = true, approveDelayMs = 1_000)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        val outcome = toolbox.execute(
            EmailAgentToolNames.SEARCH_MAIL,
            mapOf("query" to "报价", "from" to "boss@example.com"),
        )

        assertEquals(1_000L, outcome.waitedForUserMs)
        assertEquals(1, source.searchQueries.size)
    }

    @Test
    fun sensitiveAskUserQuestionIsRejectedBeforeDialog() = runBlocking {
        val source = FakeMailSource()
        val clock = FakeClock()
        val interaction = FakeInteraction(clock)
        val toolbox = toolbox(source, interaction, clock)
        toolbox.prefetch(message())

        val blocked = toolbox.execute(
            EmailAgentToolNames.ASK_USER,
            mapOf(
                "question" to "请提供邮箱地址",
                "suggestions" to listOf("银行卡号 123456"),
            ),
        )

        assertTrue(interaction.questions.isEmpty())
        assertTrue(blocked.json.contains("不能通过 ask_user 索要"))

        val allowed = toolbox.execute(
            EmailAgentToolNames.ASK_USER,
            mapOf("question" to "要参考哪一份报价？", "suggestions" to listOf("上周", "上月")),
        )

        assertEquals(1, interaction.questions.size)
        assertFalse(allowed.json.contains("不能通过 ask_user 索要"))
    }

    @Test
    fun prefetchResetsReadScopeAndAllowsCurrentThread() = runBlocking {
        val source = FakeMailSource()
        source.threads["t1"] = listOf(
            message(id = "m1", threadId = "t1"),
            message(id = "m2", threadId = "t1"),
        )
        source.threads["t9"] = listOf(
            message(id = "m9", threadId = "t9", fromAddress = "other@example.com"),
        )
        val clock = FakeClock()
        val toolbox = toolbox(source, FakeInteraction(clock), clock)

        toolbox.prefetch(message())
        val currentThread = toolbox.execute(
            EmailAgentToolNames.GET_THREAD,
            mapOf("thread_id" to "t1"),
        )
        assertFalse(currentThread.json.contains("未被授权"))
        assertFalse(toolbox.execute(
            EmailAgentToolNames.GET_MAIL,
            mapOf("id" to "m2"),
        ).json.contains("未被授权"))

        toolbox.prefetch(message(id = "m9", threadId = "t9", fromAddress = "other@example.com"))

        assertTrue(toolbox.execute(
            EmailAgentToolNames.GET_THREAD,
            mapOf("thread_id" to "t1"),
        ).json.contains("未被授权"))
        assertTrue(toolbox.execute(
            EmailAgentToolNames.GET_MAIL,
            mapOf("id" to "m2"),
        ).json.contains("未被授权"))
    }

    private fun toolbox(
        source: GmailAgentMailSource,
        interaction: EmailAgentUserInteraction,
        clock: FakeClock,
    ) = GmailEmailAgentToolbox(
        repository = source,
        interaction = interaction,
        clock = clock,
    )

    private fun message(
        id: String = "m1",
        threadId: String = "t1",
        fromAddress: String = "sender@example.com",
        fromName: String? = "发件人",
    ) = GmailMessageEntity(
        id = id,
        threadId = threadId,
        rfcMessageId = "<$id@example.com>",
        references = null,
        fromAddress = fromAddress,
        fromName = fromName,
        toAddresses = "me@example.com",
        subject = "主题",
        snippet = "摘要",
        bodyText = "正文内容",
        receivedAt = 1_765_000_000_000L,
        unread = true,
        labelIds = "INBOX",
        fetchedAt = 1_765_000_000_000L,
    )

    private class FakeClock(var now: Long = 0L) : EmailAgentClock {
        override fun nowMs(): Long = now
    }

    private class FakeInteraction(
        private val clock: FakeClock,
        private val approve: Boolean = true,
        private val approveDelayMs: Long = 0L,
        private val answer: EmailAgentUserResponse = EmailAgentUserResponse.Answer("补充信息"),
    ) : EmailAgentUserInteraction {
        val approvals = mutableListOf<EmailAgentSearchApproval>()
        val questions = mutableListOf<Pair<String, List<String>>>()

        override suspend fun ask(
            question: String,
            suggestions: List<String>,
        ): EmailAgentUserResponse {
            questions += question to suggestions
            return answer
        }

        override suspend fun approveSearch(request: EmailAgentSearchApproval): Boolean {
            approvals += request
            clock.now += approveDelayMs
            return approve
        }
    }

    private class FakeMailSource : GmailAgentMailSource {
        val searchQueries = mutableListOf<MailSearchQuery>()
        val threadIds = mutableListOf<String>()
        val mailIds = mutableListOf<String>()
        var searchMessages: List<GmailMessageEntity> = emptyList()
        val threads = mutableMapOf<String, List<GmailMessageEntity>>()
        val mails = mutableMapOf<String, GmailMessageEntity>()

        override suspend fun searchMail(query: MailSearchQuery): GmailHistoryResult {
            searchQueries += query
            return GmailHistoryResult(searchMessages, source = "gmail")
        }

        override suspend fun getThread(threadId: String, limit: Int): GmailHistoryResult {
            threadIds += threadId
            val messages = threads[threadId].orEmpty().sortedBy { it.receivedAt }.takeLast(limit)
            return GmailHistoryResult(messages, source = "gmail")
        }

        override suspend fun getMail(id: String): GmailMessageEntity? {
            mailIds += id
            return mails[id]
        }
    }
}
