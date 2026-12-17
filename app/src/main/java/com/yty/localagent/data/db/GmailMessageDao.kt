package com.yty.localagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface GmailMessageDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(messages: List<GmailMessageEntity>): List<Long>

    @Query("SELECT * FROM gmail_messages ORDER BY received_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<GmailMessageEntity>>

    @Query(
        "SELECT * FROM gmail_messages WHERE unread = 1 " +
            "ORDER BY received_at DESC LIMIT :limit",
    )
    fun observeUnread(limit: Int): Flow<List<GmailMessageEntity>>

    @Query("SELECT * FROM gmail_messages WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): GmailMessageEntity?

    @Query(
        "SELECT * FROM gmail_messages WHERE thread_id = :threadId " +
            "ORDER BY received_at DESC LIMIT :limit",
    )
    suspend fun byThread(threadId: String, limit: Int): List<GmailMessageEntity>

    /**
     * 离线兜底：只在 Agent 查到的本地缓存里搜。条件都能为空，Room 的参数绑定支持 null。
     */
    @Query(
        "SELECT * FROM gmail_messages WHERE " +
            "(:from IS NULL OR from_address LIKE '%' || :from || '%' " +
            "OR from_name LIKE '%' || :from || '%') " +
            "AND (:subject IS NULL OR subject LIKE '%' || :subject || '%') " +
            "AND (:query IS NULL OR subject LIKE '%' || :query || '%' " +
            "OR body_text LIKE '%' || :query || '%' " +
            "OR from_name LIKE '%' || :query || '%' " +
            "OR from_address LIKE '%' || :query || '%') " +
            "ORDER BY received_at DESC LIMIT :limit",
    )
    suspend fun searchLocal(
        query: String?,
        from: String?,
        subject: String?,
        limit: Int,
    ): List<GmailMessageEntity>

    @Query("SELECT * FROM gmail_messages WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<GmailMessageEntity?>

    @Query("SELECT id FROM gmail_messages WHERE id IN (:ids)")
    suspend fun existingIds(ids: List<String>): List<String>

    @Query("SELECT COUNT(*) FROM gmail_messages WHERE unread = 1")
    fun observeUnreadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM gmail_messages")
    fun observeTotalCount(): Flow<Int>

    @Query("UPDATE gmail_messages SET unread = 0 WHERE id = :id")
    suspend fun markRead(id: String)

    /**
     * 同步未读列表后，把本地「未读」但这次没出现的消息标成已读。
     * 只处理 [since] 之后的消息：更早的未读可能只是掉出了 3 天查询窗口，不能误标。
     */
    @Query(
        "UPDATE gmail_messages SET unread = 0 " +
            "WHERE received_at >= :since AND id NOT IN (:keepIds)",
    )
    suspend fun markReadExcept(since: Long, keepIds: List<String>)

    @Query("UPDATE gmail_messages SET unread = 0 WHERE received_at >= :since")
    suspend fun markReadSince(since: Long)

    /** 收件人解析用：近期给我发过信的人。 */
    @Query(
        "SELECT from_address, from_name FROM gmail_messages " +
            "WHERE received_at >= :since GROUP BY from_address " +
            "ORDER BY MAX(received_at) DESC LIMIT :limit",
    )
    suspend fun recentSenders(since: Long, limit: Int): List<RecentSenderRow>

    @Query("DELETE FROM gmail_messages")
    suspend fun deleteAll()
}

data class RecentSenderRow(
    @androidx.room.ColumnInfo(name = "from_address") val address: String,
    @androidx.room.ColumnInfo(name = "from_name") val displayName: String?,
)
