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
    val audioRemovedAt: Long?,
    val audioExpiresAt: Long?,
    val audioProtected: Boolean,
    /** Photo paths in the attachments root, joined with '|'. */
    val photoPaths: String?,
    val placeLabel: String?,
    val placeLatitude: Double?,
    val placeLongitude: Double?,
    /** Latest transcript version (an edit if there is one), for voice captures. */
    val transcript: String?,
    /** State of the speech-to-text job, for voice captures. */
    val sttState: String?,
    /** Set when the person deleted it from Home. */
    val deletedAt: Long? = null,
)

data class JobCount(val kind: String, val state: String, val count: Int)

@Dao
interface CaptureDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCapture(capture: CaptureEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAsset(asset: MediaAssetEntity)

    @Transaction
    suspend fun insertCaptureWithAsset(capture: CaptureEntity, asset: MediaAssetEntity, meeting: MeetingEntity? = null) {
        insertCapture(capture)
        insertAsset(asset)
        if (meeting != null) insertMeeting(meeting)
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMeeting(meeting: MeetingEntity)

    @Query(
        """
        SELECT c.id, c.kind, c.state, c.capturedAt, c.zone, c.sourceText, c.durationMillis, c.interrupted,
               (SELECT a.path FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' AND a.removedAt IS NULL LIMIT 1) AS audioPath,
               (SELECT a.removedAt FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' LIMIT 1) AS audioRemovedAt,
               (SELECT a.expiresAt FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' AND a.removedAt IS NULL LIMIT 1) AS audioExpiresAt,
               COALESCE((SELECT a.isProtected FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' LIMIT 1), 0) AS audioProtected,
               (SELECT group_concat(p.path, '|') FROM media_asset p WHERE p.captureId = c.id AND p.kind = 'PHOTO' AND p.removedAt IS NULL) AS photoPaths,
               l.label AS placeLabel, l.latitude AS placeLatitude, l.longitude AS placeLongitude,
               (SELECT t.text FROM transcript t WHERE t.captureId = c.id ORDER BY t.version DESC LIMIT 1) AS transcript,
               (SELECT j.state FROM job j WHERE j.captureId = c.id AND j.kind = 'TRANSCRIBE' ORDER BY j.createdAt DESC LIMIT 1) AS sttState,
               c.deletedAt
        FROM capture c
        LEFT JOIN location l ON l.id = (SELECT l2.id FROM location l2 WHERE l2.captureId = c.id ORDER BY l2.timestamp DESC LIMIT 1)
        WHERE c.deletedAt IS NULL AND c.state != 'CANCELED'
          AND NOT EXISTS (SELECT 1 FROM meeting m WHERE m.captureId = c.id)
        ORDER BY c.capturedAt DESC
        LIMIT :limit
        """,
    )
    fun observeRecent(limit: Int): Flow<List<CaptureWithAudio>>

    @Query(
        """
        SELECT c.id, c.kind, c.state, c.capturedAt, c.zone, c.sourceText, c.durationMillis, c.interrupted,
               (SELECT a.path FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' AND a.removedAt IS NULL LIMIT 1) AS audioPath,
               (SELECT a.removedAt FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' LIMIT 1) AS audioRemovedAt,
               (SELECT a.expiresAt FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' AND a.removedAt IS NULL LIMIT 1) AS audioExpiresAt,
               COALESCE((SELECT a.isProtected FROM media_asset a WHERE a.captureId = c.id AND a.kind = 'AUDIO' LIMIT 1), 0) AS audioProtected,
               (SELECT group_concat(p.path, '|') FROM media_asset p WHERE p.captureId = c.id AND p.kind = 'PHOTO' AND p.removedAt IS NULL) AS photoPaths,
               l.label AS placeLabel, l.latitude AS placeLatitude, l.longitude AS placeLongitude,
               (SELECT t.text FROM transcript t WHERE t.captureId = c.id ORDER BY t.version DESC LIMIT 1) AS transcript,
               (SELECT j.state FROM job j WHERE j.captureId = c.id AND j.kind = 'TRANSCRIBE' ORDER BY j.createdAt DESC LIMIT 1) AS sttState,
               c.deletedAt
        FROM capture c
        LEFT JOIN location l ON l.id = (SELECT l2.id FROM location l2 WHERE l2.captureId = c.id ORDER BY l2.timestamp DESC LIMIT 1)
        WHERE c.id = :id
        """,
    )
    fun observeCapture(id: String): Flow<CaptureWithAudio?>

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

    /** Hides a capture deleted by the person; its state is kept so Undo needs only to clear this. */
    @Query("UPDATE capture SET deletedAt = :now, revision = revision + 1 WHERE id = :id AND deletedAt IS NULL")
    suspend fun markDeleted(id: String, now: Long)

    @Query("UPDATE capture SET deletedAt = NULL, revision = revision + 1 WHERE id = :id")
    suspend fun restore(id: String)

    @Query("SELECT * FROM job WHERE captureId = :captureId AND state IN ('WAITING', 'READY', 'RUNNING', 'FAILED_RETRYABLE', 'FAILED_PERMANENT')")
    suspend fun unfinishedJobs(captureId: String): List<JobEntity>

    @Query("UPDATE job SET state = :state, leaseUntil = NULL, updatedAt = :now WHERE id = :id")
    suspend fun setJobState(id: String, state: String, now: Long)

    /** Files of deleted captures, deleted at or before [cutoff], still on the phone. Excludes discarded recordings (already removed). */
    @Query(
        """
        SELECT a.* FROM media_asset a JOIN capture c ON c.id = a.captureId
        WHERE c.deletedAt IS NOT NULL AND c.deletedAt <= :cutoff AND a.removedAt IS NULL
        """,
    )
    suspend fun deletedAssets(cutoff: Long): List<MediaAssetEntity>

    /** Deleted captures, past [cutoff], whose words are still stored and that no live note or task uses. */
    @Query(
        """
        SELECT c.id FROM capture c
        WHERE c.deletedAt IS NOT NULL AND c.deletedAt <= :cutoff
          AND NOT EXISTS (SELECT 1 FROM entry e WHERE e.captureId = c.id AND e.deletedAt IS NULL)
          AND (c.sourceText IS NOT NULL OR EXISTS (SELECT 1 FROM transcript t WHERE t.captureId = c.id))
        """,
    )
    suspend fun deletedWithWords(cutoff: Long): List<String>

    @Query("DELETE FROM transcript WHERE captureId = :captureId")
    suspend fun deleteTranscripts(captureId: String)

    @Query("UPDATE capture SET sourceText = NULL, revision = revision + 1 WHERE id = :captureId")
    suspend fun clearSourceText(captureId: String)

    @Query("UPDATE media_asset SET status = 'REMOVED', removedAt = :now WHERE id = :assetId AND removedAt IS NULL")
    suspend fun markAssetRemoved(assetId: String, now: Long): Int

    @Query("UPDATE media_asset SET status = 'REMOVED', removedAt = :now WHERE captureId = :captureId")
    suspend fun markAssetsRemoved(captureId: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocation(location: LocationEntity)

    @Query("SELECT * FROM location WHERE captureId = :captureId ORDER BY timestamp DESC")
    suspend fun locationsFor(captureId: String): List<LocationEntity>

    @Query("SELECT * FROM capture WHERE id = :id")
    suspend fun capture(id: String): CaptureEntity?

    @Query("UPDATE media_asset SET status = :status, bytes = :bytes WHERE id = :assetId")
    suspend fun updateAsset(assetId: String, status: String, bytes: Long)

    @Query("DELETE FROM media_asset WHERE id = :assetId AND status = 'PREPARING'")
    suspend fun deletePreparingAsset(assetId: String)

    @Query("SELECT * FROM media_asset WHERE status = 'PREPARING'")
    suspend fun preparingAssets(): List<MediaAssetEntity>

    /** Ignores a second job with the same idempotency key: enqueueing is safe to repeat. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertJob(job: JobEntity): Long

    @Query("SELECT * FROM job WHERE captureId = :captureId")
    suspend fun jobsFor(captureId: String): List<JobEntity>

    @Query("UPDATE job SET state = 'CANCELED', updatedAt = :now WHERE captureId = :captureId AND state IN ('WAITING', 'READY', 'FAILED_RETRYABLE')")
    suspend fun cancelJobsFor(captureId: String, now: Long)

    @Query("SELECT kind, state, COUNT(*) AS count FROM job GROUP BY kind, state")
    fun observeJobCounts(): Flow<List<JobCount>>

    /** Marks a recording saved and queues its transcription in one transaction. */
    @Transaction
    suspend fun finishVoice(id: String, bytes: Long, durationMillis: Long, interrupted: Boolean, job: JobEntity) {
        finishAudio(id, status = "PENDING", bytes = bytes, durationMillis = durationMillis)
        finish(id, "SAVED", durationMillis, interrupted)
        insertJob(job)
    }

    @Transaction
    suspend fun insertCaptureWithJob(capture: CaptureEntity, job: JobEntity) {
        insertCapture(capture)
        insertJob(job)
    }

    @Transaction
    suspend fun discard(id: String, now: Long) {
        markAssetsRemoved(id, now)
        cancel(id, now)
        cancelJobsFor(id, now)
    }

    /** Adds a photo, creating its photo-only capture first when [capture] is given. */
    @Transaction
    suspend fun insertPhoto(capture: CaptureEntity?, asset: MediaAssetEntity) {
        if (capture != null) insertCapture(capture)
        insertAsset(asset)
    }

    @Transaction
    suspend fun dropPreparedPhoto(assetId: String, captureIdToCancel: String?, now: Long) {
        deletePreparingAsset(assetId)
        if (captureIdToCancel != null) cancel(captureIdToCancel, now)
    }
}
