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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
    /** Progress of long recordings, one file per recording, so a stopped run continues where it left off. */
    private val checkpointDir: File = File(storage.dir(StorageRoot.DOWNLOADS), "staging/transcription"),
    /** When this app process started; a job claimed before then was cut off by the process being killed. 0: not used. */
    private val processStartedAt: Long = 0,
    private val progress: TranscriptionProgress = TranscriptionProgress(),
    /** True when speaker separation is on and its models are installed (v1.2). */
    private val speakersReady: suspend () -> Boolean = { false },
) {
    /** Recordings the person asked to stop (or deleted) while they were being transcribed. */
    private val stopRequests: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** Recordings queued again by the person: their "time so far" starts over. */
    private val restarted: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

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

    /** The latest version's timed lines. */
    fun observeLines(captureId: String): Flow<List<TranscriptLine>> =
        modelDao.observeTranscripts(captureId).map { rows ->
            rows.maxByOrNull { it.version }?.let { TranscriptLines.parse(it.segmentsJson, it.text) }.orEmpty()
        }.flowOn(kotlinx.coroutines.Dispatchers.Default) // A long meeting's lines can be hundreds of KB to parse.

    /**
     * Corrects one line of the latest version as a new version (blank removes the line). The other
     * lines and all times stay; the original (version 1) is never changed.
     */
    suspend fun editLine(captureId: String, index: Int, text: String) = db.withTransaction {
        val latest = modelDao.latestTranscript(captureId) ?: error("No transcript yet")
        val lines = TranscriptLines.parse(latest.segmentsJson, latest.text)
        if (index !in lines.indices) return@withTransaction
        val clean = text.trim()
        if (clean == lines[index].text) return@withTransaction
        val updated = if (clean.isEmpty()) lines.filterIndexed { i, _ -> i != index } else lines.map { if (it.index == index) it.copy(text = clean, words = emptyList()) else it }
        val limit = if (db.meetingDao().isMeeting(captureId)) MAX_MEETING_TEXT else MAX_TEXT
        modelDao.insertTranscript(
            latest.copy(
                id = UUID.randomUUID().toString(), version = latest.version + 1, text = TranscriptLines.join(updated).take(limit),
                segmentsJson = TranscriptLines.toJson(updated), origin = EDIT, createdAt = clock(),
            ),
        )
    }

    /** Brings back what speech-to-text wrote, as a new version (so the corrections stay in history). */
    suspend fun restoreOriginal(captureId: String) = db.withTransaction {
        val original = modelDao.originalTranscript(captureId) ?: return@withTransaction
        val latest = modelDao.latestTranscript(captureId) ?: return@withTransaction
        if (latest.version == original.version) return@withTransaction
        modelDao.insertTranscript(original.copy(id = UUID.randomUUID().toString(), version = latest.version + 1, origin = EDIT, createdAt = clock()))
    }

    /** Asks a run that is transcribing [captureId] right now to stop at the next check. Changes nothing stored. */
    fun requestStop(captureId: String) {
        stopRequests += captureId
    }

    /** "Stop transcribing": cancels the recording's transcription; the recording and any finished pieces are kept. */
    suspend fun stop(captureId: String) {
        jobs.cancelJobs(captureId, JobKind.TRANSCRIBE.name, clock())
        jobs.setCaptureState(captureId, CaptureState.SAVED.name)
        requestStop(captureId)
    }

    /** Forgets a stop request, for a recording whose transcription is queued again (Undo of a delete). */
    fun clearStopRequest(captureId: String) {
        stopRequests -= captureId
    }

    /** "Transcribe" after a stop or a failure: queues the recording again; finished pieces are reused. */
    suspend fun transcribeAgain(captureId: String) {
        stopRequests -= captureId
        restarted += captureId
        if (jobs.requeue(captureId, JobKind.TRANSCRIBE.name, clock()) > 0) scheduler.processQueue()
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
        val job = jobs.nextRunnable(JobKind.TRANSCRIBE.name, now, processStartedAt) ?: return@withTransaction null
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
            checkpointFile(captureId).delete()
            finish(job, JobState.CANCELED, null)
            return false
        }
        if (modelDao.originalTranscript(captureId) != null) {
            // Already transcribed (the app was stopped right after saving): just close the job.
            finishSuccess(job, captureId, null, active)
            checkpointFile(captureId).delete()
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
        // Pieces already transcribed by an earlier run of this job (same model, language and audio) are reused.
        val checkpoint = Checkpoint.load(checkpointFile(captureId), active, language(), audio.length())
            ?: Checkpoint(active.modelId, active.version, language(), audio.length(), startedAt = clock()).also { it.save(checkpointFile(captureId)) }
        // Restarted by the person, or progress saved by v1.0.1 (no start time): count the time from now.
        if (restarted.remove(captureId) || checkpoint.startedAt <= 0L) {
            checkpoint.startedAt = clock()
            checkpoint.save(checkpointFile(captureId))
        }
        val stopped = { isStopped() || captureId in stopRequests }
        // A meeting steps aside between pieces for a quick note, then continues from its saved pieces.
        val isMeeting = db.meetingDao().isMeeting(captureId)
        progress.set(SttProgress(captureId, null, checkpoint.startedAt))
        val report = { percent: Int ->
            progress.set(SttProgress(captureId, percent, checkpoint.startedAt))
            onProgress(percent)
        }
        val texts = checkpoint.texts
        val segments = checkpoint.segments
        var detected: String? = checkpoint.detected
        return try {
            // Without a known length (some imported files) no percent is shown: the row says "Starting…".
            val knownLength = (capture.durationMillis ?: 0L) > 0L
            val totalMillis = (capture.durationMillis ?: 0L).coerceAtLeast(1L)
            val startedAt = clock()
            var offsetMillis = 0L
            var index = 0
            decoder.decode(audio, CHUNK_SECONDS) { pcm ->
                if (stopped()) throw SttCancelledException()
                if (isMeeting && index > 0 && index >= checkpoint.chunksDone && jobs.quickNoteWaiting(clock())) throw SttYieldException()
                val base = offsetMillis
                val chunkMillis = pcm.size * 1000L / STT_SAMPLE_RATE
                offsetMillis += chunkMillis
                if (index++ < checkpoint.chunksDone) {
                    if (knownLength) report((offsetMillis * 100 / totalMillis).toInt().coerceIn(0, 99))
                    return@decode
                }
                val result = model.transcribe(
                    pcm, language(), prompt = null,
                    onProgress = { p -> if (knownLength) report(((base + chunkMillis * p / 100) * 100 / totalMillis).toInt().coerceIn(0, 99)) },
                    isCancelled = stopped,
                )
                if (detected == null) detected = result.language
                result.segments.forEach { s ->
                    val words = TranscriptLines.lineWords(s.text, s.words).map { it.copy(startMillis = base + it.startMillis, endMillis = base + it.endMillis) }
                    segments.put(TranscriptLines.toJson(TranscriptLine(0, base + s.startMillis, base + s.endMillis, s.text, words = words)))
                }
                texts += result.text
                checkpoint.chunksDone = index
                checkpoint.detected = detected
                checkpoint.save(checkpointFile(captureId))
                // Still working: keep the job's claim fresh so a restart does not think it was abandoned.
                jobs.renewLease(job.id, clock() + LEASE_MILLIS, clock())
            }
            val text = joinSegments(texts).take(if (isMeeting) MAX_MEETING_TEXT else MAX_TEXT)
            val transcript = TranscriptEntity(
                id = UUID.randomUUID().toString(), captureId = captureId, version = 1, text = text,
                language = detected ?: language(), segmentsJson = segments.toString(), origin = ORIGINAL,
                engine = "${engine.runtimeId} ${engine.runtimeVersion}", modelId = active.modelId, modelVersion = active.version,
                createdAt = clock(),
            )
            finishSuccess(job, captureId, transcript, active)
            checkpointFile(captureId).delete()
            com.jyhklam.voi2tx.diagnostics.Monitor.metric("stt", "transcribe", ((clock() - startedAt).toDouble()), "ms", mapOf("model" to active.modelId, "audio_ms" to totalMillis, "chunks" to texts.size))
            com.jyhklam.voi2tx.diagnostics.Monitor.usage("transcribed")
            knowledge.fillFromTranscript(captureId, text)
            onProgress(100)
            true
        } catch (e: SttYieldException) {
            // Stepped aside for a quick note: back in the queue, the attempt does not count, saved pieces are kept.
            jobs.job(job.id)?.let { jobs.updateJob(it.copy(state = JobState.READY.name, attempt = (it.attempt - 1).coerceAtLeast(0), leaseUntil = null, updatedAt = clock())) }
            jobs.setCaptureState(captureId, CaptureState.SAVED.name)
            false
        } catch (e: SttCancelledException) {
            if (stopRequests.remove(captureId)) {
                // The person stopped it or deleted the recording: cancelled, not queued again. Finished pieces are kept.
                jobs.job(job.id)?.let { jobs.updateJob(it.copy(state = JobState.CANCELED.name, leaseUntil = null, updatedAt = clock())) }
                jobs.setCaptureState(captureId, CaptureState.SAVED.name)
                return false
            }
            // Stopped by the system: back in the queue, the attempt does not count.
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
            if (permanent) checkpointFile(captureId).delete()
            false
        } finally {
            progress.set(null)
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
            // Quick notes are sorted by the AI; meetings are never sorted, they get a summary instead.
            val isMeeting = db.meetingDao().isMeeting(captureId)
            // A summary is queued unless one is written, queued or retrying; one asked for too early was set aside.
            val summaries = if (isMeeting) db.captureDao().jobsFor(captureId).filter { it.kind == JobKind.SUMMARIZE.name } else emptyList()
            val settled = setOf(JobState.WAITING.name, JobState.READY.name, JobState.RUNNING.name, JobState.SUCCEEDED.name, JobState.FAILED_RETRYABLE.name)
            if (isMeeting && summaries.none { it.state in settled }) {
                val revision = (summaries.maxOfOrNull { it.inputRevision } ?: 0) + 1
                db.captureDao().insertJob(
                    JobEntity(
                        id = UUID.randomUUID().toString(), captureId = captureId, kind = JobKind.SUMMARIZE.name,
                        idempotencyKey = "summarize:$captureId:r$revision",
                        state = JobState.WAITING.name, attempt = 0, leaseUntil = null, nextAttemptAt = null, errorCategory = null,
                        inputRevision = revision, modelConfigRef = null, createdAt = clock(), updatedAt = clock(),
                    ),
                )
            }
            // v1.2: when speaker separation is on and its models are installed, find speakers first (the summary waits).
            if (isMeeting && speakersReady()) {
                val speakers = db.captureDao().jobsFor(captureId).filter { it.kind == JobKind.SPEAKERS.name }
                if (speakers.none { it.state in settled }) {
                    db.captureDao().insertJob(
                        com.jyhklam.voi2tx.speakers.SpeakerService.newJob(captureId, (speakers.maxOfOrNull { it.inputRevision } ?: 0) + 1, clock()),
                    )
                }
            }
            if (!isMeeting) db.captureDao().insertJob(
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

    /** How far a waiting recording already got, from its saved pieces: shown as "Waiting · 63%". */
    fun savedPercent(captureId: String, durationMillis: Long?): Int? {
        val total = durationMillis?.takeIf { it > 0 } ?: return null
        val done = Checkpoint.chunksDone(checkpointFile(captureId)) ?: return null
        return (done * CHUNK_SECONDS * 1000L * 100 / total).toInt().coerceIn(0, 99)
    }

    private fun checkpointFile(captureId: String) = File(checkpointDir, "$captureId.json")

    /**
     * What earlier runs finished for one recording: the text and timings of each transcribed piece.
     * Used only when the model, language setting and audio file are unchanged.
     */
    private class Checkpoint(
        val modelId: String,
        val version: String,
        val language: String?,
        val audioBytes: Long,
        var chunksDone: Int = 0,
        /** When this recording's transcription first started, for "12 min so far". */
        var startedAt: Long = 0,
        var detected: String? = null,
        val texts: MutableList<String> = mutableListOf(),
        val segments: JSONArray = JSONArray(),
    ) {
        fun save(file: File) {
            file.parentFile?.mkdirs()
            val json = JSONObject()
                .put("modelId", modelId).put("version", version).put("language", language ?: JSONObject.NULL)
                .put("audioBytes", audioBytes).put("chunkSeconds", CHUNK_SECONDS).put("chunksDone", chunksDone).put("startedAt", startedAt)
                .put("detected", detected ?: JSONObject.NULL).put("texts", JSONArray(texts)).put("segments", segments)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }

        companion object {
            /** Pieces finished, from a saved file whatever its model; null when there is none. */
            fun chunksDone(file: File): Int? = runCatching {
                if (!file.isFile) return null
                JSONObject(file.readText()).takeIf { it.getInt("chunkSeconds") == CHUNK_SECONDS }?.getInt("chunksDone")
            }.getOrNull()

            fun load(file: File, active: ModelInventoryEntity, language: String?, audioBytes: Long): Checkpoint? = runCatching {
                if (!file.isFile) return null
                val j = JSONObject(file.readText())
                val same = j.getString("modelId") == active.modelId && j.getString("version") == active.version &&
                    j.optString("language").takeUnless { j.isNull("language") } == language &&
                    j.getLong("audioBytes") == audioBytes && j.getInt("chunkSeconds") == CHUNK_SECONDS
                if (!same) {
                    file.delete()
                    return null
                }
                val texts = j.getJSONArray("texts").let { a -> MutableList(a.length()) { a.getString(it) } }
                val done = j.getInt("chunksDone")
                if (done != texts.size) return null
                Checkpoint(
                    active.modelId, active.version, language, audioBytes, done, j.optLong("startedAt", 0L),
                    j.optString("detected").takeUnless { j.isNull("detected") }, texts, j.getJSONArray("segments"),
                )
            }.getOrNull()
        }
    }

    companion object {
        const val ORIGINAL = "ORIGINAL"
        const val EDIT = "EDIT"
        const val MAX_TEXT = 100_000
        /** Meetings and lectures run long: about 7 hours of speech. */
        const val MAX_MEETING_TEXT = 400_000
        /** Audio is decoded and transcribed two minutes at a time: bounds memory, and a run stopped by the phone loses at most one piece. */
        const val CHUNK_SECONDS = 120
        const val MAX_ATTEMPTS = 3
        private const val LEASE_MILLIS = 30L * 60 * 1000
        private const val RETRY_BASE_MILLIS = 60_000L
    }
}
