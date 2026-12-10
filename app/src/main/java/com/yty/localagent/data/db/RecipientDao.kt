package com.yty.localagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RecipientDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(recipient: RecipientEntity)

    @Query("SELECT * FROM recipients WHERE address = :address LIMIT 1")
    suspend fun find(address: String): RecipientEntity?

    @Query("SELECT * FROM recipients ORDER BY last_used_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<RecipientEntity>>

    @Query("SELECT * FROM recipients ORDER BY last_used_at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<RecipientEntity>

    @Query("DELETE FROM recipients")
    suspend fun deleteAll()
}
