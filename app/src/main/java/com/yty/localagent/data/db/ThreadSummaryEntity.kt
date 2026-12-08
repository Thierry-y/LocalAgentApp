package com.yty.localagent.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 会话级摘要缓存。主键是 provider 的 thread_id（缺失时退化为对方号码）。
 * last_message_id 记录生成时的最后一条消息：会话再收到新消息或用户回复后就过期。
 */
@Entity(tableName = "thread_summaries")
data class ThreadSummaryEntity(
    @PrimaryKey
    @ColumnInfo(name = "thread_id")
    val threadId: String,
    val summary: String,
    /** 换行分隔的要点，UI 展示时 split。 */
    @ColumnInfo(name = "key_points")
    val keyPoints: String,
    @ColumnInfo(name = "action_required")
    val actionRequired: Boolean,
    val deadline: Long?,
    val category: String,
    val urgency: String,
    val model: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "last_message_id")
    val lastMessageId: String,
    @ColumnInfo(name = "last_message_at")
    val lastMessageAt: Long,
)
