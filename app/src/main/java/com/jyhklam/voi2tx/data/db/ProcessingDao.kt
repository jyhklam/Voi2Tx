package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Update

/** Claiming and finishing queued background work (Database spec: Job). */
@Dao
interface ProcessingDao {
    /**
     * The oldest job of [kind] that can run now: waiting or ready, retryable and due, or running
     * with an expired lease, or claimed before [processStartedAt] (by an app process that has since
     * been killed: the job resumes at once instead of after its lease runs out).
     */
    @Query(
        """
        SELECT * FROM job WHERE kind = :kind AND (
            state IN ('WAITING', 'READY')
            OR (state = 'FAILED_RETRYABLE' AND (nextAttemptAt IS NULL OR nextAttemptAt <= :now))
            OR (state = 'RUNNING' AND (leaseUntil IS NULL OR leaseUntil < :now OR updatedAt < :processStartedAt))
        )
        -- A summary waits while the meeting's speakers are still being found (or retried).
        AND NOT (:kind = 'SUMMARIZE' AND EXISTS (
            SELECT 1 FROM job s WHERE s.captureId = job.captureId AND s.kind = 'SPEAKERS'
            AND s.state IN ('WAITING', 'READY', 'RUNNING', 'FAILED_RETRYABLE')
        ))
        ORDER BY EXISTS (SELECT 1 FROM meeting m WHERE m.captureId = job.captureId), createdAt LIMIT 1
        """,
    )
    suspend fun nextRunnable(kind: String, now: Long, processStartedAt: Long = 0): JobEntity?

    /**
     * True when a quick note (not a meeting) is waiting to be transcribed, so a long meeting should step
     * aside between pieces. Blocking on purpose: called between pieces from a worker thread.
     */
    @Query(
        """
        SELECT EXISTS (SELECT 1 FROM job j WHERE j.kind = 'TRANSCRIBE' AND (
            j.state IN ('WAITING', 'READY') OR (j.state = 'FAILED_RETRYABLE' AND (j.nextAttemptAt IS NULL OR j.nextAttemptAt <= :now))
        ) AND NOT EXISTS (SELECT 1 FROM meeting m WHERE m.captureId = j.captureId))
        """,
    )
    fun quickNoteWaiting(now: Long): Boolean

    /**
     * True when a quick note (not a meeting) was queued for sorting at or after [since]. Only new ones
     * count, so a note that can't be sorted right now never keeps a summary stepping aside.
     */
    @Query(
        """
        SELECT EXISTS (SELECT 1 FROM job j WHERE j.kind = 'EXTRACT' AND j.state IN ('WAITING', 'READY') AND j.createdAt >= :since
            AND NOT EXISTS (SELECT 1 FROM meeting m WHERE m.captureId = j.captureId))
        """,
    )
    suspend fun noteToSortSince(since: Long): Boolean

    /** Earliest time a retryable job of [kind] becomes due, for scheduling the next run. */
    @Query("SELECT MIN(nextAttemptAt) FROM job WHERE kind = :kind AND state = 'FAILED_RETRYABLE'")
    suspend fun nextRetryAt(kind: String): Long?

    /** Blocking on purpose: called between pieces of a long transcription, from a worker thread. */
    @Query("UPDATE job SET leaseUntil = :until, updatedAt = :now WHERE id = :id AND state = 'RUNNING'")
    fun renewLease(id: String, until: Long, now: Long): Int

    /** Cancels a capture's unfinished jobs of one kind, the running one included. */
    @Query("UPDATE job SET state = 'CANCELED', leaseUntil = NULL, updatedAt = :now WHERE captureId = :captureId AND kind = :kind AND state IN ('WAITING', 'READY', 'RUNNING', 'FAILED_RETRYABLE', 'FAILED_PERMANENT')")
    suspend fun cancelJobs(captureId: String, kind: String, now: Long): Int

    /** Queues a capture's latest cancelled or failed job of one kind again, as a fresh attempt. */
    @Query(
        """
        UPDATE job SET state = 'READY', attempt = 0, nextAttemptAt = NULL, errorCategory = NULL, leaseUntil = NULL, updatedAt = :now
        WHERE id = (SELECT id FROM job WHERE captureId = :captureId AND kind = :kind ORDER BY createdAt DESC LIMIT 1)
          AND state IN ('CANCELED', 'FAILED_RETRYABLE', 'FAILED_PERMANENT')
        """,
    )
    suspend fun requeue(captureId: String, kind: String, now: Long): Int

    /** The state of a capture's latest job of one kind, or null if it has none. */
    @Query("SELECT state FROM job WHERE captureId = :captureId AND kind = :kind ORDER BY inputRevision DESC, createdAt DESC LIMIT 1")
    fun observeLatestState(captureId: String, kind: String): kotlinx.coroutines.flow.Flow<String?>

    @Query("SELECT * FROM job WHERE id = :id")
    suspend fun job(id: String): JobEntity?

    @Update
    suspend fun updateJob(job: JobEntity)

    @Query("UPDATE capture SET state = :state WHERE id = :id AND state != 'CANCELED'")
    suspend fun setCaptureState(id: String, state: String)

    @Query("UPDATE job SET state = 'READY', attempt = 0, nextAttemptAt = NULL, errorCategory = NULL, updatedAt = :now WHERE kind = :kind AND state IN ('FAILED_RETRYABLE', 'FAILED_PERMANENT')")
    suspend fun retryFailed(kind: String, now: Long): Int
}
