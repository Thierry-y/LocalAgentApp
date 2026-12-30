package com.yty.localagent.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * QQ 机器人的会话。key 带 scene 前缀，避免单聊用户和群恰好同 openid 时串线。
 * 消息正文和聊天页一样只落本机 Room，不写 BLOB；图片仍是 filesDir 下的路径。
 */
@Entity(
    tableName = "qq_conversations",
    indices = [
        Index(value = ["conversation_key"], unique = true),
        Index(value = ["updated_at"]),
    ],
)
data class QqConversationEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "conversation_key")
    val conversationKey: String,
    val scene: String,
    @ColumnInfo(name = "target_openid")
    val targetOpenId: String,
    /** 单聊显示昵称；群聊不回填（QQ 群资料不随事件下发）。 */
    @ColumnInfo(name = "peer_nickname")
    val peerNickname: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "qq_messages",
    foreignKeys = [
        ForeignKey(
            entity = QqConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["conversation_id"]),
        // 相同 msg_id 平台可能重复推送；user 行用 scene:msgId 去重，assistant 行为 NULL。
        Index(value = ["external_id"], unique = true),
    ],
)
data class QqMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "conversation_id")
    val conversationId: Long,
    val role: String,
    val text: String,
    @ColumnInfo(name = "image_paths")
    val imagePaths: String,
    @ColumnInfo(name = "sender_nickname")
    val senderNickname: String? = null,
    @ColumnInfo(name = "external_id")
    val externalId: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
)

/** QQ 页最近会话列表的投影，不是 Room 实体。 */
data class QqConversationSummaryRow(
    val id: Long,
    val scene: String,
    @ColumnInfo(name = "target_openid")
    val targetOpenId: String,
    @ColumnInfo(name = "peer_nickname")
    val peerNickname: String?,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "last_text")
    val lastText: String?,
    @ColumnInfo(name = "last_role")
    val lastRole: String?,
)
