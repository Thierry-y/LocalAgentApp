package com.yty.localagent.domain.mail

enum class EmailTone(val wire: String, val label: String) {
    FORMAL("formal", "正式"),
    FRIENDLY("friendly", "友好"),
    BRIEF("brief", "简洁");

    companion object {
        fun fromWire(value: String?): EmailTone =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase() } ?: FORMAL
    }
}

/** 模型只负责把用户原话拆成查询串，不做「张伟 → 邮箱」的映射。 */
data class EmailPlan(
    val recipientQuery: String,
    val subject: String,
    val intent: String,
    val tone: EmailTone,
)

class EmailDraftException(message: String) : Exception(message)
