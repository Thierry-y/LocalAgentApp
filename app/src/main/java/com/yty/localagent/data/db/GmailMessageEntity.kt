package com.yty.localagent.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Gmail 本地副本。和 messages 表分开存：短信的 thread_id/type/address 语义与 Gmail
 * 完全不同，混在一起会让 ThreadGrouper 和短信回复页读到自己不认识的会话。
 * M5 做统一收件箱时再用一个 domain 层模型合并两边。
 *
 * [rfcMessageId]/[references] 是回复时写 In-Reply-To / References 头用的；
 * 不写这两个头，Gmail 会把回复拆成新会话。
 */
@Entity(
    tableName = "gmail_messages",
    indices = [
        Index(value = ["thread_id"]),
        Index(value = ["received_at"]),
        Index(value = ["unread"]),
    ],
)
data class GmailMessageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "thread_id") val threadId: String,
    @ColumnInfo(name = "rfc_message_id") val rfcMessageId: String?,
    val `references`: String?,
    @ColumnInfo(name = "from_address") val fromAddress: String,
    @ColumnInfo(name = "from_name") val fromName: String?,
    @ColumnInfo(name = "to_addresses") val toAddresses: String,
    val subject: String,
    val snippet: String,
    @ColumnInfo(name = "body_text") val bodyText: String,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    val unread: Boolean,
    /** 逗号分隔的 Gmail labelId，保留原始信息供后续分类。 */
    @ColumnInfo(name = "label_ids") val labelIds: String,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
    /** 是否仍待用户回复。由收件箱同步比对线程里的 SENT 邮件计算；历史缓存默认 false。 */
    @ColumnInfo(name = "needs_reply", defaultValue = "0") val needsReply: Boolean = false,
)

/** 收件人候选：本地缓存 + 近期通信人。不读系统通讯录，所以第一次给陌生人发信只能手输。 */
@Entity(
    tableName = "recipients",
    indices = [Index(value = ["last_used_at"])],
)
data class RecipientEntity(
    @PrimaryKey val address: String,
    @ColumnInfo(name = "display_name") val displayName: String?,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long,
    /** manual = 用户手输后记住；gmail = 从邮件往来学到；sms = 从短信号码学到。 */
    val source: String,
    @ColumnInfo(name = "use_count") val useCount: Int,
)
