package com.jyhklam.voi2tx.diagnostics

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.ai.Embedder
import com.jyhklam.voi2tx.ai.LlmModel
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.maintenance.BackupOptions
import com.jyhklam.voi2tx.maintenance.BackupWriter
import com.jyhklam.voi2tx.maintenance.ExportFormat
import com.jyhklam.voi2tx.maintenance.Exporter
import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.security.AppLock
import com.jyhklam.voi2tx.stt.STT_SAMPLE_RATE
import com.jyhklam.voi2tx.stt.SpeechModel
import com.jyhklam.voi2tx.stt.SttResult
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import java.util.zip.ZipInputStream

/** T17 (secrets stay out), T18 (collection obeys its switches), T19 (report, clear, benchmark), and the app lock. */
@RunWith(RobolectricTestRunner::class)
class DiagnosticsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = Files.createTempDirectory("diag").toFile()
    private val roots = StorageRoots(File(dir, "files")).also { it.ensureCreated() }
    private var settings = DiagSettings()
    private var now = 1_800_000_000_000L
    private val diagnostics = Diagnostics(roots, settings = { settings }, clock = { now })

    @After
    fun tearDown() {
        Monitor.sink = DiagnosticsSink.Off
    }

    private fun allFiles(): List<File> = listOf(StorageRoot.LOGS, StorageRoot.PERFORMANCE, StorageRoot.ANALYTICS, StorageRoot.TELEMETRY)
        .flatMap { roots.dir(it).walkTopDown().filter(File::isFile).toList() }

    private fun emitEverything(extra: Map<String, Any?> = emptyMap()) {
        Monitor.metric("stt", "transcribe", 12.5, "ms", extra)
        Monitor.log(LogLevel.ERROR, "ai", "extract_failed", extra)
        Monitor.usage("capture_saved")
        Monitor.technical("model_loaded", extra)
    }

    @Test
    fun nothingIsWrittenWhileOffAndEachCategoryKeepsToItsFolder() {
        Monitor.sink = diagnostics
        // Off by default: the master switch, and every category.
        assertFalse(DiagSettings().master)
        assertTrue(DiagSettings().categories.isEmpty())
        emitEverything()
        assertTrue(allFiles().isEmpty())

        // Categories on but master off: still nothing.
        settings = DiagSettings(master = false, categories = DiagCategory.entries.toSet())
        emitEverything()
        assertTrue(allFiles().isEmpty())

        // One category at a time writes only into its own folder.
        DiagCategory.entries.forEach { c ->
            diagnostics.clear()
            settings = DiagSettings(master = true, categories = setOf(c))
            emitEverything()
            val files = allFiles()
            assertEquals(c.name, 1, files.size)
            assertTrue(c.name, files.single().startsWith(diagnostics.dir(c)))
        }

        // Log level filters detail.
        diagnostics.clear()
        settings = DiagSettings(master = true, categories = setOf(DiagCategory.LOGGING), level = LogLevel.WARN)
        Monitor.log(LogLevel.INFO, "ai", "detail")
        assertTrue(allFiles().isEmpty())
        Monitor.log(LogLevel.WARN, "ai", "warned")
        assertEquals(1, diagnostics.lines(DiagCategory.LOGGING).size)

        // Turning it off stops collection at once; what was collected stays until cleared.
        settings = settings.copy(master = false)
        Monitor.log(LogLevel.ERROR, "ai", "after_off")
        assertEquals(1, diagnostics.lines(DiagCategory.LOGGING).size)
        diagnostics.clear()
        assertTrue(allFiles().isEmpty())
    }

    @Test
    fun capsKeepFoldersSmall() {
        settings = DiagSettings(master = true, categories = setOf(DiagCategory.PERFORMANCE))
        val perf = diagnostics.dir(DiagCategory.PERFORMANCE).apply { mkdirs() }
        File(perf, "2020-01-01.jsonl").writeText("{}\n") // older than 7 days
        diagnostics.metric("a", "b", 1.0, "ms")
        assertFalse(File(perf, "2020-01-01.jsonl").exists())
        val logs = diagnostics.dir(DiagCategory.LOGGING).apply { mkdirs() }
        File(logs, "2027-01-01.jsonl").writeBytes(ByteArray((Diagnostics.LOG_CAP).toInt()))
        File(logs, "2027-01-02.jsonl").writeText("{}\n")
        diagnostics.enforceCaps()
        assertEquals(listOf("2027-01-02.jsonl"), logs.listFiles()!!.map { it.name })
    }

    @Test
    fun secretsNeverReachLogsBackupsExportsOrReports() = runBlocking {
        val secret = "sk-ant-api03-AbCdEf0123456789XyZ0123456789abcdEFGH"
        val note = "Dinner with Ana at 12 Rose Street"
        context.getSharedPreferences("secrets", Context.MODE_PRIVATE).edit().putString("ai.provider.apiKey", secret).commit()

        // Logs: neither a key nor personal text survives, whatever an instrumented call passes in.
        settings = DiagSettings(master = true, categories = DiagCategory.entries.toSet(), level = LogLevel.VERBOSE)
        Monitor.sink = diagnostics
        emitEverything(mapOf("key" to secret, "text" to note, "error" to "IOException", "chunks" to 3))
        Monitor.technical(secret)
        Monitor.log(LogLevel.ERROR, note, secret)
        val logged = allFiles().joinToString("\n") { it.readText() }
        assertFalse(logged.contains(secret))
        assertFalse(logged.contains("Rose Street"))
        assertTrue(logged.contains("IOException")) // short codes are kept, so the logs stay useful
        assertTrue(logged.contains("\"chunks\":3"))

        // Backup and export.
        val db = Room.databaseBuilder(context, Voi2TxDatabase::class.java, File(dir, "databases/voi2tx.db").path).allowMainThreadQueries().build()
        try {
            CaptureRepository(db.captureDao(), roots).saveText(note)
            val prefs = AppPreferences(context)
            val backup = ByteArrayOutputStream().also {
                BackupWriter(db, roots, File(dir, "databases/voi2tx.db"), File(dir, "work"), "0.9.0", settings = { prefs.snapshot() }).write(it, BackupOptions())
            }.toByteArray()
            val entries = unzip(backup)
            assertTrue(entries.keys.any { it.startsWith("database/") })
            entries.forEach { (name, bytes) -> assertFalse(name, String(bytes, Charsets.ISO_8859_1).contains(secret)) }
            ExportFormat.entries.forEach { f ->
                val out = ByteArrayOutputStream().also { Exporter(db, "0.9.0", zone = { ZoneOffset.UTC }).write(f, it) }.toString()
                assertFalse(f.name, out.contains(secret))
            }
        } finally {
            db.close()
        }

        // The shareable report.
        val report = DiagnosticsReport(diagnostics, { settings }, DeviceFacts(34, listOf("arm64-v8a"), "0.9.0"), clock = { now })
        val text = ByteArrayOutputStream().also { report.write(it) }.toString()
        assertFalse(text.contains(secret))
        assertFalse(text.contains("Rose Street"))
        // A line slipped into a folder by hand is sanitised again (or dropped) on the way out.
        File(diagnostics.dir(DiagCategory.LOGGING), "2027-01-01.jsonl").appendText("{\"event\":\"$note\",\"k\":\"$secret\"}\nnot json $secret\n")
        val again = ByteArrayOutputStream().also { report.write(it) }.toString()
        assertFalse(again.contains(secret))
        assertFalse(again.contains("Rose Street"))
    }

    @Test
    fun reportHoldsWhatWasCollectedAndClearRemovesIt() {
        settings = DiagSettings(master = true, categories = setOf(DiagCategory.USAGE, DiagCategory.PERFORMANCE))
        diagnostics.usage("searched")
        diagnostics.metric("search", "query", 4.0, "ms", mapOf("results" to 2))
        Benchmark.save(listOf(BenchResult(ModelTask.STT, BenchStatus.OK, "whisper-base@1", 10, 20, 3.5)), diagnostics.benchmarkDir(), now)
        val report = DiagnosticsReport(diagnostics, { settings }, DeviceFacts(34, listOf("arm64-v8a"), "0.9.0"), clock = { now })
        val json = JSONObject(ByteArrayOutputStream().also { report.write(it) }.toString())
        assertEquals("voi2tx-diagnostics", json.getString("format"))
        assertEquals("searched", json.getJSONObject("collected").getJSONArray("USAGE").getJSONObject(0).getString("event"))
        assertEquals(1, json.getJSONObject("collected").getJSONArray("PERFORMANCE").length())
        assertEquals(0, json.getJSONObject("collected").getJSONArray("LOGGING").length())
        assertEquals("whisper-base@1", json.getJSONArray("savedBenchmarks").getJSONObject(0).getJSONArray("results").getJSONObject(0).getString("modelId"))

        diagnostics.clear()
        assertTrue(allFiles().isEmpty())
        val empty = JSONObject(ByteArrayOutputStream().also { report.write(it) }.toString())
        assertEquals(0, empty.getJSONObject("collected").getJSONArray("USAGE").length())
        assertEquals(0, empty.getJSONArray("savedBenchmarks").length())
    }

    @Test
    fun benchmarkMeasuresSpeedOnFixedInputAndReportsWhatIsMissing() = runBlocking {
        var clock = 0L
        var heard: FloatArray? = null
        var closed = 0
        val stt = object : SpeechModel {
            override fun transcribe(pcm: FloatArray, language: String?, prompt: String?, onProgress: (Int) -> Unit, isCancelled: () -> Boolean): SttResult {
                heard = pcm
                clock += 2_000_000_000L // two seconds
                return SttResult("", "en", emptyList())
            }
            override fun close() { closed++ }
        }
        val llm = object : LlmModel {
            override fun generate(prompt: String, grammar: String, maxTokens: Int, isCancelled: () -> Boolean): String = error("broken")
            override fun close() { closed++ }
        }
        val bench = Benchmark(
            stt = { clock += 500_000_000L; Loaded("whisper@1", stt) },
            llm = { Loaded("qwen@1", llm) },
            embedder = { null },
            nanoTime = { clock },
        )
        val results = bench.runAll()
        val s = results.single { it.task == ModelTask.STT }
        assertEquals(BenchStatus.OK, s.status)
        assertEquals(500, s.loadMillis)
        assertEquals(2000, s.runMillis)
        assertEquals(5.0, s.score, 0.001) // ten seconds of audio in two seconds
        assertEquals(Benchmark.AUDIO_SECONDS * STT_SAMPLE_RATE, heard!!.size)
        assertTrue(Benchmark.syntheticAudio(1).contentEquals(Benchmark.syntheticAudio(1))) // same input every run
        assertEquals(BenchStatus.FAILED, results.single { it.task == ModelTask.LLM }.status)
        assertEquals(BenchStatus.NOT_INSTALLED, results.single { it.task == ModelTask.EMBEDDING }.status)
        assertEquals(2, closed) // every loaded model is released, even after a failure
        // Results stay in memory: nothing is written unless saved.
        assertFalse(diagnostics.benchmarkDir().exists())
        val embedder = object : Embedder {
            override val dimension = 4
            override fun embed(text: String) = floatArrayOf(1f, 0f, 0f, 0f).also { clock += 100_000_000L }
            override fun close() {}
        }
        val e = Benchmark({ null }, { null }, { Loaded("e5@1", embedder) }, nanoTime = { clock }).runEmbeddings()
        assertEquals(10.0, e.score, 0.001)
    }

    @Test
    fun appLockLocksAtStartAndAfterTheChosenTime() {
        var enabled = true
        var t = 0L
        val lock = AppLock(enabled = { enabled }, lockAfterMillis = { 60_000 }, clock = { t })
        assertTrue(lock.locked.value) // locked when the app starts
        lock.unlocked()
        lock.onBackground(); t += 30_000; lock.onForeground()
        assertFalse(lock.locked.value) // a quick switch away does not lock
        lock.onBackground(); t += 60_000; lock.onForeground()
        assertTrue(lock.locked.value)
        lock.unlocked()
        enabled = false
        lock.onBackground(); t += 600_000; lock.onForeground()
        assertFalse(lock.locked.value)
        assertFalse(AppLock(enabled = { false }, lockAfterMillis = { 0 }).locked.value)
        // Not part of a backup: a restored phone does not inherit a lock it cannot open.
        AppPreferences(context).setAppLock(true)
        assertFalse(AppPreferences(context).snapshot().has("security.appLock"))
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = mutableMapOf<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                out[e.name] = z.readBytes()
            }
        }
        return out
    }
}
