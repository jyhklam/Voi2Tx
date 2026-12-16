package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Update

/** Claiming and finishing queued background work (Database spec: Job). */
@Dao
interface ProcessingDao {
    /**
     * The oldest job of [kind] that can run now: waiting or ready, retryable and due, or running
     * with an expired lease (the app was killed mid-job).
     */
    @Query(
        """
        SELECT * FROM job WHERE kind = :kind AND (
            state IN ('WAITING', 'READY')
            OR (state = 'FAILED_RETRYABLE' AND (nextAttemptAt IS NULL OR nextAttemptAt <= :now))
            OR (state = 'RUNNING' AND (leaseUntil IS NULL OR leaseUntil < :now))
        ) ORDER BY createdAt LIMIT 1
        """,
    )
    suspend fun nextRunnable(kind: String, now: Long): JobEntity?

    /** Earliest time a retryable job of [kind] becomes due, for scheduling the next run. */
    @Query("SELECT MIN(nextAttemptAt) FROM job WHERE kind = :kind AND state = 'FAILED_RETRYABLE'")
    suspend fun nextRetryAt(kind: String): Long?

    @Query("SELECT * FROM job WHERE id = :id")
    suspend fun job(id: String): JobEntity?

    @Update
    suspend fun updateJob(job: JobEntity)

    @Query("UPDATE capture SET state = :state WHERE id = :id AND state != 'CANCELED'")
    suspend fun setCaptureState(id: String, state: String)

    @Query("UPDATE job SET state = 'READY', attempt = 0, nextAttemptAt = NULL, errorCategory = NULL, updatedAt = :now WHERE kind = :kind AND state IN ('FAILED_RETRYABLE', 'FAILED_PERMANENT')")
    suspend fun retryFailed(kind: String, now: Long): Int
}
