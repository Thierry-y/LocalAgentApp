package com.yty.localagent.domain.mail.agent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.yty.localagent.data.db.GmailMessageEntity
import com.yty.localagent.data.gmail.GmailApiException
import com.yty.localagent.data.gmail.GmailAuthException
import com.yty.localagent.data.gmail.GmailAgentMailSource
import com.yty.localagent.data.gmail.MailSearchQuery
import com.yty.localagent.data.gmail.MailSearchQueryBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * 邮件 Agent 的只读工具执行器。它只持有 Gmail 只读接口，不持有短信 MessageDao，
 * 从结构上保证「邮件/短信独立」。
 */
class GmailEmailAgentToolbox(
    private val repository: GmailAgentMailSource,
    private val interaction: EmailAgentUserInteraction,
    private val promptBuilder: EmailAgentPromptBuilder = EmailAgentPromptBuilder(),
    private val clock: EmailAgentClock = EmailAgentClock { System.currentTimeMillis() },
) : EmailAgentToolbox {

    private var currentFromAddress: String = ""
    private val readScope = EmailAgentReadScope()

    override suspend fun prefetch(message: GmailMessageEntity): EmailAgentPrefetch {
        currentFromAddress = message.fromAddress
        readScope.reset()
        readScope.allowMessage(message.id, message.threadId)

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
        messages.forEach { readScope.allowMessage(it.id, it.threadId) }
        return EmailAgentPrefetch(
            context = promptBuilder.formatThreadContext(messages.filter { it.id != message.id }),
            evidence = messages.map { it.toEvidence(source) },
        )
    }

    override suspend fun execute(name: String, arguments: Map<String, Any?>): EmailAgentToolOutcome =
        when (name) {
            EmailAgentToolNames.SEARCH_MAIL -> execute {
                val query = MailSearchQuery(
                    query = EmailAgentSearchPolicy.sanitizeKeywords(arguments.string("query")),
                    from = arguments.string("from"),
                    subject = arguments.string("subject"),
                    after = arguments.string("after"),
                    before = arguments.string("before"),
                    limit = arguments.int("limit", 5),
                )
                val request = MailSearchQueryBuilder.build(query)
                val needsApproval = !EmailAgentSearchPolicy.isSameSender(
                    from = query.from,
                    currentAddress = currentFromAddress,
                )
                var waitedForApproval = 0L
                if (needsApproval) {
                    val startedAt = clock.nowMs()
                    val allowed = interaction.approveSearch(
                        EmailAgentSearchApproval(
                            query = request.gmailQuery,
                            from = query.from,
                            limit = request.limit,
                        ),
                    )
                    waitedForApproval = (clock.nowMs() - startedAt).coerceAtLeast(0)
                    if (!allowed) {
                        return@execute EmailAgentToolOutcome(
                            json = errorJson(
                                "用户拒绝了这次跨发件人搜索授权；请基于当前邮件、当前线程和已有证据继续。",
                            ),
                            waitedForUserMs = waitedForApproval,
                            label = "搜索授权被拒绝",
                        )
                    }
                }
                val result = repository.searchMail(query)
                val evidenceSource = if (result.source == "local_cache") {
                    EmailEvidenceSource.LOCAL_CACHE
                } else {
                    EmailEvidenceSource.GMAIL_SEARCH
                }
                // Gmail 的 from: 是模糊匹配；自动放行的同发件人搜索再按地址精确过滤，
                // 防止子串/别名命中其他发件人的邮件。用户批准的跨发件人搜索保持原结果。
                val messages = if (needsApproval) {
                    result.messages
                } else {
                    result.messages.filter {
                        it.fromAddress.equals(currentFromAddress, ignoreCase = true)
                    }
                }
                messages.forEach { readScope.allowMessage(it.id, it.threadId) }
                val results = JsonArray()
                messages.forEach { results.add(it.toJson(bodyLimit = 0)) }
                val json = JsonObject().apply {
                    addProperty("source", result.source)
                    result.note?.let { addProperty("note", it) }
                    add("results", results)
                }.toString()
                EmailAgentToolOutcome(
                    json = json,
                    evidence = messages.map { it.toEvidence(evidenceSource) },
                    waitedForUserMs = waitedForApproval,
                    label = "搜索历史邮件",
                )
            }

            EmailAgentToolNames.GET_THREAD -> execute {
                val threadId = arguments.string("thread_id")
                    ?: throw IllegalArgumentException("缺少 thread_id")
                if (!readScope.canReadThread(threadId)) {
                    return@execute EmailAgentToolOutcome(
                        json = errorJson("当前 Agent 未被授权读取这个邮件线程"),
                        label = "查看邮件线程",
                    )
                }
                val limit = arguments.int("limit", 3).coerceIn(1, MAX_THREAD_LIMIT)
                val result = repository.getThread(threadId, limit)
                result.messages.forEach { readScope.allowMessage(it.id, it.threadId) }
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
                if (!readScope.canReadMessage(id)) {
                    return@execute EmailAgentToolOutcome(
                        json = errorJson("当前 Agent 未被授权读取这封邮件"),
                        label = "读取邮件",
                    )
                }
                val message = repository.getMail(id)
                    ?: return@execute EmailAgentToolOutcome(
                        json = errorJson("未找到这封邮件"),
                        label = "读取邮件",
                    )
                readScope.allowMessage(message.id, message.threadId)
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
                if (EmailReplySafetyChecker.asksForSensitiveInfo(question, suggestions)) {
                    return@execute EmailAgentToolOutcome(
                        json = errorJson(
                            "不能通过 ask_user 索要密码、验证码、银行卡号、密钥等敏感信息；" +
                                "请只询问邮件内容所需的业务信息。",
                        ),
                        label = "已拦截敏感提问",
                    )
                }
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
