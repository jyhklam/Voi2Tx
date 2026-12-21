package com.jyhklam.voi2tx.models

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.stt.EngineProblem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.nio.file.Files

/** T11: install, verify, activate, roll back, remove, bad checksum, incompatible, low disk, import. */
@RunWith(RobolectricTestRunner::class)
class ModelRepositoryTest {
    private lateinit var db: Voi2TxDatabase
    private lateinit var storage: StorageRoots
    private val tiny = fakeModelBytes(2 * 1024 * 1024, seed = 1)
    private val base = fakeModelBytes(3 * 1024 * 1024, seed = 2)
    private val catalog = listOf(testCatalogModel("tiny", tiny), testCatalogModel("base", base))
    private lateinit var http: FakeHttp
    private val engine = FakeEngine()
    private val scheduler = FakeScheduler()
    private var free = Long.MAX_VALUE
    private lateinit var repo: ModelRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        storage = StorageRoots(Files.createTempDirectory("models").toFile()).also { it.ensureCreated() }
        http = FakeHttp(catalog.associate { c -> c.file.trustedDownloadUri to (if (c.modelId == "tiny") tiny else base) })
        repo = ModelRepository(db, storage, engine, ModelDownloader(http), scheduler, clock = { 1_000L }, freeBytes = { free }, catalog = catalog)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun install(id: String) {
        repo.requestDownload(id, "1", wifiOnly = true)
        assertEquals(DownloadOutcome.Done, repo.runDownload(id, "1") { false })
    }

    private suspend fun item(id: String) = repo.observeModels().first().single { it.modelId == id }

    @Test
    fun firstVerifiedDownloadBecomesActive() = runBlocking {
        assertEquals(ModelStatus.AVAILABLE, item("tiny").status)
        install("tiny")
        val t = item("tiny")
        assertEquals(ModelStatus.ACTIVE, t.status)
        assertTrue(t.active)
        val file = repo.file(repo.activeStt()!!)
        assertTrue(file.path.contains("models/stt/tiny/1/"))
        assertEquals(tiny.size.toLong(), file.length())
        // The staging file is gone once the model is in place.
        assertFalse(storage.resolve(StorageRoot.DOWNLOADS, ModelRepository.stagingPath(catalog[0])).exists())
    }

    @Test
    fun corruptedDownloadIsDeletedAndPreviousModelStaysActive() = runBlocking {
        install("tiny")
        val tampered = base.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
        http = FakeHttp(mapOf(catalog[1].file.trustedDownloadUri to tampered))
        repo = ModelRepository(db, storage, engine, ModelDownloader(http), scheduler, clock = { 1_000L }, freeBytes = { free }, catalog = catalog)
        repo.requestDownload("base", "1", true)
        assertEquals(DownloadOutcome.Failed, repo.runDownload("base", "1") { false })
        val b = item("base")
        assertEquals(ModelStatus.FAILED, b.status)
        assertEquals(ModelRepository.ERROR_CHECKSUM, b.error)
        assertFalse(storage.resolve(StorageRoot.DOWNLOADS, ModelRepository.stagingPath(catalog[1])).exists())
        assertEquals("tiny", repo.activeStt()!!.modelId)
    }

    @Test
    fun interruptedDownloadResumesFromWhereItStopped() = runBlocking {
        http.failAfterBytes = 1_000_000
        repo.requestDownload("tiny", "1", true)
        assertEquals(DownloadOutcome.Retry, repo.runDownload("tiny", "1") { false })
        assertEquals(ModelStatus.PAUSED, item("tiny").status)
        assertEquals(1_000_000L, item("tiny").downloadedBytes)
        http.failAfterBytes = null
        assertEquals(DownloadOutcome.Done, repo.runDownload("tiny", "1") { false })
        assertEquals(1_000_000L, http.requests.last().second)
        assertEquals(ModelStatus.ACTIVE, item("tiny").status)
    }

    @Test
    fun serverIgnoringRangeRestartsCleanly() = runBlocking {
        http.failAfterBytes = 500_000
        repo.requestDownload("tiny", "1", true)
        repo.runDownload("tiny", "1") { false }
        http.failAfterBytes = null
        http.honourRange = false
        assertEquals(DownloadOutcome.Done, repo.runDownload("tiny", "1") { false })
        assertEquals(tiny.size.toLong(), repo.file(repo.activeStt()!!).length())
    }

    @Test
    fun switchingKeepsThePreviousModelForRollback() = runBlocking {
        install("tiny")
        install("base")
        assertEquals("tiny", repo.activeStt()!!.modelId) // a second download does not take over by itself
        repo.activate("base", "1")
        assertEquals("base", repo.activeStt()!!.modelId)
        assertEquals(ModelStatus.READY, item("tiny").status)
        repo.activate("tiny", "1") // roll back
        assertEquals("tiny", repo.activeStt()!!.modelId)
        assertTrue(scheduler.queueRuns >= 2) // waiting recordings get processed after each switch
    }

