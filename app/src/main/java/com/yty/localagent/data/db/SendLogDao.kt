package com.yty.localagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SendLogDao {

    @Insert
    suspend fun insert(log: SendLogEntity): Long

    @Query("SELECT * FROM send_log WHERE status = 'sent' ORDER BY sent_at DESC")
    fun observeSent(): Flow<List<SendLogEntity>>

    @Query("SELECT * FROM send_log WHERE thread_id = :threadId ORDER BY sent_at DESC LIMIT 1")
    fun observeLatestForThread(threadId: String): Flow<SendLogEntity?>

    @Query("SELECT * FROM send_log WHERE id = :id")
    suspend fun get(id: Long): SendLogEntity?

    @Query("DELETE FROM send_log")
    suspend fun deleteAll()

    @Query(
        "UPDATE send_log SET parts_ok = :ok, parts_failed = :failed, " +
            "status = :status, error = :error WHERE id = :id",
    )
    suspend fun updateProgress(
        id: Long,
        ok: Int,
        failed: Int,
        status: String,
        error: String?,
    )

    @Query("UPDATE send_log SET status = 'failed', error = :error WHERE id = :id")
    suspend fun markFailed(id: Long, error: String)
}
