package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM model_inventory ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ModelInventoryEntity>>

    @Query("SELECT * FROM model_inventory")
    suspend fun all(): List<ModelInventoryEntity>

    @Query("SELECT * FROM model_inventory WHERE modelId = :modelId AND version = :version")
    suspend fun get(modelId: String, version: String): ModelInventoryEntity?

    @Query("SELECT * FROM model_inventory WHERE task = :task AND active = 1 LIMIT 1")
    suspend fun active(task: String): ModelInventoryEntity?

    @Query("SELECT * FROM model_inventory WHERE task = :task AND active = 1 LIMIT 1")
    fun observeActive(task: String): Flow<ModelInventoryEntity?>

    @Upsert
    suspend fun upsert(row: ModelInventoryEntity)

    @Query("UPDATE model_inventory SET active = 0 WHERE task = :task AND active = 1")
    suspend fun clearActive(task: String)

    @Query("UPDATE model_inventory SET downloadedBytes = :bytes, updatedAt = :now WHERE modelId = :modelId AND version = :version")
    suspend fun progress(modelId: String, version: String, bytes: Long, now: Long)

    @Query("DELETE FROM model_inventory WHERE modelId = :modelId AND version = :version")
    suspend fun delete(modelId: String, version: String)

    // ---------- Transcripts ----------

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTranscript(t: TranscriptEntity)

    @Query("SELECT * FROM transcript WHERE captureId = :captureId ORDER BY version DESC LIMIT 1")
    suspend fun latestTranscript(captureId: String): TranscriptEntity?

    @Query("SELECT * FROM transcript WHERE captureId = :captureId ORDER BY version")
    fun observeTranscripts(captureId: String): Flow<List<TranscriptEntity>>

    @Query("SELECT * FROM transcript WHERE captureId = :captureId AND version = 1")
    suspend fun originalTranscript(captureId: String): TranscriptEntity?
}
