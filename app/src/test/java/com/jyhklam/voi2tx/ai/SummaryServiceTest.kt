package com.jyhklam.voi2tx.ai

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.TranscriptEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryLanguage
import com.jyhklam.voi2tx.models.FakeScheduler
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Answers summary prompts by part number; records what it was asked. */
private class SummaryFake : LlmProvider {
    override val kind = ProviderKind.LOCAL
    override val selfHosted = true
    override val ref = "llama.cpp:qwen3-1.7b@1"
    val asked = mutableListOf<String>()
    var onPart: suspend (Int, String) -> String = { n, _ -> part(n) }

    override suspend fun complete(prompt: StructuredPrompt, isCancelled: () -> Boolean): String {
        if (prompt.name == "overview") {
            asked += "overview"
            return """{"overview": "Whole meeting."}"""
        }
        val n = Regex("Part (\\d+) of").find(prompt.user)!!.groupValues[1].toInt()
        asked += "part$n"
        return onPart(n, prompt.user)
    }

    companion object {
        fun part(n: Int) = JSONObject().put("overview", "Overview $n.")
            .put("keyPoints", JSONArray(listOf("Point from part $n")))
            .put("decisions", JSONArray())
            .put("todos", JSONArray().put(JSONObject().put("text", "Todo $n").put("owner", JSONObject.NULL).put("due", JSONObject.NULL)))
            .put("openQuestions", JSONArray())
            .put("map", JSONArray()).toString()
    }
}

