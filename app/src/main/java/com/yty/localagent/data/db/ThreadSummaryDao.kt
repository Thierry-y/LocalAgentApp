package com.yty.localagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ThreadSummaryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(summaries: List<ThreadSummaryEntity>)

    @Query("SELECT * FROM thread_summaries")
    fun observeAll(): Flow<List<ThreadSummaryEntity>>

    @Query("SELECT * FROM thread_summaries WHERE thread_id IN (:threadIds)")
    suspend fun forThreads(threadIds: List<String>): List<ThreadSummaryEntity>

    @Query("DELETE FROM thread_summaries")
    suspend fun deleteAll()

    @Query("DELETE FROM thread_summaries WHERE thread_id = :threadId")
    suspend fun delete(threadId: String)
}
