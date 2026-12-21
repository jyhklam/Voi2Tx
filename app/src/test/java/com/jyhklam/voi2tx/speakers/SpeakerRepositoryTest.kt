package com.jyhklam.voi2tx.speakers

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity
import com.jyhklam.voi2tx.data.db.PersonEntity
import com.jyhklam.voi2tx.data.db.TranscriptEntity
import com.jyhklam.voi2tx.data.db.VoiceProfileEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.stt.LineWord
import com.jyhklam.voi2tx.stt.TranscriptLine
import com.jyhklam.voi2tx.stt.TranscriptLines
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpeakerRepositoryTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.speakerDao()
    private var now = 1_000L
    private val repo = SpeakerRepository(db, voiceModel = { "voice" }, clock = { now })
    private val v1 = floatArrayOf(1f, 0f, 0f)
    private val v2 = floatArrayOf(0f, 1f, 0f)

    @After fun tearDown() = db.close()

    private suspend fun meeting(id: String, lines: List<TranscriptLine>, speakers: List<MeetingSpeakerEntity>) {
        db.captureDao().insertCapture(CaptureEntity(id, "VOICE", "SAVED", 1, "UTC", "en", null, null, null, 60_000, false, 1, 1, null))
        db.meetingDao().insert(MeetingEntity(id, "MEETING", "Meeting $id", 1, 1, 0))
        db.modelDao().insertTranscript(TranscriptEntity("t-$id", id, 1, TranscriptLines.join(lines), "en", TranscriptLines.toJson(lines), "ORIGINAL", null, null, null, 1))
        dao.insertSpeakers(speakers)
    }

    private fun speaker(id: String, n: Int, v: FloatArray?, person: String? = null, source: String = VoiceMatch.AUTO, similarity: Float? = null) =
        MeetingSpeakerEntity(id, n, person, v?.let(Vectors::pack), 10_000, source, similarity)

    private val twoLines = listOf(
        TranscriptLine(0, 0, 2_000, "Good morning all", speaker = 1),
        TranscriptLine(1, 2_000, 4_000, "Morning, shall we start", speaker = 2),
    )

    private suspend fun lines(id: String) = db.modelDao().latestTranscript(id)!!.let { TranscriptLines.parse(it.segmentsJson, it.text) }
    private suspend fun person(name: String) = dao.people().first().first { it.name == name }

    @Test
    fun namingASpeakerCreatesThePersonAndLearns() = runBlocking {
        meeting("m", twoLines, listOf(speaker("m", 1, v1), speaker("m", 2, v2)))
        repo.name("m", 1, personId = null, newName = "  Mr Tan ")
        val tan = person("Mr Tan")
        val row = dao.speakers("m").first { it.number == 1 }
        assertEquals(tan.id, row.personId)
        assertEquals(VoiceMatch.MANUAL, row.source)
        assertArrayEquals(v1, Vectors.unpack(dao.profile(tan.id, "voice")!!.vector), 1e-6f)
        assertEquals(1, dao.profile(tan.id, "voice")!!.meetings)
        val named = repo.observe("m").first()
        assertEquals("Mr Tan", named.first { it.number == 1 }.name)
        assertNull(named.first { it.number == 2 }.name)
    }

    @Test
    fun renamingAPersonRenamesEveryMeeting() = runBlocking {
        dao.upsertPerson(PersonEntity("p", "Tan", false, 1, 1, null))
        meeting("a", twoLines, listOf(speaker("a", 1, v1, "p", VoiceMatch.MANUAL)))
        meeting("b", twoLines, listOf(speaker("b", 2, v1, "p", VoiceMatch.AUTO, 0.9f)))
        repo.rename("p", "Mr Tan Ah Kow")
        assertEquals("Mr Tan Ah Kow", repo.observe("a").first().first { it.number == 1 }.name)
        assertEquals("Mr Tan Ah Kow", repo.observe("b").first().first { it.number == 2 }.name)
        assertTrue(repo.observe("b").first().first { it.number == 2 }.recognised)
        assertEquals(2, repo.people().first().single().meetings)
    }

    @Test
    fun fixingAWrongMatchMovesTheLearning() = runBlocking {
        dao.upsertPerson(PersonEntity("tan", "Tan", false, 1, 1, null))
        dao.upsertPerson(PersonEntity("ali", "Ali", false, 1, 1, null))
        // Tan's profile learnt from two meetings, this one (v2, wrongly) and one with (1,0,0)·2-v2.
        val tanProfile = floatArrayOf(1f, 0.5f, 0f) // mean of (2,0,0)... and v2 → (1, .5, 0)
        dao.upsertProfile(VoiceProfileEntity("tan", "voice", Vectors.pack(tanProfile), 2, 1))
        meeting("m", twoLines, listOf(speaker("m", 1, v2, "tan", VoiceMatch.AUTO, 0.9f)))
        repo.name("m", 1, personId = "ali", newName = null)
        assertArrayEquals(floatArrayOf(2f, 0f, 0f), Vectors.unpack(dao.profile("tan", "voice")!!.vector), 1e-6f)
        assertEquals(1, dao.profile("tan", "voice")!!.meetings)
        assertArrayEquals(v2, Vectors.unpack(dao.profile("ali", "voice")!!.vector), 1e-6f)
        assertEquals("ali", dao.speakers("m").single().personId)
    }

    @Test
    fun movingALineMarksItManual() = runBlocking {
        meeting("m", twoLines, listOf(speaker("m", 1, v1), speaker("m", 2, v2)))
        repo.moveLine("m", 1, toNumber = 1)
        val l = lines("m")
        assertEquals(listOf(1, 1), l.map { it.speaker })
        assertEquals(listOf(false, true), l.map { it.manual })
        assertEquals(2, db.modelDao().latestTranscript("m")!!.version)
        // A new speaker number gets its own row.
        repo.moveLine("m", 0, toNumber = 3)
        assertNotNull(dao.speakers("m").firstOrNull { it.number == 3 })
    }

    @Test
    fun splittingALineUsesWordTimes() = runBlocking {
        val line = TranscriptLine(0, 1_000, 5_000, "I agree. Ali will send it", speaker = 1, words = listOf(
            LineWord(1_000, 1_300, 1), LineWord(1_300, 2_000, 8), LineWord(3_000, 3_400, 12), LineWord(3_400, 3_900, 17),
            LineWord(3_900, 4_400, 22), LineWord(4_400, 5_000, 25),
        ))
        meeting("m", listOf(line), listOf(speaker("m", 1, v1)))
        repo.splitLine("m", 0, at = 8)
        val l = lines("m")
        assertEquals(listOf("I agree.", "Ali will send it"), l.map { it.text })
        assertEquals(listOf(1_000L to 2_000L, 3_000L to 5_000L), l.map { it.startMillis to it.endMillis })
        assertEquals(listOf(true, true), l.map { it.manual })
        assertEquals(listOf(1, 1), l.map { it.speaker })
        assertEquals(listOf(3, 8, 13, 16), l[1].words.map { it.charEnd })
        assertEquals(listOf(0, 1), l.map { it.index })
    }

    @Test
    fun splittingWithoutWordsSharesTimeByText() = runBlocking {
        meeting("m", listOf(TranscriptLine(0, 0, 10_000, "aaaaa bbbbbbbbbbbbbb", speaker = 2)), listOf(speaker("m", 2, v2)))
        repo.splitLine("m", 0, at = 5)
        val l = lines("m")
        assertEquals(listOf("aaaaa", "bbbbbbbbbbbbbb"), l.map { it.text })
        assertEquals(listOf(0L to 2_500L, 2_500L to 10_000L), l.map { it.startMillis to it.endMillis })
    }

    @Test
    fun mergingSpeakersJoinsTheirLines() = runBlocking {
        meeting("m", twoLines, listOf(speaker("m", 1, v1), speaker("m", 2, v2)))
        repo.merge("m", from = 2, into = 1)
        assertEquals(listOf(1, 1), lines("m").map { it.speaker })
        assertEquals(listOf(1), dao.speakers("m").map { it.number })
        assertEquals(20_000L, dao.speakers("m").single().talkMillis)
    }

    @Test
    fun mergingPeopleKeepsOneProfile() = runBlocking {
        dao.upsertPerson(PersonEntity("a", "Tan", false, 1, 1, null))
        dao.upsertPerson(PersonEntity("b", "Mr Tan", false, 1, 1, null))
        dao.upsertProfile(VoiceProfileEntity("a", "voice", Vectors.pack(floatArrayOf(3f, 0f, 0f)), 1, 1))
        dao.upsertProfile(VoiceProfileEntity("b", "voice", Vectors.pack(floatArrayOf(0f, 3f, 0f)), 2, 1))
        meeting("m", twoLines, listOf(speaker("m", 1, v1, "a", VoiceMatch.MANUAL)))
        repo.mergePeople(from = "a", into = "b")
        assertEquals(listOf("Mr Tan"), repo.people().first().map { it.name })
        assertEquals("b", dao.speakers("m").single().personId)
        val p = dao.profile("b", "voice")!!
        assertEquals(3, p.meetings)
        assertArrayEquals(floatArrayOf(1f, 2f, 0f), Vectors.unpack(p.vector), 1e-6f)
        assertNull(dao.profile("a", "voice"))
    }

    @Test
    fun deletingAPersonLeavesSpeakerNumbers() = runBlocking {
        dao.upsertPerson(PersonEntity("p", "Tan", false, 1, 1, null))
        dao.upsertProfile(VoiceProfileEntity("p", "voice", Vectors.pack(v1), 1, 1))
        meeting("m", twoLines, listOf(speaker("m", 1, v1, "p", VoiceMatch.MANUAL), speaker("m", 2, v2)))
        repo.deletePerson("p")
        assertTrue(repo.people().first().isEmpty())
        assertNull(dao.profile("p", "voice"))
        assertEquals(listOf(1, 2), dao.speakers("m").map { it.number })
        assertNull(dao.speakers("m").first().personId)
        assertEquals(listOf(1, 2), lines("m").map { it.speaker })
    }

    @Test
    fun onlyOnePersonIsMe() = runBlocking {
        meeting("m", twoLines, listOf(speaker("m", 1, v1), speaker("m", 2, v2)))
        repo.name("m", 1, personId = null, newName = "Joy", isMe = true)
        repo.name("m", 2, personId = null, newName = "Me too", isMe = true)
        assertEquals("Me too", dao.me()?.name)
        assertFalse(person("Joy").isMe)
        assertTrue(repo.observe("m").first().first { it.number == 2 }.isMe)
    }

    @Test
    fun assigningOneLineToAPersonAddsASpeakerForThem() = runBlocking {
        dao.upsertPerson(PersonEntity("ali", "Ali", false, 1, 1, null))
        meeting("m", twoLines, listOf(speaker("m", 1, v1), speaker("m", 2, v2)))
        repo.assign("m", lineIndex = 1, from = 2, target = AssignTarget.Person("ali"))
        assertEquals(listOf(1, 3), lines("m").map { it.speaker })
        assertEquals("ali", dao.speaker("m", 3)!!.personId)
        // A second line for Ali goes to the same speaker.
        repo.assign("m", lineIndex = 0, from = 1, target = AssignTarget.Person("ali"))
        assertEquals(listOf(3, 3), lines("m").map { it.speaker })
    }

    @Test
    fun assigningAllLinesToMeNamesTheSpeaker() = runBlocking {
        meeting("m", twoLines, listOf(speaker("m", 1, v1), speaker("m", 2, v2)))
        repo.assign("m", lineIndex = null, from = 2, target = AssignTarget.Me("Me"))
        val me = dao.me()!!
        assertEquals(me.id, dao.speaker("m", 2)!!.personId)
        repo.assign("m", lineIndex = null, from = 1, target = AssignTarget.Speaker(2))
        assertEquals(listOf(2, 2), lines("m").map { it.speaker })
    }

    @Test
    fun anUnlabelledLineCanBeGivenASpeaker() = runBlocking {
        dao.upsertPerson(PersonEntity("ali", "Ali", false, 1, 1, null))
        meeting("m", twoLines.mapIndexed { i, l -> if (i == 1) l.copy(speaker = null) else l }, listOf(speaker("m", 1, v1)))
        repo.assign("m", lineIndex = 1, from = null, target = AssignTarget.Person("ali"))
        val l = lines("m")
        assertEquals(1, l[0].speaker)
        assertEquals("ali", dao.speaker("m", l[1].speaker!!)!!.personId)
    }
}
