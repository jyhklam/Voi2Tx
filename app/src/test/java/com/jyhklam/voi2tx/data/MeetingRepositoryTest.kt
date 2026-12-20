package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.TranscriptEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.maintenance.AudioDecision
import com.jyhklam.voi2tx.maintenance.RetentionService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
class MeetingRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: Voi2TxDatabase
    private lateinit var storage: StorageRoots
    private lateinit var captures: CaptureRepository
    private lateinit var meetings: MeetingRepository
    private var now = 1_700_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        storage = StorageRoots(tmp.newFolder("files")).also { it.ensureCreated() }
        captures = CaptureRepository(db.captureDao(), storage, clock = { now++ })
        meetings = MeetingRepository(db, storage, clock = { now++ })
    }

    @After fun tearDown() = db.close()

    @Test
    fun aNewMeetingRecordingIsAProtectedVoiceCaptureWithAMeetingRow() = runBlocking {
        val (id, _) = captures.beginVoiceCapture(meeting = NewMeeting(MeetingType.LECTURE, null))
        assertEquals("VOICE", db.captureDao().capture(id)!!.kind)
        assertTrue(db.captureDao().assetsFor(id).single { it.kind == "AUDIO" }.isProtected)
        val m = db.meetingDao().get(id)!!
        assertEquals("LECTURE", m.type)
        assertTrue(m.title, m.title.startsWith("Lecture · "))
    }

    @Test
    fun aGivenTitleIsKeptTrimmed() = runBlocking {
        val (id, _) = captures.beginVoiceCapture(meeting = NewMeeting(MeetingType.MEETING, "  Weekly sync "))
        assertEquals("Weekly sync", db.meetingDao().get(id)!!.title)
    }

    @Test
    fun bookmarksAndNotes() = runBlocking {
        val (id, _) = captures.beginVoiceCapture(meeting = NewMeeting(MeetingType.MEETING, null))
        val mark = meetings.addBookmark(id, 12_000)
        meetings.setNote(mark, " Budget  ")
        assertEquals("Budget", meetings.observeMarks(id).first().single().note)
        assertEquals(12_000L, meetings.observeMarks(id).first().single().atMillis)
        meetings.setNote(mark, "")
        assertNull(meetings.observeMarks(id).first().single().note)
    }

    @Test
    fun deletingAPhotoMarkRemovesThePhoto() = runBlocking {
        val (id, _) = captures.beginVoiceCapture(meeting = NewMeeting(MeetingType.MEETING, null))
        val photo = captures.preparePhoto(attachTo = id)
        captures.photoFile(photo.relativePath).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        captures.completePhoto(photo, taken = true)
        meetings.addPhotoMark(id, photo.assetId, 5_000)
        val mark = meetings.observeMarks(id).first().single()
        assertEquals(photo.relativePath, mark.photoPath)
        meetings.deleteMark(mark.id)
        assertTrue(meetings.observeMarks(id).first().isEmpty())
        assertTrue(db.captureDao().assetsFor(id).single { it.id == photo.assetId }.removedAt != null)
        assertFalse(captures.photoFile(photo.relativePath).exists())
    }

    @Test
    fun importCopiesTheFileAndQueuesTranscription() = runBlocking {
        val result = meetings.importAudio(MeetingType.MEETING, "Board", "board meeting.m4a", "audio/mp4", { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, { 90_000L })
        val id = (result as ImportResult.Imported).captureId
        val asset = db.captureDao().assetsFor(id).single()
        assertEquals("imported/$id.m4a", asset.path)
        assertEquals(3L, asset.bytes)
        assertTrue(asset.isProtected)
        assertEquals("PENDING", asset.status)
        assertEquals(3L, storage.resolve(StorageRoot.RECORDINGS, asset.path).length())
        val capture = db.captureDao().capture(id)!!
        assertEquals("SAVED", capture.state)
        assertEquals(90_000L, capture.durationMillis)
        assertEquals("WAITING", db.captureDao().jobsFor(id).single { it.kind == "TRANSCRIBE" }.state)
        assertEquals("Board", db.meetingDao().get(id)!!.title)
    }

    @Test
    fun aMeetingThatCouldNotBeDecodedSaysSo() = runBlocking {
        val id = (meetings.importAudio(MeetingType.MEETING, null, "a.wma", "audio/x-ms-wma", { ByteArrayInputStream(byteArrayOf(1, 2)) }, { null }) as ImportResult.Imported).captureId
        db.openHelper.writableDatabase.execSQL("UPDATE job SET state = 'FAILED_PERMANENT', errorCategory = 'DECODE' WHERE captureId = ?", arrayOf<Any>(id))
        val meeting = meetings.observe(id).first()!!
        assertEquals(JobState.FAILED_PERMANENT, meeting.sttState)
        assertEquals("DECODE", meeting.sttError)
    }

    @Test
    fun importReportsCopyProgress() = runBlocking {
        val copied = mutableListOf<Long>()
        meetings.importAudio(MeetingType.LECTURE, null, "long.m4a", "audio/mp4", { ByteArrayInputStream(ByteArray(200_000) { 3 }) }, { 1L }, onCopied = { copied += it })
        assertTrue(copied.size > 1)
        assertEquals(copied.sorted(), copied)
        assertEquals(200_000L, copied.last())
    }

    @Test
    fun theMeetingsAudioFileIsFoundForPlayback() = runBlocking {
        val id = (meetings.importAudio(MeetingType.MEETING, null, "a.mp3", "audio/mpeg", { ByteArrayInputStream(byteArrayOf(1, 2)) }, { 1_000L }) as ImportResult.Imported).captureId
        val file = meetings.audioFile(id)
        assertEquals(storage.resolve(StorageRoot.RECORDINGS, "imported/$id.mp3"), file)
        assertNull(meetings.audioFile("missing"))
    }

    @Test
    fun importOfAnEmptyFileIsRefusedAndLeavesNothing() = runBlocking {
        assertEquals(ImportResult.Empty, meetings.importAudio(MeetingType.MEETING, null, "x.mp3", "audio/mpeg", { ByteArrayInputStream(ByteArray(0)) }, { 1L }))
        assertTrue(meetings.observeAll().first().isEmpty())
        assertTrue(storage.resolve(StorageRoot.RECORDINGS, "imported").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun importWithoutALengthStillQueues() = runBlocking {
        val id = (meetings.importAudio(MeetingType.OTHER, null, "talk", "audio/ogg", { ByteArrayInputStream(byteArrayOf(9)) }, { null }) as ImportResult.Imported).captureId
        assertNull(db.captureDao().capture(id)!!.durationMillis)
        assertTrue(db.captureDao().assetsFor(id).single().path.endsWith(".ogg"))
    }

    @Test
    fun importThatCannotBeOpenedIsRefused() = runBlocking {
        assertEquals(ImportResult.Unreadable, meetings.importAudio(MeetingType.MEETING, null, "x.mp3", null, { null }, { 1L }))
        assertTrue(meetings.observeAll().first().isEmpty())
    }

    @Test
    fun meetingAudioIsNeverRemovedByRetention() = runBlocking {
        val (id, file) = captures.beginVoiceCapture(meeting = NewMeeting(MeetingType.MEETING, null))
        file.parentFile?.mkdirs(); file.writeBytes(ByteArray(100))
        captures.finishVoiceCapture(id, 60_000)
        val job = db.captureDao().jobsFor(id).single { it.kind == "TRANSCRIBE" }
        db.processingDao().updateJob(job.copy(state = "SUCCEEDED"))
        db.modelDao().insertTranscript(TranscriptEntity("t", id, 1, "hello", "en", null, "ORIGINAL", null, null, null, now))
        val retention = RetentionService(db, storage, { 7 }, { false }, { false }, clock = { now + 30L * 24 * 3600 * 1000 })
        retention.sweep()
        assertTrue(file.exists())
        assertEquals(AudioDecision.Protected, retention.review().single { it.row.captureId == id }.decision)
    }
}
