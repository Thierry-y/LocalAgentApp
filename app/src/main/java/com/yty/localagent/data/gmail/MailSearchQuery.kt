package com.yty.localagent.data.gmail

data class MailSearchQuery(
    val query: String? = null,
    val from: String? = null,
    val subject: String? = null,
    val after: String? = null,
    val before: String? = null,
    val limit: Int = 5,
)

data class MailSearchRequest(val gmailQuery: String, val limit: Int)

data class GmailHistoryResult(
    val messages: List<com.yty.localagent.data.db.GmailMessageEntity>,
    val source: String,
    val note: String? = null,
)

/**
 * 把模型给的结构化条件拼成 Gmail 搜索语法。日期限定 YYYY-MM-DD，避免模型直接写错
 * `after:` 格式；关键词仍允许自然语言（Gmail 会按词做 AND/OR）。
 */
object MailSearchQueryBuilder {

    private const val MAX_LIMIT = 5
    private val datePattern = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun build(query: MailSearchQuery): MailSearchRequest {
        val keyword = query.query?.trim()?.replace(Regex("[\\r\\n]+"), " ").orEmpty()
        val from = query.from?.trim()?.takeIf { it.isNotEmpty() }
        val subject = query.subject?.trim()?.takeIf { it.isNotEmpty() }
        val after = normalizeDate(query.after)
        val before = normalizeDate(query.before)
        if (keyword.isEmpty() && from == null && subject == null && after == null && before == null) {
            throw IllegalArgumentException("搜索条件为空")
        }
        val parts = ArrayList<String>()
        if (from != null) parts += "from:\"${escapeQuoted(from)}\""
        if (subject != null) parts += "subject:\"${escapeQuoted(subject)}\""
        if (after != null) parts += "after:$after"
        if (before != null) parts += "before:$before"
        if (keyword.isNotEmpty()) parts += keyword
        return MailSearchRequest(
            gmailQuery = parts.joinToString(" "),
            limit = query.limit.coerceIn(1, MAX_LIMIT),
        )
    }

    private fun normalizeDate(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!datePattern.matches(value)) {
            throw IllegalArgumentException("日期格式应为 YYYY-MM-DD：$value")
        }
        return value.replace('-', '/')
    }

    private fun escapeQuoted(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
}
