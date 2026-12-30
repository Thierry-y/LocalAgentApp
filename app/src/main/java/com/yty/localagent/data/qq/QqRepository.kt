package com.yty.localagent.data.qq

import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.yty.localagent.data.chat.ChatImageStore
import com.yty.localagent.data.db.AppDatabase
import com.yty.localagent.data.db.QqConversationEntity
import com.yty.localagent.data.db.QqConversationSummaryRow
import com.yty.localagent.data.db.QqMessageEntity
import com.yty.localagent.domain.chat.ChatRole
import com.yty.localagent.domain.qq.QqConversationSummary
import com.yty.localagent.domain.qq.QqHistoryMessage
import com.yty.localagent.domain.qq.QqScene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * QQ 会话/消息的唯一写入点。和聊天页一样，图片路径 JSON 存库、文件在 chat_images；
 * 不同点是这里用 external_id 唯一索引吸收平台的重复推送。
 */
class QqRepository(
    private val database: AppDatabase,
    private val imageStore: ChatImageStore,
    private val gson: Gson = Gson(),
) {
    private val dao = database.qqDao()

    fun observeSummaries(): Flow<List<QqConversationSummary>> =
        dao.observeSummaries().map { rows -> rows.map { it.toDomain() } }

    suspend fun findOrCreateConversation(
        scene: QqScene,
        targetOpenId: String,
        peerNickname: String?,
        now: Long,
    ): QqConversationEntity = database.withTransaction {
        val key = conversationKey(scene, targetOpenId)
        val existing = dao.conversationByKey(key)
        if (existing != null) {
            val nickname = peerNickname?.trim().orEmpty()
            if (scene == QqScene.C2C && nickname.isNotEmpty() && nickname != existing.peerNickname) {
                dao.updatePeerNickname(existing.id, nickname, now)
                existing.copy(peerNickname = nickname, updatedAt = now)
            } else {
                existing
            }
        } else {
            val created = QqConversationEntity(
                conversationKey = key,
                scene = scene.name,
                targetOpenId = targetOpenId,
                peerNickname = peerNickname?.trim()?.takeIf { it.isNotEmpty() },
                createdAt = now,
                updatedAt = now,
            )
            val id = dao.insertConversation(created)
            if (id > 0) {
                created.copy(id = id)
            } else {
                dao.conversationByKey(key) ?: error("Could not create QQ conversation")
            }
        }
    }

    suspend fun hasExternalId(externalId: String): Boolean = dao.hasExternalId(externalId)

    /** 返回 -1 表示同一个 external_id 已写入（平台重复推送），调用方应跳过。 */
    suspend fun addUserMessage(
        conversationId: Long,
        text: String,
        imagePaths: List<String>,
        senderNickname: String?,
        externalId: String,
        now: Long,
    ): Long = database.withTransaction {
        val id = dao.insertMessage(
            QqMessageEntity(
                conversationId = conversationId,
                role = ChatRole.USER.name,
                text = text,
                imagePaths = encodeImages(imagePaths),
                senderNickname = senderNickname,
                externalId = externalId,
                createdAt = now,
            ),
        )
        if (id > 0) dao.touchConversation(conversationId, now)
        id
    }

    suspend fun addAssistantMessage(
        conversationId: Long,
        text: String,
        now: Long,
    ): Long = database.withTransaction {
        val id = dao.insertMessage(
            QqMessageEntity(
                conversationId = conversationId,
                role = ChatRole.ASSISTANT.name,
                text = text,
                imagePaths = encodeImages(emptyList()),
                senderNickname = null,
                externalId = null,
                createdAt = now,
            ),
        )
        if (id > 0) dao.touchConversation(conversationId, now)
        id
    }

    suspend fun messages(conversationId: Long): List<QqHistoryMessage> =
        dao.messages(conversationId).map { it.toDomain() }

    /** 只保留最近 [keep] 条；被裁掉的消息里引用的图片文件一并删掉。 */
    suspend fun prune(conversationId: Long, keep: Int) {
        val removedImages = dao.imagePathsBeyond(conversationId, keep)
            .flatMap(::decodeImages)
        dao.deleteMessagesBeyond(conversationId, keep)
        if (removedImages.isNotEmpty()) {
            withContext(Dispatchers.IO) { imageStore.deleteAll(removedImages) }
        }
    }

    suspend fun clearAll(): Int {
        val images = dao.allImagePaths().flatMap(::decodeImages).distinct()
        database.withTransaction {
            dao.deleteAllMessages()
            dao.deleteAllConversations()
        }
        withContext(Dispatchers.IO) { imageStore.deleteAll(images) }
        return images.size
    }

    private fun conversationKey(scene: QqScene, targetOpenId: String): String =
        "${scene.name.lowercase()}:$targetOpenId"

    private fun encodeImages(paths: List<String>): String = gson.toJson(paths)

    private fun decodeImages(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            gson.fromJson(raw, Array<String>::class.java)?.toList().orEmpty()
        } catch (_: JsonParseException) {
            emptyList()
        }
    }

    private fun QqConversationSummaryRow.toDomain(): QqConversationSummary =
        QqConversationSummary(
            id = id,
            scene = QqScene.fromStorage(scene),
            targetOpenId = targetOpenId,
            peerNickname = peerNickname,
            updatedAt = updatedAt,
            lastText = lastText,
            lastRole = roleOrNull(lastRole),
        )

    private fun QqMessageEntity.toDomain(): QqHistoryMessage =
        QqHistoryMessage(
            id = id,
            role = roleOrNull(role) ?: ChatRole.ASSISTANT,
            text = text,
            imagePaths = decodeImages(imagePaths),
            senderNickname = senderNickname,
            createdAt = createdAt,
        )

    private fun roleOrNull(raw: String?): ChatRole? = when (raw) {
        ChatRole.USER.name -> ChatRole.USER
        ChatRole.ASSISTANT.name -> ChatRole.ASSISTANT
        else -> null
    }
}
