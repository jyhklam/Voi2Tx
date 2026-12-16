package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Query

/** One recording as retention sees it. */
data class AudioRow(
    val assetId: String,
    val captureId: String,
    val path: String,
    val bytes: Long,
    val isProtected: Boolean,
    val status: String,
    val processedAt: Long?,
    val expiresAt: Long?,
    val removedAt: Long?,
    val captureState: String,
    val captureDeletedAt: Long?,
    val capturedAt: Long,
)

data class TopicDays(val id: String, val retainedAudioDays: Int?)

data class JobRow(val kind: String, val state: String, val updatedAt: Long)

/** Queries for retention, storage and backup (phase 8). */
@Dao
interface MaintenanceDao {

    @Query(
        """
        SELECT a.id AS assetId, a.captureId, a.path, a.bytes, a.isProtected, a.status, a.processedAt, a.expiresAt, a.removedAt,
               c.state AS captureState, c.deletedAt AS captureDeletedAt, c.capturedAt
        FROM media_asset a JOIN capture c ON c.id = a.captureId
        WHERE a.kind = 'AUDIO'
        ORDER BY c.capturedAt
        """,
    )
    suspend fun audio(): List<AudioRow>

    @Query(
        """
        SELECT a.id AS assetId, a.captureId, a.path, a.bytes, a.isProtected, a.status, a.processedAt, a.expiresAt, a.removedAt,
               c.state AS captureState, c.deletedAt AS captureDeletedAt, c.capturedAt
        FROM media_asset a JOIN capture c ON c.id = a.captureId
        WHERE a.id = :assetId
        """,
    )
    suspend fun audioAsset(assetId: String): AudioRow?

    /** Topics a capture belongs to: through the entries made from it, and the topic it was recorded in. */
    @Query(
        """
        SELECT t.id, t.retainedAudioDays FROM topic t
        WHERE t.deletedAt IS NULL AND (
            t.id IN (SELECT et.topicId FROM entry_topic et JOIN entry e ON e.id = et.entryId WHERE e.captureId = :captureId AND e.deletedAt IS NULL)
            OR t.id = (SELECT c.selectedTopicId FROM capture c WHERE c.id = :captureId)
        )
        """,
    )
    suspend fun topicsForCapture(captureId: String): List<TopicDays>

    @Query("SELECT kind, state, updatedAt FROM job WHERE captureId = :captureId")
    suspend fun jobsFor(captureId: String): List<JobRow>

    @Query("SELECT COUNT(*) FROM transcript WHERE captureId = :captureId AND origin = 'ORIGINAL' AND version = 1")
    suspend fun originalTranscripts(captureId: String): Int

    @Query("SELECT MIN(createdAt) FROM transcript WHERE captureId = :captureId")
    suspend fun firstTranscriptAt(captureId: String): Long?

    @Query("SELECT COUNT(*) FROM ai_proposal WHERE captureId = :captureId AND status = 'PENDING'")
    suspend fun pendingProposals(captureId: String): Int

    @Query("UPDATE media_asset SET processedAt = :processedAt, expiresAt = :expiresAt WHERE id = :assetId")
    suspend fun setSchedule(assetId: String, processedAt: Long?, expiresAt: Long?)

    @Query("UPDATE media_asset SET status = 'REMOVED', removedAt = :now, expiresAt = NULL WHERE id = :assetId AND removedAt IS NULL")
    suspend fun markRemoved(assetId: String, now: Long): Int

    @Query("UPDATE media_asset SET isProtected = :isProtected WHERE captureId = :captureId AND kind = 'AUDIO'")
    suspend fun setProtected(captureId: String, isProtected: Boolean)

    @Query("SELECT root, path FROM media_asset WHERE removedAt IS NULL AND path != ''")
    suspend fun liveFiles(): List<FileRef>

    @Query("SELECT root, path FROM media_asset WHERE removedAt IS NOT NULL AND path != ''")
    suspend fun removedFiles(): List<FileRef>

    @Query("SELECT id, root, path, kind, captureId FROM media_asset WHERE removedAt IS NULL AND path != '' AND status != 'PREPARING' AND status != 'RECORDING'")
    suspend fun mediaForBackup(): List<MediaRef>

    @Query("UPDATE media_asset SET status = 'REMOVED', removedAt = :now WHERE id = :assetId")
    suspend fun markMissing(assetId: String, now: Long)

    @Query("SELECT COUNT(*) FROM capture WHERE deletedAt IS NULL")
    suspend fun captureCount(): Int

    @Query("SELECT COUNT(*) FROM entry WHERE deletedAt IS NULL")
    suspend fun entryCount(): Int

    @Query("SELECT COUNT(*) FROM topic WHERE deletedAt IS NULL")
    suspend fun topicCount(): Int

    @Query("SELECT COUNT(*) FROM task")
    suspend fun taskCount(): Int

    @Query("SELECT COUNT(*) FROM reminder")
    suspend fun reminderCount(): Int

    @Query("SELECT COUNT(*) FROM revision")
    suspend fun revisionCount(): Int
}

data class FileRef(val root: String, val path: String)

data class MediaRef(val id: String, val root: String, val path: String, val kind: String, val captureId: String)
