package com.yty.localagent.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 本地发送记录。它既用于 UI 回执状态，也用于判断某个会话是否已经被我的回复闭环：
 * status=sent 且 sent_at 晚于最后一条对方消息时，会话不再需要摘要/回复。
 */
@Entity(
    tableName = "send_log",
    indices = [Index("thread_id"), Index("sent_at")],
)
data class SendLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "thread_id")
    val threadId: String,
    val address: String,
    val body: String,
    @ColumnInfo(name = "sent_at")
    val sentAt: Long,
    /** sending / sent / failed */
    val status: String,
    val error: String?,
    @ColumnInfo(name = "draft_hash")
    val draftHash: String,
    @ColumnInfo(name = "parts_total")
    val partsTotal: Int,
    @ColumnInfo(name = "parts_ok")
    val partsOk: Int = 0,
    @ColumnInfo(name = "parts_failed")
    val partsFailed: Int = 0,
)
