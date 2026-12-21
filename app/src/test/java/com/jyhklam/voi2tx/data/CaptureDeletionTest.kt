package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.models.FakeScheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.0.2: a capture can be deleted, undone within the Undo window, and its files go once the window has passed. */
@RunWith(RobolectricTestRunner::class)
class CaptureDeletionTest {
    private class Alarms : ReminderScheduler {
        val alarms = mutableMapOf<String, Long>()
        override fun schedule(reminderId: String, version: Int, atMillis: Long) { alarms[reminderId] = atMillis }
        override fun cancel(reminderId: String) { alarms.remove(reminderId) }
    }

    private lateinit var db: Voi2TxDatabase
    private lateinit var storage: StorageRoots
    private lateinit var captures: CaptureRepository
    private lateinit var knowledge: KnowledgeRepository
    private lateinit var tasks: TaskRepository
    private lateinit var deletion: CaptureDeletion
    private val alarms = Alarms()
    private val scheduler = FakeScheduler()
    private val stopped = mutableListOf<String>()
    private var now = 1_800_000_000_000L
    private val zone = "Asia/Kuala_Lumpur"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        storage = StorageRoots(Files.createTempDirectory("del").toFile()).also { it.ensureCreated() }
        knowledge = KnowledgeRepository(db, clock = { now })
        tasks = TaskRepository(db, knowledge, alarms, clock = { now }, zone = { zone })
        captures = CaptureRepository(db.captureDao(), storage, clock = { now })
        deletion = newDeletion()
    }

    private val later = mutableListOf<Pair<Long, suspend () -> Unit>>()

    private fun newDeletion() = CaptureDeletion(
        db, storage, knowledge, tasks, scheduler,
        requestStop = { stopped += it }, clearStop = { stopped -= it }, clock = { now },
        later = { delay, work -> later += delay to work },
    )

    private suspend fun addTranscript(id: String, text: String) = db.modelDao().insertTranscript(
        com.jyhklam.voi2tx.data.db.TranscriptEntity(
            java.util.UUID.randomUUID().toString(), id, 1, text, "en", null, "ORIGINAL", "test", "tiny", "1", now,
        ),
    )

    @After
    fun tearDown() = db.close()

    private suspend fun record(): String {
        val (id, file) = captures.beginVoiceCapture()
        file.writeBytes(ByteArray(4_000) { 1 })
        captures.finishVoiceCapture(id, durationMillis = 2_000)
        return id
    }

    private suspend fun listed(id: String) = captures.observeRecent().first().any { it.id == id }
    private suspend fun transcribeJob(id: String) = db.captureDao().jobsFor(id).single { it.kind == JobKind.TRANSCRIBE.name }
    private fun checkpoint(id: String) = File(storage.dir(StorageRoot.DOWNLOADS), "staging/transcription/$id.json")

    @Test
    fun deleteHidesTheCaptureAndCancelsItsJobs() = runBlocking {
        val id = record()
        deletion.delete(id, alsoLinked = false)
        assertFalse(listed(id))
        assertEquals(JobState.CANCELED.name, transcribeJob(id).state)
        assertEquals(listOf(id), stopped)
    }

    @Test
    fun undoBringsTheCaptureAndItsQueuedWorkBack() = runBlocking {
        val id = record()
        val before = transcribeJob(id).state
        val d = deletion.delete(id, alsoLinked = false)
        val runs = scheduler.queueRuns
        deletion.undo(d)
        assertTrue(listed(id))
        assertEquals(before, transcribeJob(id).state)
        assertTrue(scheduler.queueRuns > runs)
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun aRunningTranscriptionComesBackQueued() = runBlocking {
        val id = record()
        val j = transcribeJob(id)
        db.processingDao().updateJob(j.copy(state = JobState.RUNNING.name, leaseUntil = now + 60_000))
        deletion.undo(deletion.delete(id, alsoLinked = false))
        assertEquals(JobState.READY.name, transcribeJob(id).state)
        assertNull(transcribeJob(id).leaseUntil)
    }

    @Test
    fun deleteAlsoLinkedRemovesNotesAndTasksAndUndoRestoresThem() = runBlocking {
        val id = record()
        val note = knowledge.createEntry(EntryType.NOTE, "Buy seeds", emptyList(), captureId = id)
        val reminderAt = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now + 86_400_000), ZoneId.of(zone))
        val task = tasks.createTask("Water plants", captureId = id, reminderTimes = listOf(reminderAt))
        assertEquals(1, alarms.alarms.size)
        val d = deletion.delete(id, alsoLinked = true)
        assertNotNull(db.knowledgeDao().entry(note)!!.deletedAt)
        assertNotNull(db.knowledgeDao().entry(task)!!.deletedAt)
        assertTrue(alarms.alarms.isEmpty())
        deletion.undo(d)
        assertNull(db.knowledgeDao().entry(note)!!.deletedAt)
        assertNull(db.knowledgeDao().entry(task)!!.deletedAt)
        assertEquals(1, alarms.alarms.size)
    }

    @Test
    fun deleteWithoutLinkedKeepsNotes() = runBlocking {
        val id = record()
        val note = knowledge.createEntry(EntryType.NOTE, "Buy seeds", emptyList(), captureId = id)
        deletion.delete(id, alsoLinked = false)
        assertNull(db.knowledgeDao().entry(note)!!.deletedAt)
    }

    @Test
    fun linkedCountsSplitsNotesAndTasks() = runBlocking {
        val id = record()
        knowledge.createEntry(EntryType.NOTE, "One", emptyList(), captureId = id)
        knowledge.createEntry(EntryType.IDEA, "Two", emptyList(), captureId = id)
        tasks.createTask("Three", captureId = id)
        assertEquals(LinkedCounts(notes = 2, tasks = 1), deletion.linkedCounts(id))
    }

    @Test
    fun filesStayDuringTheUndoWindow() = runBlocking {
        val id = record()
        val d = deletion.delete(id, alsoLinked = false)
        assertEquals(0, deletion.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS - 1))
        assertTrue(captures.audioFile(id)!!.isFile)
    }

    @Test
    fun purgeAfterRestartRemovesFiles() = runBlocking {
        val id = record()
        val audio = captures.audioFile(id)!!
        checkpoint(id).apply { parentFile!!.mkdirs(); writeText("{}") }
        val d = deletion.delete(id, alsoLinked = false)
        // The app is killed inside the Undo window; the next start finishes the job.
        val afterRestart = newDeletion()
        assertEquals(1, afterRestart.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS))
        assertFalse(audio.exists())
        assertFalse(checkpoint(id).exists())
        assertTrue(db.captureDao().assetsFor(id).all { it.removedAt != null })
        assertEquals(0, afterRestart.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS))
    }

    @Test
    fun aDeletedMeetingsSummaryGoesAfterTheUndoWindow() = runBlocking {
        val id = record()
        db.meetingDao().insert(com.jyhklam.voi2tx.data.db.MeetingEntity(id, "MEETING", "Board", now, now, 0))
        val summary = com.jyhklam.voi2tx.domain.MeetingSummary("Secret plans.", emptyMap(), emptyList())
        db.summaryDao().upsert(
            com.jyhklam.voi2tx.data.db.MeetingSummaryEntity(
                id, com.jyhklam.voi2tx.ai.SummaryCodec.encode(summary), "[{}]", 1, false, "AS_SPOKEN", null, 1, 1, "Secret plans.", null, null, now, now,
            ),
        )
        val d = deletion.delete(id, alsoLinked = false)
        deletion.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS - 1)
        assertTrue(db.summaryDao().get(id) != null)
        deletion.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS)
        assertNull(db.summaryDao().get(id))
    }

    @Test
    fun aDeletedMeetingsSpeakersGoAfterTheUndoWindow() = runBlocking {
        val id = record()
        db.meetingDao().insert(com.jyhklam.voi2tx.data.db.MeetingEntity(id, "MEETING", "Board", now, now, 0))
        db.speakerDao().replaceSpeakers(id, listOf(com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity(id, 1, null, ByteArray(8), 1_000, "AUTO", null)))
        val d = deletion.delete(id, alsoLinked = false)
        deletion.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS - 1)
        assertEquals(1, db.speakerDao().speakers(id).size)
        deletion.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS)
        assertEquals(0, db.speakerDao().speakers(id).size)
    }

    @Test
    fun deletingAPhotoCaptureRemovesItsPhoto() = runBlocking {
        val id = captures.importPhoto(null, "image/jpeg") { ByteArray(500) { 2 }.inputStream() }!!
        val photo = captures.photoFile(db.captureDao().assetsFor(id).single().path)
        assertTrue(photo.isFile)
        val d = deletion.delete(id, alsoLinked = false)
        assertFalse(listed(id))
        assertEquals(1, deletion.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS))
        assertFalse(photo.exists())
    }

    /** Notes made from a deleted recording must know it is gone, so they stop showing its transcript and audio. */
    @Test
    fun aDeletedCaptureIsMarkedDeletedWhereNotesLookItUp() = runBlocking {
        val id = record()
        assertFalse(captures.observeCapture(id).first()!!.deleted)
        val d = deletion.delete(id, alsoLinked = false)
        assertTrue(captures.observeCapture(id).first()!!.deleted)
        deletion.undo(d)
        assertFalse(captures.observeCapture(id).first()!!.deleted)
    }

    @Test
    fun purgeRemovesTheTextOfADeletedCaptureNothingUses() = runBlocking {
        val voice = record()
        addTranscript(voice, "my private thoughts")
        val typed = captures.saveText("my typed secret")
        val a = deletion.delete(voice, alsoLinked = false)
        deletion.delete(typed, alsoLinked = false)
        deletion.purgeFiles(a.at + CaptureDeletion.UNDO_WINDOW_MILLIS)
        assertNull(db.modelDao().latestTranscript(voice))
        assertNull(db.captureDao().capture(typed)!!.sourceText)
    }

    @Test
    fun purgeKeepsTheTranscriptWhileANoteStillUsesIt() = runBlocking {
        val id = record()
        addTranscript(id, "buy seeds")
        knowledge.createEntry(EntryType.NOTE, "Buy seeds", emptyList(), captureId = id)
        val d = deletion.delete(id, alsoLinked = false)
        deletion.purgeFiles(d.at + CaptureDeletion.UNDO_WINDOW_MILLIS)
        assertNotNull(db.modelDao().latestTranscript(id))
    }

    /** Leaving the app right after a swipe must not leave a deleted recording's audio on the phone. */
    @Test
    fun deleteSchedulesThePurgeForAfterTheUndoWindow() = runBlocking {
        val id = record()
        val audio = captures.audioFile(id)!!
        deletion.delete(id, alsoLinked = false)
        val (delay, work) = later.single()
        assertTrue(delay > CaptureDeletion.UNDO_WINDOW_MILLIS)
        now += delay
        work()
        assertFalse(audio.exists())
    }
}
