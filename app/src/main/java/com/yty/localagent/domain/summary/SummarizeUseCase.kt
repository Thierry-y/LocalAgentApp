package com.yty.localagent.domain.summary

import com.yty.localagent.core.llm.LocalLlm
import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.data.db.SummaryEntity
import com.yty.localagent.data.db.SummaryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 批量摘要：规则先处理验证码/垃圾/强营销，其余按 6 条/1600 字切 batch 调模型。
 * 解析失败的批只对缺失的条目单条重试一次，避免一条坏输出拖垮整批。
 */
class SummarizeUseCase(
    private val llm: LocalLlm,
    private val summaryRepository: SummaryRepository,
    private val promptBuilder: SummaryPromptBuilder = SummaryPromptBuilder(),
    private val parser: SummaryResponseParser = SummaryResponseParser(),
    private val ruleSummarizer: RuleSummarizer = RuleSummarizer(),
) {

    suspend fun summarize(
        messages: List<MessageEntity>,
        modelLabel: String,
        onProgress: (processed: Int, total: Int) -> Unit,
    ): SummaryRunResult {
        if (messages.isEmpty()) return SummaryRunResult(0, 0, 0, cancelled = false)

        val total = messages.size
        val cached = summaryRepository.cachedIds(messages.map { it.id })
        var processed = messages.count { it.id in cached }
        var succeeded = 0
        var failed = 0
        var lastError: String? = null
        onProgress(processed, total)

        val pending = messages.filterNot { it.id in cached }
        val llmCandidates = mutableListOf<MessageEntity>()

        for (message in pending) {
            val ruleSummary = ruleSummarizer.summarize(message)
            if (ruleSummary != null) {
                if (save(message.id, ruleSummary, RULE_MODEL)) {
                    succeeded++
                } else {
                    failed++
                    lastError = "Failed to save summary"
                }
                processed++
                onProgress(processed, total)
            } else {
                llmCandidates += message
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

    private suspend fun runBatch(batch: List<MessageEntity>, modelLabel: String): BatchOutcome {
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
        val missing = mutableListOf<MessageEntity>()

        batch.forEachIndexed { index, message ->
            val item = parsed.byIndex[index]
            if (item == null) {
                missing += message
            } else {
                val sanitized = item.copy(
                    deadline = DeadlineSanitizer.sanitize(message.body, item.deadline),
                )
                if (save(message.id, sanitized, modelLabel)) {
                    succeeded++
                } else {
                    failed++
                }
            }
        }

        var childError: String? = null
        if (missing.isNotEmpty()) {
            if (batch.size == 1) {
                failed += 1
            } else {
                for (message in missing) {
                    val single = runBatch(listOf(message), modelLabel)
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
     * 再用普通文本模式要求模型输出 JSON，尽量降低 parse failure。
     */
    private suspend fun requestSummary(batch: List<MessageEntity>): SummaryParseResult {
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

    private suspend fun save(messageId: String, summary: ParsedSummary, modelLabel: String): Boolean {
        val entity = SummaryEntity(
            messageId = messageId,
            summary = summary.summary.trim(),
            keyPoints = summary.keyPoints.joinToString("\n"),
            actionRequired = summary.actionRequired,
            deadline = summary.deadline,
            category = summary.category.wire,
            urgency = summary.urgency.wire,
            suggestedReply = summary.suggestedReply.trim(),
            model = modelLabel,
            createdAt = System.currentTimeMillis(),
        )
        return runCatching { summaryRepository.saveAll(listOf(entity)) }.isSuccess
    }

    private fun buildBatches(messages: List<MessageEntity>): List<List<MessageEntity>> {
        if (messages.isEmpty()) return emptyList()
        val batches = mutableListOf<List<MessageEntity>>()
        var current = mutableListOf<MessageEntity>()
        var chars = 0

        for (message in messages) {
            val length = message.body.length.coerceAtMost(MAX_BODY_CHARS)
            if (current.isNotEmpty() && (current.size >= MAX_BATCH_SIZE || chars + length > MAX_BATCH_CHARS)) {
                batches += current
                current = mutableListOf()
                chars = 0
            }
            current += message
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

    private data class BatchOutcome(
        val succeeded: Int,
        val failed: Int,
        val errorMessage: String?,
    )

    private companion object {
        const val RULE_MODEL = "rule"
        const val MAX_BATCH_SIZE = 6
        const val MAX_BATCH_CHARS = 1_600
        const val MAX_BODY_CHARS = 2_000
        const val MAX_OUTPUT_TOKENS = 1_024
        const val MAX_ERROR_CHARS = 200
    }
}
