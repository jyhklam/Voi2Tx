package com.jyhklam.voi2tx.ai

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.MeetingSummaryEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.domain.SummaryLanguage
import com.jyhklam.voi2tx.models.ModelWorkScheduler
import com.jyhklam.voi2tx.stt.TranscriptLine
import com.jyhklam.voi2tx.stt.TranscriptLines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Writes meeting summaries on the phone (v1.1.1). A summary is a background job like transcription:
 * the transcript is cut into parts, each part is summarised and saved as it finishes (so a stopped
 * run carries on), and the parts are merged. Quick notes go first. Only the on-phone model is used:
 * [providers] must only ever open a local model.
 */
class SummaryService(
    private val db: Voi2TxDatabase,
    private val providers: ProviderFactory,
    private val scheduler: ModelWorkScheduler,
    private val progress: SummaryProgress,
    private val clock: () -> Long = System::currentTimeMillis,
    private val partBudget: Int = SummaryContract.PART_BUDGET,
    private val onProgress: (SummaryRun?) -> Unit = {},
    /** Cheap check that a local model could run (AI on, model installed, engine works). */
    private val available: suspend () -> Boolean = { true },
    /** When this app process started: a job still RUNNING from before was left by a killed process. */
    private val processStartedAt: Long = 0,
    /** True while someone else (the Assistant) is waiting for the on-phone model. */
    private val othersWaiting: () -> Boolean = { false },
) {
    private val jobs = db.processingDao()
    private val dao = db.summaryDao()

    fun observe(captureId: String): Flow<MeetingSummaryEntity?> = dao.observe(captureId)

    fun observeJob(captureId: String): Flow<JobState?> =
        jobs.observeLatestState(captureId, JobKind.SUMMARIZE.name).map { s -> s?.let { JobState.valueOf(it) } }

    /** False when summaries can't be written: AI is off or no on-phone model is installed. */
    suspend fun canWrite(): Boolean = available()

    /** "Write summary" or "Write again": starts over, keeping the language choice and the last slides. */
    suspend fun write(captureId: String) {
        val now = clock()
        db.withTransaction {
            jobs.cancelJobs(captureId, JobKind.SUMMARIZE.name, now)
            val row = ensureRow(captureId)
            dao.upsert(row.copy(summaryJson = null, partsJson = "[]", partCount = 0, edited = false, transcriptVersion = null, searchText = "", updatedAt = now))
            val revision = (db.captureDao().jobsFor(captureId).filter { it.kind == JobKind.SUMMARIZE.name }.maxOfOrNull { it.inputRevision } ?: 0) + 1
            db.captureDao().insertJob(
                JobEntity(
                    id = UUID.randomUUID().toString(), captureId = captureId, kind = JobKind.SUMMARIZE.name,
                    idempotencyKey = "summarize:$captureId:r$revision", state = JobState.WAITING.name, attempt = 0,
                    leaseUntil = null, nextAttemptAt = null, errorCategory = null, inputRevision = revision,
                    modelConfigRef = null, createdAt = now, updatedAt = now,
                ),
            )
            db.meetingDao().touchMeeting(captureId, now)
        }
        scheduler.processQueue()
    }

    suspend fun setLanguage(captureId: String, language: SummaryLanguage) {
        ensureRow(captureId).let { dao.upsert(it.copy(language = language.name, updatedAt = clock())) }
    }

    /** Saves the person's changes; from now on only "Write again" replaces the summary. */
    suspend fun saveEdited(captureId: String, summary: MeetingSummary) = db.withTransaction {
        val now = clock()
        val row = ensureRow(captureId)
        dao.upsert(row.copy(summaryJson = SummaryCodec.encode(summary), edited = true, searchText = SummaryCodec.searchText(summary), updatedAt = now))
        db.meetingDao().touchMeeting(captureId, now)
    }

    suspend fun retryFailed() {
        if (jobs.retryFailed(JobKind.SUMMARIZE.name, clock()) > 0) scheduler.processQueue()
    }

    private suspend fun ensureRow(captureId: String): MeetingSummaryEntity = dao.get(captureId) ?: MeetingSummaryEntity(
        captureId = captureId, summaryJson = null, partsJson = "[]", partCount = 0, edited = false,
        language = SummaryLanguage.AS_SPOKEN.name, modelRef = null, promptVersion = SummaryContract.PROMPT_VERSION,
        transcriptVersion = null, searchText = "", slidesUri = null, slidesName = null, createdAt = clock(), updatedAt = clock(),
    ).also { dao.upsert(it) }

    /** True when the last [runPending] stopped early to let a quick note or the Assistant go first. */
    @Volatile var steppedAside = false
        private set

    /** Writes queued summaries until none are left or [isStopped]. Returns how many were finished. */
    suspend fun runPending(isStopped: () -> Boolean): Int = withContext(Dispatchers.IO) {
        steppedAside = false
        if (jobs.nextRunnable(JobKind.SUMMARIZE.name, clock(), processStartedAt) == null) return@withContext 0
        val session = try {
            providers.open()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The model is there but would not load: the summary says so, with Try again.
            claim()?.let { fail(it, if (e is OutOfMemoryError) "MEMORY" else "SUMMARY", retryable = true) }
            scheduleRetry()
            return@withContext 0
        } ?: return@withContext 0
        var done = 0
        session.use { s ->
            while (!isStopped()) {
                val job = claim() ?: break
                when (process(job, s.provider, isStopped)) {
                    Outcome.DONE -> done++
                    Outcome.SKIPPED -> Unit
                    Outcome.STOPPED -> break
                }
            }
        }
        scheduleRetry()
        done
    }

    private suspend fun scheduleRetry() {
        jobs.nextRetryAt(JobKind.SUMMARIZE.name)?.let { at -> scheduler.processQueue((at - clock()).coerceAtLeast(0)) }
    }

    private suspend fun claim(): JobEntity? = db.withTransaction {
        val now = clock()
        val job = jobs.nextRunnable(JobKind.SUMMARIZE.name, now, processStartedAt) ?: return@withTransaction null
        val claimed = job.copy(state = JobState.RUNNING.name, attempt = job.attempt + 1, leaseUntil = now + LEASE_MILLIS, updatedAt = now)
        jobs.updateJob(claimed)
        claimed
    }

    private enum class Outcome { DONE, SKIPPED, STOPPED }

    private suspend fun process(job: JobEntity, provider: LlmProvider, isStopped: () -> Boolean): Outcome {
        try {
            val captureId = job.captureId ?: return finish(job, JobState.FAILED_PERMANENT, "NO_CAPTURE").let { Outcome.SKIPPED }
            val capture = db.captureDao().capture(captureId)
            val meeting = db.meetingDao().get(captureId)
            if (capture == null || capture.deletedAt != null || capture.state == CaptureState.CANCELED.name || meeting == null) {
                return finish(job, JobState.CANCELED, null).let { Outcome.SKIPPED }
            }
            // A summary exists (perhaps edited): only "Write again" replaces it.
            if (dao.get(captureId)?.summaryJson != null) return finish(job, JobState.SUCCEEDED, "EXISTS").let { Outcome.SKIPPED }
            val transcript = db.modelDao().latestTranscript(captureId)
                // Asked for before the transcript exists: set aside; transcription queues a summary when it finishes.
                ?: return finish(job, JobState.CANCELED, "NO_TRANSCRIPT").let { Outcome.SKIPPED }
            val lines = TranscriptLines.parse(transcript.segmentsJson, transcript.text)
            val type = runCatching { MeetingType.valueOf(meeting.type) }.getOrDefault(MeetingType.OTHER)
            val row = ensureRow(captureId)
            val language = runCatching { SummaryLanguage.valueOf(row.language) }.getOrDefault(SummaryLanguage.AS_SPOKEN)
            // v1.2: lines carry speaker names when the meeting's speakers were found.
            val names = speakerNames(captureId).takeIf { lines.any { it.speaker != null } }.orEmpty()
            val parts = SummaryContract.parts(lines, partBudget, names)
            val done = if (row.transcriptVersion == transcript.version && row.partCount == parts.size) decodeParts(row.partsJson) else linkedMapOf()
            var current = row.copy(
                partCount = parts.size, transcriptVersion = transcript.version, partsJson = encodeParts(done), updatedAt = clock(),
                speakerNames = com.jyhklam.voi2tx.speakers.SpeakerNames.fingerprint(names),
            )
            dao.upsert(current)

            var first = true
            for (part in parts) {
                if (part.index in done) continue
                if (isStopped()) return requeue(job).let { Outcome.STOPPED }
                if (!first && (jobs.quickNoteWaiting(clock()) || jobs.noteToSortSince(job.updatedAt) || othersWaiting())) {
                    // A quick note or the Assistant is waiting: step aside after this part, carry on later.
                    steppedAside = true
                    requeue(job)
                    scheduler.processQueue()
                    return Outcome.STOPPED
                }
                if (cancelled(job)) return Outcome.SKIPPED
                first = false
                report(SummaryRun(captureId, part.index + 1, parts.size))
                done[part.index] = summarise(provider, type, language, part, parts.size, lines, names, isStopped)
                if (cancelled(job)) return Outcome.SKIPPED
                current = current.copy(partsJson = encodeParts(done), updatedAt = clock())
                dao.upsert(current)
                jobs.renewLease(job.id, clock() + LEASE_MILLIS, clock())
            }

            val results = parts.map { p -> done[p.index] ?: skipped(p) }
            val written = results.filter { it.skippedParts.isEmpty() }
            val overview = if (written.size > 1) {
                runCatching {
                    SummaryContract.parseOverview(provider.complete(SummaryContract.overviewPrompt(type, language, written.map { it.overview }), isStopped))
                }.getOrElse { e -> if (e is LlmCancelledException) throw e else null }
            } else {
                null
            }
            val summary = SummaryContract.merge(type, results, overview)
            if (cancelled(job)) return Outcome.SKIPPED
            db.withTransaction {
                val now = clock()
                dao.upsert(
                    current.copy(
                        summaryJson = SummaryCodec.encode(summary), searchText = SummaryCodec.searchText(summary), edited = false,
                        modelRef = provider.ref, promptVersion = SummaryContract.PROMPT_VERSION, updatedAt = now,
                    ),
                )
                db.meetingDao().touchMeeting(captureId, now)
                finish(job, JobState.SUCCEEDED, null)
            }
            com.jyhklam.voi2tx.diagnostics.Monitor.usage("summarised")
            return Outcome.DONE
        } catch (e: LlmCancelledException) {
            requeue(job)
            return Outcome.STOPPED
        } catch (e: kotlinx.coroutines.CancellationException) {
            requeue(job)
            throw e
        } catch (e: ProviderException) {
            fail(job, e.category, e.retryable)
            return Outcome.SKIPPED
        } catch (e: OutOfMemoryError) {
            fail(job, "MEMORY", retryable = true)
            return Outcome.SKIPPED
        } catch (e: Exception) {
            fail(job, "SUMMARY", retryable = true)
            return Outcome.SKIPPED
        } finally {
            report(null)
        }
    }

    /**
     * One part. Under the grammar a bad answer means it ran past the output limit, and greedy decoding
     * would give the same answer again, so a bad or too-long part is cut in two and each half
     * summarised; a half that still fails is skipped and named in the summary.
     */
    private suspend fun summarise(
        provider: LlmProvider, type: MeetingType, language: SummaryLanguage, part: SummaryPart, count: Int,
        lines: List<TranscriptLine>, names: Map<Int, String>, isStopped: () -> Boolean, split: Boolean = true,
    ): MeetingSummary {
        try {
            val prompt = SummaryContract.partPrompt(type, language, part, count, withSpeakers = names.isNotEmpty())
            return SummaryContract.parsePart(provider.complete(prompt, isStopped), type, part)
        } catch (_: SummaryInvalidException) {
            // Cut off or malformed: split below.
        } catch (e: ProviderException) {
            if (e.category != TOO_LONG) throw e
        }
        if (!split) return skipped(part)
        val inPart = lines.filter { it.startMillis >= part.fromMillis && it.startMillis <= part.toMillis }
        val halves = if (inPart.size >= 2) {
            listOf(inPart.take(inPart.size / 2), inPart.drop(inPart.size / 2)).flatMap { SummaryContract.parts(it, partBudget, names) }
        } else {
            SummaryContract.parts(inPart, (partBudget / 2).coerceAtLeast(1), names)
        }.map { it.copy(index = part.index) }
        val results = halves.map { h -> summarise(provider, type, language, h, count, lines, names, isStopped, split = false) }
        val written = results.filter { it.skippedParts.isEmpty() }
        return if (written.isEmpty()) skipped(part) else SummaryContract.merge(type, written, null)
    }

    /** Speaker names for the prompt: names, "Me" for the person, "Speaker N" for the rest. */
    private suspend fun speakerNames(captureId: String): Map<Int, String> {
        val speakers = db.speakerDao().speakers(captureId)
        if (speakers.isEmpty()) return emptyMap()
        val people = speakers.mapNotNull { it.personId }.distinct().mapNotNull { db.speakerDao().person(it) }
        return com.jyhklam.voi2tx.speakers.SpeakerNames.of(speakers, people, meAsMe = true) { "Speaker $it" }
    }

    private fun skipped(part: SummaryPart) = MeetingSummary("", emptyMap(), emptyList(), skippedParts = listOf(part.index + 1))

    private fun report(run: SummaryRun?) {
        progress.set(run)
        onProgress(run)
    }

    private suspend fun cancelled(job: JobEntity) = jobs.job(job.id)?.state == JobState.CANCELED.name

    private fun encodeParts(done: Map<Int, MeetingSummary>): String =
        JSONArray(done.map { (i, s) -> JSONObject().put("index", i).put("summary", SummaryCodec.toJson(s)) }).toString()

    private fun decodeParts(json: String): LinkedHashMap<Int, MeetingSummary> = runCatching {
        val a = JSONArray(json)
        val out = linkedMapOf<Int, MeetingSummary>()
        for (i in 0 until a.length()) a.getJSONObject(i).let { out[it.getInt("index")] = SummaryCodec.fromJson(it.getJSONObject("summary")) }
        out
    }.getOrDefault(linkedMapOf())

    private suspend fun requeue(job: JobEntity) {
        jobs.job(job.id)?.takeIf { it.state == JobState.RUNNING.name }?.let {
            jobs.updateJob(it.copy(state = JobState.READY.name, attempt = (it.attempt - 1).coerceAtLeast(0), leaseUntil = null, updatedAt = clock()))
        }
    }

    private suspend fun fail(job: JobEntity, category: String, retryable: Boolean) {
        val permanent = !retryable || job.attempt >= MAX_ATTEMPTS
        com.jyhklam.voi2tx.diagnostics.Monitor.log(
            if (permanent) com.jyhklam.voi2tx.diagnostics.LogLevel.ERROR else com.jyhklam.voi2tx.diagnostics.LogLevel.WARN,
            "ai", "summary_failed", mapOf("category" to category, "attempt" to job.attempt, "permanent" to permanent),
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
        private const val TOO_LONG = "LOCAL_TOO_LONG"
        private const val LEASE_MILLIS = 30L * 60 * 1000
        private const val RETRY_BASE_MILLIS = 60_000L
    }
}
