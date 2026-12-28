package com.yty.localagent.domain.mail.agent

import com.yty.localagent.core.llm.LlmToolMessage
import com.yty.localagent.core.llm.LlmToolResult

interface EmailAgentSession {
    suspend fun send(text: String): LlmToolMessage
    suspend fun sendToolResults(results: List<LlmToolResult>): LlmToolMessage
    suspend fun cancel()
    suspend fun close()
}

fun interface EmailAgentSessionFactory {
    suspend fun open(): EmailAgentSession
}

interface EmailAgentDraftGenerator {
    suspend fun generate(request: EmailAgentDraftRequest): String

    /** 最终生成超时时通知底层取消推理。 */
    suspend fun cancel() {}
}

interface EmailAgentToolbox {
    /** 自动预取当前邮件线程，不计入 5 次工具调用。 */
    suspend fun prefetch(message: com.yty.localagent.data.db.GmailMessageEntity): EmailAgentPrefetch

    suspend fun execute(name: String, arguments: Map<String, Any?>): EmailAgentToolOutcome
}

sealed interface EmailAgentUserResponse {
    data class Answer(val text: String) : EmailAgentUserResponse
    data object NoInfo : EmailAgentUserResponse
    data object Cancelled : EmailAgentUserResponse
}

interface EmailAgentUserInteraction {
    suspend fun ask(question: String, suggestions: List<String>): EmailAgentUserResponse

    /**
     * 跨发件人/全邮箱搜索的授权。返回 true 只允许这一次；每次搜索都要单独问。
     */
    suspend fun approveSearch(request: EmailAgentSearchApproval): Boolean
}

fun interface EmailAgentClock {
    fun nowMs(): Long
}
