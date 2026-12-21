package com.jyhklam.voi2tx.speakers

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity
import com.jyhklam.voi2tx.data.db.PersonEntity
import com.jyhklam.voi2tx.data.db.TranscriptEntity
import com.jyhklam.voi2tx.data.db.VoiceProfileEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.models.FakeScheduler
import com.jyhklam.voi2tx.stt.AudioDecoder
import com.jyhklam.voi2tx.stt.LineWord
import com.jyhklam.voi2tx.stt.TranscriptLine
import com.jyhklam.voi2tx.stt.TranscriptLines
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

private const val RATE = 16_000
private const val WINDOW = 10 // seconds, in tests

/** Who speaks when, per window: (startMs, endMs, voice 1..n), times within the window. */
private typealias Script = List<List<Triple<Long, Long, Int>>>

/** Audio whose samples are the voice number speaking (0: silence), one chunk per window. */
private class ScriptDecoder(private val script: Script) : AudioDecoder {
    var calls = 0
    override fun decode(file: File, chunkSeconds: Int, onChunk: (FloatArray) -> Unit) {
        calls++
        assertEquals(WINDOW, chunkSeconds)
        for (w in script) {
            val pcm = FloatArray(chunkSeconds * RATE)
            for ((s, e, v) in w) for (i in (s * RATE / 1000).toInt() until (e * RATE / 1000).toInt()) pcm[i] = v.toFloat()
            onChunk(pcm)
        }
    }
}

/** "Hears" voices from the sample values; each voice has a fixed profile vector. */
private class ScriptEngine(private val voices: Map<Int, FloatArray>) : SpeakerEngine {
    var windows = 0
    val asked = mutableListOf<Int>()
    override fun diarize(pcm: FloatArray, numClusters: Int, onProgress: (Int) -> Unit): List<Turn> {
        windows++
        asked += numClusters
        val turns = mutableListOf<Turn>()
        val local = LinkedHashMap<Int, Int>() // voice -> window-local cluster, in order of appearance
        var i = 0
        while (i < pcm.size) {
            val v = pcm[i].toInt()
            var j = i
            while (j < pcm.size && pcm[j].toInt() == v) j++
            if (v != 0) turns += Turn(i * 1000L / RATE, j * 1000L / RATE, local.getOrPut(v) { local.size })
            i = j
        }
        return turns
    }

    override fun embed(pcm: FloatArray): FloatArray {
        val v = pcm.filter { it != 0f }.groupingBy { it.toInt() }.eachCount().maxBy { it.value }.key
        return voices.getValue(v)
    }

    override fun close() {}
}

@RunWith(RobolectricTestRunner::class)
class SpeakerServiceTest {
    private lateinit var db: Voi2TxDatabase
    private val scheduler = FakeScheduler()
    private var now = 1_000L
    private val v1 = floatArrayOf(1f, 0f, 0f)
    private val v2 = floatArrayOf(0f, 1f, 0f)
    private val voices = mapOf(1 to v1, 2 to v2)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun service(
        decoder: AudioDecoder,
        engine: () -> SpeakerEngine? = { ScriptEngine(voices) },
        processStartedAt: Long = 0,
    ) = SpeakerService(
        db, decoder, audioFile = { File("meeting.m4a") }, engines = SpeakerEngineFactory { engine() }, scheduler = scheduler,
        progress = SpeakerProgress(), voiceModel = { "voice" }, clock = { now }, processStartedAt = processStartedAt, windowSeconds = WINDOW,
    )

    private val lines = listOf(
        TranscriptLine(0, 0, 4_000, "Hello there.", words = listOf(LineWord(0, 1_000, 5), LineWord(1_000, 4_000, 12))),
        TranscriptLine(1, 5_000, 6_000, "Hi.", words = listOf(LineWord(5_000, 6_000, 3))),
    )

