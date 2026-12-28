package com.yty.localagent.domain.mail.agent

import com.yty.localagent.core.llm.LlmToolCall
import com.yty.localagent.core.llm.LlmToolMessage
import com.yty.localagent.core.llm.LlmToolResult
import com.yty.localagent.data.db.GmailMessageEntity
import com.yty.localagent.domain.mail.EmailTone
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailReplyAgentUseCaseTest {

    private fun useCase(
        sessionFactory: EmailAgentSessionFactory,
        draftGenerator: EmailAgentDraftGenerator,
        clock: FakeClock,
        maxToolCalls: Int = 5,
        maxActiveMs: Long = 60_000,
        finalReserveMs: Long = 10_000,
    ) = EmailReplyAgentUseCase(
        sessionFactory = sessionFactory,
        draftGenerator = draftGenerator,
        clock = clock,
        maxToolCalls = maxToolCalls,
        maxActiveMs = maxActiveMs,
        finalReserveMs = finalReserveMs,
    )

    @Test
    fun noToolCallsUsesPrefetchEvidenceAndClosesSession() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(listOf(LlmToolMessage("DONE", emptyList())))
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(
            prefetch = EmailAgentPrefetch(
                context = "当前线程内容",
                evidence = listOf(evidence("e0", "当前线程正文")),
            ),
            clock = clock,
        ) { _, _ -> error("should not execute tools") }
        val draft = FakeDraftGenerator()
        val result = useCase(factory, draft, clock).run(
            message = message(),
            tone = EmailTone.FORMAL,
            instruction = "说收到",
            signatureName = "李明",
            toolbox = toolbox,
        )

        assertEquals(0, result.toolCalls)
        assertEquals(EmailAgentStopReason.COMPLETED, result.stopReason)
        assertEquals(listOf("e0"), result.evidence.map { it.messageId })
        assertEquals("草稿", result.draft)
        assertTrue(session.closed)
        assertFalse(session.cancelled)
        assertTrue(session.sentTexts.single().contains("当前线程内容"))
        assertTrue(session.sentTexts.single().contains("说收到"))
        assertTrue(draft.requests.single().evidence.single().contains("当前线程正文"))
        assertEquals("李明", draft.requests.single().signatureName)
        assertFalse(result.safety.blocked)
        assertTrue(result.safety.warnings.isEmpty())
    }

    @Test
    fun safetyReportBlocksSensitiveDraftAndWarnsAboutCrossThreadEvidence() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(listOf(LlmToolMessage("DONE", emptyList())))
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(
            prefetch = EmailAgentPrefetch(
                context = "",
                evidence = listOf(
                    evidence("e0", "当前线程正文"),
                    evidence("e1", "其他线程正文", threadId = "t-other"),
                ),
            ),
            clock = clock,
        ) { _, _ -> error("should not execute tools") }
        val draft = FakeDraftGenerator(draft = "你的密码是 abc123")
        val result = useCase(factory, draft, clock).run(
            message = message(),
            tone = EmailTone.FORMAL,
            instruction = "",
            signatureName = null,
            toolbox = toolbox,
        )

        assertTrue(result.safety.blocked)
        assertTrue(EmailReplySafetyReason.PASSWORD in result.safety.blockedReasons)
        assertTrue(
            EmailReplySafetyWarning.CROSS_THREAD_EVIDENCE in result.safety.warnings,
        )
    }

    @Test
    fun toolCallResultsAreSentBackAndEvidenceIsCollected() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(
            listOf(
                LlmToolMessage(
                    text = "",
                    toolCalls = listOf(LlmToolCall("search_mail", mapOf("query" to "报价"))),
                ),
                LlmToolMessage("DONE", emptyList()),
            ),
        )
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(
            prefetch = EmailAgentPrefetch("", listOf(evidence("e0", "当前"))),
            clock = clock,
        ) { _, _ ->
            EmailAgentToolOutcome(
                json = """{"results":[]}""",
                evidence = listOf(evidence("e1", "历史报价")),
            )
        }
        val draft = FakeDraftGenerator()
        val result = useCase(factory, draft, clock).run(
            message = message(),
            tone = EmailTone.FORMAL,
            instruction = "",
            signatureName = "李明",
            toolbox = toolbox,
        )

        assertEquals(1, result.toolCalls)
        assertEquals(EmailAgentStopReason.COMPLETED, result.stopReason)
        assertEquals(listOf("search_mail"), toolbox.executed)
        assertEquals(1, session.toolResultBatches.size)
        assertEquals("search_mail", session.toolResultBatches.single().single().name)
        assertEquals("""{"results":[]}""", session.toolResultBatches.single().single().response)
        assertEquals(listOf("e0", "e1"), result.evidence.map { it.messageId })
        assertTrue(draft.requests.single().evidence.any { it.contains("历史报价") })
    }

    @Test
    fun stopsAfterFiveToolCalls() = runBlocking {
        val clock = FakeClock()
        val calls = (1..6).map { LlmToolCall("get_mail", mapOf("id" to "m$it")) }
        val session = FakeSession(listOf(LlmToolMessage("", calls)))
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(EmailAgentPrefetch("", emptyList()), clock) { name, _ ->
            EmailAgentToolOutcome(
                json = """{"id":"m"}""",
                evidence = listOf(evidence(name + clock.nowMs(), "正文")),
            )
        }
        val draft = FakeDraftGenerator()
        val result = useCase(factory, draft, clock).run(
            message = message(),
            tone = EmailTone.FORMAL,
            instruction = "",
            signatureName = null,
            toolbox = toolbox,
        )

        assertEquals(5, result.toolCalls)
        assertEquals(5, toolbox.executed.size)
        assertEquals(EmailAgentStopReason.TOOL_LIMIT, result.stopReason)
        assertTrue(session.closed)
        assertTrue(draft.requests.isNotEmpty())
    }

    @Test
    fun reservesTimeForFinalDraftAndStopsToolLoop() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(
            listOf(
                LlmToolMessage(
                    "",
                    listOf(
                        LlmToolCall("search_mail", mapOf("query" to "a")),
                        LlmToolCall("search_mail", mapOf("query" to "b")),
                    ),
                ),
            ),
        )
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(EmailAgentPrefetch("", emptyList()), clock) { _, _ ->
            clock.now += 900
            EmailAgentToolOutcome(json = "{}")
        }
        val draft = FakeDraftGenerator()
        val result = useCase(
            factory,
            draft,
            clock,
            maxActiveMs = 1_000,
            finalReserveMs = 100,
        ).run(
            message = message(),
            tone = EmailTone.FORMAL,
            instruction = "",
            signatureName = null,
            toolbox = toolbox,
        )

        assertEquals(1, result.toolCalls)
        assertEquals(1, toolbox.executed.size)
        assertEquals(EmailAgentStopReason.TIME_LIMIT, result.stopReason)
        assertEquals(1, draft.requests.size)
    }

    @Test
    fun waitingForUserDoesNotConsumeActiveBudget() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(
            listOf(
                LlmToolMessage("", listOf(LlmToolCall("ask_user", mapOf("question" to "哪份报价？")))),
                LlmToolMessage("", listOf(LlmToolCall("search_mail", mapOf("query" to "报价")))),
                LlmToolMessage("DONE", emptyList()),
            ),
        )
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(EmailAgentPrefetch("", emptyList()), clock) { name, _ ->
            when (name) {
                "ask_user" -> {
                    clock.now += 1_000
                    EmailAgentToolOutcome(json = """{"answer":"上季度"}""", waitedForUserMs = 1_000)
                }
                else -> {
                    clock.now += 500
                    EmailAgentToolOutcome(json = """{"results":[]}""")
                }
            }
        }
        val draft = FakeDraftGenerator()
        val result = useCase(
            factory,
            draft,
            clock,
            maxActiveMs = 1_200,
            finalReserveMs = 0,
        ).run(
            message = message(),
            tone = EmailTone.FORMAL,
            instruction = "",
            signatureName = null,
            toolbox = toolbox,
        )

        assertEquals(2, result.toolCalls)
        assertEquals(listOf("ask_user", "search_mail"), toolbox.executed)
        assertEquals(EmailAgentStopReason.COMPLETED, result.stopReason)
        assertEquals(500L, result.elapsedMs)
        assertEquals(1, draft.requests.size)
    }

    @Test
    fun cancelledUserStopsAgentAndIsCounted() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(
            listOf(
                LlmToolMessage("", listOf(LlmToolCall("ask_user", mapOf("question" to "补充？")))),
            ),
        )
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(EmailAgentPrefetch("", emptyList()), clock) { _, _ ->
            throw EmailAgentCancelledException()
        }
        val draft = FakeDraftGenerator()
        val error = runCatching {
            useCase(factory, draft, clock).run(
                message = message(),
                tone = EmailTone.FORMAL,
                instruction = "",
                signatureName = null,
                toolbox = toolbox,
            )
        }.exceptionOrNull()

        assertTrue(error is EmailAgentCancelledException)
        assertTrue(session.closed)
        assertTrue(session.cancelled)
        assertTrue(draft.requests.isEmpty())
    }

    @Test
    fun sessionFailureClosesAndCancelsSession() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(listOf(LlmToolMessage("", emptyList())))
        session.failWith = EmailAgentFatalException("Gmail 授权已过期", needsReauth = true)
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(EmailAgentPrefetch("", emptyList()), clock) { _, _ ->
            error("should not execute")
        }
        val draft = FakeDraftGenerator()
        val error = runCatching {
            useCase(factory, draft, clock).run(
                message = message(),
                tone = EmailTone.FORMAL,
                instruction = "",
                signatureName = null,
                toolbox = toolbox,
            )
        }.exceptionOrNull()

        assertTrue(error is EmailAgentFatalException)
        assertTrue(session.closed)
        assertTrue(session.cancelled)
        assertTrue(draft.requests.isEmpty())
    }

    @Test
    fun noEvidenceStillFallsBackToNormalDraft() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(listOf(LlmToolMessage("DONE", emptyList())))
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(EmailAgentPrefetch("", emptyList()), clock) { _, _ -> error("no tools") }
        val draft = FakeDraftGenerator()
        val result = useCase(factory, draft, clock).run(
            message = message(),
            tone = EmailTone.FORMAL,
            instruction = "",
            signatureName = null,
            toolbox = toolbox,
        )

        assertTrue(result.evidence.isEmpty())
        assertTrue(draft.requests.single().evidence.isEmpty())
        assertEquals(EmailAgentStopReason.COMPLETED, result.stopReason)
    }

    @Test
    fun finalGenerationTimeoutCancelsGenerator() = runBlocking {
        val clock = FakeClock()
        val session = FakeSession(listOf(LlmToolMessage("DONE", emptyList())))
        val factory = FakeSessionFactory(session)
        val toolbox = FakeToolbox(EmailAgentPrefetch("", emptyList()), clock) { _, _ -> error("no tools") }
        val draft = FakeDraftGenerator(delayMs = 500)
        val error = runCatching {
            useCase(
                factory,
                draft,
                clock,
                maxActiveMs = 150,
                finalReserveMs = 100,
            ).run(
                message = message(),
                tone = EmailTone.FORMAL,
                instruction = "",
                signatureName = null,
                toolbox = toolbox,
            )
        }.exceptionOrNull()

        assertTrue(error is EmailAgentTimeoutException)
        assertTrue(draft.cancelCalled)
    }

    private fun message() = GmailMessageEntity(
        id = "m0",
        threadId = "t0",
        rfcMessageId = "<m0@example.com>",
        references = null,
        fromAddress = "sender@example.com",
        fromName = "发件人",
        toAddresses = "me@example.com",
        subject = "主题",
        snippet = "正文",
        bodyText = "正文内容",
        receivedAt = 1_765_000_000_000L,
        unread = true,
        labelIds = "INBOX,UNREAD",
        fetchedAt = 1_765_000_000_000L,
    )

    private fun evidence(
        id: String,
        body: String,
        threadId: String = "t0",
    ) = EmailEvidence(
        messageId = id,
        threadId = threadId,
        from = "发件人 <sender@example.com>",
        subject = "报价邮件",
        receivedAt = 1_765_000_000_000L,
        snippet = body.take(40),
        bodyPreview = body,
        source = EmailEvidenceSource.GMAIL_SEARCH,
    )

    private class FakeClock(var now: Long = 0L) : EmailAgentClock {
        override fun nowMs(): Long = now
    }

    private class FakeSession(
        private val script: List<LlmToolMessage>,
    ) : EmailAgentSession {
        private val remaining = ArrayDeque(script)
        val sentTexts = mutableListOf<String>()
        val toolResultBatches = mutableListOf<List<LlmToolResult>>()
        var closed = false
        var cancelled = false
        var failWith: Throwable? = null

        override suspend fun send(text: String): LlmToolMessage {
            sentTexts += text
            failWith?.let { throw it }
            return remaining.removeFirstOrNull() ?: LlmToolMessage("", emptyList())
        }

        override suspend fun sendToolResults(results: List<LlmToolResult>): LlmToolMessage {
            toolResultBatches += results
            failWith?.let { throw it }
            return remaining.removeFirstOrNull() ?: LlmToolMessage("", emptyList())
        }

        override suspend fun cancel() {
            cancelled = true
        }

        override suspend fun close() {
            closed = true
        }
    }

    private class FakeSessionFactory(private val session: FakeSession) : EmailAgentSessionFactory {
        var opened = false

        override suspend fun open(): EmailAgentSession {
            opened = true
            return session
        }
    }

    private class FakeToolbox(
        private val prefetch: EmailAgentPrefetch,
        private val clock: FakeClock,
        private val onExecute: (String, Map<String, Any?>) -> EmailAgentToolOutcome,
    ) : EmailAgentToolbox {
        val executed = mutableListOf<String>()

        override suspend fun prefetch(message: GmailMessageEntity): EmailAgentPrefetch = prefetch

        override suspend fun execute(
            name: String,
            arguments: Map<String, Any?>,
        ): EmailAgentToolOutcome {
            executed += name
            return onExecute(name, arguments)
        }
    }

    private class FakeDraftGenerator(
        val draft: String = "草稿",
        private val delayMs: Long = 0L,
    ) : EmailAgentDraftGenerator {
        val requests = mutableListOf<EmailAgentDraftRequest>()
        var cancelCalled = false

        override suspend fun generate(request: EmailAgentDraftRequest): String {
            requests += request
            if (delayMs > 0) delay(delayMs)
            return draft
        }

        override suspend fun cancel() {
            cancelCalled = true
        }
    }
}
