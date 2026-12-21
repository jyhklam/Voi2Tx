package com.jyhklam.voi2tx.maintenance

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.ReminderScheduler
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.TaskRepository
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.Due
import com.jyhklam.voi2tx.models.ChecksumMismatchException
import com.jyhklam.voi2tx.models.FakeHttp
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** T14 (storage explorer and cache), exports, and the update checker. */
@RunWith(RobolectricTestRunner::class)
class StorageExportUpdateTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun everyByteIsCountedOnceAndDrillDownMatches() {
        val data = Files.createTempDirectory("data").toFile()
        val roots = StorageRoots(File(data, "files")).also { it.ensureCreated() }
        val db = File(data, "databases/voi2tx.db").apply { parentFile?.mkdirs(); writeBytes(ByteArray(1000)) }
        File(db.path + "-wal").writeBytes(ByteArray(200))
        val cache = File(data, "cache").apply { mkdirs() }
        roots.resolve(StorageRoot.RECORDINGS, "pending/a.aac").writeBytes(ByteArray(300))
        roots.resolve(StorageRoot.RECORDINGS, "processed/b.aac").apply { parentFile?.mkdirs(); writeBytes(ByteArray(50)) }
        roots.resolve(StorageRoot.MODELS, "stt/m/1/model.bin").apply { parentFile?.mkdirs(); writeBytes(ByteArray(4000)) }
        File(cache, "transcription/tmp.pcm").apply { parentFile?.mkdirs(); writeBytes(ByteArray(700)) }
        File(data, "shared_prefs/preferences.xml").apply { parentFile?.mkdirs(); writeBytes(ByteArray(10)) }
        File(data, "databases/androidx.work.workdb").writeBytes(ByteArray(20))
        val apk = File(Files.createTempDirectory("apk").toFile(), "base.apk").apply { writeBytes(ByteArray(5000)) }

        val inspector = StorageInspector(roots, data, cache, db, listOf(apk))
        val report = inspector.report()
        fun bytes(c: StorageCategory, root: StorageRoot? = null) = report.categories.single { it.category == c && it.root == root }.bytes
        assertEquals(350, bytes(StorageCategory.ROOT, StorageRoot.RECORDINGS))
        assertEquals(4000, bytes(StorageCategory.ROOT, StorageRoot.MODELS))
        assertEquals(1200, bytes(StorageCategory.DATABASE))
        assertEquals(700, bytes(StorageCategory.CACHE))
        assertEquals(30, bytes(StorageCategory.OTHER))
        // The categories add up to the whole data folder: nothing counted twice or left out.
        assertEquals(data.walkTopDown().filter { it.isFile }.sumOf { it.length() }, report.dataBytes)
        assertEquals(5000, report.appBytes) // the app itself is separate

        val recordings = inspector.children(roots.dir(StorageRoot.RECORDINGS))
        assertEquals(listOf("pending" to 300L, "processed" to 50L), recordings.filter { it.bytes > 0 }.map { it.name to it.bytes })
        try {
            inspector.children(File("/"))
            fail("outside the app")
        } catch (e: IllegalArgumentException) {
            // expected
        }