    private suspend fun meeting(id: String = "m", transcript: List<TranscriptLine> = lines): String {
        db.captureDao().insertCapture(CaptureEntity(id, "VOICE", "SAVED", 1, "UTC", "en", null, null, null, 30_000, false, 1, 1, null))
        db.meetingDao().insert(MeetingEntity(id, "MEETING", "Weekly sync", 1, 1, 0))
        db.modelDao().insertTranscript(TranscriptEntity("t-$id", id, 1, TranscriptLines.join(transcript), "en", TranscriptLines.toJson(transcript), "ORIGINAL", "w", "m", "1", 1))
        db.captureDao().insertJob(JobEntity("j-$id", id, JobKind.SPEAKERS.name, "speakers:$id:r1", JobState.WAITING.name, 0, null, null, null, 1, null, 1, 1))
        return id
    }

    private suspend fun job(id: String = "m") = db.captureDao().jobsFor(id).filter { it.kind == JobKind.SPEAKERS.name }.maxBy { it.createdAt }
    private suspend fun latestLines(id: String = "m") = db.modelDao().latestTranscript(id)!!.let { TranscriptLines.parse(it.segmentsJson, it.text) }

    @Test
    fun speakersAreFoundAndSavedAsANewVersion() = runBlocking {
        meeting()
        val s = service(ScriptDecoder(listOf(listOf(Triple(0L, 4_500L, 1), Triple(4_500L, 10_000L, 2)))))
        assertEquals(1, s.runPending { false })
        assertEquals(JobState.SUCCEEDED.name, job().state)
        assertEquals(2, db.modelDao().latestTranscript("m")!!.version)
        assertEquals(listOf(1, 2), latestLines().map { it.speaker })
        val speakers = db.speakerDao().speakers("m")
        assertEquals(listOf(1, 2), speakers.map { it.number })
        assertEquals(listOf(4_500L, 5_500L), speakers.map { it.talkMillis })
    }

    @Test
    fun aLongRecordingIsProcessedInWindows() = runBlocking {
        meeting(
            transcript = listOf(
                TranscriptLine(0, 1_000, 2_000, "A."), TranscriptLine(1, 6_000, 7_000, "B."),
                TranscriptLine(2, 12_000, 13_000, "C."), TranscriptLine(3, 22_000, 23_000, "D."),
            ),
        )
        val decoder = ScriptDecoder(
            listOf(
                listOf(Triple(0L, 5_000L, 1), Triple(5_000L, 10_000L, 2)),
                listOf(Triple(0L, 10_000L, 2)),
                listOf(Triple(0L, 10_000L, 1)),
            ),
        )
        val engine = ScriptEngine(voices + (3 to floatArrayOf(0f, 0f, 1f)))
        service(decoder, engine = { engine }).runPending { false }
        assertEquals(1, decoder.calls)
        assertEquals(3, engine.windows)
        assertEquals(2, db.speakerDao().speakers("m").size)
        assertEquals(listOf(1, 2, 2, 1), latestLines().map { it.speaker })
    }

    @Test
    fun noSpeechFoundLeavesLinesUnlabelledAndSummaryRuns() = runBlocking {
        meeting()
        db.captureDao().insertJob(JobEntity("js", "m", JobKind.SUMMARIZE.name, "summarize:m:r1", JobState.WAITING.name, 0, null, null, null, 1, null, 2, 2))
        assertEquals(null, db.processingDao().nextRunnable(JobKind.SUMMARIZE.name, now)) // waits for speakers
        service(ScriptDecoder(listOf(emptyList()))).runPending { false }
        assertEquals(JobState.SUCCEEDED.name, job().state)
        assertEquals(1, db.modelDao().latestTranscript("m")!!.version)
        assertEquals(listOf(null, null), latestLines().map { it.speaker })
        assertNotNull(db.processingDao().nextRunnable(JobKind.SUMMARIZE.name, now))
    }

