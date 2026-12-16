package com.jyhklam.voi2tx.ai

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.ReminderInPastException
import com.jyhklam.voi2tx.data.TaskRepository
import com.jyhklam.voi2tx.data.TopicNameTakenException
import com.jyhklam.voi2tx.data.db.AiProposalEntity
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.AssociationOrigin
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.Due
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.PrivacyPolicy
import com.jyhklam.voi2tx.models.ModelWorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID

/** A provider ready for one run; closing it frees a loaded local model. */
class ProviderSession(val provider: LlmProvider, private val onClose: () -> Unit = {}) : Closeable {
    override fun close() = onClose()
}

/** Opens the provider the person chose, or returns null when AI sorting is off or not set up. */
fun interface ProviderFactory {
    suspend fun open(): ProviderSession?
}

/** A suggestion waiting in the Inbox. */
data class PendingProposal(
    val id: String,
    val captureId: String,
    val extraction: Extraction,
    val reason: String?,
    val providerRef: String,
)

class ProposalGoneException : IllegalStateException("This suggestion was already handled")

/**
 * Sorts saved captures with the chosen AI (AI spec §4). The capture is always saved first and
 * never changed; the model's answer is validated, then applied only when it is clearly safe
 * (existing topics, named in the text or chosen by recording inside the topic, nothing uncertain).
 * Anything else waits in the Inbox as a suggestion. Remote providers never see topics, or captures
 * made in topics, whose privacy setting forbids it.
 */