@RunWith(RobolectricTestRunner::class)
class SummaryServiceTest {
    private lateinit var db: Voi2TxDatabase
    private val scheduler = FakeScheduler()
    private val provider = SummaryFake()
    private var providerOn = true
    private val progress = SummaryProgress()
    private val seen = mutableListOf<SummaryRun?>()
    private var now = 1_000L
    private lateinit var service: SummaryService

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        service = SummaryService(
            db, ProviderFactory { if (providerOn) ProviderSession(provider) else null }, scheduler, progress,
            clock = { now }, partBudget = 60, onProgress = { seen += it },
        )
    }

    @After fun tearDown() = db.close()

    /** A transcribed meeting with [lines] lines of about 20 tokens each: three lines a part at budget 60. */
    private suspend fun meeting(id: String = "m", lines: Int = 9, type: String = "MEETING"): String {
        db.captureDao().insertCapture(CaptureEntity(id, "VOICE", "SAVED", 1, "UTC", "en", null, null, null, 60_000, false, 1, 1, null))
        db.meetingDao().insert(MeetingEntity(id, type, "Weekly sync", 1, 1, 0))
        val segs = JSONArray()
        repeat(lines) { i -> segs.put(JSONObject().put("start", i * 10_000L).put("end", i * 10_000L + 9_000).put("text", "Line $i " + "word ".repeat(10))) }
        db.modelDao().insertTranscript(TranscriptEntity("t-$id", id, 1, "text", "en", segs.toString(), "ORIGINAL", "w", "m", "1", 1))
        db.captureDao().insertJob(JobEntity("j-$id", id, JobKind.SUMMARIZE.name, "summarize:$id:r1", JobState.WAITING.name, 0, null, null, null, 1, null, 1, 1))
        return id
    }

    private suspend fun job(id: String = "m") = db.captureDao().jobsFor(id).filter { it.kind == JobKind.SUMMARIZE.name }.maxBy { it.inputRevision }
    private suspend fun summary(id: String = "m") = db.summaryDao().get(id)

    @Test
    fun aTranscribedMeetingGetsASummary() = runBlocking {
        meeting(lines = 3)
        assertEquals(1, service.runPending { false })
        assertEquals(JobState.SUCCEEDED.name, job().state)
        val row = summary()!!
        val s = SummaryCodec.decode(row.summaryJson!!)
        assertEquals("Overview 1.", s.overview)
        assertEquals(listOf("Point from part 1"), s.items(SectionKind.KEY_POINTS).map { it.text })
        assertEquals("llama.cpp:qwen3-1.7b@1", row.modelRef)
        assertEquals(1, row.transcriptVersion)
        assertEquals(SummaryContract.PROMPT_VERSION, row.promptVersion)
        assertTrue(row.searchText.contains("Todo 1"))
        assertEquals(listOf("part1"), provider.asked)
    }

    @Test
    fun noLocalModelLeavesTheJobWaiting() = runBlocking {
        meeting()
        providerOn = false
        assertEquals(0, service.runPending { false })
        assertEquals(JobState.WAITING.name, job().state)
    }

    @Test
    fun aLongMeetingIsSummarisedInPartsAndMerged() = runBlocking {
        meeting(lines = 9)
        service.runPending { false }
        assertEquals(listOf("part1", "part2", "part3", "overview"), provider.asked)
        val s = SummaryCodec.decode(summary()!!.summaryJson!!)
        assertEquals("Whole meeting.", s.overview)
        assertEquals(3, s.items(SectionKind.TODOS).size)
        assertEquals(3, summary()!!.partCount)
    }

    @Test
    fun aStoppedRunResumesAtTheNextPart() = runBlocking {
        meeting(lines = 9)
        var stop = false
        provider.onPart = { n, _ -> stop = true; SummaryFake.part(n) }
        service.runPending { stop }
        assertEquals(listOf("part1"), provider.asked)
        assertEquals(JobState.READY.name, job().state)
        assertNull(summary()!!.summaryJson)
        provider.asked.clear()
        provider.onPart = { n, _ -> SummaryFake.part(n) }
        service.runPending { false }
        assertEquals(listOf("part2", "part3", "overview"), provider.asked)
        assertEquals(JobState.SUCCEEDED.name, job().state)
    }

    @Test
    fun aQuickNoteMakesTheSummaryStepAside() = runBlocking {
        meeting(lines = 9)
        provider.onPart = { n, _ ->
            if (n == 1) {
                db.captureDao().insertCapture(CaptureEntity("q", "VOICE", "SAVED", 2, "UTC", "en", null, null, null, 2_000, false, 2, 1, null))
                db.captureDao().insertJob(JobEntity("jq", "q", JobKind.TRANSCRIBE.name, "transcribe:q:r1", JobState.READY.name, 0, null, null, null, 1, null, 2, 2))
            }
            SummaryFake.part(n)
        }
        val runsBefore = scheduler.queueRuns
        service.runPending { false }
        assertEquals(listOf("part1"), provider.asked)
        assertEquals(JobState.READY.name, job().state)
        assertEquals(0, job().attempt)
        assertTrue(scheduler.queueRuns > runsBefore)
    }

    @Test
    fun aCutOffAnswerSplitsThePartAndKeepsBothHalves() = runBlocking {
        meeting(lines = 9)
        // A whole part's answer runs past the output limit and is cut off; a half fits.
        provider.onPart = { n, user -> if (n == 2 && Regex("Line \\d").findAll(user).count() > 2) SummaryFake.part(n).dropLast(20) else SummaryFake.part(n) }
        service.runPending { false }
        assertEquals(listOf("part1", "part2", "part2", "part2", "part3", "overview"), provider.asked)
        val s = SummaryCodec.decode(summary()!!.summaryJson!!)
        assertEquals(emptyList<Int>(), s.skippedParts)
    }

    @Test
    fun aRunLeftByAKilledProcessResumesAtOnce() = runBlocking {
        meeting(lines = 3)
        now = 50_000
        db.processingDao().updateJob(job().copy(state = JobState.RUNNING.name, attempt = 1, leaseUntil = now + 1_000_000, updatedAt = 40_000))
        val restarted = SummaryService(
            db, ProviderFactory { ProviderSession(provider) }, scheduler, progress, clock = { now }, partBudget = 60, processStartedAt = 45_000,
        )
        assertEquals(1, restarted.runPending { false })
        assertEquals(JobState.SUCCEEDED.name, job().state)
    }

    @Test
    fun aModelThatFailsToLoadFailsTheJob() = runBlocking {
        meeting(lines = 3)
        val broken = SummaryService(db, ProviderFactory { throw OutOfMemoryError("load") }, scheduler, progress, clock = { now }, partBudget = 60)
        assertEquals(0, broken.runPending { false })
        assertEquals(JobState.FAILED_RETRYABLE.name, job().state)
        assertEquals("MEMORY", job().errorCategory)
    }

    @Test
    fun aWaitingTypedNoteMakesTheSummaryStepAside() = runBlocking {
        meeting(lines = 9)
        provider.onPart = { n, _ ->
            if (n == 1) {
                db.captureDao().insertCapture(CaptureEntity("q", "TEXT", "SAVED", 2, "UTC", "en", null, null, null, null, false, 2, 1, null))
                db.captureDao().insertJob(JobEntity("jq", "q", JobKind.EXTRACT.name, "extract:q:r1", JobState.WAITING.name, 0, null, null, null, 1, null, now, now))
            }
            SummaryFake.part(n)
        }
        service.runPending { false }
        assertEquals(listOf("part1"), provider.asked)
        assertEquals(JobState.READY.name, job().state)
    }

    @Test
    fun aNoteThatCannotBeSortedNowDoesNotHoldTheSummaryUp() = runBlocking {
        meeting(lines = 9)
        // Queued before this run and still waiting (sorting is off or its provider can't be reached).
        db.captureDao().insertCapture(CaptureEntity("q", "TEXT", "SAVED", 2, "UTC", "en", null, null, null, null, false, 2, 1, null))
        db.captureDao().insertJob(JobEntity("jq", "q", JobKind.EXTRACT.name, "extract:q:r1", JobState.WAITING.name, 0, null, null, null, 1, null, 2, 2))
        service.runPending { false }
        assertEquals(listOf("part1", "part2", "part3", "overview"), provider.asked)
    }

    @Test
    fun anotherModelUserMakesTheSummaryStepAside() = runBlocking {
        meeting(lines = 9)
        val polite = SummaryService(
            db, ProviderFactory { ProviderSession(provider) }, scheduler, progress, clock = { now }, partBudget = 60,
            othersWaiting = { provider.asked.isNotEmpty() },
        )
        polite.runPending { false }
        assertEquals(listOf("part1"), provider.asked)
        assertEquals(JobState.READY.name, job().state)
        assertTrue(polite.steppedAside)
    }

    @Test
    fun aSummaryAskedForBeforeTheTranscriptWaitsForIt() = runBlocking {
        meeting(lines = 3)
        db.captureDao().deleteTranscripts("m")
        service.runPending { false }
        assertEquals(JobState.CANCELED.name, job().state)
        assertEquals("NO_TRANSCRIPT", job().errorCategory)
    }

    @Test
    fun aBadAnswerIsSplitThenSkipped() = runBlocking {
        meeting(lines = 9)
        provider.onPart = { n, _ -> if (n == 2) "not json" else SummaryFake.part(n) }
        service.runPending { false }
        // Greedy decoding gives the same answer twice, so the part is cut in two instead of asked again.
        assertEquals(listOf("part1", "part2", "part2", "part2", "part3", "overview"), provider.asked)
        val s = SummaryCodec.decode(summary()!!.summaryJson!!)
        assertEquals(listOf(2), s.skippedParts)
        assertEquals(JobState.SUCCEEDED.name, job().state)
    }

    @Test
    fun aTooLongPartIsSplitInTwo() = runBlocking {
        meeting(lines = 3)
        var first = true
        provider.onPart = { n, _ ->
            if (first) {
                first = false
                throw ProviderException("LOCAL_TOO_LONG", "too long", retryable = false)
            }
            SummaryFake.part(n)
        }
        service.runPending { false }
        assertTrue(provider.asked.size >= 3) // the failed whole part, then its halves
        val s = SummaryCodec.decode(summary()!!.summaryJson!!)
        assertTrue(s.skippedParts.isEmpty())
        assertTrue(s.items(SectionKind.KEY_POINTS).isNotEmpty())
        assertEquals(JobState.SUCCEEDED.name, job().state)
    }

    @Test
    fun anAutomaticJobNeverReplacesASummary() = runBlocking {
        meeting(lines = 3)
        service.runPending { false }
        val edited = SummaryCodec.decode(summary()!!.summaryJson!!).copy(overview = "My words.")
        service.saveEdited("m", edited)
        db.captureDao().insertJob(JobEntity("j2", "m", JobKind.SUMMARIZE.name, "summarize:m:again", JobState.WAITING.name, 0, null, null, null, 1, null, 5, 5))
        provider.asked.clear()
        service.runPending { false }
        assertTrue(provider.asked.isEmpty())
        assertEquals("My words.", SummaryCodec.decode(summary()!!.summaryJson!!).overview)
        assertTrue(summary()!!.edited)
    }

    @Test
    fun writeAgainKeepsLanguageAndSlides() = runBlocking {
        meeting(lines = 3)
        service.runPending { false }
        service.setLanguage("m", SummaryLanguage.CHINESE)
        db.summaryDao().setSlides("m", "content://s", "Weekly.pptx", 2)
        service.saveEdited("m", SummaryCodec.decode(summary()!!.summaryJson!!).copy(overview = "Edited"))
        service.write("m")
        val cleared = summary()!!
        assertNull(cleared.summaryJson)
        assertEquals(false, cleared.edited)
        assertEquals("CHINESE", cleared.language)
        assertEquals("content://s", cleared.slidesUri)
        assertEquals(JobState.WAITING.name, job().state)
        assertTrue(scheduler.queueRuns > 0)
        service.runPending { false }
        assertNotNull(summary()!!.summaryJson)
        assertEquals("Overview 1.", SummaryCodec.decode(summary()!!.summaryJson!!).overview)
    }

    @Test
    fun writeStartsASummaryForAnOlderMeeting() = runBlocking {
        meeting(lines = 3)
        db.captureDao().jobsFor("m").forEach { db.processingDao().updateJob(it.copy(state = JobState.CANCELED.name)) }
        service.write("m")
        assertEquals(1, service.runPending { false })
        assertNotNull(summary()!!.summaryJson)
    }

    @Test
    fun progressReportsPartOfTotal() = runBlocking {
        meeting(lines = 9)
        service.runPending { false }
        assertEquals(listOf(SummaryRun("m", 1, 3), SummaryRun("m", 2, 3), SummaryRun("m", 3, 3), null), seen)
        assertNull(progress.current.value)
    }

    @Test
    fun aDeletedMeetingIsNotSummarised() = runBlocking {
        meeting(lines = 3)
        db.captureDao().markDeleted("m", 5)
        service.runPending { false }
        assertTrue(provider.asked.isEmpty())
        assertEquals(JobState.CANCELED.name, job().state)
    }

    @Test
    fun theSummaryWaitsForSpeakers() = runBlocking {
        meeting(lines = 3)
        db.captureDao().insertJob(JobEntity("sp", "m", JobKind.SPEAKERS.name, "speakers:m:r1", JobState.WAITING.name, 0, null, null, null, 1, null, 1, 1))
        assertEquals(0, service.runPending { false })
        assertEquals(JobState.WAITING.name, job().state)
    }

    @Test
    fun theSummaryRunsWhenSpeakersFailed() = runBlocking {
        meeting(lines = 3)
        db.captureDao().insertJob(JobEntity("sp", "m", JobKind.SPEAKERS.name, "speakers:m:r1", JobState.FAILED_PERMANENT.name, 3, null, null, "SPEAKERS", 1, null, 1, 1))
        assertEquals(1, service.runPending { false })
        assertEquals(JobState.SUCCEEDED.name, job().state)
    }

    @Test
    fun theSummaryRemembersTheSpeakerNamesItUsed() = runBlocking {
        meeting(lines = 3)
        val t = db.modelDao().latestTranscript("m")!!
        val lines = com.jyhklam.voi2tx.stt.TranscriptLines.parse(t.segmentsJson, t.text).mapIndexed { i, l -> l.copy(speaker = 1 + i % 2) }
        db.modelDao().insertTranscript(t.copy(id = "t2", version = 2, segmentsJson = com.jyhklam.voi2tx.stt.TranscriptLines.toJson(lines)))
        db.speakerDao().upsertPerson(com.jyhklam.voi2tx.data.db.PersonEntity("tan", "Mr Tan", false, 1, 1, null))
        db.speakerDao().insertSpeakers(
            listOf(
                com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity("m", 1, "tan", null, 1, "MANUAL", null),
                com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity("m", 2, null, null, 1, "AUTO", null),
            ),
        )
        service.runPending { false }
        assertEquals("1=Mr Tan\n2=Speaker 2", summary()!!.speakerNames)
    }
}