    @Test
    fun aKnownVoiceLearnsOnlyWhenSure() = runBlocking {
        meeting()
        val dao = db.speakerDao()
        dao.upsertPerson(PersonEntity("tan", "Mr Tan", false, 1, 1, null))
        dao.upsertPerson(PersonEntity("ali", "Ali", false, 1, 1, null))
        dao.upsertProfile(VoiceProfileEntity("tan", "voice", Vectors.pack(v1), 1, 1))
        // Similar enough to name, not sure enough to learn from.
        val between = (SpeakerTuning.MATCH_THRESHOLD + SpeakerTuning.SURE_THRESHOLD) / 2
        val ali = floatArrayOf(kotlin.math.sqrt(1 - between * between), between, 0f)
        dao.upsertProfile(VoiceProfileEntity("ali", "voice", Vectors.pack(ali), 1, 1))
        service(ScriptDecoder(listOf(listOf(Triple(0L, 4_500L, 1), Triple(4_500L, 10_000L, 2))))).runPending { false }
        assertEquals(listOf("tan", "ali"), dao.speakers("m").map { it.personId })
        assertEquals(listOf("AUTO", "AUTO"), dao.speakers("m").map { it.source })
        assertEquals(2, dao.profile("tan", "voice")!!.meetings)
        assertEquals(1, dao.profile("ali", "voice")!!.meetings)
    }

    @Test
    fun findAgainKeepsEditsManualLinesAndNames() = runBlocking {
        meeting()
        val audio = listOf(listOf(Triple(0L, 4_500L, 1), Triple(4_500L, 10_000L, 2)))
        service(ScriptDecoder(audio)).runPending { false }
        val dao = db.speakerDao()
        dao.upsertPerson(PersonEntity("tan", "Mr Tan", false, 1, 1, null))
        val two = dao.speakers("m").single { it.number == 2 }
        dao.upsertSpeaker(two.copy(personId = "tan", source = "MANUAL"))
        // The person corrected line 0's text and moved it to Mr Tan by hand.
        val edited = latestLines().mapIndexed { i, l -> if (i == 0) l.copy(text = "Hello everyone.", words = emptyList(), speaker = 2, manual = true) else l }
        val latest = db.modelDao().latestTranscript("m")!!
        db.modelDao().insertTranscript(latest.copy(id = "t3", version = latest.version + 1, segmentsJson = TranscriptLines.toJson(edited), origin = "EDIT"))
        now = 5_000
        service(ScriptDecoder(audio)).find("m")
        service(ScriptDecoder(audio)).runPending { false }
        val out = latestLines()
        assertEquals("Hello everyone.", out[0].text)
        assertTrue(out[0].manual)
        val tanNumber = dao.speakers("m").single { it.personId == "tan" }.let { assertEquals("MANUAL", it.source); it.number }
        assertEquals(listOf(tanNumber, tanNumber), out.map { it.speaker })
    }

    @Test
    fun aModelThatFailsToLoadFailsTheJob() = runBlocking {
        meeting()
        assertEquals(0, service(ScriptDecoder(emptyList()), engine = { throw OutOfMemoryError("load") }).runPending { false })
        assertEquals(JobState.FAILED_RETRYABLE.name, job().state)
        assertEquals("MEMORY", job().errorCategory)
    }

    @Test
    fun aRunLeftByAKilledProcessResumesAtOnce() = runBlocking {
        meeting()
        now = 50_000
        db.processingDao().updateJob(job().copy(state = JobState.RUNNING.name, attempt = 1, leaseUntil = now + 1_000_000, updatedAt = 40_000))
        val s = service(ScriptDecoder(listOf(listOf(Triple(0L, 10_000L, 1)))), processStartedAt = 45_000)
        assertEquals(1, s.runPending { false })
        assertEquals(JobState.SUCCEEDED.name, job().state)
    }

