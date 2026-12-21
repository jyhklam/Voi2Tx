package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity
import com.jyhklam.voi2tx.data.db.PersonEntity
import com.jyhklam.voi2tx.data.db.VoiceProfileEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.speakers.Vectors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpeakerDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.speakerDao()

    @After fun tearDown() = db.close()

    private suspend fun meeting(id: String) {
        db.captureDao().insertCapture(CaptureEntity(id, "VOICE", "SAVED", 1, "UTC", "en", null, null, null, 60_000, false, 1, 1, null))
        db.meetingDao().insert(MeetingEntity(id, "MEETING", "Meeting $id", 1, 1, 0))
    }

    private val tan = PersonEntity("p1", "Mr Tan", isMe = false, createdAt = 1, updatedAt = 1, deletedAt = null)

    @Test
    fun peopleProfilesAndSpeakersRoundTrip() = runBlocking {
        meeting("m")
        dao.upsertPerson(tan)
        dao.upsertPerson(PersonEntity("me", "Joy", isMe = true, createdAt = 1, updatedAt = 1, deletedAt = null))
        assertEquals(listOf("Joy", "Mr Tan"), dao.people().first().map { it.name }.sorted())
        assertEquals("me", dao.me()?.id)
        val v = floatArrayOf(0.1f, -0.2f, 0.3f)
        dao.upsertProfile(VoiceProfileEntity("p1", "voice", Vectors.pack(v), meetings = 2, updatedAt = 5))
        assertArrayEquals(v, Vectors.unpack(dao.profile("p1", "voice")!!.vector), 0f)
        assertEquals(1, dao.profiles("voice").size)
        val speakers = listOf(
            MeetingSpeakerEntity("m", 1, "p1", Vectors.pack(v), 30_000, "MANUAL", null),
            MeetingSpeakerEntity("m", 2, null, null, 10_000, "AUTO", null),
        )
        dao.replaceSpeakers("m", speakers)
        assertEquals(speakers.map { it.number to it.personId }, dao.observeSpeakers("m").first().map { it.number to it.personId })
        dao.replaceSpeakers("m", speakers.take(1))
        assertEquals(listOf(1), dao.speakers("m").map { it.number })
    }

    @Test
    fun forgetAllVoicesKeepsNamesButNoVectors() = runBlocking {
        meeting("m")
        dao.upsertPerson(tan)
        dao.upsertProfile(VoiceProfileEntity("p1", "voice", Vectors.pack(floatArrayOf(1f)), 1, 1))
        dao.replaceSpeakers("m", listOf(MeetingSpeakerEntity("m", 1, "p1", Vectors.pack(floatArrayOf(1f)), 1_000, "MANUAL", null)))
        dao.deleteAllVoiceData()
        assertEquals(0, dao.profiles("voice").size)
        val s = dao.speakers("m").single()
        assertEquals("p1", s.personId)
        assertNull(s.vector)
        assertEquals("Mr Tan", dao.person("p1")?.name)
    }
}
