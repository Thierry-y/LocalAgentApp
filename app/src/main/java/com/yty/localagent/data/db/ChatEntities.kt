package com.yty.localagent.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 聊天会话。context_tokens / context_trimmed 记录最近一次原生上下文的大小与是否裁剪过，
 * 只用于重新进入聊天页时展示，真正的上下文在发送前仍会用当前模型与预算重建。
 */
@Entity(
    tableName = "chat_conversations",
    indices = [Index(value = ["updated_at"])],
)
data class ChatConversationEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    val model: String,
    @ColumnInfo(name = "context_tokens")
    val contextTokens: Int? = null,
    @ColumnInfo(name = "context_trimmed")
    val contextTrimmed: Boolean = false,
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["conversation_id"])],
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "conversation_id")
    val conversationId: Long,
    val role: String,
    val text: String,
    /** JSON 数组；空串表示无图。不用逗号拼接，避免路径里带分隔符。 */
    @ColumnInfo(name = "image_paths")
    val imagePaths: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    val status: String,
    @ColumnInfo(name = "token_count")
    val tokenCount: Int? = null,
)
