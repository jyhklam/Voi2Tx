package com.jyhklam.voi2tx.maintenance

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.AiProposalEntity
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.MediaAssetEntity
import com.jyhklam.voi2tx.data.db.TranscriptEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.EntryType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

/** T13: only eligible audio is removed; transcripts, photos and knowledge stay; status is visible. */
@RunWith(RobolectricTestRunner::class)
class RetentionTest {
    private lateinit var db: Voi2TxDatabase
    private lateinit var roots: StorageRoots
    private lateinit var knowledge: KnowledgeRepository
    private lateinit var retention: RetentionService
    private var now = T0
    private var days = 7
    private var aiOn = false
    private val inUse = mutableSetOf<String>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        roots = StorageRoots(Files.createTempDirectory("ret").toFile()).also { it.ensureCreated() }
        knowledge = KnowledgeRepository(db, clock = { now })
        retention = RetentionService(db, roots, { days }, { aiOn }, { it in inUse }, clock = { now })
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun processedAudioIsRemovedAfterTheDefaultPeriodAndEverythingElseStays() = runBlocking {
        val id = processedVoice("c1")
        val entry = knowledge.fileCapture(id, EntryType.NOTE, emptyList(), "Note", "hello world")
        val photo = photo(id)

        now = T0 + 6 * DAY
        assertEquals(0, retention.sweep().removed)
        assertTrue(audioFile(id).exists())

        now = T0 + 7 * DAY + 1
        val result = retention.sweep()
        assertEquals(1, result.removed)
        assertEquals(AUDIO_BYTES.toLong(), result.bytes)
        assertFalse(audioFile(id).exists())
        val asset = db.captureDao().assetsFor(id).first { it.kind == "AUDIO" }
        assertEquals("REMOVED", asset.status)
        assertEquals(now, asset.removedAt)
        assertEquals("pending/$id.aac", asset.path) // the original reference is kept
        // Transcript, entry and photo are untouched.
        assertEquals("hello world", db.modelDao().originalTranscript(id)?.text)
        assertNotNull(db.knowledgeDao().entry(entry))
        assertTrue(photo.exists())
        assertEquals(1, db.captureDao().assetsFor(id).count { it.kind == "PHOTO" && it.removedAt == null })
        // The capture shows that its audio was removed.
        val capture = db.captureDao().observeCapture(id).first()!!
        assertNull(capture.audioPath)
        assertEquals(now, capture.audioRemovedAt)
        assertTrue(retention.decisionFor(id) is AudioDecision.Removed)
    }

    @Test
    fun protectedPendingFailedReviewAndInUseAudioIsKept() = runBlocking {
        val protected = processedVoice("protected")
        retention.setProtected(protected, true)
        val pending = voice("pending", captureState = "QUEUED", jobState = "WAITING", transcript = false)
        val failed = voice("failed", captureState = "FAILED_PERMANENT", jobState = "FAILED_PERMANENT", transcript = false)
        val review = processedVoice("review", captureState = "REVIEW_REQUIRED")
        val proposal = processedVoice("proposal")
        db.aiDao().insertProposal(AiProposalEntity("p1", proposal, 1, "{}", "PENDING", "test", "v1", "NEEDS_REVIEW", T0, T0))
        val playing = processedVoice("playing")
        inUse += playing
        val retryable = processedVoice("retryable", extraJob = "FAILED_RETRYABLE")

        now = T0 + 365 * DAY
        assertEquals(0, retention.sweep().removed)
        listOf(protected, pending, failed, review, proposal, playing, retryable).forEach { assertTrue(it, audioFile(it).exists()) }
        assertEquals(AudioDecision.Protected, retention.decisionFor(protected))
        assertEquals(AudioDecision.Processing, retention.decisionFor(pending))
        assertEquals(AudioDecision.NeedsAttention, retention.decisionFor(failed))
        assertEquals(AudioDecision.NeedsAttention, retention.decisionFor(review))
        assertEquals(AudioDecision.NeedsAttention, retention.decisionFor(proposal))
        assertEquals(AudioDecision.InUse, retention.decisionFor(playing))
        assertEquals(AudioDecision.NeedsAttention, retention.decisionFor(retryable))

        // Once no longer protected or in use, the same recordings follow the normal rule.
        retention.setProtected(protected, false)
        inUse.clear()
        assertEquals(2, retention.sweep().removed)
    }

    @Test
    fun queuedAiSortingKeepsAudioOnlyWhileAiIsOn() = runBlocking {
        val id = processedVoice("c1", extraJob = "WAITING")
        now = T0 + 30 * DAY
        aiOn = true
        assertEquals(0, retention.sweep().removed)
        assertEquals(AudioDecision.Processing, retention.decisionFor(id))
        aiOn = false
        assertEquals(1, retention.sweep().removed)
    }

