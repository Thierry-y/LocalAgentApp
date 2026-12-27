package com.yty.localagent.data.chat

import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.yty.localagent.data.db.AppDatabase
import com.yty.localagent.data.db.ChatConversationEntity
import com.yty.localagent.data.db.ChatDao
import com.yty.localagent.data.db.ChatMessageEntity
import com.yty.localagent.domain.chat.ChatConversation
import com.yty.localagent.domain.chat.ChatMessage
import com.yty.localagent.domain.chat.ChatMessageStatus
import com.yty.localagent.domain.chat.ChatRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 聊天历史的唯一写入点。UI 只读 domain 类型，不直接碰 Room 实体。
 * 图片路径以 JSON 数组保存，删除会话时顺带删掉对应文件。
 */
class ChatRepository(
    private val database: AppDatabase,
    private val imageStore: ChatImageStore,
    private val gson: Gson = Gson(),
) {
    private val dao: ChatDao = database.chatDao()

    fun observeConversations(): Flow<List<ChatConversation>> =
        dao.observeConversations().map { rows -> rows.map { it.toDomain() } }

    fun observeMessages(conversationId: Long): Flow<List<ChatMessage>> =
        dao.observeMessages(conversationId).map { rows -> rows.map { it.toDomain() } }

    suspend fun conversation(id: Long): ChatConversation? =
        dao.conversation(id)?.toDomain()

    suspend fun messages(conversationId: Long): List<ChatMessage> =
        dao.messages(conversationId).map { it.toDomain() }

    suspend fun createConversation(title: String, model: String, now: Long): Long =
        dao.insertConversation(
            ChatConversationEntity(
                title = title,
                createdAt = now,
                updatedAt = now,
                model = model,
                contextTokens = null,
                contextTrimmed = false,
            ),
        )

    /** user + assistant 占位在一次事务里写入，避免只有 user 没有回复行的半截会话。 */
    suspend fun addTurn(
        conversationId: Long,
        text: String,
        imagePaths: List<String>,
        now: Long,
    ): Pair<Long, Long> = database.withTransaction {
        val userId = addUserMessage(conversationId, text, imagePaths, now)
        val assistantId = addAssistantPlaceholder(conversationId, now)
        dao.touch(conversationId, now)
        userId to assistantId
    }

    /** 重新生成：删掉旧助手行，插入新的占位行。 */
    suspend fun replaceAssistant(
        conversationId: Long,
        oldAssistantId: Long,
        now: Long,
    ): Long = database.withTransaction {
        dao.deleteMessage(oldAssistantId)
        val assistantId = addAssistantPlaceholder(conversationId, now)
        dao.touch(conversationId, now)
        assistantId
    }

    private suspend fun addUserMessage(
        conversationId: Long,
        text: String,
        imagePaths: List<String>,
        now: Long,
    ): Long = dao.insertMessage(
        ChatMessageEntity(
            conversationId = conversationId,
            role = ChatRole.USER.name,
            text = text,
            imagePaths = encodeImages(imagePaths),
            createdAt = now,
            status = ChatMessageStatus.COMPLETE.name,
            tokenCount = null,
        ),
    )

    private suspend fun addAssistantPlaceholder(conversationId: Long, now: Long): Long =
        dao.insertMessage(
            ChatMessageEntity(
                conversationId = conversationId,
                role = ChatRole.ASSISTANT.name,
                text = "",
                imagePaths = encodeImages(emptyList()),
                createdAt = now,
                status = ChatMessageStatus.STREAMING.name,
                tokenCount = null,
            ),
        )

    suspend fun updateAssistant(
        messageId: Long,
        text: String,
        status: ChatMessageStatus,
        tokenCount: Int?,
    ) {
        dao.updateMessage(messageId, text, status.name, tokenCount)
    }

    suspend fun deleteAssistant(messageId: Long) {
        dao.deleteMessage(messageId)
    }

    suspend fun markInterrupted(conversationId: Long) {
        dao.markInterrupted(conversationId)
    }

    suspend fun updateContext(
        conversationId: Long,
        model: String,
        tokens: Int?,
        trimmed: Boolean,
        now: Long,
    ) {
        dao.updateContext(conversationId, tokens, trimmed, model, now)
    }

    suspend fun deleteConversation(conversationId: Long) {
        val images = dao.messages(conversationId).flatMap { decodeImages(it.imagePaths) }
        database.withTransaction {
            dao.deleteMessages(conversationId)
            dao.deleteConversation(conversationId)
        }
        withContext(Dispatchers.IO) { imageStore.deleteAll(images) }
    }

    private fun encodeImages(paths: List<String>): String = gson.toJson(paths)

    private fun decodeImages(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            val parsed = gson.fromJson(raw, Array<String>::class.java)
            parsed?.toList().orEmpty()
        } catch (_: JsonParseException) {
            // 旧数据/坏数据不能导致整个会话打不开；当成无图处理。
            emptyList()
        }
    }

    private fun ChatConversationEntity.toDomain() = ChatConversation(
        id = id,
        title = title,
        createdAt = createdAt,
        updatedAt = updatedAt,
        model = model,
        contextTokens = contextTokens,
        contextTrimmed = contextTrimmed,
    )

    private fun ChatMessageEntity.toDomain() = ChatMessage(
        id = id,
        conversationId = conversationId,
        role = role.toChatRole(),
        text = text,
        imagePaths = decodeImages(imagePaths),
        createdAt = createdAt,
        status = status.toChatStatus(),
        tokenCount = tokenCount,
    )

    private fun String.toChatRole(): ChatRole = when (this) {
        ChatRole.USER.name -> ChatRole.USER
        ChatRole.ASSISTANT.name -> ChatRole.ASSISTANT
        else -> ChatRole.ASSISTANT
    }

    private fun String.toChatStatus(): ChatMessageStatus = runCatching {
        ChatMessageStatus.valueOf(this)
    }.getOrDefault(ChatMessageStatus.ERROR)
}
