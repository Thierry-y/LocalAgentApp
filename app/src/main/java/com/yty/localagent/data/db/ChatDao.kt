package com.yty.localagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_conversations ORDER BY updated_at DESC")
    fun observeConversations(): Flow<List<ChatConversationEntity>>

    @Query("SELECT * FROM chat_conversations WHERE id = :id LIMIT 1")
    suspend fun conversation(id: Long): ChatConversationEntity?

    @Query("SELECT * FROM chat_messages WHERE conversation_id = :conversationId ORDER BY id ASC")
    fun observeMessages(conversationId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversation_id = :conversationId ORDER BY id ASC")
    suspend fun messages(conversationId: Long): List<ChatMessageEntity>

    @Insert
    suspend fun insertConversation(entity: ChatConversationEntity): Long

    @Insert
    suspend fun insertMessage(entity: ChatMessageEntity): Long

    @Query(
        "UPDATE chat_conversations SET title = :title, updated_at = :updatedAt WHERE id = :id",
    )
    suspend fun updateTitle(id: Long, title: String, updatedAt: Long)

    @Query("UPDATE chat_conversations SET updated_at = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long)

    @Query(
        "UPDATE chat_conversations SET context_tokens = :tokens, context_trimmed = :trimmed, " +
            "model = :model, updated_at = :updatedAt WHERE id = :id",
    )
    suspend fun updateContext(
        id: Long,
        tokens: Int?,
        trimmed: Boolean,
        model: String,
        updatedAt: Long,
    )

    @Query(
        "UPDATE chat_messages SET text = :text, status = :status, token_count = :tokenCount " +
            "WHERE id = :id",
    )
    suspend fun updateMessage(id: Long, text: String, status: String, tokenCount: Int?)

    @Query("UPDATE chat_messages SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query("DELETE FROM chat_messages WHERE id = :id")
    suspend fun deleteMessage(id: Long)

    @Query(
        "UPDATE chat_messages SET status = 'CANCELLED' " +
            "WHERE conversation_id = :conversationId AND status = 'STREAMING'",
    )
    suspend fun markInterrupted(conversationId: Long)

    @Query("DELETE FROM chat_messages WHERE conversation_id = :conversationId")
    suspend fun deleteMessages(conversationId: Long)

    @Query("DELETE FROM chat_conversations WHERE id = :id")
    suspend fun deleteConversation(id: Long)
}
