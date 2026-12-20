package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.MediaAssetEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MeetingMarkEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MeetingDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.meetingDao()

    @After fun tearDown() = db.close()

    private suspend fun meeting(id: String, at: Long, state: String = "SAVED", deletedAt: Long? = null) {
        db.captureDao().insertCapture(CaptureEntity(id, "VOICE", state, at, "UTC", "en", null, null, null, 60_000, false, at, 1, deletedAt))
        dao.insert(MeetingEntity(id, "MEETING", "Meeting $id", at, at, 0))
    }

    @Test
    fun aMeetingIsListedNewestFirstWithItsCaptureState() = runBlocking {
        meeting("a", 1000)
        meeting("b", 2000)
        db.captureDao().insertJob(JobEntity("j", "a", "TRANSCRIBE", "transcribe:a:r1", "RUNNING", 1, null, null, null, 1, null, 1, 1))
        val rows = dao.observeAll().first()
        assertEquals(listOf("b", "a"), rows.map { it.captureId })
        assertEquals("RUNNING", rows.last().sttState)
        assertNull(rows.first().sttState)
        assertEquals(60_000L, rows.first().durationMillis)
    }

    @Test
    fun deletedOrCancelledMeetingsAreNotListed() = runBlocking {
        meeting("a", 1000, deletedAt = 5)
        meeting("b", 2000, state = "CANCELED")
        meeting("c", 3000)
        assertEquals(listOf("c"), dao.observeAll().first().map { it.captureId })
    }

    @Test
    fun marksComeBackInTimeOrderWithPhotoPaths() = runBlocking {
        meeting("a", 1000)
        db.captureDao().insertAsset(MediaAssetEntity("p", "a", "PHOTO", "ATTACHMENTS", "photos/camera/x.jpg", "image/jpeg", 3, null, "SAVED", false, null, null, null))
        dao.insertMark(MeetingMarkEntity("m2", "a", 5000, "later", null, 2))
        dao.insertMark(MeetingMarkEntity("m1", "a", 1000, null, "p", 1))
        val marks = dao.observeMarks("a").first()
        assertEquals(listOf(1000L, 5000L), marks.map { it.atMillis })
        assertEquals("photos/camera/x.jpg", marks.first().photoPath)
        assertNull(marks.last().photoPath)
    }

    @Test
    fun changingANoteUpdatesTheMeeting() = runBlocking {
        meeting("a", 1000)
        dao.insertMark(MeetingMarkEntity("m", "a", 1000, null, null, 1))
        dao.setMarkNote("m", "Budget", now = 77)
        assertEquals(77L, dao.get("a")!!.updatedAt)
        assertEquals("Budget", dao.marks("a").single().note)
        assertEquals(true, dao.isMeeting("a"))
        assertEquals(false, dao.isMeeting("zzz"))
    }
}
