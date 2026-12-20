package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MeetingSummaryEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MeetingSummaryDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.summaryDao()

    @After fun tearDown() = db.close()

    private suspend fun meeting(id: String) {
        db.captureDao().insertCapture(CaptureEntity(id, "VOICE", "SAVED", 1, "UTC", "en", null, null, null, 60_000, false, 1, 1, null))
        db.meetingDao().insert(MeetingEntity(id, "MEETING", "Meeting $id", 1, 1, 0))
    }

    private fun row(id: String) = MeetingSummaryEntity(
        captureId = id, summaryJson = "{}", partsJson = "[]", partCount = 1, edited = false, language = "AS_SPOKEN",
        modelRef = "m", promptVersion = 1, transcriptVersion = 1, searchText = "s", slidesUri = null, slidesName = null,
        createdAt = 1, updatedAt = 1,
    )

    @Test
    fun upsertThenObserve() = runBlocking {
        meeting("a")
        dao.upsert(row("a"))
        assertEquals(row("a"), dao.observe("a").first())
        dao.upsert(row("a").copy(searchText = "t"))
        assertEquals("t", dao.get("a")?.searchText)
    }

    @Test
    fun setSlidesKeepsTheSummary() = runBlocking {
        meeting("a")
        dao.upsert(row("a"))
        dao.setSlides("a", "content://x", "Weekly 2026-12-20.pptx", 5)
        val r = dao.get("a")!!
        assertEquals("{}", r.summaryJson)
        assertEquals("content://x", r.slidesUri)
        assertEquals("Weekly 2026-12-20.pptx", r.slidesName)
        assertEquals(5L, r.updatedAt)
        dao.setLanguage("a", "CHINESE", 6)
        assertEquals("CHINESE", dao.get("a")?.language)
    }
}
