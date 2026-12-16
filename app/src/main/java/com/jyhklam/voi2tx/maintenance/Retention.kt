package com.jyhklam.voi2tx.maintenance

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.AudioRow
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState

/** How long processed audio is kept (Database spec §4). [FOREVER] keeps it until deleted by hand. */
object RetentionChoices {
    const val FOREVER = -1
    const val DEFAULT_DAYS = 7
    val OPTIONS = listOf(0, 1, 7, 30, 90, FOREVER)
}

/** Why a recording is still kept, or when it goes. */
sealed interface AudioDecision {
    /** Kept by the person's choice (protected recording or a "forever" topic). */
    data object Protected : AudioDecision
    /** Speech-to-text or AI sorting has not finished, or is waiting to run. */
    data object Processing : AudioDecision
    /** Something failed or waits for the person's review; the audio may be needed to fix it. */
    data object NeedsAttention : AudioDecision
    /** Being recorded or played right now. */
    data object InUse : AudioDecision
    /** Removed on [at]; the transcript and everything made from it stay. */
    data class Removed(val at: Long) : AudioDecision
    /** Eligible; removed automatically at [at]. */
    data class Expires(val at: Long) : AudioDecision
}

data class AudioItem(val row: AudioRow, val decision: AudioDecision)

data class SweepResult(val removed: Int, val bytes: Long)

/**
 * Removes recordings only once they are no longer needed (R13). Audio is eligible after a durable
 * transcript exists and nothing about the capture is pending, failed or waiting for review; it is then
 * kept for the longest period that applies (the app default or any topic's own setting).
 * Transcripts, photos, entries and topics are never touched.
 */