class ExtractionService(
    private val db: Voi2TxDatabase,
    private val knowledge: KnowledgeRepository,
    private val tasks: TaskRepository,
    private val providers: ProviderFactory,
    private val scheduler: ModelWorkScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val jobs = db.processingDao()
    private val ai = db.aiDao()
    private val kdao = db.knowledgeDao()

    fun observePending(): Flow<List<PendingProposal>> = ai.observePending().map { rows ->
        rows.mapNotNull { r ->
            runCatching { PendingProposal(r.id, r.captureId, ProposalCodec.decode(r.payloadJson), r.reviewReason, r.providerRef) }.getOrNull()
        }
    }

    /** Puts failed AI jobs back in the queue. */
    suspend fun retryFailed() {
        if (jobs.retryFailed(JobKind.EXTRACT.name, clock()) > 0) scheduler.processQueue()
    }

    /**
     * Sorts queued captures until none are left or [isStopped] turns true. With AI off, or no
     * model or provider set up, jobs stay queued untouched. Returns how many were sorted.
     */
    suspend fun runPending(isStopped: () -> Boolean): Int = withContext(Dispatchers.IO) {
        if (jobs.nextRunnable(JobKind.EXTRACT.name, clock()) == null) return@withContext 0
        val session = runCatching { providers.open() }.getOrNull() ?: return@withContext 0
        var done = 0
        session.use { s ->
            while (!isStopped()) {
                val job = claim() ?: break
                when (process(job, s.provider, isStopped)) {
                    Outcome.SORTED -> done++
                    Outcome.SKIPPED -> Unit
                    // Stopped mid-answer: the job is back in the queue for the next run.
                    Outcome.STOPPED -> break
                }
            }
        }
        jobs.nextRetryAt(JobKind.EXTRACT.name)?.let { at -> scheduler.processQueue((at - clock()).coerceAtLeast(0)) }
        done
    }

    private suspend fun claim(): JobEntity? = db.withTransaction {
        val now = clock()
        val job = jobs.nextRunnable(JobKind.EXTRACT.name, now) ?: return@withTransaction null
        val claimed = job.copy(state = JobState.RUNNING.name, attempt = job.attempt + 1, leaseUntil = now + LEASE_MILLIS, updatedAt = now)
        jobs.updateJob(claimed)
        claimed
    }

    private enum class Outcome { SORTED, SKIPPED, STOPPED }

    private suspend fun process(job: JobEntity, provider: LlmProvider, isStopped: () -> Boolean): Outcome {
        val captureId = job.captureId ?: return finish(job, JobState.FAILED_PERMANENT, "NO_CAPTURE").let { Outcome.SKIPPED }
        val capture = db.captureDao().capture(captureId)
        if (capture == null || capture.deletedAt != null || capture.state == CaptureState.CANCELED.name) {
            finish(job, JobState.CANCELED, null)
            return Outcome.SKIPPED
        }
        val text = (capture.sourceText ?: db.modelDao().latestTranscript(captureId)?.text).orEmpty().trim()
        if (text.isEmpty()) return finish(job, JobState.SUCCEEDED, "EMPTY").let { Outcome.SKIPPED }
        if (ai.proposalFor(captureId, job.inputRevision) != null) return finish(job, JobState.SUCCEEDED, null).let { Outcome.SKIPPED }

        val existing = kdao.entriesForCapture(captureId).filter { it.deletedAt == null }
        // Filed by hand already, or sorted before: the person's choice stands.
        if (existing.any { it.extractionKey == null || it.extractionKey.startsWith("extract:") }) {
            return finish(job, JobState.SUCCEEDED, "ALREADY_FILED").let { Outcome.SKIPPED }
        }
        val contextEntry = existing.firstOrNull { it.extractionKey == "context:$captureId" }
        if (contextEntry?.type == EntryType.TASK.name) return finish(job, JobState.SUCCEEDED, "ALREADY_FILED").let { Outcome.SKIPPED }

        val contextTopicIds = contextTopics(capture)
        val topics = kdao.liveTopics()
        val policies = topics.associate { it.id to it.policy() }
        if (!provider.allows(contextTopicIds.mapNotNull { policies[it] })) {
            // Recorded inside a topic that must not leave the phone (or this server): nothing is sent.
            return finish(job, JobState.SUCCEEDED, "PRIVACY").let { Outcome.SKIPPED }
        }

        val req = buildRequest(capture, text, topics.filter { provider.allows(listOf(it.policy())) }, contextTopicIds.firstOrNull())
        val extraction = try {
            com.jyhklam.voi2tx.diagnostics.Monitor.timed("ai", "extract", mapOf("provider" to provider.kind)) { ExtractionContract.parse(provider.extract(req, isStopped), req) }
        } catch (e: LlmCancelledException) {
            requeue(job)
            return Outcome.STOPPED
        } catch (e: kotlinx.coroutines.CancellationException) {
            requeue(job)
            throw e
        } catch (e: ProviderException) {
            fail(job, e.category, e.retryable)
            return Outcome.SKIPPED
        } catch (e: ExtractionInvalidException) {
            fail(job, "INVALID", retryable = true)
            return Outcome.SKIPPED
        } catch (e: OutOfMemoryError) {
            fail(job, "MEMORY", retryable = true)
            return Outcome.SKIPPED
        }

        // Inside a topic the capture is already filed: only tasks found in it are added.
        val proposal = if (contextEntry != null) {
            extraction.copy(entries = extraction.entries.filter { it.type == EntryType.TASK }.map { it.copy(topicIds = it.topicIds.ifEmpty { contextTopicIds }) })
        } else {
            extraction
        }
        if (proposal.entries.isEmpty()) return finish(job, JobState.SUCCEEDED, null).let { Outcome.SKIPPED }

        val reason = reviewReason(proposal, text, req, contextTopicIds)
        val now = clock()
        val row = AiProposalEntity(
            id = UUID.randomUUID().toString(), captureId = captureId, inputRevision = job.inputRevision,
            payloadJson = ProposalCodec.encode(proposal), status = if (reason == null) APPLIED else PENDING,
            providerRef = provider.ref, promptVersion = ExtractionContract.PROMPT_VERSION, reviewReason = reason,
            createdAt = now, updatedAt = now,
        )
        if (reason == null) {
            apply(captureId, proposal)
            ai.insertProposal(row)
            jobs.setCaptureState(captureId, CaptureState.READY.name)
        } else {
            ai.insertProposal(row)
            jobs.setCaptureState(captureId, CaptureState.REVIEW_REQUIRED.name)
        }
        jobs.updateJob(job.copy(state = JobState.SUCCEEDED.name, leaseUntil = null, errorCategory = null, modelConfigRef = provider.ref, updatedAt = clock()))
        return Outcome.SORTED
    }

    // ---------- Review ----------

    /** Applies a suggestion as it is, or with the person's [edited] version. */
    suspend fun accept(proposalId: String, edited: Extraction? = null) {
        val row = ai.proposal(proposalId)?.takeIf { it.status == PENDING } ?: throw ProposalGoneException()
        val extraction = edited ?: ProposalCodec.decode(row.payloadJson)
        apply(row.captureId, extraction)
        ai.updateProposal(row.copy(status = ACCEPTED, updatedAt = clock()))
        jobs.setCaptureState(row.captureId, CaptureState.READY.name)
    }

    /** Drops a suggestion; the capture stays in the Inbox to be filed by hand. */
    suspend fun dismiss(proposalId: String) {
        val row = ai.proposal(proposalId)?.takeIf { it.status == PENDING } ?: return
        ai.updateProposal(row.copy(status = DISMISSED, updatedAt = clock()))
        jobs.setCaptureState(row.captureId, CaptureState.SAVED.name)
    }

    /** Creates the entries and tasks. Idempotent per capture and entry index, so a repeat adds nothing. */
    private suspend fun apply(captureId: String, extraction: Extraction) {
        extraction.entries.forEachIndexed { i, e ->
            val key = "extract:$captureId:$i"
            val topicIds = (e.topicIds + listOfNotNull(e.newTopic?.let { topicNamed(it) }))
                .distinct().filter { id -> kdao.topic(id)?.let { it.deletedAt == null && it.status != "MERGED" } == true }
            val title = e.title.ifBlank { e.content.lineSequence().first().take(KnowledgeRepository.MAX_TITLE) }
            if (e.type == EntryType.TASK) {
                val due = e.due?.let { Due(it.date, it.time) }
                val notes = if (e.content == title) "" else e.content
                // A reminder only when the person asked for one and said when.
                val at = if (e.remind && e.due?.time != null) listOf(LocalDateTime.of(e.due.date, e.due.time)) else emptyList()
                try {
                    tasks.createTask(title, notes, topicIds, due = due, reminderTimes = at, captureId = captureId, extractionKey = key, origin = AssociationOrigin.AI)
                } catch (_: ReminderInPastException) {
                    tasks.createTask(title, notes, topicIds, due = due, captureId = captureId, extractionKey = key, origin = AssociationOrigin.AI)
                }
            } else {
                knowledge.createEntry(e.type, e.content, topicIds, title = title, captureId = captureId, origin = AssociationOrigin.AI, extractionKey = key)
            }
        }
    }

    /** The topic called [title], created if it does not exist yet. */
    private suspend fun topicNamed(title: String): String {
        val normalised = title.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        kdao.liveTopics().firstOrNull { it.normalisedTitle == normalised }?.let { return it.id }
        return try {
            knowledge.createTopic(title)
        } catch (_: TopicNameTakenException) {
            kdao.liveTopics().first { it.normalisedTitle == normalised }.id
        }
    }

    // ---------- Request and decision ----------

    private suspend fun contextTopics(capture: CaptureEntity): List<String> = when {
        capture.selectedEntryId != null -> kdao.linksForEntry(capture.selectedEntryId).map { it.topicId }
        capture.selectedTopicId != null -> listOf(capture.selectedTopicId)
        else -> emptyList()
    }

    private suspend fun buildRequest(
        capture: CaptureEntity,
        text: String,
        allowed: List<com.jyhklam.voi2tx.data.db.TopicEntity>,
        selectedTopicId: String?,
    ): ExtractionRequest {
        val aliases = kdao.allAliases().groupBy({ it.topicId }, { it.alias })
        val lower = text.lowercase(Locale.ROOT)
        // Most relevant first: the topic recorded in, topics named in the text, then recent ones.
        val ranked = allowed.sortedWith(
            compareByDescending<com.jyhklam.voi2tx.data.db.TopicEntity> { it.id == selectedTopicId }
                .thenByDescending { t -> mentions(lower, t.title, aliases[t.id].orEmpty()) }
                .thenByDescending { it.updatedAt },
        ).take(ExtractionContract.MAX_CANDIDATES)
        val candidates = ranked.mapIndexed { i, t -> TopicCandidate("t${i + 1}", t.id, t.title, aliases[t.id].orEmpty().take(5)) }
        val zone = runCatching { ZoneId.of(capture.zone) }.getOrDefault(ZoneId.systemDefault())
        return ExtractionRequest(
            captureText = text.take(ExtractionContract.MAX_CONTENT * 2),
            candidates = candidates,
            selectedHandle = candidates.firstOrNull { it.topicId == selectedTopicId }?.handle,
            // "Tomorrow" means the day after the capture was made, not after it was processed.
            now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(capture.capturedAt), zone),
        )
    }

    /** Null when the proposal is safe to apply without asking; otherwise why it needs review. */
    private fun reviewReason(p: Extraction, text: String, req: ExtractionRequest, contextTopicIds: List<String>): String? {
        if (p.questions.isNotEmpty()) return "QUESTIONS"
        if (p.entries.any { it.needsReview }) return "NEEDS_REVIEW"
        if (p.entries.any { it.newTopic != null }) return "NEW_TOPIC"
        if (p.entries.any { it.topicIds.isEmpty() }) return "NO_TOPIC"
        val lower = text.lowercase(Locale.ROOT)
        val byId = req.candidates.associateBy { it.topicId }
        val grounded = p.entries.all { e ->
            e.topicIds.all { id -> id in contextTopicIds || byId[id]?.let { mentions(lower, it.title, it.aliases) } == true }
        }
        if (!grounded) return "UNCERTAIN_TOPIC"
        // A date in the past for a new task is more likely a misheard date than a real one.
        val today = req.now.toLocalDate()
        if (p.entries.any { it.type == EntryType.TASK && it.due != null && it.due.date.isBefore(today) }) return "PAST_DATE"
        return null
    }

    private fun LlmProvider.allows(policies: List<PrivacyPolicy>): Boolean = policies.all { mayReceive(it) }

    private fun com.jyhklam.voi2tx.data.db.TopicEntity.policy() =
        runCatching { PrivacyPolicy.valueOf(privacyPolicy) }.getOrDefault(PrivacyPolicy.PRIVATE)

    private suspend fun requeue(job: JobEntity) {
        jobs.job(job.id)?.let { jobs.updateJob(it.copy(state = JobState.READY.name, attempt = (it.attempt - 1).coerceAtLeast(0), leaseUntil = null, updatedAt = clock())) }
    }

    private suspend fun fail(job: JobEntity, category: String, retryable: Boolean) {
        val permanent = !retryable || job.attempt >= MAX_ATTEMPTS
        com.jyhklam.voi2tx.diagnostics.Monitor.log(if (permanent) com.jyhklam.voi2tx.diagnostics.LogLevel.ERROR else com.jyhklam.voi2tx.diagnostics.LogLevel.WARN, "ai", "extract_failed", mapOf("category" to category, "attempt" to job.attempt, "permanent" to permanent))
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
        const val PENDING = "PENDING"
        const val APPLIED = "APPLIED"
        const val ACCEPTED = "ACCEPTED"
        const val DISMISSED = "DISMISSED"
        const val MAX_ATTEMPTS = 3
        private const val LEASE_MILLIS = 15L * 60 * 1000
        private const val RETRY_BASE_MILLIS = 60_000L

        /** True if the text names the topic or one of its aliases (whole words for Latin script). */
        fun mentions(lowerText: String, title: String, aliases: List<String>): Boolean = (listOf(title) + aliases).any { name ->
            val n = name.trim().lowercase(Locale.ROOT)
            when {
                n.length < 2 -> false
                n.all { it.code < 0x2E80 } -> Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(n) + "(?![\\p{L}\\p{N}])").containsMatchIn(lowerText)
                else -> n in lowerText // Chinese and Japanese have no spaces between words.
            }
        }
    }
}

