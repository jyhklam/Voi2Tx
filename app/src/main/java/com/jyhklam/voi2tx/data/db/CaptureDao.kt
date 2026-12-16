package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class CaptureWithAudio(
    val id: String,
    val kind: String,
    val state: String,
    val capturedAt: Long,
    val zone: String,
    val sourceText: String?,
    val durationMillis: Long?,
    val interrupted: Boolean,
    val audioPath: String?,
)

@Dao
interface CaptureDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCapture(capture: CaptureEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAsset(asset: MediaAssetEntity)

    @Transaction
    suspend fun insertCaptureWithAsset(capture: CaptureEntity, asset: MediaAssetEntity) {
        insertCapture(capture)
        insertAsset(asset)
    }

    @Query(
        """
        SELECT c.id, c.kind, c.state, c.capturedAt, c.zone, c.sourceText, c.durationMillis, c.interrupted,
               (SELECT a.path FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' AND a.removedAt IS NULL LIMIT 1) AS audioPath
        FROM capture c
        WHERE c.deletedAt IS NULL AND c.state != 'CANCELED'
        ORDER BY c.capturedAt DESC
        LIMIT :limit
        """,
    )
    fun observeRecent(limit: Int): Flow<List<CaptureWithAudio>>

    @Query("SELECT * FROM capture WHERE state = 'RECORDING' AND deletedAt IS NULL")
    suspend fun findRecording(): List<CaptureEntity>

    @Query("UPDATE capture SET state = :state, durationMillis = :durationMillis, interrupted = :interrupted, revision = revision + 1 WHERE id = :id")
    suspend fun finish(id: String, state: String, durationMillis: Long?, interrupted: Boolean)

    @Query("UPDATE media_asset SET status = :status, bytes = :bytes, durationMillis = :durationMillis WHERE captureId = :captureId AND kind = 'AUDIO'")
    suspend fun finishAudio(captureId: String, status: String, bytes: Long, durationMillis: Long?)

    @Query("SELECT * FROM media_asset WHERE captureId = :captureId")
    suspend fun assetsFor(captureId: String): List<MediaAssetEntity>

    @Query("UPDATE capture SET state = 'CANCELED', deletedAt = :now, revision = revision + 1 WHERE id = :id")
    suspend fun cancel(id: String, now: Long)

    @Query("UPDATE media_asset SET status = 'REMOVED', removedAt = :now WHERE captureId = :captureId")
    suspend fun markAssetsRemoved(captureId: String, now: Long)
}
