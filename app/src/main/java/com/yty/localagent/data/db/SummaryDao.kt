package com.yty.localagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SummaryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(summaries: List<SummaryEntity>)

    @Query("SELECT * FROM summaries")
    fun observeAll(): Flow<List<SummaryEntity>>

    @Query("SELECT * FROM summaries WHERE message_id IN (:messageIds)")
    suspend fun forMessages(messageIds: List<String>): List<SummaryEntity>

    @Query("DELETE FROM summaries")
    suspend fun deleteAll()

    @Query("DELETE FROM summaries WHERE message_id = :messageId")
    suspend fun delete(messageId: String)
}