    @Test
    fun aWaitingTypedNoteMakesSpeakersStepAside() = runBlocking {
        meeting()
        val decoder = object : AudioDecoder {
            override fun decode(file: File, chunkSeconds: Int, onChunk: (FloatArray) -> Unit) {
                onChunk(FloatArray(chunkSeconds * RATE) { 1f })
                runBlocking {
                    db.captureDao().insertCapture(CaptureEntity("q", "TEXT", "SAVED", 2, "UTC", "en", null, null, null, null, false, 2, 1, null))
                    db.captureDao().insertJob(JobEntity("jq", "q", JobKind.EXTRACT.name, "extract:q:r1", JobState.WAITING.name, 0, null, null, null, 1, null, now, now))
                }
                onChunk(FloatArray(chunkSeconds * RATE) { 1f })
            }
        }
        val s = service(decoder)
        assertEquals(0, s.runPending { false })
        assertTrue(s.steppedAside)
        assertEquals(JobState.READY.name, job().state)
    }

    @Test
    fun findAgainKeepsALineMovedToAnUnnamedSpeaker() = runBlocking {
        meeting()
        val audio = listOf(listOf(Triple(0L, 10_000L, 1)))
        service(ScriptDecoder(audio)).runPending { false }
        val dao = db.speakerDao()
        // The person moved line 0 to a new, unnamed speaker (no voice of its own).
        dao.upsertSpeaker(com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity("m", 7, null, null, 0, "MANUAL", null))
        val edited = latestLines().mapIndexed { i, l -> if (i == 0) l.copy(speaker = 7, manual = true) else l }
        val latest = db.modelDao().latestTranscript("m")!!
        db.modelDao().insertTranscript(latest.copy(id = "t3", version = latest.version + 1, segmentsJson = TranscriptLines.toJson(edited), origin = "EDIT"))
        now = 5_000
        service(ScriptDecoder(audio)).find("m")
        service(ScriptDecoder(audio)).runPending { false }
        val out = latestLines()
        val moved = out[0].speaker
        assertNotNull(moved)
        assertTrue(moved != out[1].speaker)
        assertNotNull(dao.speaker("m", moved!!))
    }

    @Test
    fun missingSpeakerModelsDoNotHoldUpTheSummary() = runBlocking {
        meeting()
        assertEquals(0, service(ScriptDecoder(emptyList()), engine = { null }).runPending { false })
        assertEquals(JobState.FAILED_PERMANENT.name, job().state)
        assertEquals("NO_MODELS", job().errorCategory)
    }

    @Test
    fun aRunKilledAgainAndAgainGivesUp() = runBlocking {
        meeting()
        now = 50_000
        db.processingDao().updateJob(job().copy(state = JobState.RUNNING.name, attempt = SpeakerService.MAX_ATTEMPTS, leaseUntil = now + 1_000_000, updatedAt = 40_000))
        service(ScriptDecoder(listOf(listOf(Triple(0L, 10_000L, 1)))), processStartedAt = 45_000).runPending { false }
        assertEquals(JobState.FAILED_PERMANENT.name, job().state)
        assertEquals("KILLED", job().errorCategory)
    }

    @Test
    fun aboutPeopleIsNotForcedOnEachWindowOfALongMeeting() = runBlocking {
        meeting()
        val engine = ScriptEngine(voices + (3 to floatArrayOf(0f, 0f, 1f)))
        val audio = listOf(listOf(Triple(0L, 5_000L, 1), Triple(5_000L, 10_000L, 2)), listOf(Triple(0L, 10_000L, 3)), listOf(Triple(0L, 10_000L, 1)))
        service(ScriptDecoder(audio), engine = { engine }).find("m", aboutPeople = 2)
        service(ScriptDecoder(audio), engine = { engine }).runPending { false }
        assertEquals(listOf(-1, -1, -1), engine.asked)
        assertEquals(2, db.speakerDao().speakers("m").size)
    }
}
