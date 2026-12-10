package com.yty.localagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {

    /** 用 IGNORE 而不是 REPLACE：同一条消息的 raw_hash 冲突时保留先入库的那行。 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(messages: List<MessageEntity>): List<Long>

    @Query("SELECT * FROM messages ORDER BY received_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE thread_id = :threadId ORDER BY received_at ASC")
    fun observeThread(threadId: String): Flow<List<MessageEntity>>

    @Query("SELECT COUNT(*) FROM messages")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM messages WHERE type = :type")
    fun observeCountByType(type: Int): Flow<Int>

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int

    /** 收件人解析用：近期给我发过短信的号码，不读通讯录。 */
    @Query(
        "SELECT sender FROM (" +
            "SELECT sender, MAX(received_at) AS last_at FROM messages " +
            "WHERE received_at >= :since AND type = 1 GROUP BY sender " +
            "ORDER BY last_at DESC LIMIT :limit)",
    )
    suspend fun recentSenders(since: Long, limit: Int): List<String>

    @Query("DELETE FROM messages")
    suspend fun deleteAll()
}