    @Test
    fun failedSmokeTestKeepsTheOldModel() = runBlocking {
        install("tiny")
        install("base")
        val f = repo.file(db.modelDao().get("base", "1")!!)
        f.writeBytes(fakeModelBytes(base.size).also { "BAD".toByteArray().copyInto(it, 4) })
        try { repo.activate("base", "1"); fail() } catch (_: SmokeTestFailedException) {}
        assertEquals("tiny", repo.activeStt()!!.modelId)
        assertEquals(ModelRepository.ERROR_SMOKE, item("base").error)
    }

    @Test
    fun activeModelCannotBeRemovedButOthersCan() = runBlocking {
        install("tiny")
        install("base")
        try { repo.remove("tiny", "1"); fail() } catch (_: ModelInUseException) {}
        val baseFile = repo.file(db.modelDao().get("base", "1")!!)
        repo.remove("base", "1")
        assertFalse(baseFile.exists())
        assertEquals(ModelStatus.AVAILABLE, item("base").status)
    }

    @Test
    fun lowDiskAndIncompatiblePhoneAreRefusedBeforeDownloading() = runBlocking {
        free = 10L * 1024 * 1024
        try { repo.requestDownload("tiny", "1", true); fail() } catch (e: InsufficientStorageException) { assertTrue(e.neededBytes > tiny.size) }
        free = Long.MAX_VALUE
        engine.problem = EngineProblem.UNSUPPORTED_CPU
        try { repo.requestDownload("tiny", "1", true); fail() } catch (_: ModelIncompatibleException) {}
        assertEquals(ModelStatus.INCOMPATIBLE, item("tiny").status)
        assertTrue(scheduler.downloads.isEmpty())
    }

    @Test
    fun cancelDeletesThePartialFile() = runBlocking {
        http.failAfterBytes = 300_000
        repo.requestDownload("tiny", "1", true)
        repo.runDownload("tiny", "1") { false }
        repo.cancelDownload("tiny", "1")
        assertEquals(ModelStatus.AVAILABLE, item("tiny").status)
        assertFalse(storage.resolve(StorageRoot.DOWNLOADS, ModelRepository.stagingPath(catalog[0])).exists())
    }

    @Test
    fun importedFileMatchingTheCatalogIsTrusted() = runBlocking {
        val result = repo.importModel(ByteArrayInputStream(base), "whatever")
        assertEquals("base", result.modelId)
        assertEquals(ModelOrigin.TRUSTED, result.origin)
        assertEquals(ModelStatus.READY, item("base").status)
    }

    @Test
    fun unknownImportNeedsConfirmationAndJunkIsRejected() = runBlocking {
        val other = fakeModelBytes(1_500_000, seed = 9)
        val imported = repo.importModel(ByteArrayInputStream(other), "my model")
        assertEquals(ModelOrigin.IMPORTED, imported.origin)
        try { repo.activate(imported.modelId, imported.version); fail() } catch (_: UnverifiedModelException) {}
        repo.acknowledge(imported.modelId, imported.version)
        repo.activate(imported.modelId, imported.version)
        assertEquals(imported.modelId, repo.activeStt()!!.modelId)

        val junk = ByteArray(2_000_000) { 7 }
        try { repo.importModel(ByteArrayInputStream(junk), "junk"); fail() } catch (_: ModelIncompatibleException) {}
        assertEquals(0, storage.resolve(StorageRoot.DOWNLOADS, "staging").listFiles()!!.size)
    }

    @Test
    fun reconcileKeepsGoodFilesAndFlagsMissingOnes() = runBlocking {
        install("tiny")
        install("base")
        repo.reconcile(wifiOnly = true)
        assertEquals(ModelStatus.ACTIVE, item("tiny").status) // still there: not downloaded again
        repo.file(db.modelDao().get("base", "1")!!).delete()
        repo.reconcile(wifiOnly = true)
        assertEquals(ModelStatus.FAILED, item("base").status)
        assertEquals(ModelRepository.ERROR_MISSING, item("base").error)
    }

    @Test
    fun speakerVoicesDownloadBothFiles() = runBlocking {
        val seg = fakeModelBytes(1024 * 1024, seed = 3)
        val voice = fakeModelBytes(1024 * 1024, seed = 4)
        val speakers = listOf(
            testCatalogModel("seg", seg).copy(task = ModelTask.SPEAKER_SEGMENTATION, recommended = true),
            testCatalogModel("voice", voice).copy(task = ModelTask.SPEAKER_VOICE, recommended = true),
        )
        repo = ModelRepository(db, storage, engine, ModelDownloader(http), scheduler, clock = { 1_000L }, freeBytes = { free }, catalog = catalog + speakers, speakerProblem = { null })
        repo.requestSpeakerVoices(wifiOnly = true)
        assertEquals(listOf("seg", "voice"), scheduler.downloads)
        val group = repo.observeModels().first().filter { it.task == ModelTask.SPEAKER_SEGMENTATION || it.task == ModelTask.SPEAKER_VOICE }
        assertEquals(setOf(ModelStatus.DOWNLOADING), group.map { it.status }.toSet())
    }
}
