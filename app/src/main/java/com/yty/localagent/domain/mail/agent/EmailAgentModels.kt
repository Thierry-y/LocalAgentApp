package com.yty.localagent.domain.mail.agent

import com.yty.localagent.domain.mail.EmailTone
import com.yty.localagent.data.db.GmailMessageEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class EmailEvidenceSource {
    CURRENT_THREAD,
    GMAIL_SEARCH,
    GMAIL_MAIL,
    LOCAL_CACHE,
}

/** 一封被 Agent 实际看过并可作为回复依据的邮件。 */
data class EmailEvidence(
    val messageId: String,
    val threadId: String,
    val from: String,
    val subject: String,
    val receivedAt: Long,
    val snippet: String,
    val bodyPreview: String,
    val source: EmailEvidenceSource,
) {
    fun toPromptText(): String {
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(receivedAt))
        val excerpt = bodyPreview.ifBlank { snippet }.trim().take(450)
        return "[$date] $from\n主题：${subject.ifBlank { "(无主题)" }}\n$excerpt"
    }
}

data class EmailAgentPrefetch(
    val context: String,
    val evidence: List<EmailEvidence> = emptyList(),
)

data class EmailAgentToolOutcome(
    val json: String,
    val evidence: List<EmailEvidence> = emptyList(),
    val waitedForUserMs: Long = 0,
    val label: String? = null,
)

data class EmailAgentDraftRequest(
    val message: GmailMessageEntity,
    val tone: EmailTone,
    val instruction: String,
    val signatureName: String?,
    val evidence: List<String>,
)

enum class EmailAgentStopReason {
    COMPLETED,
    TOOL_LIMIT,
    TIME_LIMIT,
}

data class EmailAgentProgress(
    val toolCalls: Int,
    val elapsedMs: Long,
    val label: String,
)

data class EmailAgentSearchApproval(
    val query: String,
    val from: String?,
    val limit: Int,
)

data class EmailAgentResult(
    val draft: String,
    val evidence: List<EmailEvidence>,
    val toolCalls: Int,
    val elapsedMs: Long,
    val stopReason: EmailAgentStopReason,
    val safety: EmailReplySafetyReport = EmailReplySafetyReport(),
)

class EmailAgentCancelledException : Exception("用户取消了 Agent")

class EmailAgentTimeoutException : Exception("Agent 超过时间上限")

class EmailAgentFatalException(
    message: String,
    val needsReauth: Boolean = false,
) : Exception(message)
