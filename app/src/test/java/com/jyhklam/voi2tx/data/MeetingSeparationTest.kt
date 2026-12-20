package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.MeetingType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Meetings live in their own section: never in "Just captured" or the Inbox. */
@RunWith(RobolectricTestRunner::class)
class MeetingSeparationTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: Voi2TxDatabase
    private lateinit var captures: CaptureRepository
    private lateinit var meetings: MeetingRepository
    private var now = 1_700_000_000_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        val storage = StorageRoots(tmp.newFolder("files")).also { it.ensureCreated() }
        captures = CaptureRepository(db.captureDao(), storage, clock = { now++ })
        meetings = MeetingRepository(db, storage, clock = { now++ })
    }

    @After fun tearDown() = db.close()

    private suspend fun recorded(meeting: NewMeeting?): String {
        val (id, file) = captures.beginVoiceCapture(meeting = meeting)
        file.parentFile?.mkdirs(); file.writeBytes(ByteArray(100))
        captures.finishVoiceCapture(id, 60_000)
        return id
    }

    @Test
    fun meetingsAreNotInJustCapturedOrTheInbox() = runBlocking {
        val note = recorded(null)
        recorded(NewMeeting(MeetingType.MEETING, null))
        assertEquals(listOf(note), db.captureDao().observeRecent(50).first().map { it.id })
        assertEquals(listOf(note), db.knowledgeDao().observeUnfiledCaptureIds().first())
    }

    @Test
    fun aMeetingRecoveredAfterTheAppWasKilledStaysAMeeting() = runBlocking {
        val (id, file) = captures.beginVoiceCapture(meeting = NewMeeting(MeetingType.LECTURE, "Biology"))
        file.parentFile?.mkdirs(); file.writeBytes(ByteArray(8_000))
        meetings.addBookmark(id, 4_000)
        captures.recoverInterruptedRecordings { false }
        assertEquals(emptyList<String>(), db.captureDao().observeRecent(50).first().map { it.id })
        val m = meetings.observeAll().first().single()
        assertEquals(id, m.captureId)
        assertEquals(CaptureState.SAVED, m.state)
        assertEquals(1, meetings.observeMarks(id).first().size)
    }
}
