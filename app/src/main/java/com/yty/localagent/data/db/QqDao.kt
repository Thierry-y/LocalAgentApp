package com.yty.localagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface QqDao {
    @Query("SELECT * FROM qq_conversations WHERE conversation_key = :key LIMIT 1")
    suspend fun conversationByKey(key: String): QqConversationEntity?

    @Query("SELECT * FROM qq_conversations WHERE id = :id LIMIT 1")
    suspend fun conversation(id: Long): QqConversationEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertConversation(entity: QqConversationEntity): Long

    @Query(
        "UPDATE qq_conversations SET peer_nickname = :nickname, updated_at = :updatedAt " +
            "WHERE id = :id",
    )
    suspend fun updatePeerNickname(id: Long, nickname: String, updatedAt: Long)

    @Query("UPDATE qq_conversations SET updated_at = :updatedAt WHERE id = :id")
    suspend fun touchConversation(id: Long, updatedAt: Long)

    @Query("SELECT * FROM qq_messages WHERE conversation_id = :conversationId ORDER BY id ASC")
    suspend fun messages(conversationId: Long): List<QqMessageEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM qq_messages WHERE external_id = :externalId)")
    suspend fun hasExternalId(externalId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(entity: QqMessageEntity): Long

    @Query(
        "SELECT image_paths FROM qq_messages WHERE conversation_id = :conversationId " +
            "AND id NOT IN (SELECT id FROM qq_messages WHERE conversation_id = :conversationId " +
            "ORDER BY id DESC LIMIT :keep)",
    )
    suspend fun imagePathsBeyond(conversationId: Long, keep: Int): List<String>

    @Query(
        "DELETE FROM qq_messages WHERE conversation_id = :conversationId " +
            "AND id NOT IN (SELECT id FROM qq_messages WHERE conversation_id = :conversationId " +
            "ORDER BY id DESC LIMIT :keep)",
    )
    suspend fun deleteMessagesBeyond(conversationId: Long, keep: Int)

    @Query("SELECT image_paths FROM qq_messages")
    suspend fun allImagePaths(): List<String>

    @Query("DELETE FROM qq_messages")
    suspend fun deleteAllMessages()

    @Query("DELETE FROM qq_conversations")
    suspend fun deleteAllConversations()

    @Query(
        """
        SELECT c.id, c.scene, c.target_openid, c.peer_nickname, c.updated_at,
          (SELECT m.text FROM qq_messages m WHERE m.conversation_id = c.id
           ORDER BY m.id DESC LIMIT 1) AS last_text,
          (SELECT m.role FROM qq_messages m WHERE m.conversation_id = c.id
           ORDER BY m.id DESC LIMIT 1) AS last_role
        FROM qq_conversations c
        ORDER BY c.updated_at DESC
        LIMIT 10
        """,
    )
    fun observeSummaries(): Flow<List<QqConversationSummaryRow>>
}