    @Test
    fun theLongestTopicSettingWins() = runBlocking {
        val short = knowledge.createTopic("Short")
        val long = knowledge.createTopic("Long")
        val forever = knowledge.createTopic("Forever")
        knowledge.setTopicRetention(short, 1)
        knowledge.setTopicRetention(long, 30)
        knowledge.setTopicRetention(forever, RetentionChoices.FOREVER)

        val inShort = processedVoice("a")
        knowledge.fileCapture(inShort, EntryType.NOTE, listOf(short), "a", "a")
        val inBoth = processedVoice("b")
        knowledge.fileCapture(inBoth, EntryType.NOTE, listOf(short, long), "b", "b")
        val kept = processedVoice("c")
        knowledge.fileCapture(kept, EntryType.NOTE, listOf(short, forever), "c", "c")
        val noTopic = processedVoice("d")

        now = T0 + 2 * DAY
        retention.sweep()
        assertFalse(audioFile(inShort).exists()) // 1 day, shorter than the 7-day default
        assertTrue(audioFile(noTopic).exists())
        assertEquals(AudioDecision.Expires(T0 + 30 * DAY), retention.decisionFor(inBoth))
        assertEquals(AudioDecision.Protected, retention.decisionFor(kept))

        now = T0 + 31 * DAY
        retention.sweep()
        assertFalse(audioFile(inBoth).exists())
        assertFalse(audioFile(noTopic).exists())
        assertTrue(audioFile(kept).exists())

        // Topic changes are recorded and undoable like any other change.
        knowledge.setTopicRetention(forever, 5)
        assertTrue(knowledge.undo(knowledge.lastActivityId!!))
        assertEquals(RetentionChoices.FOREVER, db.knowledgeDao().topic(forever)?.retainedAudioDays)
    }

    @Test
    fun immediateAndForeverDefaults() = runBlocking {
        days = 0
        val now0 = processedVoice("now")
        retention.sweep()
        assertFalse(audioFile(now0).exists())

        days = RetentionChoices.FOREVER
        val kept = processedVoice("kept")
        now = T0 + 3650 * DAY
        retention.sweep()
        assertTrue(audioFile(kept).exists())
    }

    @Test
    fun manualPurgeShowsAPreviewAndRemovesOnlyEligibleAudio() = runBlocking {
        val a = processedVoice("a")
        val b = processedVoice("b")
        val pending = voice("p", captureState = "QUEUED", jobState = "WAITING", transcript = false)
        now = T0 + DAY // not yet due

        val preview = retention.purgeable()
        assertEquals(setOf(a, b), preview.map { it.row.captureId }.toSet())
        assertEquals(2L * AUDIO_BYTES, preview.sumOf { it.row.bytes })

        // A recording that became ineligible after the preview is not removed.
        retention.setProtected(b, true)
        val result = retention.purge(preview.map { it.row.assetId } + db.captureDao().assetsFor(pending).map { it.id })
        assertEquals(1, result.removed)
        assertFalse(audioFile(a).exists())
        assertTrue(audioFile(b).exists())
        assertTrue(audioFile(pending).exists())
    }

    @Test
    fun aFileLeftBehindByACrashIsCleanedUp() = runBlocking {
        val id = processedVoice("c1")
        // As if the app died after marking the recording removed but before deleting the file.
        db.maintenanceDao().markRemoved(db.captureDao().assetsFor(id).single().id, now)
        assertTrue(audioFile(id).exists())
        retention.sweep()
        assertFalse(audioFile(id).exists())
    }

    private suspend fun processedVoice(id: String, captureState: String = "SAVED", extraJob: String? = null): String {
        voice(id, captureState, "SUCCEEDED", transcript = true)
        if (extraJob != null) {
            db.captureDao().insertJob(job(id, "EXTRACT", extraJob))
        }
        return id
    }

    private suspend fun voice(id: String, captureState: String, jobState: String, transcript: Boolean): String {
        db.captureDao().insertCapture(
            CaptureEntity(id, "VOICE", captureState, T0 - 1000, "UTC", "en", null, null, null, 1000, false, T0 - 1000, 1, null),
        )
        val path = "pending/$id.aac"
        roots.resolve(StorageRoot.RECORDINGS, path).apply { parentFile?.mkdirs(); writeBytes(ByteArray(AUDIO_BYTES)) }
        db.captureDao().insertAsset(
            MediaAssetEntity("a-$id", id, "AUDIO", StorageRoot.RECORDINGS.name, path, "audio/aac", AUDIO_BYTES.toLong(), 1000, "PENDING", false, null, null, null),
        )
        db.captureDao().insertJob(job(id, "TRANSCRIBE", jobState))
        if (transcript) {
            db.modelDao().insertTranscript(TranscriptEntity("t-$id", id, 1, "hello world", "en", null, "ORIGINAL", "whisper", "m", "1", T0))
        }
        return id
    }

    private fun job(captureId: String, kind: String, state: String) = JobEntity(
        id = "$kind-$captureId", captureId = captureId, kind = kind, idempotencyKey = "$kind:$captureId", state = state, attempt = 1,
        leaseUntil = null, nextAttemptAt = null, errorCategory = null, inputRevision = 1, modelConfigRef = null, createdAt = T0, updatedAt = T0,
    )

    private suspend fun photo(captureId: String): File {
        val path = "photos/camera/$captureId.jpg"
        val file = roots.resolve(StorageRoot.ATTACHMENTS, path).apply { parentFile?.mkdirs(); writeBytes(ByteArray(10)) }
        db.captureDao().insertAsset(
            MediaAssetEntity("ph-$captureId", captureId, "PHOTO", StorageRoot.ATTACHMENTS.name, path, "image/jpeg", 10, null, "KEPT", false, null, null, null),
        )
        return file
    }

    private fun audioFile(id: String) = roots.resolve(StorageRoot.RECORDINGS, "pending/$id.aac")

    private companion object {
        const val T0 = 1_750_000_000_000L
        const val DAY = RetentionService.DAY_MILLIS
        const val AUDIO_BYTES = 4096
    }
}
