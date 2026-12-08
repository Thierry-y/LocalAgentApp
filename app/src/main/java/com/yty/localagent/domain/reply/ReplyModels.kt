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
