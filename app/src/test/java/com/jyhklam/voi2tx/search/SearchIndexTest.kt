package com.jyhklam.voi2tx.search

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.ai.Embedder
import com.jyhklam.voi2tx.ai.EmbeddingEngine
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.TaskRepository
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.PrivacyPolicy
import com.jyhklam.voi2tx.models.DownloadOutcome
import com.jyhklam.voi2tx.models.FakeEngine
import com.jyhklam.voi2tx.models.FakeHttp
import com.jyhklam.voi2tx.models.FakeScheduler
import com.jyhklam.voi2tx.models.ModelCatalog
import com.jyhklam.voi2tx.models.ModelDownloader
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.models.fakeModelBytes
import com.jyhklam.voi2tx.models.testCatalogModel
import com.jyhklam.voi2tx.data.ReminderScheduler
import com.jyhklam.voi2tx.stt.EngineProblem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

/**
 * A stand-in for E5: each known word, in any of the three languages, lights up one shared
 * "concept" dimension, so a Chinese query lands near an English note about the same thing.
 */
class ConceptEmbeddings(private val dims: Int = 8) : EmbeddingEngine {
    private val concepts = mapOf(
        "plumber" to 0, "水管工" to 0, "tukang paip" to 0,
        "sink" to 1, "水槽" to 1, "singki" to 1,
        "budget" to 2, "预算" to 2, "belanjawan" to 2,
        "milk" to 3, "牛奶" to 3, "susu" to 3,
    )
    val embedded = mutableListOf<String>()
    var loads = 0

    override fun problem(): EngineProblem? = null
    override fun loadEmbedder(modelFile: File, contextTokens: Int): Embedder {
        loads++
        return object : Embedder {
            override val dimension = dims
            override fun embed(text: String): FloatArray {
                embedded += text
                val lower = text.lowercase()
                val v = FloatArray(dims) { 0.05f }
                concepts.forEach { (word, d) -> if (word in lower) v[d] += 1f }
                val norm = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
                return FloatArray(dims) { v[it] / norm }
            }
            override fun close() {}
        }
    }
}

private class NoAlarms : ReminderScheduler {
    override fun schedule(reminderId: String, version: Int, atMillis: Long) {}
    override fun cancel(reminderId: String) {}
}

/** T10/T12: local search works without models; meaning search, privacy data and model switches. */
@RunWith(RobolectricTestRunner::class)
class SearchIndexTest {
    private lateinit var db: Voi2TxDatabase
    private lateinit var knowledge: KnowledgeRepository
    private lateinit var tasks: TaskRepository
    private lateinit var captures: CaptureRepository
    private lateinit var models: ModelRepository
    private lateinit var index: SearchIndex
    private val embeddings = ConceptEmbeddings()
    private var now = 1_800_000_000_000L
    private val bytesA = fakeModelBytes(1_100_000)
    private val bytesB = fakeModelBytes(1_200_000)
    private val catalog = listOf(
        testCatalogModel("embed-a", bytesA).copy(task = ModelTask.EMBEDDING, requiredRuntimeId = ModelCatalog.LLAMA_RUNTIME, format = "gguf", embeddingDimension = 8),
        testCatalogModel("embed-b", bytesB).copy(task = ModelTask.EMBEDDING, requiredRuntimeId = ModelCatalog.LLAMA_RUNTIME, format = "gguf", embeddingDimension = 8),
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        val storage = StorageRoots(Files.createTempDirectory("search").toFile()).also { it.ensureCreated() }
        knowledge = KnowledgeRepository(db, clock = { now })
        tasks = TaskRepository(db, knowledge, NoAlarms(), clock = { now }, zone = { "Asia/Kuala_Lumpur" })
        captures = CaptureRepository(db.captureDao(), storage, clock = { now }, zone = { "Asia/Kuala_Lumpur" })
        val http = FakeHttp(mapOf(catalog[0].file.trustedDownloadUri to bytesA, catalog[1].file.trustedDownloadUri to bytesB))
        models = ModelRepository(
            db, storage, FakeEngine(), ModelDownloader(http), FakeScheduler(), freeBytes = { Long.MAX_VALUE },
            catalog = catalog, embeddings = embeddings,
        )
        index = SearchIndex(db, models, embeddings, clock = { now }, catalogDimension = { id, _ -> catalog.firstOrNull { it.modelId == id }?.embeddingDimension })
    }