class RetentionService(
    private val db: Voi2TxDatabase,
    private val storage: StorageRoots,
    private val defaultDays: () -> Int,
    /** True while AI sorting is switched on, so queued sorting is expected to run and still needs the capture. */
    private val aiActive: () -> Boolean,
    private val isInUse: (captureId: String) -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.maintenanceDao()

    /** Every recording with its current decision. Also records processed and expiry times for display. */
    suspend fun review(): List<AudioItem> = dao.audio().map { row -> AudioItem(row, decide(row)) }

    /** Removes every recording whose time has come. Safe to run at any time and repeatedly. */
    suspend fun sweep(): SweepResult {
        val now = clock()
        var removed = 0
        var bytes = 0L
        for (row in dao.audio()) {
            if (row.removedAt != null) continue
            val d = decide(row)
            if (d is AudioDecision.Expires && d.at <= now && remove(row.assetId, now)) {
                removed++
                bytes += row.bytes
            }
        }
        deleteLeftoverFiles()
        return SweepResult(removed, bytes)
    }

    /** Recordings that may be removed now, whether or not their time has come (for a manual purge with preview). */
    suspend fun purgeable(): List<AudioItem> = review().filter { it.decision is AudioDecision.Expires }

    /** Removes the given recordings if they are still eligible. */
    suspend fun purge(assetIds: Collection<String>): SweepResult {
        val now = clock()
        var removed = 0
        var bytes = 0L
        for (id in assetIds) {
            val row = dao.audioAsset(id) ?: continue
            if (remove(id, now)) {
                removed++
                bytes += row.bytes
            }
        }
        deleteLeftoverFiles()
        return SweepResult(removed, bytes)
    }

    suspend fun setProtected(captureId: String, protected: Boolean) {
        dao.setProtected(captureId, protected)
        dao.audio().filter { it.captureId == captureId }.forEach { decide(it) }
    }

    /** The decision for one capture's recording, or null if it has none. */
    suspend fun decisionFor(captureId: String): AudioDecision? = dao.audio().firstOrNull { it.captureId == captureId }?.let { decide(it) }

    /** Marks the recording removed (re-checking eligibility in the same transaction), then deletes the file. */
    private suspend fun remove(assetId: String, now: Long): Boolean {
        val row = db.withTransaction {
            val fresh = dao.audioAsset(assetId) ?: return@withTransaction null
            if (fresh.removedAt != null || decide(fresh) !is AudioDecision.Expires) return@withTransaction null
            if (dao.markRemoved(assetId, now) == 1) fresh else null
        } ?: return false
        runCatching { storage.resolve(StorageRoot.RECORDINGS, row.path).delete() }
        return true
    }

    /** A crash between marking and deleting leaves a file behind; this finishes the job. */
    private suspend fun deleteLeftoverFiles() {
        val live = dao.liveFiles().map { it.root to it.path }.toSet()
        dao.removedFiles()
            .filter { it.root == StorageRoot.RECORDINGS.name && (it.root to it.path) !in live }
            .forEach { ref -> runCatching { storage.resolve(StorageRoot.RECORDINGS, ref.path).takeIf { it.isFile }?.delete() } }
    }

    private suspend fun decide(row: AudioRow): AudioDecision {
        row.removedAt?.let { return AudioDecision.Removed(it) }
        if (row.status != "PENDING") return AudioDecision.Processing
        if (isInUse(row.captureId)) return AudioDecision.InUse
        val state = runCatching { CaptureState.valueOf(row.captureState) }.getOrNull() ?: return AudioDecision.NeedsAttention
        when (state) {
            CaptureState.RECORDING, CaptureState.QUEUED, CaptureState.PROCESSING -> return AudioDecision.Processing
            CaptureState.REVIEW_REQUIRED, CaptureState.FAILED_RETRYABLE, CaptureState.FAILED_PERMANENT -> return AudioDecision.NeedsAttention
            CaptureState.SAVED, CaptureState.READY, CaptureState.CANCELED -> Unit
        }
        val jobs = dao.jobsFor(row.captureId)
        if (jobs.any { it.state == JobState.FAILED_PERMANENT.name || it.state == JobState.FAILED_RETRYABLE.name }) return AudioDecision.NeedsAttention
        val transcribe = jobs.filter { it.kind == JobKind.TRANSCRIBE.name }
        if (transcribe.none { it.state == JobState.SUCCEEDED.name }) return AudioDecision.Processing
        if (transcribe.any { it.state != JobState.SUCCEEDED.name && it.state != JobState.CANCELED.name }) return AudioDecision.Processing
        if (dao.originalTranscripts(row.captureId) == 0) return AudioDecision.Processing
        val sorting = jobs.filter { it.kind == JobKind.EXTRACT.name }
        if (sorting.any { it.state == JobState.READY.name || it.state == JobState.RUNNING.name }) return AudioDecision.Processing
        if (aiActive() && sorting.any { it.state == JobState.WAITING.name }) return AudioDecision.Processing
        if (dao.pendingProposals(row.captureId) > 0) return AudioDecision.NeedsAttention

        val processedAt = (jobs.filter { it.state == JobState.SUCCEEDED.name }.map { it.updatedAt } + listOfNotNull(dao.firstTranscriptAt(row.captureId))).maxOrNull()
            ?: row.capturedAt
        val days = effectiveDays(row.captureId)
        val expiresAt = if (row.isProtected || days == RetentionChoices.FOREVER) null else processedAt + days * DAY_MILLIS
        if (row.processedAt != processedAt || row.expiresAt != expiresAt) dao.setSchedule(row.assetId, processedAt, expiresAt)
        return if (expiresAt == null) AudioDecision.Protected else AudioDecision.Expires(expiresAt)
    }

    /** The longest period that applies: each topic's own setting, or the app default for topics without one. */
    suspend fun effectiveDays(captureId: String): Int {
        val default = defaultDays()
        val periods = dao.topicsForCapture(captureId).map { it.retainedAudioDays ?: default }.ifEmpty { listOf(default) }
        return if (periods.any { it == RetentionChoices.FOREVER }) RetentionChoices.FOREVER else periods.max()
    }

    companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
