package com.yty.localagent.domain.reply

enum class ReplyTone(val wire: String) {
    SHORT("short"),
    FORMAL("formal"),
    FRIENDLY("friendly");

    companion object {
        fun fromWire(value: String): ReplyTone =
            entries.firstOrNull { it.wire == value } ?: SHORT
    }
}

data class ReplyDraft(
    val text: String,
    val tone: ReplyTone,
)

/** 模型原样返回了当前草稿；UI 应提示用户补充更明确的要求，而不是静默接受。 */
class ReplyUnchangedException : Exception("Model returned the same draft")