    @After
    fun tearDown() = db.close()

    private suspend fun install(id: String) {
        models.requestDownload(id, "1", true)
        assertEquals(DownloadOutcome.Done, models.runDownload(id, "1") { false })
    }

    private suspend fun keys(query: String, filters: SearchFilters = SearchFilters()) = index.search(query, filters).hits.map { it.docKey }

    @Test
    fun wordsFindEntriesTopicsAndAliasesWithoutAnyModel() = runBlocking {
        val kitchen = knowledge.createTopic("Kitchen renovation")
        knowledge.addAlias(kitchen, "dapur")
        val note = knowledge.createEntry(EntryType.NOTE, "Call the plumber about the sink leak", listOf(kitchen), title = "Plumber")
        knowledge.createEntry(EntryType.NOTE, "Buy milk", emptyList())

        val r = index.search("plumb")
        assertFalse(r.meaningUsed)
        assertEquals(listOf("entry:$note"), r.hits.map { it.docKey })
        assertEquals(MatchedBy.WORDS, r.hits.single().matchedBy)
        // An alias finds its topic; a topic's name also finds the notes filed in it.
        assertTrue("topic:$kitchen" in keys("dapur"))
        assertTrue("entry:$note" in keys("renovation"))
        assertTrue(keys("nothing like this").isEmpty())
    }

    @Test
    fun chineseAndMalayAreFoundInsideWords() = runBlocking {
        val zh = knowledge.createEntry(EntryType.NOTE, "明天上午十点打电话给水管工，厨房水槽漏水", emptyList())
        val ms = knowledge.createEntry(EntryType.NOTE, "Esok telefon tukang paip tentang singki dapur bocor", emptyList())
        assertEquals(listOf("entry:$zh"), keys("水管工"))
        assertEquals(listOf("entry:$zh"), keys("水槽漏水"))
        assertEquals(listOf("entry:$ms"), keys("paip"))
        // Characters out of order are not a phrase match.
        assertTrue(keys("工管水").isEmpty())
    }

    @Test
    fun editsAndDeletesAreFollowed() = runBlocking {
        val id = knowledge.createEntry(EntryType.NOTE, "Renew the car insurance", emptyList(), title = "Insurance")
        assertEquals(listOf("entry:$id"), keys("insurance"))
        now += 1000
        knowledge.editEntry(id, EntryType.NOTE, "Road tax", "Renew the road tax")
        assertTrue(keys("insurance").isEmpty())
        assertEquals(listOf("entry:$id"), keys("road"))
        knowledge.deleteEntry(id)
        assertTrue(keys("road").isEmpty())
    }

    @Test
    fun filtersByTypeStatusTopicAndDate() = runBlocking {
        val house = knowledge.createTopic("House")
        val garden = knowledge.createTopic("Garden", parentId = house)
        val open = tasks.createTask("Water the plants", topicIds = listOf(garden))
        val done = tasks.createTask("Water the lawn")
        tasks.completeTask(done)
        val idea = knowledge.createEntry(EntryType.IDEA, "Water feature for the pond", listOf(house))

        assertEquals(setOf("entry:$open", "entry:$done"), keys("water", SearchFilters(type = EntryType.TASK.name)).toSet())
        assertEquals(listOf("entry:$open"), keys("water", SearchFilters(taskStatus = "OPEN")))
        // A topic filter includes its subtopics.
        assertEquals(setOf("entry:$open", "entry:$idea"), keys("water", SearchFilters(topicId = house)).toSet())
        assertTrue(keys("water", SearchFilters(sinceMillis = now + 1)).isEmpty())
    }

    @Test
    fun broadensWhenNoRecordHasEveryWord() = runBlocking {
        val id = knowledge.createEntry(EntryType.NOTE, "Dentist appointment on Friday", emptyList())
        val r = index.search("dentist saturday")
        assertTrue(r.broadened)
        assertEquals(listOf("entry:$id"), r.hits.map { it.docKey })
    }