/** Stores a validated proposal (real topic IDs, never handles) as JSON. */
object ProposalCodec {
    fun encode(x: Extraction): String = JSONObject()
        .put(
            "entries",
            JSONArray(
                x.entries.map { e ->
                    JSONObject().put("type", e.type.name).put("title", e.title).put("content", e.content)
                        .put("topicIds", JSONArray(e.topicIds)).put("newTopic", e.newTopic ?: JSONObject.NULL)
                        .put("dueDate", e.due?.date?.toString() ?: JSONObject.NULL)
                        .put("dueTime", e.due?.time?.toString() ?: JSONObject.NULL)
                        .put("remind", e.remind).put("needsReview", e.needsReview)
                },
            ),
        )
        .put("questions", JSONArray(x.questions))
        .toString()

    fun decode(s: String): Extraction {
        val o = JSONObject(s)
        val entries = o.getJSONArray("entries")
        val questions = o.optJSONArray("questions") ?: JSONArray()
        return Extraction(
            (0 until entries.length()).map { i ->
                val e = entries.getJSONObject(i)
                val ids = e.getJSONArray("topicIds")
                ProposedEntry(
                    type = EntryType.valueOf(e.getString("type")),
                    title = e.getString("title"),
                    content = e.getString("content"),
                    topicIds = (0 until ids.length()).map { ids.getString(it) },
                    newTopic = if (e.isNull("newTopic")) null else e.getString("newTopic"),
                    due = if (e.isNull("dueDate")) null else ProposedDue(LocalDate.parse(e.getString("dueDate")), if (e.isNull("dueTime")) null else LocalTime.parse(e.getString("dueTime"))),
                    remind = e.getBoolean("remind"),
                    needsReview = e.getBoolean("needsReview"),
                )
            },
            (0 until questions.length()).map { questions.getString(it) },
        )
    }
}
