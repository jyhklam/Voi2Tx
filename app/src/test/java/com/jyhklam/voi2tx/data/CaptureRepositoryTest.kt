package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.CaptureKind
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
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

/** Local save before AI (T02/T03), photo and place capture, and the waiting queue. */
@RunWith(RobolectricTestRunner::class)
class CaptureRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: Voi2TxDatabase
    private lateinit var storage: StorageRoots
    private lateinit var repo: CaptureRepository
    private var now = 1_700_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        storage = StorageRoots(tmp.newFolder("files")).also { it.ensureCreated() }
        repo = CaptureRepository(db.captureDao(), storage, clock = { now++ }, zone = { "Asia/Kuala_Lumpur" })
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun typedNoteIsSavedAndQueuedOnce() = runBlocking {
        val id = repo.saveText("Buy milk tomorrow")
        val recent = repo.observeRecent().first()
        assertEquals(listOf(id), recent.map { it.id })
        assertEquals("Buy milk tomorrow", recent.single().text)
        assertEquals("Asia/Kuala_Lumpur", recent.single().zoneId)
        val jobs = db.captureDao().jobsFor(id)
        assertEquals(1, jobs.size)
        assertEquals(JobKind.EXTRACT.name, jobs.single().kind)
        assertEquals(JobState.WAITING.name, jobs.single().state)
        assertEquals(1, repo.observeQueue().first()[JobKind.EXTRACT]?.get(JobState.WAITING))
    }

    @Test
    fun voiceRowExistsBeforeAudioAndIsQueuedForTranscription() = runBlocking {
        val (id, file) = repo.beginVoiceCapture()
        // A crash right now must still leave a recoverable row (T03).
        assertEquals(1, db.captureDao().findRecording().size)
        file.writeBytes(ByteArray(8_000))
        repo.finishVoiceCapture(id, durationMillis = 1_000)
        assertTrue(db.captureDao().findRecording().isEmpty())
        assertEquals(JobKind.TRANSCRIBE.name, db.captureDao().jobsFor(id).single().kind)
        // Finishing twice must not queue a second job.
        repo.finishVoiceCapture(id, durationMillis = 1_000)
        assertEquals(1, db.captureDao().jobsFor(id).size)
    }

    @Test
    fun interruptedRecordingIsKeptAndFlagged() = runBlocking {
        val (id, file) = repo.beginVoiceCapture()
        file.writeBytes(ByteArray(16_000)) // 2 s at 64 kbps
        repo.recoverInterruptedRecordings { false }
        val capture = repo.observeRecent().first().single()
        assertEquals(id, capture.id)
        assertTrue(capture.interrupted)
        assertEquals(2_000L, capture.durationMillis)
    }

    @Test
    fun emptyInterruptedRecordingIsDroppedAndNothingQueued() = runBlocking {
        val (id, _) = repo.beginVoiceCapture()
        repo.recoverInterruptedRecordings { false }
        assertTrue(repo.observeRecent().first().isEmpty())
        assertTrue(db.captureDao().jobsFor(id).isEmpty())
    }

    @Test
    fun discardDeletesAudioAndCancelsCapture() = runBlocking {
        val (id, file) = repo.beginVoiceCapture()
        file.writeBytes(ByteArray(100))
        repo.discardVoiceCapture(id)
        assertFalse(file.exists())
        assertTrue(repo.observeRecent().first().isEmpty())
    }

    @Test
    fun cameraPhotoIsKeptOnlyWhenWritten() = runBlocking {
        val taken = repo.preparePhoto(attachTo = null)
        repo.photoFile(taken.relativePath).writeBytes(ByteArray(500))
        repo.completePhoto(taken, taken = true)

        val cancelled = repo.preparePhoto(attachTo = null)
        repo.completePhoto(cancelled, taken = false)

        val recent = repo.observeRecent().first()
        assertEquals(listOf(taken.captureId), recent.map { it.id })
        assertEquals(CaptureKind.PHOTO, recent.single().kind)
        assertEquals(listOf(taken.relativePath), recent.single().photoPaths)
        assertFalse(repo.photoFile(cancelled.relativePath).exists())
    }

    @Test
    fun photoAttachedToRecordingDoesNotCreateNewCapture() = runBlocking {
        val (id, file) = repo.beginVoiceCapture()
        file.writeBytes(ByteArray(8_000))
        repo.finishVoiceCapture(id, 1_000)
        val photo = repo.preparePhoto(attachTo = id)
        repo.completePhoto(photo, taken = false) // cancelling must not touch the recording
        val imported = repo.importPhoto(id, "image/png") { ByteArray(300).inputStream() }
        assertEquals(id, imported)
        val capture = repo.observeRecent().first().single()
        assertEquals(id, capture.id)
        assertEquals(1, capture.photoPaths.size)
        assertTrue(capture.photoPaths.single().startsWith("photos/imported/") && capture.photoPaths.single().endsWith(".png"))
    }

    @Test
    fun cameraPhotoLeftByKilledProcessIsSettledOnRestart() = runBlocking {
        val written = repo.preparePhoto(attachTo = null)
        repo.photoFile(written.relativePath).writeBytes(ByteArray(10))
        val empty = repo.preparePhoto(attachTo = null)
        repo.recoverPreparedPhotos { false }
        assertEquals(listOf(written.captureId), repo.observeRecent().first().map { it.id })
        assertTrue(db.captureDao().assetsFor(empty.captureId).isEmpty())
    }

    @Test
    fun placeCanBeLabelOnlyOrDeviceFix() = runBlocking {
        val a = repo.saveText("a")
        val b = repo.saveText("b")
        repo.addPlace(a, "  Office  ", null, null, null)
        repo.addPlace(b, null, 3.1579, 101.7116, 25f)
        val byId = repo.observeRecent().first().associateBy { it.id }
        assertEquals("Office", byId.getValue(a).placeLabel)
        assertEquals("3.1579, 101.7116", byId.getValue(b).placeLabel)
        val fix = db.captureDao().locationsFor(b).single()
        assertEquals("DEVICE", fix.provenance)
        assertNull(db.captureDao().locationsFor(a).single().latitude)
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyPlaceIsRejected() = runBlocking {
        repo.addPlace(repo.saveText("a"), "   ", null, null, null)
    }

    @Test(expected = IllegalArgumentException::class)
    fun outOfRangeCoordinatesAreRejected() = runBlocking {
        repo.addPlace(repo.saveText("a"), null, 91.0, 0.0, null)
    }
}
