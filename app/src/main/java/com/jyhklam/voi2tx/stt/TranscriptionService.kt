package com.jyhklam.voi2tx.stt

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.ModelInventoryEntity
import com.jyhklam.voi2tx.data.db.TranscriptEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.ModelWorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

data class Transcript(
    val captureId: String,
    val version: Int,
    val text: String,
    val language: String?,
    val edited: Boolean,
    val modelId: String?,
    val createdAt: Long,
)

/**
 * Runs queued speech-to-text jobs with the active model (AI spec §4 step 2). The original
 * transcript is stored once and never changed; edits are new versions. A job interrupted by the
 * app being killed is picked up again when its lease expires, and the stored original makes a
 * repeated run harmless.
 */
class TranscriptionService(
    private val db: Voi2TxDatabase,
    private val storage: StorageRoots,
    private val models: ModelRepository,
    private val engine: SpeechEngine,
    private val decoder: AudioDecoder,
    private val knowledge: KnowledgeRepository,
    private val scheduler: ModelWorkScheduler,
    private val language: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val jobs = db.processingDao()
    private val modelDao = db.modelDao()

    fun observeTranscripts(captureId: String): Flow<List<Transcript>> =
        modelDao.observeTranscripts(captureId).map { rows -> rows.map { it.toTranscript() } }

    /** Saves a corrected transcript as a new version; the original stays as it was. */
    suspend fun editTranscript(captureId: String, text: String) = db.withTransaction {
        val latest = modelDao.latestTranscript(captureId) ?: error("No transcript yet")
        val clean = text.trim().take(MAX_TEXT)
        if (clean == latest.text) return@withTransaction
        modelDao.insertTranscript(
            latest.copy(id = UUID.randomUUID().toString(), version = latest.version + 1, text = clean, origin = EDIT, createdAt = clock()),
        )
    }

    /** Puts failed transcriptions back in the queue. */
    suspend fun retryFailed() {
        if (jobs.retryFailed(JobKind.TRANSCRIBE.name, clock()) > 0) scheduler.processQueue()
    }

    /**
     * Transcribes queued recordings until none are left, the active model goes away, or
     * [isStopped] turns true. Returns how many were transcribed.
     */
    suspend fun runPending(isStopped: () -> Boolean, onProgress: (Int) -> Unit = {}): Int = withContext(Dispatchers.IO) {
        var done = 0
        var loaded: Pair<ModelInventoryEntity, SpeechModel>? = null
        try {
            while (!isStopped()) {
                val active = models.activeStt() ?: break
                if (engine.problem() != null) break
                val job = claim() ?: break
                if (loaded == null || loaded.first.modelId != active.modelId || loaded.first.version != active.version) {
                    loaded?.second?.close()
                    loaded = active to com.jyhklam.voi2tx.diagnostics.Monitor.timed("stt", "model_load", mapOf("model" to active.modelId)) { engine.load(models.file(active)) }
                    com.jyhklam.voi2tx.diagnostics.Monitor.technical("stt_model_loaded", mapOf("model" to active.modelId, "version" to active.version))
                }
                if (process(job, active, loaded.second, isStopped, onProgress)) done++
            }
        } finally {
            loaded?.second?.close()
        }
        // Schedule the next retry, if any job failed with a retry pending.
        jobs.nextRetryAt(JobKind.TRANSCRIBE.name)?.let { at -> scheduler.processQueue((at - clock()).coerceAtLeast(0)) }
        done
    }

    private suspend fun claim(): JobEntity? = db.withTransaction {
        val now = clock()
        val job = jobs.nextRunnable(JobKind.TRANSCRIBE.name, now) ?: return@withTransaction null
        val claimed = job.copy(state = JobState.RUNNING.name, attempt = job.attempt + 1, leaseUntil = now + LEASE_MILLIS, updatedAt = now)
        jobs.updateJob(claimed)
        claimed
    }

    /** Returns true if a transcript was stored. */
    private suspend fun process(
        job: JobEntity,
        active: ModelInventoryEntity,
        model: SpeechModel,
        isStopped: () -> Boolean,
        onProgress: (Int) -> Unit,
    ): Boolean {
        val captureId = job.captureId ?: return finish(job, JobState.FAILED_PERMANENT, "NO_CAPTURE").let { false }
        val capture = db.captureDao().capture(captureId)
        if (capture == null || capture.deletedAt != null || capture.state == CaptureState.CANCELED.name) {
            finish(job, JobState.CANCELED, null)
            return false
        }
        if (modelDao.originalTranscript(captureId) != null) {
            // Already transcribed (the app was stopped right after saving): just close the job.
            finishSuccess(job, captureId, null, active)
            return false
        }
        val asset = db.captureDao().assetsFor(captureId).firstOrNull { it.kind == "AUDIO" && it.removedAt == null }
        val audio = asset?.let { runCatching { storage.resolve(StorageRoot.valueOf(it.root), it.path) }.getOrNull() }
        if (audio == null || !audio.isFile || audio.length() == 0L) {
            finish(job, JobState.FAILED_PERMANENT, "AUDIO_MISSING")
            jobs.setCaptureState(captureId, CaptureState.FAILED_PERMANENT.name)
            return false
        }
        jobs.setCaptureState(captureId, CaptureState.PROCESSING.name)
        val texts = mutableListOf<String>()
        val segments = JSONArray()
        var detected: String? = null
        return try {
            val totalMillis = (capture.durationMillis ?: 0L).coerceAtLeast(1L)
            val startedAt = clock()
            var offsetMillis = 0L
            decoder.decode(audio, CHUNK_SECONDS) { pcm ->
                if (isStopped()) throw SttCancelledException()
                val base = offsetMillis
                val result = model.transcribe(
                    pcm, language(), prompt = null,
                    onProgress = { p -> onProgress(((base + pcm.size * 1000L / STT_SAMPLE_RATE * p / 100) * 100 / totalMillis).toInt().coerceIn(0, 99)) },
                    isCancelled = isStopped,
                )
                if (detected == null) detected = result.language
                result.segments.forEach { s ->
                    segments.put(JSONObject().put("start", base + s.startMillis).put("end", base + s.endMillis).put("text", s.text))
                }
                texts += result.text
                offsetMillis += pcm.size * 1000L / STT_SAMPLE_RATE
            }
            val text = joinSegments(texts).take(MAX_TEXT)
            val transcript = TranscriptEntity(
                id = UUID.randomUUID().toString(), captureId = captureId, version = 1, text = text,
                language = detected ?: language(), segmentsJson = segments.toString(), origin = ORIGINAL,
                engine = "${engine.runtimeId} ${engine.runtimeVersion}", modelId = active.modelId, modelVersion = active.version,
                createdAt = clock(),
            )
            finishSuccess(job, captureId, transcript, active)
            com.jyhklam.voi2tx.diagnostics.Monitor.metric("stt", "transcribe", ((clock() - startedAt).toDouble()), "ms", mapOf("model" to active.modelId, "audio_ms" to totalMillis, "chunks" to texts.size))
            com.jyhklam.voi2tx.diagnostics.Monitor.usage("transcribed")
            knowledge.fillFromTranscript(captureId, text)
            onProgress(100)
            true
        } catch (e: SttCancelledException) {
            // Stopped by the system or the user: back in the queue, the attempt does not count.
            jobs.job(job.id)?.let { jobs.updateJob(it.copy(state = JobState.READY.name, attempt = (it.attempt - 1).coerceAtLeast(0), leaseUntil = null, updatedAt = clock())) }
            jobs.setCaptureState(captureId, CaptureState.SAVED.name)
            false
        } catch (e: kotlinx.coroutines.CancellationException) {
            jobs.job(job.id)?.let { jobs.updateJob(it.copy(state = JobState.READY.name, attempt = (it.attempt - 1).coerceAtLeast(0), leaseUntil = null, updatedAt = clock())) }
            jobs.setCaptureState(captureId, CaptureState.SAVED.name)
            throw e
        } catch (e: Throwable) {
            val permanent = job.attempt >= MAX_ATTEMPTS
            val category = when (e) {
                is OutOfMemoryError -> "MEMORY"
                is SttFailedException -> "STT"
                else -> "DECODE"
            }
            com.jyhklam.voi2tx.diagnostics.Monitor.log(com.jyhklam.voi2tx.diagnostics.LogLevel.ERROR, "stt", "transcribe_failed", mapOf("category" to category, "attempt" to job.attempt, "error" to e.javaClass.simpleName))
            val now = clock()
            jobs.updateJob(
                job.copy(
                    state = if (permanent) JobState.FAILED_PERMANENT.name else JobState.FAILED_RETRYABLE.name,
                    leaseUntil = null, errorCategory = category, updatedAt = now,
                    nextAttemptAt = if (permanent) null else now + RETRY_BASE_MILLIS * (1L shl (2 * (job.attempt - 1)).coerceIn(0, 8)),
                ),
            )
            jobs.setCaptureState(captureId, if (permanent) CaptureState.FAILED_PERMANENT.name else CaptureState.FAILED_RETRYABLE.name)
            false
        }
    }

    private suspend fun finishSuccess(job: JobEntity, captureId: String, transcript: TranscriptEntity?, active: ModelInventoryEntity) =
        db.withTransaction {
            if (transcript != null && modelDao.originalTranscript(captureId) == null) modelDao.insertTranscript(transcript)
            jobs.updateJob(
                job.copy(
                    state = JobState.SUCCEEDED.name, leaseUntil = null, errorCategory = null, updatedAt = clock(),
                    modelConfigRef = "${active.modelId}@${active.version}",
                ),
            )
            jobs.setCaptureState(captureId, CaptureState.SAVED.name)
            // AI sorting of the transcript waits in the queue until AI processing exists.
            db.captureDao().insertJob(
                JobEntity(
                    id = UUID.randomUUID().toString(), captureId = captureId, kind = JobKind.EXTRACT.name,
                    idempotencyKey = "${JobKind.EXTRACT.name.lowercase(Locale.ROOT)}:$captureId:r1",
                    state = JobState.WAITING.name, attempt = 0, leaseUntil = null, nextAttemptAt = null, errorCategory = null,
                    inputRevision = 1, modelConfigRef = null, createdAt = clock(), updatedAt = clock(),
                ),
            )
        }

    private suspend fun finish(job: JobEntity, state: JobState, error: String?) {
        jobs.updateJob(job.copy(state = state.name, leaseUntil = null, errorCategory = error, updatedAt = clock()))
    }

    private fun TranscriptEntity.toTranscript() = Transcript(captureId, version, text, language, origin == EDIT, modelId, createdAt)

    companion object {
        const val ORIGINAL = "ORIGINAL"
        const val EDIT = "EDIT"
        const val MAX_TEXT = 100_000
        /** Audio is decoded and transcribed five minutes at a time to bound memory use. */
        const val CHUNK_SECONDS = 300
        const val MAX_ATTEMPTS = 3
        private const val LEASE_MILLIS = 30L * 60 * 1000
        private const val RETRY_BASE_MILLIS = 60_000L
    }
}
