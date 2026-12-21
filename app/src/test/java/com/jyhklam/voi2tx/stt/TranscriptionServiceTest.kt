package com.jyhklam.voi2tx.stt

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.models.DownloadOutcome
import com.jyhklam.voi2tx.models.FakeDecoder
import com.jyhklam.voi2tx.models.FakeEngine
import com.jyhklam.voi2tx.models.FakeHttp
import com.jyhklam.voi2tx.models.FakeScheduler
import com.jyhklam.voi2tx.models.ModelDownloader
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.fakeModelBytes
import com.jyhklam.voi2tx.models.testCatalogModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import com.jyhklam.voi2tx.data.StorageRoot
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files

/** T04/T05: queued recordings are transcribed once, originals kept, failures retried, nothing lost. */
@RunWith(RobolectricTestRunner::class)
class TranscriptionServiceTest {
    private lateinit var db: Voi2TxDatabase
    private lateinit var storage: StorageRoots
    private lateinit var captures: CaptureRepository
    private lateinit var knowledge: KnowledgeRepository
    private lateinit var models: ModelRepository
    private lateinit var stt: TranscriptionService
    private val engine = FakeEngine()
    private val decoder = FakeDecoder(seconds = 2)
    private val scheduler = FakeScheduler()
    private var now = 1_000_000L
    private var language: String? = null
    private val modelBytes = fakeModelBytes(1_200_000)
    private val catalog = listOf(testCatalogModel("tiny", modelBytes))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        storage = StorageRoots(Files.createTempDirectory("stt").toFile()).also { it.ensureCreated() }
        knowledge = KnowledgeRepository(db, clock = { now })
        captures = CaptureRepository(db.captureDao(), storage, clock = { now }, onSaved = { id, type -> knowledge.fileContextCapture(id, type ?: EntryType.NOTE) })
        val http = FakeHttp(mapOf(catalog[0].file.trustedDownloadUri to modelBytes))
        models = ModelRepository(db, storage, engine, ModelDownloader(http), scheduler, clock = { now }, freeBytes = { Long.MAX_VALUE }, catalog = catalog)
        stt = TranscriptionService(db, storage, models, engine, decoder, knowledge, scheduler, language = { language }, clock = { now })
    }

    @After
    fun tearDown() = db.close()

    private suspend fun record(topicId: String? = null): String {
        val (id, file) = captures.beginVoiceCapture(topicId)
        file.writeBytes(ByteArray(4_000) { 1 })
        captures.finishVoiceCapture(id, durationMillis = 2_000)
        return id
    }

    private suspend fun recordMeeting(): String {
        val (id, file) = captures.beginVoiceCapture(meeting = com.jyhklam.voi2tx.data.NewMeeting(com.jyhklam.voi2tx.domain.MeetingType.MEETING, null))
        file.writeBytes(ByteArray(4_000) { 1 })
        captures.finishVoiceCapture(id, durationMillis = 2_000)
        return id
    }

    @Test
    fun aTranscribedMeetingIsNotSortedByTheAi() = runBlocking {
        installModel()
        val meeting = recordMeeting()
        val note = record()
        stt.runPending({ false })
        assertEquals(JobState.SUCCEEDED.name, job(meeting, JobKind.TRANSCRIBE).state)
        assertTrue(db.captureDao().jobsFor(meeting).none { it.kind == JobKind.EXTRACT.name })
        assertEquals(JobState.WAITING.name, job(note, JobKind.EXTRACT).state)
    }

    @Test
    fun aTranscribedMeetingIsQueuedForASummary() = runBlocking {
        installModel()
        val meeting = recordMeeting()
        val note = record()
        stt.runPending({ false })
        assertEquals(JobState.WAITING.name, job(meeting, JobKind.SUMMARIZE).state)
        assertTrue(db.captureDao().jobsFor(note).none { it.kind == JobKind.SUMMARIZE.name })
    }

    @Test
    fun aSummaryAskedForTooEarlyIsQueuedAgainOnceTranscribed() = runBlocking {
        installModel()
        val meeting = recordMeeting()
        // "Write summary" was tapped before the transcript existed: that job was set aside.
        db.captureDao().insertJob(
            com.jyhklam.voi2tx.data.db.JobEntity("early", meeting, JobKind.SUMMARIZE.name, "summarize:$meeting:r1", JobState.CANCELED.name, 1, null, null, "NO_TRANSCRIPT", 1, null, 1, 1),
        )
        stt.runPending({ false })
        val summaries = db.captureDao().jobsFor(meeting).filter { it.kind == JobKind.SUMMARIZE.name }
        assertEquals(listOf(JobState.CANCELED.name, JobState.WAITING.name), summaries.sortedBy { it.inputRevision }.map { it.state })
    }

    @Test
    fun aLongMeetingKeepsMoreThanAQuickNote() = runBlocking {
        installModel()
        engine.text = "a".repeat(150_000)
        val meeting = recordMeeting()
        val note = record()
        stt.runPending({ false })
        assertEquals(150_000, stt.observeTranscripts(meeting).first().single().text.length)
        assertEquals(TranscriptionService.MAX_TEXT, stt.observeTranscripts(note).first().single().text.length)
    }

    /**
     * Decodes 8,000-byte files (meetings here) as 3 pieces and others as 1, and logs every piece the
     * model is given as "<file>#<piece>". [afterPiece] runs after each piece the model transcribed.
     */
    private inner class PieceLog : AudioDecoder {
        val log = mutableListOf<String>()
        var afterPiece: (String) -> Unit = {}
        override fun decode(file: File, chunkSeconds: Int, onChunk: (FloatArray) -> Unit) {
            val pieces = if (file.length() == 8_000L) 3 else 1
            repeat(pieces) { i ->
                val before = engine.languages.size
                onChunk(FloatArray(16_000))
                if (engine.languages.size > before) {
                    val name = "${file.nameWithoutExtension}#$i"
                    log += name
                    afterPiece(name)
                }
            }
        }
    }

    private suspend fun recordLongMeeting(): String {
        val (id, file) = captures.beginVoiceCapture(meeting = com.jyhklam.voi2tx.data.NewMeeting(com.jyhklam.voi2tx.domain.MeetingType.MEETING, null))
        file.writeBytes(ByteArray(8_000) { 1 })
        captures.finishVoiceCapture(id, durationMillis = 900_000)
        return id
    }

    @Test
    fun aQuickNoteIsTranscribedBeforeAnOlderMeeting() = runBlocking {
        installModel()
        val pieces = PieceLog()
        val service = TranscriptionService(db, storage, models, engine, pieces, knowledge, scheduler, language = { language }, clock = { now })
        val meeting = recordLongMeeting()
        now += 1_000
        val note = record()
        service.runPending({ false })
        assertEquals(listOf("$note#0", "$meeting#0", "$meeting#1", "$meeting#2"), pieces.log)
    }

    @Test
    fun aRunningMeetingYieldsToANewQuickNoteAndThenContinues() = runBlocking {
        installModel()
        val pieces = PieceLog()
        val service = TranscriptionService(db, storage, models, engine, pieces, knowledge, scheduler, language = { language }, clock = { now })
        val meeting = recordLongMeeting()
        var note = ""
        pieces.afterPiece = { if (it == "$meeting#0") note = runBlocking { now += 1_000; record() } }
        service.runPending({ false })
        assertEquals(listOf("$meeting#0", "$note#0", "$meeting#1", "$meeting#2"), pieces.log)
        val j = job(meeting, JobKind.TRANSCRIBE)
        assertEquals(JobState.SUCCEEDED.name, j.state)
        assertEquals(1, j.attempt)
        assertEquals("hello world hello world hello world", service.observeTranscripts(meeting).first().single().text)
    }

    @Test
    fun aQuickNoteDoesNotInterruptAnotherQuickNote() = runBlocking {
        installModel()
        val pieces = PieceLog()
        val service = TranscriptionService(db, storage, models, engine, pieces, knowledge, scheduler, language = { language }, clock = { now })
        val (first, file) = captures.beginVoiceCapture()
        file.writeBytes(ByteArray(8_000) { 1 })
        captures.finishVoiceCapture(first, durationMillis = 900_000)
        var second = ""
        pieces.afterPiece = { if (it == "$first#0") second = runBlocking { now += 1_000; record() } }
        service.runPending({ false })
        assertEquals(listOf("$first#0", "$first#1", "$first#2", "$second#0"), pieces.log)
    }

    @Test
    fun aWaitingMeetingShowsItsSavedProgressAndCanBeDeletedAndUndone() = runBlocking {
        installModel()
        val pieces = PieceLog()
        val service = TranscriptionService(db, storage, models, engine, pieces, knowledge, scheduler, language = { language }, clock = { now })
        val noAlarms = object : com.jyhklam.voi2tx.data.ReminderScheduler {
            override fun schedule(reminderId: String, version: Int, atMillis: Long) = Unit
            override fun cancel(reminderId: String) = Unit
        }
        val tasks = com.jyhklam.voi2tx.data.TaskRepository(db, knowledge, noAlarms, clock = { now })
        val deletion = com.jyhklam.voi2tx.data.CaptureDeletion(
            db, storage, knowledge, tasks, scheduler, requestStop = service::requestStop, clearStop = service::clearStopRequest,
            clock = { now }, later = { _, _ -> },
        )
        val meeting = recordLongMeeting()
        var noteRecorded = false
        pieces.afterPiece = { if (it == "$meeting#0") runBlocking { now += 1_000; record(); noteRecorded = true } }
        // Stop as soon as the meeting has stepped aside for the note, leaving it waiting.
        service.runPending({ noteRecorded && runBlocking { job(meeting, JobKind.TRANSCRIBE).state } == JobState.READY.name })
        assertEquals(JobState.READY.name, job(meeting, JobKind.TRANSCRIBE).state)
        assertEquals(13, service.savedPercent(meeting, 900_000)) // one two-minute piece of fifteen minutes
        assertNull(service.savedPercent(meeting, null))
        val d = deletion.delete(meeting, alsoLinked = false)
        assertEquals(JobState.CANCELED.name, job(meeting, JobKind.TRANSCRIBE).state)
        deletion.undo(d)
        assertEquals(JobState.READY.name, job(meeting, JobKind.TRANSCRIBE).state)
        assertTrue(File(storage.dir(StorageRoot.DOWNLOADS), "staging/transcription/$meeting.json").isFile)
    }

    @Test
    fun anImportedFileThatCannotBeDecodedFailsForRetry() = runBlocking {
        installModel()
        val broken = AudioDecoder { _, _, _ -> throw IllegalStateException("no decoder for this format") }
        val service = TranscriptionService(db, storage, models, engine, broken, knowledge, scheduler, language = { language }, clock = { now })
        val meeting = recordMeeting()
        service.runPending({ false })
        val j = job(meeting, JobKind.TRANSCRIBE)
        assertEquals(JobState.FAILED_RETRYABLE.name, j.state)
        assertEquals("DECODE", j.errorCategory)
    }

    private suspend fun meetingWithLines(): String {
        val id = recordMeeting()
        val segments = "[{\"start\":0,\"end\":4000,\"text\":\"one\"},{\"start\":4000,\"end\":8000,\"text\":\"too\"},{\"start\":8000,\"end\":9000,\"text\":\"three\"}]"
        db.modelDao().insertTranscript(com.jyhklam.voi2tx.data.db.TranscriptEntity("t1", id, 1, "one too three", "en", segments, "ORIGINAL", null, null, null, now))
        return id
    }

    @Test
    fun editingALineKeepsTheOthersAndTheOriginal() = runBlocking {
        val id = meetingWithLines()
        stt.editLine(id, 1, "  two ")
        val lines = stt.observeLines(id).first()
        assertEquals(listOf("one", "two", "three"), lines.map { it.text })
        assertEquals(listOf(0L, 4_000L, 8_000L), lines.map { it.startMillis })
        val versions = stt.observeTranscripts(id).first().sortedBy { it.version }
        assertEquals("one too three", versions.first().text)
        assertEquals("one two three", versions.last().text)
        assertTrue(versions.last().edited)
    }

    @Test
    fun clearingALineRemovesIt() = runBlocking {
        val id = meetingWithLines()
        stt.editLine(id, 1, " ")
        assertEquals(listOf("one", "three"), stt.observeLines(id).first().map { it.text })
    }

    @Test
    fun restoreOriginalBringsBackWhatSpeechToTextWrote() = runBlocking {
        val id = meetingWithLines()
        stt.editLine(id, 0, "won")
        stt.editLine(id, 2, "tree")
        stt.restoreOriginal(id)
        val latest = stt.observeTranscripts(id).first().maxBy { it.version }
        assertEquals(4, latest.version)
        assertEquals("one too three", latest.text)
        assertEquals(listOf("one", "too", "three"), stt.observeLines(id).first().map { it.text })
    }

    private suspend fun installModel() {
        models.requestDownload("tiny", "1", true)
        assertEquals(DownloadOutcome.Done, models.runDownload("tiny", "1") { false })
    }

    private suspend fun job(captureId: String, kind: JobKind) = db.captureDao().jobsFor(captureId).single { it.kind == kind.name }

    @Test
    fun recordingsWaitSafelyUntilAModelIsActive() = runBlocking {
        val id = record()
        assertEquals(0, stt.runPending({ false }))
        assertEquals(JobState.WAITING.name, job(id, JobKind.TRANSCRIBE).state)
        installModel()
        assertEquals(1, stt.runPending({ false }))
        val t = stt.observeTranscripts(id).first().single()
        assertEquals("hello world", t.text)
        assertEquals(1, t.version)
        assertEquals("tiny", t.modelId)
        assertEquals(JobState.SUCCEEDED.name, job(id, JobKind.TRANSCRIBE).state)
        // AI sorting is queued next, exactly once.
        assertEquals(JobState.WAITING.name, job(id, JobKind.EXTRACT).state)
        assertEquals("hello world", captures.observeCapture(id).first()!!.text)
        assertEquals(CaptureState.SAVED.name, db.captureDao().capture(id)!!.state)
    }

    @Test
    fun aRunCutShortIsPickedUpAgainWithoutDuplicates() = runBlocking {
        installModel()
        val id = record()
        // Simulate the app being killed mid-job: claimed, lease running, nothing stored.
        val j = job(id, JobKind.TRANSCRIBE)
        db.processingDao().updateJob(j.copy(state = JobState.RUNNING.name, attempt = 1, leaseUntil = now + 60_000))
        assertEquals(0, stt.runPending({ false })) // lease still valid: left alone
        now += 31L * 60 * 1000
        assertEquals(1, stt.runPending({ false }))
        assertEquals(1, stt.observeTranscripts(id).first().size)
        assertEquals(0, stt.runPending({ false }))
        assertEquals(1, stt.observeTranscripts(id).first().size)
    }

    @Test
    fun stoppingPutsTheJobBack() = runBlocking {
        installModel()
        val id = record()
        var calls = 0
        assertEquals(0, stt.runPending({ calls++ > 0 }))
        val j = job(id, JobKind.TRANSCRIBE)
        assertEquals(JobState.READY.name, j.state)
        assertEquals(0, j.attempt)
        assertEquals(1, stt.runPending({ false }))
    }

    @Test
    fun failuresRetryWithBackoffThenStopAndCanBeRetried() = runBlocking {
        installModel()
        val id = record()
        engine.failTranscribe = true
        stt.runPending({ false })
        var j = job(id, JobKind.TRANSCRIBE)
        assertEquals(JobState.FAILED_RETRYABLE.name, j.state)
        assertEquals(now + 60_000, j.nextAttemptAt)
        assertEquals(60_000L, scheduler.delays.last())
        assertEquals(CaptureState.FAILED_RETRYABLE.name, db.captureDao().capture(id)!!.state)
        stt.runPending({ false }) // not due yet
        assertEquals(1, job(id, JobKind.TRANSCRIBE).attempt)
        repeat(2) {
            now = job(id, JobKind.TRANSCRIBE).nextAttemptAt!!
            stt.runPending({ false })
        }
        j = job(id, JobKind.TRANSCRIBE)
        assertEquals(JobState.FAILED_PERMANENT.name, j.state)
        assertNotNull(captures.audioFile(id)) // the recording is never touched
        engine.failTranscribe = false
        stt.retryFailed()
        assertEquals(1, stt.runPending({ false }))
        assertEquals("hello world", stt.observeTranscripts(id).first().single().text)
    }

    @Test
    fun editsAreNewVersionsAndTheOriginalStays() = runBlocking {
        installModel()
        val id = record()
        stt.runPending({ false })
        stt.editTranscript(id, "hello, world!")
        val versions = stt.observeTranscripts(id).first()
        assertEquals(listOf("hello world", "hello, world!"), versions.map { it.text })
        assertTrue(versions[1].edited)
        assertEquals("hello, world!", captures.observeCapture(id).first()!!.transcript)
    }

    @Test
    fun recordingInATopicFillsItsEntryWithTheTranscript() = runBlocking {
        installModel()
        val topic = knowledge.createTopic("Garden")
        val id = record(topic)
        val entry = knowledge.observeEntriesForTopic(topic).first().single()
        assertEquals("", entry.body)
        stt.runPending({ false })
        assertEquals("hello world", knowledge.observeEntriesForTopic(topic).first().single().body)
    }

    @Test
    fun chosenLanguageIsPassedAndLongAudioIsChunked() = runBlocking {
        installModel()
        language = "ms"
        val longDecoder = FakeDecoder(seconds = 700)
        val service = TranscriptionService(db, storage, models, engine, longDecoder, knowledge, scheduler, language = { language }, clock = { now })
        val id = record()
        service.runPending({ false })
        assertTrue(engine.languages.drop(1).all { it == "ms" })
        // 700 s in 120 s pieces (saved every two minutes of audio): six calls after the smoke test.
        assertEquals(7, engine.languages.size)
        assertEquals("ms", stt.observeTranscripts(id).first().single().language)
    }

    /** A long recording stopped part-way (Android stopping background work) continues from the last finished piece. */
    @Test
    fun aStoppedLongRecordingContinuesWhereItLeftOff() = runBlocking {
        installModel()
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now })
        val id = record()
        val before = engine.languages.size // the model's smoke test
        // Stopped after the first of six pieces.
        assertEquals(0, service.runPending({ engine.languages.size - before >= 1 }))
        assertEquals(1, engine.languages.size - before)
        assertEquals(JobState.READY.name, job(id, JobKind.TRANSCRIBE).state)
        val checkpoint = File(storage.dir(StorageRoot.DOWNLOADS), "staging/transcription/$id.json")
        assertTrue(checkpoint.isFile)
        // The next run transcribes only the five pieces left, and the transcript has all six.
        assertEquals(1, service.runPending({ false }))
        assertEquals(6, engine.languages.size - before)
        val t = service.observeTranscripts(id).first().single()
        assertEquals(6, Regex("hello world").findAll(t.text).count())
        assertEquals(6, org.json.JSONArray(db.modelDao().originalTranscript(id)!!.segmentsJson).length())
        assertTrue(!checkpoint.exists())
    }

    @Test
    fun savedProgressIsNotReusedAfterTheLanguageChanges() = runBlocking {
        installModel()
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now })
        val id = record()
        val before = engine.languages.size
        service.runPending({ engine.languages.size - before >= 2 })
        language = "zh"
        service.runPending({ false })
        // Two pieces in the first language, then all six again in the new one.
        assertEquals(8, engine.languages.size - before)
        assertEquals(List(6) { "zh" }, engine.languages.takeLast(6))
        assertEquals(1, service.observeTranscripts(id).first().size)
    }

    /** After the phone kills the app, the next app start resumes the recording at once instead of after the 30-minute lease. */
    @Test
    fun aJobLeftByAKilledAppResumesWhenTheAppStartsAgain() = runBlocking {
        installModel()
        val id = record()
        val j = job(id, JobKind.TRANSCRIBE)
        db.processingDao().updateJob(j.copy(state = JobState.RUNNING.name, attempt = 1, leaseUntil = now + 60_000, updatedAt = now))
        assertEquals(0, stt.runPending({ false })) // same process: its lease is respected
        now += 1_000
        val restarted = TranscriptionService(db, storage, models, engine, decoder, knowledge, scheduler, language = { language }, clock = { now }, processStartedAt = now)
        assertEquals(1, restarted.runPending({ false }))
        assertEquals(1, restarted.observeTranscripts(id).first().size)
    }

    /** "Stop transcribing" mid-run: the job ends cancelled (not queued again) and the recording stays. */
    @Test
    fun stoppingARunningTranscriptionCancelsItAndKeepsTheRecording() = runBlocking {
        installModel()
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now })
        val id = record()
        val before = engine.languages.size
        assertEquals(0, service.runPending({ if (engine.languages.size - before >= 1) service.requestStop(id); false }))
        service.stop(id)
        assertEquals(JobState.CANCELED.name, job(id, JobKind.TRANSCRIBE).state)
        assertEquals(CaptureState.SAVED.name, db.captureDao().capture(id)!!.state)
        assertNull(db.modelDao().originalTranscript(id))
        assertTrue(captures.audioFile(id)!!.isFile)
        assertEquals(0, service.runPending({ false })) // nothing left to run
    }

    @Test
    fun transcribeAgainContinuesFromSavedPieces() = runBlocking {
        installModel()
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now })
        val id = record()
        val before = engine.languages.size
        service.runPending({ if (engine.languages.size - before >= 1) service.requestStop(id); false })
        service.stop(id)
        val runs = scheduler.queueRuns
        service.transcribeAgain(id)
        assertEquals(JobState.READY.name, job(id, JobKind.TRANSCRIBE).state)
        assertTrue(scheduler.queueRuns > runs)
        assertEquals(1, service.runPending({ false }))
        assertEquals(6, engine.languages.size - before) // only the five unfinished pieces ran again
        assertEquals(6, Regex("hello world").findAll(service.observeTranscripts(id).first().single().text).count())
    }

    @Test
    fun progressIsPublishedWithTheFirstStartTime() = runBlocking {
        installModel()
        val seen = mutableListOf<SttProgress?>()
        val progress = object : TranscriptionProgress() {
            override fun set(p: SttProgress?) { seen += p; super.set(p) }
        }
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now }, progress = progress)
        val id = record()
        val before = engine.languages.size
        now = 1_000
        service.runPending({ engine.languages.size - before >= 1 })
        now = 50_000
        service.runPending({ false })
        val values = seen.filterNotNull()
        assertTrue(values.isNotEmpty())
        assertTrue(values.all { it.captureId == id && it.startedAt == 1_000L })
        val percents = values.mapNotNull { it.percent }
        assertEquals(percents.sorted(), percents)
        assertTrue(percents.last() > 0)
        assertNull(progress.current.value)
    }

    /** An imported file with no length in its metadata: no percent can be known, so the row says "Starting…". */
    @Test
    fun aRecordingWithNoLengthShowsNoPercent() = runBlocking {
        installModel()
        val seen = mutableListOf<SttProgress?>()
        val progress = object : TranscriptionProgress() {
            override fun set(p: SttProgress?) { seen += p; super.set(p) }
        }
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now }, progress = progress)
        val id = record()
        db.openHelper.writableDatabase.execSQL("UPDATE capture SET durationMillis = NULL WHERE id = ?", arrayOf<Any>(id))
        service.runPending({ false })
        val values = seen.filterNotNull()
        assertTrue(values.isNotEmpty())
        assertTrue("percents: ${values.map { it.percent }}", values.all { it.percent == null })
    }

    /** Swiping a recording away while it is being transcribed: the run stops and ends cancelled; Undo finishes it from the saved pieces. */
    @Test
    fun deletingDuringARunCancelsItAndUndoFinishesFromSavedPieces() = runBlocking {
        installModel()
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now })
        val noAlarms = object : com.jyhklam.voi2tx.data.ReminderScheduler {
            override fun schedule(reminderId: String, version: Int, atMillis: Long) = Unit
            override fun cancel(reminderId: String) = Unit
        }
        val tasks = com.jyhklam.voi2tx.data.TaskRepository(db, knowledge, noAlarms, clock = { now })
        val deletion = com.jyhklam.voi2tx.data.CaptureDeletion(
            db, storage, knowledge, tasks, scheduler, requestStop = service::requestStop, clearStop = service::clearStopRequest,
            clock = { now }, later = { _, _ -> },
        )
        val id = record()
        val before = engine.languages.size
        var d: com.jyhklam.voi2tx.data.Deletion? = null
        service.runPending({
            if (d == null && engine.languages.size - before >= 1) d = runBlocking { deletion.delete(id, alsoLinked = false) }
            false
        })
        assertEquals(JobState.CANCELED.name, job(id, JobKind.TRANSCRIBE).state)
        assertNull(db.modelDao().originalTranscript(id))
        assertTrue(File(storage.dir(StorageRoot.DOWNLOADS), "staging/transcription/$id.json").isFile)
        deletion.undo(d!!)
        assertEquals(1, service.runPending({ false }))
        assertEquals(6, engine.languages.size - before) // one piece before, five after
    }

    /** "Time so far" after pressing Transcribe again counts from the restart, not from days ago. */
    @Test
    fun transcribeAgainRestartsTheClock() = runBlocking {
        installModel()
        val seen = mutableListOf<SttProgress?>()
        val progress = object : TranscriptionProgress() {
            override fun set(p: SttProgress?) { seen += p; super.set(p) }
        }
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now }, progress = progress)
        val id = record()
        val before = engine.languages.size
        service.runPending({ if (engine.languages.size - before >= 1) service.requestStop(id); false })
        service.stop(id)
        now += 86_400_000L
        val restartedAt = now
        seen.clear()
        service.transcribeAgain(id)
        service.runPending({ false })
        assertTrue(seen.filterNotNull().all { it.startedAt == restartedAt })
    }

    /** The phone kills the app half-way through a long recording; the next start continues from the saved pieces. */
    @Test
    fun aKilledAppContinuesALongRecordingFromItsSavedPieces() = runBlocking {
        installModel()
        val first = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 1_500), knowledge, scheduler, language = { language }, clock = { now })
        val id = record()
        val before = engine.languages.size
        first.runPending({ engine.languages.size - before >= 2 })
        // What a killed process leaves behind: the job still marked running, its lease not yet over.
        val j = job(id, JobKind.TRANSCRIBE)
        db.processingDao().updateJob(j.copy(state = JobState.RUNNING.name, leaseUntil = now + 30 * 60_000, updatedAt = now))
        now += 60_000
        val restarted = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 1_500), knowledge, scheduler, language = { language }, clock = { now }, processStartedAt = now)
        assertEquals(1, restarted.runPending({ false }))
        assertEquals(13, engine.languages.size - before) // 2 before the kill + 11 after, none twice
    }

    /** Progress saved by v1.0.1 has no start time; "time so far" must not count from 1970 ("499354 h so far"). */
    @Test
    fun progressSavedByAnOlderVersionCountsTimeFromNow() = runBlocking {
        installModel()
        val seen = mutableListOf<SttProgress?>()
        val progress = object : TranscriptionProgress() {
            override fun set(p: SttProgress?) { seen += p; super.set(p) }
        }
        val service = TranscriptionService(db, storage, models, engine, FakeDecoder(seconds = 700), knowledge, scheduler, language = { language }, clock = { now }, progress = progress)
        val id = record()
        val bytes = captures.audioFile(id)!!.length()
        File(storage.dir(StorageRoot.DOWNLOADS), "staging/transcription/$id.json").apply {
            parentFile!!.mkdirs()
            writeText(
                org.json.JSONObject().put("modelId", "tiny").put("version", "1").put("language", org.json.JSONObject.NULL)
                    .put("audioBytes", bytes).put("chunkSeconds", 120).put("chunksDone", 1).put("detected", org.json.JSONObject.NULL)
                    .put("texts", org.json.JSONArray(listOf("hello world"))).put("segments", org.json.JSONArray()).toString(),
            )
        }
        val before = engine.languages.size
        assertEquals(1, service.runPending({ false }))
        assertEquals(5, engine.languages.size - before) // the saved piece was reused
        assertTrue(seen.filterNotNull().all { it.startedAt == now })
    }

    @Test
    fun missingAudioFailsPermanentlyWithoutRetrying() = runBlocking {
        installModel()
        val id = record()
        captures.audioFile(id)!!.delete()
        stt.runPending({ false })
        assertEquals(JobState.FAILED_PERMANENT.name, job(id, JobKind.TRANSCRIBE).state)
        assertEquals("AUDIO_MISSING", job(id, JobKind.TRANSCRIBE).errorCategory)
        assertNull(db.modelDao().latestTranscript(id))
    }

    @Test
    fun wordTimingsAreKeptWithTheLines() = runBlocking {
        installModel()
        engine.words = listOf(SttWord(0, 300, "hello"), SttWord(400, 900, "world"))
        val id = recordMeeting()
        stt.runPending({ false })
        val line = stt.observeLines(id).first().single()
        assertEquals("hello world", line.text)
        assertEquals(listOf(LineWord(0, 300, 5), LineWord(400, 900, 11)), line.words)
    }

    @Test
    fun editingALineDropsItsWordTimings() = runBlocking {
        val id = meetingWithWords()
        stt.editLine(id, 0, "hello there")
        assertEquals(emptyList<LineWord>(), stt.observeLines(id).first()[0].words)
    }

    @Test
    fun editingKeepsSpeakerAndManual() = runBlocking {
        val id = meetingWithWords()
        stt.editLine(id, 0, "hello there")
        val line = stt.observeLines(id).first()[0]
        assertEquals(2, line.speaker)
        assertEquals(true, line.manual)
        assertEquals(listOf(LineWord(1_000, 1_500, 5)), stt.observeLines(id).first()[1].words)
    }

    private suspend fun meetingWithWords(): String {
        val id = recordMeeting()
        val lines = listOf(
            TranscriptLine(0, 0, 900, "hello world", speaker = 2, manual = true, words = listOf(LineWord(0, 300, 5), LineWord(400, 900, 11))),
            TranscriptLine(1, 1_000, 1_500, "again", speaker = 1, words = listOf(LineWord(1_000, 1_500, 5))),
        )
        db.modelDao().insertTranscript(com.jyhklam.voi2tx.data.db.TranscriptEntity("tw", id, 1, "hello world again", "en", TranscriptLines.toJson(lines), "ORIGINAL", null, null, null, now))
        return id
    }

    @Test
    fun aMeetingQueuesSpeakersThenSummary() = runBlocking {
        installModel()
        val service = TranscriptionService(db, storage, models, engine, decoder, knowledge, scheduler, language = { language }, clock = { now }, speakersReady = { true })
        val id = recordMeeting()
        service.runPending({ false })
        val kinds = db.captureDao().jobsFor(id).map { it.kind }
        assertTrue(JobKind.SPEAKERS.name in kinds)
        assertTrue(JobKind.SUMMARIZE.name in kinds)
        assertEquals("speakers:$id:r1", job(id, JobKind.SPEAKERS).idempotencyKey)
    }

    @Test
    fun noSpeakersJobWhenTheSettingIsOffOrModelsMissing() = runBlocking {
        installModel()
        val id = recordMeeting()
        stt.runPending({ false }) // speakersReady defaults to false
        assertTrue(db.captureDao().jobsFor(id).none { it.kind == JobKind.SPEAKERS.name })
    }
}
