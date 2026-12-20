package com.jyhklam.voi2tx.recording

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.data.MeetingRepository
import com.jyhklam.voi2tx.data.NewMeeting
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.MeetingType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MeetingMarksTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: Voi2TxDatabase
    private lateinit var captures: CaptureRepository
    private lateinit var meetings: MeetingRepository
    private lateinit var marks: MeetingMarks
    private var elapsed = 0L
    private lateinit var id: String

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        val storage = StorageRoots(tmp.newFolder("files")).also { it.ensureCreated() }
        captures = CaptureRepository(db.captureDao(), storage)
        meetings = MeetingRepository(db, storage)
        marks = MeetingMarks(meetings, captures) { elapsed }
        id = captures.beginVoiceCapture(meeting = NewMeeting(MeetingType.MEETING, null)).first
    }

    @After fun tearDown() = db.close()

    @Test
    fun aBookmarkIsAtTheRecordedTime() = runBlocking {
        elapsed = 65_000
        marks.bookmark(id)
        assertEquals(listOf(65_000L), meetings.observeMarks(id).first().map { it.atMillis })
    }

    @Test
    fun aPhotoMarkUsesTheTimeItWasTapped() = runBlocking {
        elapsed = 10_000
        val pending = marks.preparePhoto(id)
        elapsed = 40_000
        captures.photoFile(pending.photo.relativePath).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2)) }
        marks.completePhoto(pending, taken = true)
        val mark = meetings.observeMarks(id).first().single()
        assertEquals(10_000L, mark.atMillis)
        assertEquals(pending.photo.relativePath, mark.photoPath)
    }

    @Test
    fun aCancelledPhotoLeavesNoMark() = runBlocking {
        val pending = marks.preparePhoto(id)
        marks.completePhoto(pending, taken = false)
        assertTrue(meetings.observeMarks(id).first().isEmpty())
        assertTrue(db.captureDao().assetsFor(id).none { it.kind == "PHOTO" })
    }

    @Test
    fun whilePausedTheMarkIsAtThePausedPosition() {
        val paused = RecordingState.Active(id, paused = true, accumulatedMillis = 30_000, runningSince = 0, meeting = true)
        assertEquals(30_000L, MeetingMarks.positionOf(paused, now = 999_999))
        val running = RecordingState.Active(id, paused = false, accumulatedMillis = 30_000, runningSince = 1_000, meeting = true)
        assertEquals(35_000L, MeetingMarks.positionOf(running, now = 6_000))
        assertEquals(0L, MeetingMarks.positionOf(RecordingState.Idle, now = 6_000))
    }
}