    private suspend fun meeting(title: String, transcript: String): Pair<String, com.jyhklam.voi2tx.data.MeetingRepository> {
        val (id, _) = captures.beginVoiceCapture(meeting = com.jyhklam.voi2tx.data.NewMeeting(com.jyhklam.voi2tx.domain.MeetingType.LECTURE, title))
        captures.finishVoiceCapture(id, 60_000)
        db.modelDao().insertTranscript(com.jyhklam.voi2tx.data.db.TranscriptEntity("t-$id", id, 1, transcript, "en", null, "ORIGINAL", null, null, null, now))
        val storage = StorageRoots(Files.createTempDirectory("m").toFile()).also { it.ensureCreated() }
        return id to com.jyhklam.voi2tx.data.MeetingRepository(db, storage, clock = { now })
    }

    @Test
    fun aMeetingIsFoundByItsTitle() = runBlocking {
        val (id, _) = meeting("Biology lecture 3", "cells divide by mitosis")
        val hit = index.search("biology lecture").hits.single { it.sourceId == id }
        assertTrue(hit.isMeeting)
        assertEquals("Biology lecture 3", hit.title)
        assertTrue(index.search("mitosis").hits.any { it.sourceId == id })
    }

    @Test
    fun aMeetingIsFoundByABookmarkNote() = runBlocking {
        val (id, meetings) = meeting("Weekly sync", "nothing special was said")
        index.sync()
        meetings.setNote(meetings.addBookmark(id, 5_000), "Quarterly forecast")
        assertTrue(index.search("forecast").hits.any { it.sourceId == id })
    }

    @Test
    fun aMeetingIsFoundByItsSummary() = runBlocking {
        val (id, _) = meeting("Weekly sync", "nothing special was said")
        index.sync()
        now += 1
        db.summaryDao().upsert(
            com.jyhklam.voi2tx.data.db.MeetingSummaryEntity(
                id, "{}", "[]", 1, false, "AS_SPOKEN", null, 1, 1, "Hire a photographer for the launch", null, null, now, now,
            ),
        )
        db.meetingDao().touchMeeting(id, now)
        assertTrue(index.search("photographer").hits.any { it.sourceId == id })
    }

    @Test
    fun renamingAMeetingReindexesIt() = runBlocking {
        val (id, meetings) = meeting("Weekly sync", "nothing special was said")
        assertTrue(index.search("weekly").hits.any { it.sourceId == id })
        now += 1
        meetings.rename(id, "Board review", com.jyhklam.voi2tx.domain.MeetingType.MEETING)
        assertFalse(index.search("weekly").hits.any { it.sourceId == id })
        assertTrue(index.search("board review").hits.any { it.sourceId == id })
    }

    @Test
    fun captureTextIsSearchableAndNotRepeatedWhenFiled() = runBlocking {
        val loose = captures.saveText("Ask Mei about the wedding photos")
        val filed = captures.saveText("Wedding venue deposit paid")
        val entry = knowledge.fileCapture(filed, EntryType.NOTE, listOf(knowledge.createTopic("Wedding")), "", "Wedding venue deposit paid")
        val hits = index.search("wedding").hits
        assertTrue(hits.any { it.docKey == "capture:$loose" && it.entryId == null })
        // The filed capture and its entry are one result, opening the entry.
        assertEquals(1, hits.count { it.entryId == entry })
    }

    @Test
    fun privacyOfEveryTopicIsReported() = runBlocking {
        val secret = knowledge.createTopic("Health")
        knowledge.setTopicPrivacy(secret, PrivacyPolicy.PRIVATE)
        knowledge.createEntry(EntryType.NOTE, "Blood test results are fine", listOf(secret))
        knowledge.createEntry(EntryType.NOTE, "Blood donation drive at work", emptyList())
        val byText = index.search("blood").hits.associate { it.text to it.policies }
        assertEquals(listOf(PrivacyPolicy.PRIVATE), byText["Blood test results are fine"])
        assertEquals(listOf(PrivacyPolicy.FLEXIBLE), byText["Blood donation drive at work"])
    }

    @Test
    fun meaningSearchCrossesLanguagesOnceAModelIsActive() = runBlocking {
        val en = knowledge.createEntry(EntryType.NOTE, "Call the plumber tomorrow", emptyList())
        knowledge.createEntry(EntryType.NOTE, "Buy milk and eggs", emptyList())
        install("embed-a")
        assertEquals("embed-a", models.active(ModelTask.EMBEDDING)!!.modelId)
        assertEquals(2, index.embedPending())
        assertTrue(embeddings.embedded.all { it.startsWith("passage: ") || it.startsWith("query: ") })

        val r = index.search("水管工")
        assertTrue(r.meaningUsed)
        assertEquals(listOf("entry:$en"), r.hits.map { it.docKey })
        assertEquals(MatchedBy.MEANING, r.hits.single().matchedBy)
        // Found by words and meaning together.
        assertEquals(MatchedBy.BOTH, index.search("plumber").hits.first().matchedBy)
    }

