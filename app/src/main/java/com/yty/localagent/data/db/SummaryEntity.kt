package com.yty.localagent.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/**
 * 一条消息的结构化摘要。message_id 既是主键也是外键：清空消息时摘要跟着删，
 * 缓存按 message.id（raw_hash 派生）命中，同一条短信不重复推理。
 */
@Entity(
    tableName = "summaries",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SummaryEntity(
    @PrimaryKey
    @ColumnInfo(name = "message_id")
    val messageId: String,
    val summary: String,
    /** 换行分隔的要点，UI 展示时 split。 */
    @ColumnInfo(name = "key_points")
    val keyPoints: String,
    @ColumnInfo(name = "action_required")
    val actionRequired: Boolean,
    val deadline: Long?,
    val category: String,
    val urgency: String,
    @ColumnInfo(name = "suggested_reply")
    val suggestedReply: String,
    val model: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
)
