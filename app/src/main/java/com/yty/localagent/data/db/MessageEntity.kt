package com.yty.localagent.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 本地消息库。M1 只有短信，source 固定为 "sms"；M4 加 Gmail 时复用同表。
 *
 * raw_hash 是唯一的去重键：SMS_RECEIVED 和 ContentObserver 可能拿到同一条消息，
 * 谁先入库都不会产生第二行。
 */
@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["raw_hash"], unique = true),
        Index(value = ["thread_id"]),
        Index(value = ["received_at"]),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val source: String,
    @ColumnInfo(name = "thread_id") val threadId: String,
    val sender: String,
    val body: String,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    @ColumnInfo(name = "raw_hash") val rawHash: String,
    val handled: Boolean = false,
    /** provider 的 type：1=收件箱，2=已发送。M1 只用于展示，不参与筛选。 */
    val type: Int = 1,
    val read: Boolean = true,
    /** provider 的 _id；SMS_RECEIVED 直接入库时没有。 */
    @ColumnInfo(name = "external_id") val externalId: Long? = null,
)