    @Test
    fun editedRecordsGetNewVectorsAndStaleOnesAreIgnored() = runBlocking {
        val id = knowledge.createEntry(EntryType.NOTE, "Call the plumber", emptyList())
        install("embed-a")
        index.embedPending()
        now += 1000
        knowledge.editEntry(id, EntryType.NOTE, "", "Plan the budget")
        // Before re-embedding, the old vector no longer counts.
        assertTrue(index.search("水管工").hits.isEmpty())
        assertEquals(1, index.embedPending())
        assertEquals(listOf("entry:$id"), keys("预算"))
    }

    @Test
    fun switchingModelsNeverMixesVectorSpaces() = runBlocking {
        val plumber = knowledge.createEntry(EntryType.NOTE, "Call the plumber", emptyList())
        knowledge.createEntry(EntryType.NOTE, "Budget for next year", emptyList())
        install("embed-a")
        index.embedPending()
        val nsA = index.namespace(models.active(ModelTask.EMBEDDING)!!)

        install("embed-b")
        models.activate("embed-b", "1")
        val nsB = index.namespace(models.active(ModelTask.EMBEDDING)!!)
        // New model, nothing indexed yet: meaning search is unavailable, words still work, old vectors kept.
        val before = index.search("plumber")
        assertFalse(before.meaningUsed)
        assertEquals(listOf("entry:$plumber"), before.hits.map { it.docKey })
        assertEquals(setOf(nsA), db.searchDao().namespaces().toSet())

        // Interrupted after one record: both spaces stored, search uses only the active one.
        var calls = 0
        index.embedPending { calls++ > 1 }
        assertEquals(setOf(nsA, nsB), db.searchDao().namespaces().toSet())
        assertEquals(1, db.searchDao().embeddedCount(nsB))

        // Finished: the old space is removed.
        index.embedPending()
        assertEquals(listOf(nsB), db.searchDao().namespaces())
        assertEquals(listOf("entry:$plumber"), keys("水管工"))
    }

    @Test
    fun rebuildStartsOverFromTheNotes() = runBlocking {
        val id = knowledge.createEntry(EntryType.NOTE, "Passport renewal", emptyList())
        install("embed-a")
        index.embedPending()
        index.rebuild()
        assertEquals(listOf("entry:$id"), keys("passport"))
        assertTrue(db.searchDao().namespaces().isEmpty())
        assertEquals(1, index.embedPending())
    }

    @Test
    fun longTextIsSplitIntoOverlappingPassages() {
        val text = (1..60).joinToString(" ") { "Sentence number $it is here." }
        val ranges = SearchText.chunks(text)
        assertTrue(ranges.size > 1)
        assertTrue(ranges.all { it.last - it.first + 1 <= SearchText.MAX_CHUNK_CHARS })
        assertEquals(0, ranges.first().first)
        assertEquals(text.length - 1, ranges.last().last)
        ranges.zipWithNext().forEach { (a, b) -> assertTrue(b.first <= a.last + 1) }
    }

    @Test
    fun normalisationSplitsChineseAndDropsPunctuation() {
        assertEquals("call 水 管 工 now", SearchText.normalise("Call 水管工, NOW!"))
        assertEquals("\"水 管 工\" plumb*", SearchText.matchExpression(SearchText.terms("水管工 plumb")))
        assertEquals(null, SearchText.matchExpression(SearchText.terms("!!!")))
    }

    @Test
    fun searchFindsAMeetingByASpeakersName() = runBlocking {
        val (id, _) = meeting("Weekly sync", "nothing special was said")
        index.sync()
        now += 1
        db.speakerDao().upsertPerson(com.jyhklam.voi2tx.data.db.PersonEntity("p", "Ahmad Faisal", false, now, now, null))
        db.speakerDao().insertSpeakers(listOf(com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity(id, 1, "p", null, 1_000, "MANUAL", null)))
        db.meetingDao().touchMeeting(id, now)
        assertTrue(index.search("ahmad").hits.any { it.sourceId == id })
    }
}