        // Clearing the cache leaves files in use (recently changed) and never touches the database or models.
        val old = File(cache, "inference/old.bin").apply { parentFile?.mkdirs(); writeBytes(ByteArray(100)); setLastModified(System.currentTimeMillis() - 3_600_000) }
        File(cache, "transcription/tmp.pcm").setLastModified(System.currentTimeMillis())
        assertEquals(100, inspector.clearCache())
        assertFalse(old.exists())
        assertTrue(File(cache, "transcription/tmp.pcm").exists())
        assertTrue(db.exists())
        assertTrue(roots.resolve(StorageRoot.MODELS, "stt/m/1/model.bin").exists())
    }

    @Test
    fun exportsCarryIdsTimesAndNoDerivedData() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        try {
            val knowledge = KnowledgeRepository(db, clock = { 1_000 })
            val tasks = TaskRepository(db, knowledge, object : ReminderScheduler {
                override fun schedule(reminderId: String, version: Int, atMillis: Long) {}
                override fun cancel(reminderId: String) {}
            }, clock = { 1_000 }, zone = { "UTC" })
            val garden = knowledge.createTopic("Garden", description = "Roses and beds")
            val sub = knowledge.createTopic("Roses", parentId = garden)
            val task = tasks.createTask(
                "=SUM(A1), water \"roses\"", topicIds = listOf(sub), due = Due(LocalDate.of(2030, 1, 2)),
                reminderTimes = listOf(LocalDateTime.of(2030, 1, 2, 8, 0)),
            )
            val exporter = Exporter(db, "0.8.0", zone = { ZoneOffset.UTC }, clock = { 2_000 })

            val md = export(exporter, ExportFormat.MARKDOWN)
            assertTrue(md.contains("## Garden"))
            assertTrue(md.contains("### Roses"))
            assertTrue(md.contains("Roses and beds"))
            assertTrue(md.contains("entry $task"))
            assertTrue(md.contains("## History"))

            val json = JSONObject(export(exporter, ExportFormat.JSON))
            assertEquals(Voi2TxDatabase.VERSION, json.getInt("schemaVersion"))
            assertEquals(2, json.getJSONArray("topic").length())
            assertEquals(task, json.getJSONArray("task").getJSONObject(0).getString("entryId"))
            assertEquals(sub, json.getJSONArray("entry_topic").getJSONObject(0).getString("topicId"))
            assertFalse(json.has("search_chunk"))
            assertFalse(json.has("model_inventory"))

            val csv = export(exporter, ExportFormat.CSV).lines()
            assertTrue(csv[0].startsWith("kind,id,title"))
            // A title that looks like a formula is defused, and quotes are escaped.
            assertTrue(csv[1], csv[1].startsWith("task,$task,\"'=SUM(A1), water \"\"roses\"\"\",OPEN"))
            assertTrue(csv[1].contains(",2030-01-02,"))
            assertTrue(csv.any { it.startsWith("reminder,") && it.contains("2030-01-02T08:00") })
        } finally {
            db.close()
        }
    }

    @Test
    fun csvCellsAreQuotedAndDefused() {
        assertEquals("plain", Exporter.csvCell("plain"))
        assertEquals("\"a,b\"", Exporter.csvCell("a,b"))
        assertEquals("'+1", Exporter.csvCell("+1"))
        assertEquals("'@cmd", Exporter.csvCell("@cmd"))
        assertEquals("\"line\nbreak\"", Exporter.csvCell("line\nbreak"))
    }

    @Test
    fun versionsCompareNumerically() {
        assertTrue(UpdateChecker.compareVersions("0.10.0", "0.9.9") > 0)
        assertTrue(UpdateChecker.compareVersions("0.8.0", "0.8.0") == 0)
        assertTrue(UpdateChecker.compareVersions("1.0.0-beta", "1.0.0") < 0)
        assertTrue(UpdateChecker.compareVersions("1.0", "1.0.0") == 0)
        assertNull(UpdateChecker.parse("abc"))
    }

    @Test
    fun theCheckerPicksTheRightApkAndVerifiesItsChecksum() {
        val apk = ByteArray(3000) { it.toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(apk).toHex()
        val base = "https://github.com/${UpdateChecker.REPO}/releases/download/v0.9.0/"
        fun releases(sums: String) = FakeHttp(
            mapOf(
                "https://api.github.com/repos/${UpdateChecker.REPO}/releases?per_page=10" to JSONArray()
                    .put(JSONObject().put("tag_name", "v1.0.0").put("draft", true))
                    .put(
                        JSONObject().put("tag_name", "v0.9.0").put("name", "Voi2Tx 0.9.0").put("body", "Notes").put("prerelease", true)
                            .put("html_url", "https://github.com/x").put(
                                "assets",
                                JSONArray()
                                    .put(asset("Voi2Tx-v0.9.0-dev.apk", base, apk.size))
                                    .put(asset("Voi2Tx-v0.9.0.apk", base, 99))
                                    .put(asset("SHA256SUMS.txt", base, sums.length)),
                            ),
                    ).toString().toByteArray(),
                base + "Voi2Tx-v0.9.0-dev.apk" to apk,
                base + "SHA256SUMS.txt" to sums.toByteArray(),
            ),
        )
        val checker = UpdateChecker(releases("$sha  Voi2Tx-v0.9.0-dev.apk\n"), "0.8.0", development = true)
        val release = checker.latest()!!
        assertEquals("0.9.0", release.version) // the draft is skipped
        assertEquals("Voi2Tx-v0.9.0-dev.apk", release.apk?.name)
        assertTrue(checker.isNewer(release))
        val dir = Files.createTempDirectory("upd").toFile()
        val file = checker.download(release, dir, {}, { false })
        assertTrue(file.readBytes().contentEquals(apk))

        // A checksum that does not match deletes the download.
        val bad = UpdateChecker(releases("${"0".repeat(64)}  Voi2Tx-v0.9.0-dev.apk\n"), "0.8.0", development = true)
        try {
            bad.download(bad.latest()!!, dir, {}, { false })
            fail("expected a checksum failure")
        } catch (e: ChecksumMismatchException) {
            assertFalse(File(dir, "update.apk").exists())
        }
        // The installed version is not offered again.
        assertFalse(UpdateChecker(releases(""), "0.9.0", development = true).let { it.isNewer(it.latest()!!) })
    }

    private fun asset(name: String, base: String, size: Int) =
        JSONObject().put("name", name).put("browser_download_url", base + name).put("size", size)

    @Test
    fun exportIncludesMeetingSummaries() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        try {
            db.captureDao().insertCapture(com.jyhklam.voi2tx.data.db.CaptureEntity("meet", "VOICE", "READY", 1, "UTC", "en", null, null, null, 60_000, false, 1, 1, null))
            db.meetingDao().insert(com.jyhklam.voi2tx.data.db.MeetingEntity("meet", "MEETING", "Board", 1, 1, 0))
            val summary = com.jyhklam.voi2tx.domain.MeetingSummary("We agreed the budget.", emptyMap(), emptyList())
            db.summaryDao().upsert(
                com.jyhklam.voi2tx.data.db.MeetingSummaryEntity(
                    "meet", com.jyhklam.voi2tx.ai.SummaryCodec.encode(summary), "[]", 1, false, "AS_SPOKEN", null, 1, 1, "We agreed the budget.", null, null, 1, 1,
                ),
            )
            val json = JSONObject(export(Exporter(db, "1.1.1", zone = { ZoneOffset.UTC }, clock = { 2_000 }), ExportFormat.JSON))
            val rows = json.getJSONArray("meeting_summary")
            assertEquals(1, rows.length())
            assertEquals("meet", rows.getJSONObject(0).getString("captureId"))
            assertTrue(rows.getJSONObject(0).getString("summaryJson").contains("We agreed the budget."))
        } finally {
            db.close()
        }
    }

    @Test
    fun exportHasPeopleButNoVoiceData() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        try {
            db.captureDao().insertCapture(com.jyhklam.voi2tx.data.db.CaptureEntity("meet", "VOICE", "READY", 1, "UTC", "en", null, null, null, 60_000, false, 1, 1, null))
            db.meetingDao().insert(com.jyhklam.voi2tx.data.db.MeetingEntity("meet", "MEETING", "Board", 1, 1, 0))
            val dao = db.speakerDao()
            dao.upsertPerson(com.jyhklam.voi2tx.data.db.PersonEntity("p1", "Mr Tan", false, 1, 1, null))
            dao.upsertProfile(com.jyhklam.voi2tx.data.db.VoiceProfileEntity("p1", "voice", ByteArray(8), 1, 1))
            dao.replaceSpeakers("meet", listOf(com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity("meet", 1, "p1", ByteArray(8), 1_000, "MANUAL", null)))
            val json = JSONObject(export(Exporter(db, "1.2.0", zone = { ZoneOffset.UTC }, clock = { 2_000 }), ExportFormat.JSON))
            assertEquals("Mr Tan", json.getJSONArray("person").getJSONObject(0).getString("name"))
            assertTrue(!json.has("voice_profile"))
            assertTrue(!json.has("meeting_speaker"))
        } finally {
            db.close()
        }
    }

    private fun export(exporter: Exporter, format: ExportFormat): String =
        ByteArrayOutputStream().also { exporter.write(format, it) }.toString(Charsets.UTF_8.name())
}
