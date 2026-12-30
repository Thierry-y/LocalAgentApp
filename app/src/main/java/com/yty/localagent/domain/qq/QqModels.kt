package com.yty.localagent.domain.qq

import com.yty.localagent.domain.chat.ChatRole

enum class QqScene {
    GROUP,
    C2C;

    companion object {
        fun fromStorage(raw: String): QqScene = entries.firstOrNull { it.name == raw } ?: GROUP
    }
}

data class QqConversationSummary(
    val id: Long,
    val scene: QqScene,
    val targetOpenId: String,
    val peerNickname: String?,
    val updatedAt: Long,
    val lastText: String?,
    val lastRole: ChatRole?,
)

data class QqHistoryMessage(
    val id: Long,
    val role: ChatRole,
    val text: String,
    val imagePaths: List<String>,
    val senderNickname: String?,
    val createdAt: Long,
)
