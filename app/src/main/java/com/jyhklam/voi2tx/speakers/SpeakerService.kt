package com.jyhklam.voi2tx.speakers

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity
import com.jyhklam.voi2tx.data.db.VoiceProfileEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.models.ModelWorkScheduler
import com.jyhklam.voi2tx.stt.AudioDecoder
import com.jyhklam.voi2tx.stt.STT_SAMPLE_RATE
import com.jyhklam.voi2tx.stt.TranscriptLine
import com.jyhklam.voi2tx.stt.TranscriptLines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Finds who said what in a meeting (v1.2): a background job after transcription and before the
 * summary. The recording is read in windows; each window's speakers are separated and given voice
 * profiles; windows are joined by voice; known people are recognised; the transcript's lines get
 * their speakers as a new transcript version. Lines and speakers the person set by hand are kept.
 */
class SpeakerService(
    private val db: Voi2TxDatabase,
    private val decoder: AudioDecoder,
    private val audioFile: suspend (String) -> File?,
    private val engines: SpeakerEngineFactory,
    private val scheduler: ModelWorkScheduler,
    private val progress: SpeakerProgress,
    /** The active voice model's id: voice profiles are kept per model. */
    private val voiceModel: suspend () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val processStartedAt: Long = 0,
    private val othersWaiting: () -> Boolean = { false },
    private val windowSeconds: Int = SpeakerTuning.WINDOW_SECONDS,
) {
    private val jobs = db.processingDao()
    private val dao = db.speakerDao()

    fun observeJob(captureId: String): Flow<JobState?> =
        jobs.observeLatestState(captureId, JobKind.SPEAKERS.name).map { s -> s?.let { JobState.valueOf(it) } }

    /** "Find speakers" / "Find speakers again", optionally for about [aboutPeople] people. */
    suspend fun find(captureId: String, aboutPeople: Int? = null) {
        val now = clock()
        db.withTransaction {
            jobs.cancelJobs(captureId, JobKind.SPEAKERS.name, now)
            val revision = (db.captureDao().jobsFor(captureId).filter { it.kind == JobKind.SPEAKERS.name }.maxOfOrNull { it.inputRevision } ?: 0) + 1
            db.captureDao().insertJob(newJob(captureId, revision, now, aboutPeople))
        }
        scheduler.processQueue()
    }

    suspend fun retryFailed() {
        if (jobs.retryFailed(JobKind.SPEAKERS.name, clock()) > 0) scheduler.processQueue()
    }

    /** True when the last [runPending] stopped early to let a quick note or the Assistant go first. */
    @Volatile var steppedAside = false
        private set

    /** Finds speakers for queued meetings until none are left or [isStopped]. Returns how many finished. */
    suspend fun runPending(isStopped: () -> Boolean): Int = withContext(Dispatchers.IO) {
        steppedAside = false
        if (jobs.nextRunnable(JobKind.SPEAKERS.name, clock(), processStartedAt) == null) return@withContext 0
        // Opened outside a try-expression: suspend calls inside its catch lost the caught error.
        val opened = runCatching { engines.open() }
        val failure = opened.exceptionOrNull()
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        if (failure != null) {
            claim()?.let { fail(it, if (failure is OutOfMemoryError) "MEMORY" else "SPEAKERS", retryable = true) }
            scheduleRetry()
            return@withContext 0
        }
        val engine = opened.getOrNull() ?: run {
            // No speaker models (or the setting is off): give up on waiting jobs so their summaries are written without names.
            while (true) {
                val job = claim() ?: break
                finish(job, JobState.FAILED_PERMANENT, "NO_MODELS")
            }
            return@withContext 0
        }
        var done = 0
        engine.use { e ->
            while (!isStopped()) {
                val job = claim() ?: break
                when (process(job, e, isStopped)) {
                    Outcome.DONE -> done++
                    Outcome.SKIPPED -> Unit
                    Outcome.STOPPED -> break
                }
            }
        }
        scheduleRetry()
        done
    }

    private enum class Outcome { DONE, SKIPPED, STOPPED }
    private class Stop : RuntimeException()
    private class StepAside : RuntimeException()

    /** A turn of one window, with times from the start of the recording. */
    private class WindowTurn(val window: Int, val cluster: Int, val start: Long, val end: Long)

    private suspend fun process(job: JobEntity, engine: SpeakerEngine, isStopped: () -> Boolean): Outcome {
        try {
            val captureId = job.captureId ?: return finish(job, JobState.FAILED_PERMANENT, "NO_CAPTURE").let { Outcome.SKIPPED }
            val capture = db.captureDao().capture(captureId)
            if (capture == null || capture.deletedAt != null || capture.state == CaptureState.CANCELED.name || db.meetingDao().get(captureId) == null) {
                return finish(job, JobState.CANCELED, null).let { Outcome.SKIPPED }
            }
            if (db.modelDao().latestTranscript(captureId) == null) return finish(job, JobState.CANCELED, "NO_TRANSCRIPT").let { Outcome.SKIPPED }
            val audio = audioFile(captureId)?.takeIf { it.path.isNotEmpty() }
                ?: return finish(job, JobState.FAILED_PERMANENT, "NO_AUDIO").let { Outcome.SKIPPED }
            val aboutPeople = job.modelConfigRef?.removePrefix(ABOUT)?.toIntOrNull() ?: -1
            val totalWindows = ((capture.durationMillis ?: 0L) / 1000 / windowSeconds + 1).toInt().coerceAtLeast(1)
            progress.set(SpeakerRun(captureId, 0))
            // "About N people" is given to the clustering only when the whole recording is one window; otherwise it limits the linked groups.
            val oneWindow = (capture.durationMillis ?: 0L) <= windowSeconds * 1000L

            val clusters = mutableListOf<WindowCluster>()
            val turns = mutableListOf<WindowTurn>()
            var window = 0
            decoder.decode(audio, windowSeconds) { pcm -> runBlocking {
                if (isStopped()) throw Stop()
                if (window > 0 && (jobs.quickNoteWaiting(clock()) || jobs.noteToSortSince(job.updatedAt) || othersWaiting())) throw StepAside()
                val offset = window.toLong() * windowSeconds * 1000
                val local = engine.diarize(pcm, if (oneWindow) aboutPeople else -1)
                for ((cluster, own) in local.groupBy { it.speaker }) {
                    val vector = engine.embed(speech(pcm, own))
                    clusters += WindowCluster(window, cluster, vector, own.sumOf { it.endMillis - it.startMillis }, offset + own.minOf { it.startMillis })
                    own.forEach { turns += WindowTurn(window, cluster, offset + it.startMillis, offset + it.endMillis) }
                }
                window++
                progress.set(SpeakerRun(captureId, (window * 100 / totalWindows).coerceAtMost(99)))
                jobs.renewLease(job.id, clock() + LEASE_MILLIS, clock())
            } }
            if (cancelled(job)) return Outcome.SKIPPED
            if (clusters.isEmpty()) return finish(job, JobState.SUCCEEDED, "NO_SPEECH").let { Outcome.DONE }

            val model = voiceModel()
            val oldRows = dao.speakers(captureId)
            val old = oldRows.map { OldSpeaker(it.number, it.personId, it.vector?.let(Vectors::unpack), it.source == VoiceMatch.MANUAL) }
            val profiles = model?.let { m -> dao.profiles(m).map { Profile(it.personId, Vectors.unpack(it.vector)) } }.orEmpty()
            val picks = VoiceMatch.pick(VoiceMatch.link(clusters).let { if (oneWindow) it else VoiceMatch.limit(it, aboutPeople) }, profiles, old)
            val numberOf = HashMap<Pair<Int, Int>, Int>()
            picks.forEach { p -> p.members.forEach { numberOf[it] = p.number } }
            val finalTurns = turns.mapNotNull { t -> numberOf[t.window to t.cluster]?.let { Turn(t.start, t.end, it) } }.sortedBy { it.startMillis }

            db.withTransaction {
                val latest = db.modelDao().latestTranscript(captureId) ?: return@withTransaction
                val lines = TranscriptLines.parse(latest.segmentsJson, latest.text)
                // Lines set by hand keep a speaker even when no voice found this time matches theirs.
                val all = picks.toMutableList()
                val kept = HashMap<Int, Int>()
                fun keep(n: Int): Int? {
                    remap(n, old, picks)?.let { return it }
                    kept[n]?.let { return it }
                    val row = oldRows.firstOrNull { it.number == n } ?: return null
                    val number = row.personId?.let { id -> all.firstOrNull { it.personId == id }?.number }
                        ?: ((all.maxOfOrNull { it.number } ?: 0) + 1).also { number ->
                            all += SpeakerPick(number, row.personId, VoiceMatch.MANUAL, null, row.vector?.let(Vectors::unpack) ?: FloatArray(0), 0, emptyList(), oldNumber = n)
                        }
                    kept[n] = number
                    return number
                }
                val remapped = lines.map { l -> if (l.manual) l.copy(speaker = l.speaker?.let(::keep)) else l }
                val assigned = SpeakerAssign.assign(remapped, finalTurns)
                db.modelDao().insertTranscript(
                    latest.copy(
                        id = UUID.randomUUID().toString(), version = latest.version + 1, text = TranscriptLines.join(assigned),
                        segmentsJson = TranscriptLines.toJson(assigned), origin = SPEAKERS, createdAt = clock(),
                    ),
                )
                dao.replaceSpeakers(captureId, all.map { p -> p.toEntity(captureId, assigned) })
                if (model != null) learn(model, picks, oldRows.mapNotNull { it.personId }.toSet())
                db.meetingDao().touchMeeting(captureId, clock())
                finish(job, JobState.SUCCEEDED, null)
            }
            com.jyhklam.voi2tx.diagnostics.Monitor.usage("speakers_found")
            return Outcome.DONE
        } catch (e: Stop) {
            requeue(job)
            return Outcome.STOPPED
        } catch (e: StepAside) {
            steppedAside = true
            requeue(job)
            scheduler.processQueue()
            return Outcome.STOPPED
        } catch (e: kotlinx.coroutines.CancellationException) {
            requeue(job)
            throw e
        } catch (e: OutOfMemoryError) {
            fail(job, "MEMORY", retryable = true)
            return Outcome.SKIPPED
        } catch (e: Exception) {
            fail(job, "SPEAKERS", retryable = true)
            return Outcome.SKIPPED
        } finally {
            progress.set(null)
        }
    }

    /** Up to [SpeakerTuning.PROFILE_SPEECH_SECONDS] of a cluster's speech, longest turns first. */
    private fun speech(pcm: FloatArray, own: List<Turn>): FloatArray {
        val limit = SpeakerTuning.PROFILE_SPEECH_SECONDS * STT_SAMPLE_RATE
        val parts = mutableListOf<FloatArray>()
        var size = 0
        for (t in own.sortedByDescending { it.endMillis - it.startMillis }) {
            if (size >= limit) break
            val from = (t.startMillis * STT_SAMPLE_RATE / 1000).toInt().coerceIn(0, pcm.size)
            val to = minOf((t.endMillis * STT_SAMPLE_RATE / 1000).toInt().coerceIn(0, pcm.size), from + limit - size)
            if (to > from) {
                parts += pcm.copyOfRange(from, to)
                size += to - from
            }
        }
        val all = FloatArray(size)
        var at = 0
        parts.forEach { it.copyInto(all, at); at += it.size }
        return all
    }

    /** The new number for a line the person set by hand to old speaker [n]. */
    private fun remap(n: Int, old: List<OldSpeaker>, picks: List<SpeakerPick>): Int? {
        picks.firstOrNull { it.oldNumber == n }?.let { return it.number }
        val vector = old.firstOrNull { it.number == n }?.vector ?: return null
        return picks.filter { it.members.isNotEmpty() }.maxByOrNull { Vectors.cosine(vector, it.vector) }
            ?.takeIf { Vectors.cosine(vector, it.vector) >= SpeakerTuning.LINK_THRESHOLD }?.number
    }

    private fun SpeakerPick.toEntity(captureId: String, lines: List<TranscriptLine>) = MeetingSpeakerEntity(
        captureId = captureId, number = number, personId = personId,
        vector = vector.takeIf { it.isNotEmpty() }?.let(Vectors::pack),
        talkMillis = if (members.isEmpty()) lines.filter { it.speaker == number }.sumOf { it.endMillis - it.startMillis } else talkMillis,
        source = source, similarity = similarity,
    )

    /** Sure automatic matches improve the person's profile (once per meeting). */
    private suspend fun learn(model: String, picks: List<SpeakerPick>, alreadyIn: Set<String>) {
        for (p in picks) {
            val person = p.personId ?: continue
            if (p.source != VoiceMatch.AUTO || (p.similarity ?: 0f) < SpeakerTuning.SURE_THRESHOLD || person in alreadyIn) continue
            val current = dao.profile(person, model)
            val vector = VoiceMatch.learn(current?.vector?.let(Vectors::unpack), current?.meetings ?: 0, p.vector)
            dao.upsertProfile(VoiceProfileEntity(person, model, Vectors.pack(vector), (current?.meetings ?: 0) + 1, clock()))
        }
    }

    private suspend fun claim(): JobEntity? = db.withTransaction {
        val now = clock()
        var job = jobs.nextRunnable(JobKind.SPEAKERS.name, now, processStartedAt) ?: return@withTransaction null
        // A run claimed this many times without finishing was killed each time (no checkpoints): stop, so the summary goes ahead.
        while (job.attempt >= MAX_ATTEMPTS) {
            finish(job, JobState.FAILED_PERMANENT, "KILLED")
            job = jobs.nextRunnable(JobKind.SPEAKERS.name, now, processStartedAt) ?: return@withTransaction null
        }
        val claimed = job.copy(state = JobState.RUNNING.name, attempt = job.attempt + 1, leaseUntil = now + LEASE_MILLIS, updatedAt = now)
        jobs.updateJob(claimed)
        claimed
    }

    private suspend fun scheduleRetry() {
        jobs.nextRetryAt(JobKind.SPEAKERS.name)?.let { at -> scheduler.processQueue((at - clock()).coerceAtLeast(0)) }
    }

    private suspend fun cancelled(job: JobEntity) = jobs.job(job.id)?.state == JobState.CANCELED.name

    private suspend fun requeue(job: JobEntity) {
        jobs.job(job.id)?.takeIf { it.state == JobState.RUNNING.name }?.let {
            jobs.updateJob(it.copy(state = JobState.READY.name, attempt = (it.attempt - 1).coerceAtLeast(0), leaseUntil = null, updatedAt = clock()))
        }
    }

    private suspend fun fail(job: JobEntity, category: String, retryable: Boolean) {
        val permanent = !retryable || job.attempt >= MAX_ATTEMPTS
        com.jyhklam.voi2tx.diagnostics.Monitor.log(
            if (permanent) com.jyhklam.voi2tx.diagnostics.LogLevel.ERROR else com.jyhklam.voi2tx.diagnostics.LogLevel.WARN,
            "speakers", "speakers_failed", mapOf("category" to category, "attempt" to job.attempt, "permanent" to permanent),
        )
        val now = clock()
        jobs.updateJob(
            job.copy(
                state = if (permanent) JobState.FAILED_PERMANENT.name else JobState.FAILED_RETRYABLE.name,
                leaseUntil = null, errorCategory = category, updatedAt = now,
                nextAttemptAt = if (permanent) null else now + RETRY_BASE_MILLIS * (1L shl (2 * (job.attempt - 1)).coerceIn(0, 8)),
            ),
        )
    }

    private suspend fun finish(job: JobEntity, state: JobState, note: String?) {
        jobs.updateJob(job.copy(state = state.name, leaseUntil = null, errorCategory = note, updatedAt = clock()))
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        /** Transcript version origin for a speaker run (not shown as "edited"). */
        const val SPEAKERS = "SPEAKERS"
        private const val ABOUT = "about:"
        private const val LEASE_MILLIS = 30L * 60 * 1000
        private const val RETRY_BASE_MILLIS = 60_000L

        /** A new SPEAKERS job for [captureId] (also queued by transcription). */
        fun newJob(captureId: String, revision: Int, now: Long, aboutPeople: Int? = null) = JobEntity(
            id = UUID.randomUUID().toString(), captureId = captureId, kind = JobKind.SPEAKERS.name,
            idempotencyKey = "speakers:$captureId:r$revision", state = JobState.WAITING.name, attempt = 0,
            leaseUntil = null, nextAttemptAt = null, errorCategory = null, inputRevision = revision,
            modelConfigRef = aboutPeople?.let { "$ABOUT$it" }, createdAt = now, updatedAt = now,
        )
    }
}
