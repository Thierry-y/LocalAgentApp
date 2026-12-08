package com.yty.localagent.domain.summary

import com.yty.localagent.core.llm.LocalLlm
import com.yty.localagent.data.db.ThreadSummaryEntity
import com.yty.localagent.data.db.ThreadSummaryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 会话级批量摘要：规则先处理验证码/垃圾/强营销，其余按 3 个会话一批调模型。
 * 只接收「未闭环」会话；已缓存的会话如果 last_message_id 没变就跳过。
 */
class SummarizeUseCase(
    private val llm: LocalLlm,
    private val threadSummaryRepository: ThreadSummaryRepository,
    private val promptBuilder: SummaryPromptBuilder = SummaryPromptBuilder(),
    private val parser: SummaryResponseParser = SummaryResponseParser(),
    private val ruleSummarizer: RuleSummarizer = RuleSummarizer(),
) {

    suspend fun summarize(
        threads: List<ConversationThread>,
        modelLabel: String,
        onProgress: (processed: Int, total: Int) -> Unit,
    ): SummaryRunResult {
        if (threads.isEmpty()) return SummaryRunResult(0, 0, 0, cancelled = false)

        val total = threads.size
        val cached = threadSummaryRepository.forThreads(threads.map { it.threadId })
        val pending = threads.filter { thread ->
            thread.needsReply && cached[thread.threadId]?.lastMessageId != thread.latestMessage.id
        }
        var processed = total - pending.size
        var succeeded = 0
        var failed = 0
        var lastError: String? = null
        onProgress(processed, total)

        val llmCandidates = mutableListOf<ConversationThread>()
        for (thread in pending) {
            val ruleSummary = ruleSummarizer.summarize(thread)
            if (ruleSummary != null) {
                if (save(thread, ruleSummary, RULE_MODEL)) succeeded++ else failed++
                processed++
                onProgress(processed, total)
            } else {
                llmCandidates += thread
            }
        }

        try {
            for (batch in buildBatches(llmCandidates)) {
                currentCoroutineContext().ensureActive()
                val outcome = runBatch(batch, modelLabel)
                succeeded += outcome.succeeded
                failed += outcome.failed
                if (outcome.errorMessage != null) lastError = outcome.errorMessage
                processed += batch.size
                onProgress(processed, total)
            }
        } catch (e: CancellationException) {
            return SummaryRunResult(
                attempted = total,
                succeeded = succeeded,
                failed = failed,
                cancelled = true,
                errorMessage = lastError,
            )
        }

        return SummaryRunResult(
            attempted = total,
            succeeded = succeeded,
            failed = failed,
            cancelled = false,
            errorMessage = lastError,
        )
    }

    private suspend fun runBatch(batch: List<ConversationThread>, modelLabel: String): BatchOutcome {
        val parsed = try {
            requestSummary(batch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return BatchOutcome(
                succeeded = 0,
                failed = batch.size,
                errorMessage = e.message?.take(MAX_ERROR_CHARS) ?: e.javaClass.simpleName,
            )
        }

        if (parsed.byIndex.isEmpty() && batch.size == 1) {
            return BatchOutcome(0, 1, "Summary JSON could not be parsed")
        }

        var succeeded = 0
        var failed = 0
        val missing = mutableListOf<ConversationThread>()

        batch.forEachIndexed { index, thread ->
            val item = parsed.byIndex[index]
            if (item == null) {
                missing += thread
            } else {
                val source = thread.pendingInbound
                    .takeLast(3)
                    .joinToString("\n") { it.body }
                    .ifBlank { thread.latestMessage.body }
                val sanitized = item.copy(
                    deadline = DeadlineSanitizer.sanitize(source, item.deadline),
                )
                val normalized = SummaryCategoryNormalizer.normalize(sanitized, source)
                if (save(thread, normalized, modelLabel)) succeeded++ else failed++
            }
        }

        var childError: String? = null
        if (missing.isNotEmpty()) {
            if (batch.size == 1) {
                failed += 1
            } else {
                for (thread in missing) {
                    val single = runBatch(listOf(thread), modelLabel)
                    succeeded += single.succeeded
                    failed += single.failed
                    single.errorMessage?.let { childError = it }
                }
            }
        }

        return BatchOutcome(succeeded, failed, childError)
    }

    /**
     * 先走 LLGuidance 约束解码；如果约束初始化失败或输出不是可解析 JSON，
     * 再用普通文本模式要求模型输出 JSON。
     */
    private suspend fun requestSummary(batch: List<ConversationThread>): SummaryParseResult {
        val systemPrompt = promptBuilder.systemPrompt()
        val prompt = promptBuilder.batchPrompt(batch)

        var structuredError: Throwable? = null
        val structured = try {
            llm.generateStructured(
                systemPrompt = systemPrompt,
                prompt = prompt,
                schema = SummarySchema.jsonSchema(),
                maxOutputTokens = MAX_OUTPUT_TOKENS,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            structuredError = e
            null
        }

        if (!structured.isNullOrBlank()) {
            val parsed = parser.parse(structured)
            if (parsed.byIndex.isNotEmpty()) return parsed
        }

        val fallback = try {
            llm.generateJsonText(
                systemPrompt = systemPrompt,
                prompt = prompt,
                maxOutputTokens = MAX_OUTPUT_TOKENS,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            structuredError?.let { e.addSuppressed(it) }
            throw e
        }

        if (fallback.isBlank() && structuredError != null) throw structuredError
        return parser.parse(fallback)
    }

    private suspend fun save(
        thread: ConversationThread,
        summary: ParsedSummary,
        modelLabel: String,
    ): Boolean {
        val entity = ThreadSummaryEntity(
            threadId = thread.threadId,
            summary = summary.summary.trim(),
            keyPoints = summary.keyPoints.joinToString("\n"),
            actionRequired = summary.actionRequired,
            deadline = summary.deadline,
            category = summary.category.wire,
            urgency = summary.urgency.wire,
            model = modelLabel,
            createdAt = System.currentTimeMillis(),
            lastMessageId = thread.latestMessage.id,
            lastMessageAt = thread.latestMessage.receivedAt,
        )
        return runCatching { threadSummaryRepository.saveAll(listOf(entity)) }.isSuccess
    }

    private fun buildBatches(threads: List<ConversationThread>): List<List<ConversationThread>> {
        if (threads.isEmpty()) return emptyList()
        val batches = mutableListOf<List<ConversationThread>>()
        var current = mutableListOf<ConversationThread>()
        var chars = 0

        for (thread in threads) {
            val length = estimateChars(thread)
            if (current.isNotEmpty() &&
                (current.size >= MAX_THREADS_PER_BATCH || chars + length > MAX_BATCH_CHARS)
            ) {
                batches += current
                current = mutableListOf()
                chars = 0
            }
            current += thread
            chars += length
            if (current.size == 1 && chars > MAX_BATCH_CHARS) {
                batches += current
                current = mutableListOf()
                chars = 0
            }
        }
        if (current.isNotEmpty()) batches += current
        return batches
    }

    private fun estimateChars(thread: ConversationThread): Int {
        val pending = thread.pendingInbound.takeLast(3)
            .sumOf { it.body.length.coerceAtMost(PENDING_BODY_CHARS) }
        val pendingIds = thread.pendingInbound.map { it.id }.toSet()
        val context = thread.messages
            .takeLast(CONTEXT_MESSAGES + 3)
            .filterNot { it.id in pendingIds }
            .takeLast(CONTEXT_MESSAGES)
            .sumOf { it.body.length.coerceAtMost(CONTEXT_BODY_CHARS) }
        return pending + context + 120
    }

    private data class BatchOutcome(
        val succeeded: Int,
        val failed: Int,
        val errorMessage: String?,
    )

    private companion object {
        const val RULE_MODEL = "rule"
        const val MAX_THREADS_PER_BATCH = 3
        const val MAX_BATCH_CHARS = 1_800
        const val PENDING_BODY_CHARS = 300
        const val CONTEXT_BODY_CHARS = 120
        const val CONTEXT_MESSAGES = 3
        const val MAX_OUTPUT_TOKENS = 768
        const val MAX_ERROR_CHARS = 200
    }
}
