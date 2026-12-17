package com.yty.localagent.domain.mail.agent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.yty.localagent.data.db.GmailMessageEntity
import com.yty.localagent.data.gmail.GmailApiException
import com.yty.localagent.data.gmail.GmailAuthException
import com.yty.localagent.data.gmail.GmailRepository
import com.yty.localagent.data.gmail.MailSearchQuery
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * 邮件 Agent 的只读工具执行器。它只持有 GmailRepository，不持有短信 MessageDao，
 * 从结构上保证「邮件/短信独立」。
 */
class GmailEmailAgentToolbox(
    private val repository: GmailRepository,
    private val interaction: EmailAgentUserInteraction,
    private val promptBuilder: EmailAgentPromptBuilder = EmailAgentPromptBuilder(),
    private val clock: EmailAgentClock = EmailAgentClock { System.currentTimeMillis() },
) : EmailAgentToolbox {

    override suspend fun prefetch(message: GmailMessageEntity): EmailAgentPrefetch {
        var messages: List<GmailMessageEntity> = listOf(message)
        var source = EmailEvidenceSource.CURRENT_THREAD
        try {
            if (message.threadId.isNotBlank()) {
                val result = repository.getThread(message.threadId, PREFETCH_LIMIT)
                messages = result.messages.ifEmpty { listOf(message) }
                source = if (result.source == "local_cache") {
                    EmailEvidenceSource.LOCAL_CACHE
                } else {
                    EmailEvidenceSource.CURRENT_THREAD
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GmailAuthException) {
            throw EmailAgentFatalException(
                e.message ?: "Gmail 授权不可用",
                needsReauth = e.needsReauth,
            )
        } catch (e: GmailApiException) {
            if (e.needsReauth) {
                throw EmailAgentFatalException("Gmail 授权已过期，请重新登录", needsReauth = true)
            }
        } catch (e: Exception) {
            // 预取线程失败时至少保留当前邮件，让 Agent 仍能工作。
        }
        return EmailAgentPrefetch(
            context = promptBuilder.formatThreadContext(messages.filter { it.id != message.id }),
            evidence = messages.map { it.toEvidence(source) },
        )
    }

    override suspend fun execute(name: String, arguments: Map<String, Any?>): EmailAgentToolOutcome =
        when (name) {
            EmailAgentToolNames.SEARCH_MAIL -> execute {
                val query = MailSearchQuery(
                    query = arguments.string("query"),
                    from = arguments.string("from"),
                    subject = arguments.string("subject"),
                    after = arguments.string("after"),
                    before = arguments.string("before"),
                    limit = arguments.int("limit", 5),
                )
                val result = repository.searchMail(query)
                val evidenceSource = if (result.source == "local_cache") {
                    EmailEvidenceSource.LOCAL_CACHE
                } else {
                    EmailEvidenceSource.GMAIL_SEARCH
                }
                val results = JsonArray()
                result.messages.forEach { results.add(it.toJson(bodyLimit = 0)) }
                val json = JsonObject().apply {
                    addProperty("source", result.source)
                    result.note?.let { addProperty("note", it) }
                    add("results", results)
                }.toString()
                EmailAgentToolOutcome(
                    json = json,
                    evidence = result.messages.map { it.toEvidence(evidenceSource) },
                    label = "搜索历史邮件",
                )
            }

            EmailAgentToolNames.GET_THREAD -> execute {
                val threadId = arguments.string("thread_id")
                    ?: throw IllegalArgumentException("缺少 thread_id")
                val limit = arguments.int("limit", 3).coerceIn(1, MAX_THREAD_LIMIT)
                val result = repository.getThread(threadId, limit)
                val evidenceSource = if (result.source == "local_cache") {
                    EmailEvidenceSource.LOCAL_CACHE
                } else {
                    EmailEvidenceSource.CURRENT_THREAD
                }
                val messages = JsonArray()
                result.messages.forEach { messages.add(it.toJson(bodyLimit = 400)) }
                val json = JsonObject().apply {
                    addProperty("source", result.source)
                    result.note?.let { addProperty("note", it) }
                    add("messages", messages)
                }.toString()
                EmailAgentToolOutcome(
                    json = json,
                    evidence = result.messages.map { it.toEvidence(evidenceSource) },
                    label = "查看邮件线程",
                )
            }

            EmailAgentToolNames.GET_MAIL -> execute {
                val id = arguments.string("id") ?: throw IllegalArgumentException("缺少邮件 id")
                val message = repository.getMail(id)
                    ?: return@execute EmailAgentToolOutcome(
                        json = errorJson("未找到这封邮件"),
                        label = "读取邮件",
                    )
                EmailAgentToolOutcome(
                    json = message.toJson(bodyLimit = 1200).toString(),
                    evidence = listOf(message.toEvidence(EmailEvidenceSource.GMAIL_MAIL)),
                    label = "读取邮件",
                )
            }

            EmailAgentToolNames.ASK_USER -> execute {
                val question = arguments.string("question")?.take(MAX_QUESTION_CHARS)
                    ?: throw IllegalArgumentException("缺少 question")
                val suggestions = arguments.stringList("suggestions")
                    .map { it.take(MAX_SUGGESTION_CHARS) }
                    .take(MAX_SUGGESTIONS)
                val startedAt = clock.nowMs()
                val response = interaction.ask(question, suggestions)
                val waited = (clock.nowMs() - startedAt).coerceAtLeast(0)
                when (response) {
                    EmailAgentUserResponse.Cancelled -> throw EmailAgentCancelledException()
                    EmailAgentUserResponse.NoInfo -> EmailAgentToolOutcome(
                        json = answerJson("用户选择不补充更多信息，请基于现有证据继续。"),
                        waitedForUserMs = waited,
                        label = "等待用户补充信息",
                    )
                    is EmailAgentUserResponse.Answer -> EmailAgentToolOutcome(
                        json = answerJson(response.text.take(MAX_ANSWER_CHARS)),
                        waitedForUserMs = waited,
                        label = "等待用户补充信息",
                    )
                }
            }

            else -> EmailAgentToolOutcome(json = errorJson("未知工具：$name"))
        }

    private suspend fun execute(block: suspend () -> EmailAgentToolOutcome): EmailAgentToolOutcome =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: EmailAgentCancelledException) {
            throw e
        } catch (e: EmailAgentFatalException) {
            throw e
        } catch (e: GmailAuthException) {
            throw EmailAgentFatalException(
                e.message ?: "Gmail 授权不可用",
                needsReauth = e.needsReauth,
            )
        } catch (e: GmailApiException) {
            if (e.needsReauth) {
                throw EmailAgentFatalException("Gmail 授权已过期，请重新登录", needsReauth = true)
            }
            EmailAgentToolOutcome(json = errorJson(e.message ?: "Gmail 请求失败"))
        } catch (e: IllegalArgumentException) {
            EmailAgentToolOutcome(json = errorJson(e.message ?: "工具参数不合法"))
        } catch (e: Exception) {
            EmailAgentToolOutcome(
                json = errorJson("工具执行失败：${e.message?.take(200) ?: e.javaClass.simpleName}"),
            )
        }

    private fun GmailMessageEntity.toJson(bodyLimit: Int): JsonObject = JsonObject().apply {
        addProperty("id", id)
        addProperty("thread_id", threadId)
        addProperty("from", fromName?.let { "$it <$fromAddress>" } ?: fromAddress)
        addProperty("subject", subject)
        addProperty("date", formatDate(receivedAt))
        addProperty("snippet", snippet.take(200))
        if (bodyLimit > 0) addProperty("body", bodyText.take(bodyLimit))
    }

    private fun GmailMessageEntity.toEvidence(source: EmailEvidenceSource): EmailEvidence =
        EmailEvidence(
            messageId = id,
            threadId = threadId,
            from = fromName?.let { "$it <$fromAddress>" } ?: fromAddress,
            subject = subject,
            receivedAt = receivedAt,
            snippet = snippet,
            bodyPreview = bodyText.take(EVIDENCE_BODY_CHARS),
            source = source,
        )

    private fun formatDate(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

    private fun errorJson(message: String): String =
        JsonObject().apply { addProperty("error", message) }.toString()

    private fun answerJson(answer: String): String =
        JsonObject().apply { addProperty("answer", answer) }.toString()

    private fun Map<String, Any?>.string(name: String): String? =
        (this[name] as? String)?.trim()?.takeIf { it.isNotEmpty() }

    private fun Map<String, Any?>.int(name: String, default: Int): Int =
        (this[name] as? Number)?.toInt()
            ?: (this[name] as? String)?.trim()?.toIntOrNull()
            ?: default

    private fun Map<String, Any?>.stringList(name: String): List<String> =
        (this[name] as? List<*>)?.mapNotNull { value ->
            value?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }.orEmpty()

    private companion object {
        const val PREFETCH_LIMIT = 5
        const val MAX_THREAD_LIMIT = 5
        const val EVIDENCE_BODY_CHARS = 800
        const val MAX_QUESTION_CHARS = 200
        const val MAX_SUGGESTION_CHARS = 60
        const val MAX_SUGGESTIONS = 3
        const val MAX_ANSWER_CHARS = 500
    }
}
