package com.jyhklam.voi2tx.ai

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.models.DownloadOutcome
import com.jyhklam.voi2tx.models.FakeEngine
import com.jyhklam.voi2tx.models.FakeHttp
import com.jyhklam.voi2tx.models.FakeScheduler
import com.jyhklam.voi2tx.models.ModelCatalog
import com.jyhklam.voi2tx.models.ModelDownloader
import com.jyhklam.voi2tx.models.ModelIncompatibleException
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.ModelStatus
import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.models.SmokeTestFailedException
import com.jyhklam.voi2tx.models.fakeModelBytes
import com.jyhklam.voi2tx.models.testCatalogModel
import com.jyhklam.voi2tx.stt.EngineProblem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

private class FakeLlm : LlmEngine {
    override val runtimeId = ModelCatalog.LLAMA_RUNTIME
    var problem: EngineProblem? = null
    var output = "ok"
    val loaded = mutableListOf<String>()
    override fun problem() = problem
    override fun load(modelFile: File, contextTokens: Int): LlmModel {
        loaded += modelFile.name
        return object : LlmModel {
            override fun generate(prompt: String, grammar: String, maxTokens: Int, isCancelled: () -> Boolean) = output
            override fun close() {}
        }
    }
}

/** Language models install, verify and activate like speech models, per task, with their own test run. */
@RunWith(RobolectricTestRunner::class)
class LlmModelRepositoryTest {
    private lateinit var db: Voi2TxDatabase
    private lateinit var models: ModelRepository
    private val llm = FakeLlm()
    private val sttBytes = fakeModelBytes(1_100_000)
    private val llmBytes = fakeModelBytes(1_300_000)
    private val catalog = listOf(
        testCatalogModel("stt", sttBytes),
        testCatalogModel("llm", llmBytes).copy(task = ModelTask.LLM, requiredRuntimeId = ModelCatalog.LLAMA_RUNTIME, format = "gguf"),
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        val storage = StorageRoots(Files.createTempDirectory("llm").toFile()).also { it.ensureCreated() }
        val http = FakeHttp(catalog.associate { it.file.trustedDownloadUri to if (it.task == ModelTask.LLM) llmBytes else sttBytes })
        models = ModelRepository(db, storage, FakeEngine(), ModelDownloader(http), FakeScheduler(), freeBytes = { Long.MAX_VALUE }, catalog = catalog, llm = llm)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun install(id: String) {
        models.requestDownload(id, "1", true)
        assertEquals(DownloadOutcome.Done, models.runDownload(id, "1") { false })
    }

    @Test
    fun eachTaskHasItsOwnActiveModel() = runBlocking {
        install("stt")
        install("llm")
        assertEquals("stt", models.active(ModelTask.STT)!!.modelId)
        assertEquals("llm", models.active(ModelTask.LLM)!!.modelId)
        assertTrue(models.active(ModelTask.LLM)!!.path.startsWith("llm/"))
        assertEquals(listOf("llm.bin"), llm.loaded) // the test run used the language model runtime
    }

    @Test
    fun aFailedTestRunKeepsTheModelInactive() = runBlocking {
        llm.output = "nonsense"
        install("llm")
        assertNull(models.active(ModelTask.LLM))
        assertThrows(SmokeTestFailedException::class.java) { runBlocking { models.activate("llm", "1") } }
        assertEquals(ModelStatus.READY, models.observeModels().first().single { it.modelId == "llm" }.status)
    }

    @Test
    fun unsupportedPhonesCannotDownloadLanguageModels() = runBlocking {
        llm.problem = EngineProblem.UNSUPPORTED_CPU
        assertEquals(ModelStatus.INCOMPATIBLE, models.observeModels().first().single { it.modelId == "llm" }.status)
        assertEquals(ModelStatus.AVAILABLE, models.observeModels().first().single { it.modelId == "stt" }.status)
        assertThrows(ModelIncompatibleException::class.java) { runBlocking { models.requestDownload("llm", "1", true) } }
        Unit
    }
}
