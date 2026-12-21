package com.jyhklam.voi2tx.maintenance

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.ReminderScheduler
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.TaskRepository
import com.jyhklam.voi2tx.data.createFromSchema
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MediaAssetEntity
import com.jyhklam.voi2tx.data.db.ModelInventoryEntity
import com.jyhklam.voi2tx.data.db.SearchDocEntity
import com.jyhklam.voi2tx.data.db.TranscriptEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.EntryType
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One phone's data: its own files folder, database file and storage roots. */
private class Phone(val context: Context, val dir: File) {
    val roots = StorageRoots(File(dir, "files")).also { it.ensureCreated() }
    val dbFile = File(dir, "databases/voi2tx.db")
    val paths = RestorePaths(File(dir, "files/downloads/staging/restore"), roots, dbFile)
    var db: Voi2TxDatabase = open()

    fun open(): Voi2TxDatabase {
        dbFile.parentFile?.mkdirs()
        return Room.databaseBuilder(context, Voi2TxDatabase::class.java, dbFile.absolutePath).allowMainThreadQueries().build()
    }

    fun reopen() {
        db = open()
    }
}

private class NoAlarms : ReminderScheduler {
    override fun schedule(reminderId: String, version: Int, atMillis: Long) {}
    override fun cancel(reminderId: String) {}
}

/** T15/T16: consistent backups and safe restores, including bad, hostile and newer archives. */
@RunWith(RobolectricTestRunner::class)
class BackupRestoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var a: Phone
    private lateinit var b: Phone
    private val settings = JSONObject().put("storage.retentionDays", 30).put("ai.mode", "OFF")
    private var restoredSettings: JSONObject? = null

    @Before
    fun setUp() {
        a = Phone(context, Files.createTempDirectory("phoneA").toFile())
        b = Phone(context, Files.createTempDirectory("phoneB").toFile())
    }

    @After
    fun tearDown() {
        runCatching { a.db.close() }
        runCatching { b.db.close() }
    }

    @Test
    fun backupOfOnePhoneRestoresOntoAnotherWithCountsLinksAndHistory() = runBlocking {
        val topic = fill(a)
        val zip = backup(a, BackupOptions(photos = true, audio = false))

        // The archive holds what the spec lists, and nothing it excludes.
        val entries = zipNames(zip)
        assertTrue(BackupFormat.MANIFEST in entries)
        assertTrue(BackupFormat.DATABASE in entries)
        assertTrue(BackupFormat.PREFERENCES in entries)
        assertTrue(entries.any { it.startsWith("media/ATTACHMENTS/") })
        assertFalse(entries.any { it.startsWith("media/RECORDINGS/") })
        assertFalse(entries.any { it.contains("models") || it.endsWith(".gguf") })
        val manifest = JSONObject(String(zipEntry(zip, BackupFormat.MANIFEST)))
        assertEquals(false, manifest.getBoolean("encrypted"))
        assertEquals(Voi2TxDatabase.VERSION, manifest.getInt("schemaVersion"))
        assertEquals(2, manifest.getJSONObject("counts").getInt("entries"))
        assertFalse(String(zipEntry(zip, BackupFormat.PREFERENCES)).contains("apiKey"))

        // Phone B already has its own model installed; it must survive the restore.
        b.db.modelDao().upsert(model("whisper-b"))
        val preview = restoreService(b).prepare { ByteArrayInputStream(zip) }
        assertEquals(2, preview.counts["entries"])
        assertEquals(1, preview.counts["photos"])
        assertFalse(preview.audio)
        // Nothing has changed yet.
        assertEquals(0, b.db.maintenanceDao().entryCount())
        assertEquals(preview, restoreService(b).pending())

        swap(b)
        val db = b.db
        assertEquals(2, db.maintenanceDao().entryCount())
        assertEquals(1, db.maintenanceDao().topicCount())
        assertEquals(1, db.maintenanceDao().taskCount())
        assertEquals(1, db.maintenanceDao().reminderCount())
        assertEquals(a.db.maintenanceDao().revisionCount(), db.maintenanceDao().revisionCount())
        assertEquals("Garden", db.knowledgeDao().topic(topic)?.title)
        assertEquals(1, db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM entry_topic WHERE topicId = ?", arrayOf(topic)).use { it.moveToFirst(); it.getInt(0) })
        // The photo file came along and resolves under the new phone's own folders.
        val photo = db.captureDao().assetsFor("photo").single()
        assertTrue(b.roots.resolve(StorageRoot.ATTACHMENTS, photo.path).isFile)
        // The recording was not in the backup: the transcript stays, the audio is marked removed.
        val audio = db.captureDao().assetsFor("voice").single()
        assertEquals("REMOVED", audio.status)
        assertEquals("plant roses", db.modelDao().originalTranscript("voice")?.text)
        // Derived search data is not carried over (rebuilt on start); leases are cleared.
        assertEquals(0, db.searchDao().docCount())
        assertNull(db.captureDao().jobsFor("voice").single().leaseUntil)
        // This phone's models are kept, the other phone's are not imported.
        assertEquals(listOf("whisper-b"), db.modelDao().all().map { it.modelId })
        assertEquals(30, restoredSettings?.getInt("storage.retentionDays"))
        assertEquals(RestoreState.DONE, restoreService(b).outcome())
        assertFalse(b.paths.previous.exists())
    }

    @Test
    fun recordingsAreIncludedWhenChosen() = runBlocking {
        fill(a)
        val zip = backup(a, BackupOptions(photos = false, audio = true))
        assertTrue(zipNames(zip).any { it.startsWith("media/RECORDINGS/") })
        assertFalse(zipNames(zip).any { it.startsWith("media/ATTACHMENTS/") })
        restoreService(b).prepare { ByteArrayInputStream(zip) }
        swap(b)
        val audio = b.db.captureDao().assetsFor("voice").single()
        assertEquals("PENDING", audio.status)
        assertTrue(b.roots.resolve(StorageRoot.RECORDINGS, audio.path).readBytes().contentEquals(AUDIO))
        assertEquals("REMOVED", b.db.captureDao().assetsFor("photo").single().status)
    }

    @Test
    fun meetingRecordingsAreKeptEvenWithoutAudio() = runBlocking {
        fill(a)
        val dao = a.db.captureDao()
        dao.insertCapture(CaptureEntity("meet", "VOICE", "SAVED", 1, "UTC", "en", null, null, null, 3_600_000, false, 1, 1, null))
        a.roots.resolve(StorageRoot.RECORDINGS, "pending/meet.aac").apply { parentFile?.mkdirs(); writeBytes(AUDIO) }
        dao.insertAsset(MediaAssetEntity("meet-a", "meet", "AUDIO", "RECORDINGS", "pending/meet.aac", "audio/aac", AUDIO.size.toLong(), 3_600_000, "PENDING", true, null, null, null))
        dao.insertJob(
            JobEntity("meet-job", "meet", "TRANSCRIBE", "transcribe:meet", "WAITING", 0, leaseUntil = null, nextAttemptAt = null, errorCategory = null,
                inputRevision = 1, modelConfigRef = null, createdAt = 1, updatedAt = 1),
        )
        a.db.meetingDao().insert(MeetingEntity("meet", "MEETING", "Board", 1, 1, 0))
        assertEquals(AUDIO.size.toLong(), a.db.meetingDao().meetingAudioBytes())

        val zip = backup(a, BackupOptions(photos = false, audio = false))
        restoreService(b).prepare { ByteArrayInputStream(zip) }
        swap(b)

        val meetAudio = b.db.captureDao().assetsFor("meet").single()
        assertEquals("PENDING", meetAudio.status)
        assertTrue(b.roots.resolve(StorageRoot.RECORDINGS, meetAudio.path).readBytes().contentEquals(AUDIO))
        assertEquals("WAITING", b.db.captureDao().jobsFor("meet").single { it.kind == "TRANSCRIBE" }.state)
        assertTrue(b.db.meetingDao().isMeeting("meet"))
        assertEquals("REMOVED", b.db.captureDao().assetsFor("voice").single().status)
    }

    @Test
    fun aMeetingSummaryComesBackFromABackup() = runBlocking {
        fill(a)
        a.db.captureDao().insertCapture(CaptureEntity("meet", "VOICE", "READY", 1, "UTC", "en", null, null, null, 3_600_000, false, 1, 1, null))
        a.db.meetingDao().insert(MeetingEntity("meet", "MEETING", "Board", 1, 1, 0))
        val summary = com.jyhklam.voi2tx.domain.MeetingSummary(
            "We agreed the budget.",
            mapOf(com.jyhklam.voi2tx.domain.SectionKind.TODOS to listOf(com.jyhklam.voi2tx.domain.SummaryItem("Send the sheet", owner = "Amy"))),
            emptyList(),
        )
        a.db.summaryDao().upsert(
            com.jyhklam.voi2tx.data.db.MeetingSummaryEntity(
                "meet", com.jyhklam.voi2tx.ai.SummaryCodec.encode(summary), "[]", 2, true, "CHINESE", "llama.cpp:qwen3-1.7b@1", 1, 1,
                "We agreed the budget.", "content://media/external/file/42", "Board 1970-01-01.pptx", 1, 2,
            ),
        )

        val zip = backup(a, BackupOptions(photos = false, audio = false))
        restoreService(b).prepare { ByteArrayInputStream(zip) }
        swap(b)

        val row = b.db.summaryDao().get("meet")!!
        assertEquals(summary, com.jyhklam.voi2tx.ai.SummaryCodec.decode(row.summaryJson!!))
        assertEquals("CHINESE", row.language)
        assertTrue(row.edited)
        assertEquals("Board 1970-01-01.pptx", row.slidesName)
        // The file lives on the other phone: it is not offered here.
        val exporter = com.jyhklam.voi2tx.slides.SlidesExporter(
            b.db, com.jyhklam.voi2tx.data.MeetingRepository(b.db, b.roots), com.jyhklam.voi2tx.slides.AppFilesSink(context), { File(it) },
            { com.jyhklam.voi2tx.slides.SlideLabels.ENGLISH },
        )
        assertFalse(exporter.isAvailable(android.net.Uri.parse(row.slidesUri), row.slidesName!!))
    }

    @Test
    fun peopleAndVoicesComeBackFromABackup() = runBlocking {
        fill(a)
        a.db.captureDao().insertCapture(CaptureEntity("meet", "VOICE", "READY", 1, "UTC", "en", null, null, null, 3_600_000, false, 1, 1, null))
        a.db.meetingDao().insert(MeetingEntity("meet", "MEETING", "Board", 1, 1, 0))
        val speakers = a.db.speakerDao()
        speakers.upsertPerson(com.jyhklam.voi2tx.data.db.PersonEntity("tan", "Mr Tan", false, 1, 1, null))
        val voice = com.jyhklam.voi2tx.speakers.Vectors.pack(floatArrayOf(0.6f, 0.8f, 0f))
        speakers.upsertProfile(com.jyhklam.voi2tx.data.db.VoiceProfileEntity("tan", "campplus@1", voice, 2, 1))
        speakers.insertSpeakers(listOf(com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity("meet", 1, "tan", voice, 60_000, "MANUAL", null)))

        val zip = backup(a, BackupOptions(photos = false, audio = false))
        restoreService(b).prepare { ByteArrayInputStream(zip) }
        swap(b)

        val restored = b.db.speakerDao()
        assertEquals("Mr Tan", restored.person("tan")?.name)
        val profile = restored.profilesOf("tan").single()
        assertTrue(profile.vector.contentEquals(voice))
        assertEquals("tan", restored.speaker("meet", 1)?.personId)
    }

    @Test
    fun aBackupFromBeforeSpeakersStillRestores() = runBlocking {
        val old = File(Files.createTempDirectory("old9").toFile(), "voi2tx.db")
        createFromSchema(old, version = 9) { db ->
            db.execSQL(
                "INSERT INTO capture (id, kind, state, capturedAt, zone, locale, selectedTopicId, selectedEntryId, sourceText, durationMillis, " +
                    "interrupted, createdAt, revision, deletedAt) VALUES ('c9', 'TEXT', 'SAVED', 1, 'UTC', 'en', NULL, NULL, 'before speakers', NULL, 0, 1, 1, NULL)",
            )
        }
        val zip = archive(files = listOf(BackupFormat.DATABASE to old.readBytes()), manifest = { it.put("schemaVersion", 9) })
        restoreService(b).prepare { ByteArrayInputStream(zip) }
        swap(b)
        assertEquals(Voi2TxDatabase.VERSION, b.db.openHelper.readableDatabase.version)
        assertEquals("before speakers", b.db.captureDao().capture("c9")?.sourceText)
        assertTrue(b.db.speakerDao().peopleRows().first().isEmpty())
    }

    @Test
    fun aBackupFromAnOlderVersionIsMigratedWhileStaged() = runBlocking {
        val old = File(Files.createTempDirectory("old").toFile(), "voi2tx.db")
        createFromSchema(old, version = 1) { db ->
            db.execSQL(
                "INSERT INTO capture (id, kind, state, capturedAt, zone, locale, selectedTopicId, selectedEntryId, sourceText, durationMillis, " +
                    "interrupted, createdAt, revision, deletedAt) VALUES ('c1', 'TEXT', 'SAVED', 1, 'UTC', 'en', NULL, NULL, 'hello', NULL, 0, 1, 1, NULL)",
            )
        }
        val zip = archive(
            files = listOf(BackupFormat.DATABASE to old.readBytes()),
            manifest = { it.put("schemaVersion", 1) },
        )
        val preview = restoreService(b).prepare { ByteArrayInputStream(zip) }
        assertEquals(1, preview.schemaVersion)
        swap(b)
        assertEquals(Voi2TxDatabase.VERSION, b.db.openHelper.readableDatabase.version)
        assertEquals("hello", b.db.captureDao().capture("c1")?.sourceText)
    }

    @Test
    fun badArchivesAreRefusedAndNothingChanges() = runBlocking {
        fill(b)
        val before = b.db.maintenanceDao().entryCount()
        val good = backup(a.also { fill(it) }, BackupOptions())
        val db = zipEntry(good, BackupFormat.DATABASE)

        expect(RestoreProblem.NOT_A_BACKUP) { "not a zip".toByteArray() }
        expect(RestoreProblem.NOT_A_BACKUP) { archive(listOf(BackupFormat.DATABASE to db), manifestText = null) }
        expect(RestoreProblem.CORRUPT) { archive(listOf(BackupFormat.DATABASE to db), manifestText = "{ not json") }
        expect(RestoreProblem.NEWER_FORMAT) { archive(listOf(BackupFormat.DATABASE to db)) { it.put("formatVersion", 99) } }
        expect(RestoreProblem.NEWER_SCHEMA) { archive(listOf(BackupFormat.DATABASE to db)) { it.put("schemaVersion", Voi2TxDatabase.VERSION + 1) } }
        expect(RestoreProblem.UNSAFE_PATH) { archive(listOf(BackupFormat.DATABASE to db, "media/ATTACHMENTS/../../../evil" to byteArrayOf(1))) }
        expect(RestoreProblem.UNSAFE_PATH) { archive(listOf(BackupFormat.DATABASE to db, "media/MODELS/x.gguf" to byteArrayOf(1))) }
        expect(RestoreProblem.UNSAFE_PATH) { archive(listOf(BackupFormat.DATABASE to db, "/etc/passwd" to byteArrayOf(1))) }
        expect(RestoreProblem.HASH_MISMATCH) {
            archive(listOf(BackupFormat.DATABASE to db, "media/ATTACHMENTS/photos/x.jpg" to byteArrayOf(1, 2)), tamper = "media/ATTACHMENTS/photos/x.jpg")
        }
        expect(RestoreProblem.CORRUPT) { archive(listOf(BackupFormat.DATABASE to db), extra = "media/ATTACHMENTS/unlisted.jpg") }
        expect(RestoreProblem.CORRUPT) { archive(listOf(BackupFormat.DATABASE to db), sizeLie = BackupFormat.DATABASE) }
        expect(RestoreProblem.DATABASE_INVALID) { archive(listOf(BackupFormat.DATABASE to "garbage".toByteArray())) }
        expect(RestoreProblem.NO_SPACE, free = 0) { good }

        assertEquals(before, b.db.maintenanceDao().entryCount())
        assertNull(restoreService(b).pending())
        assertFalse(b.paths.staged.exists())
        assertFalse(File(b.dir, "evil").exists())
    }

    @Test
    fun anInterruptedSwapIsRolledBackToThePreviousData() = runBlocking {
        fill(b)
        b.roots.resolve(StorageRoot.ATTACHMENTS, "photos/camera/mine.jpg").writeBytes(byteArrayOf(9))
        val zip = backup(a, BackupOptions())
        restoreService(b).prepare { ByteArrayInputStream(zip) }
        restoreService(b).confirm()
        b.db.close()
        // Simulate a crash in the middle of the swap: the journal says SWAPPING and the current database was moved aside.
        val journal = JSONObject(b.paths.journal.readText()).put("state", RestoreState.SWAPPING.name)
        b.paths.journal.writeText(journal.toString())
        b.paths.previousDatabase.parentFile?.mkdirs()
        listOf("", "-wal", "-shm").forEach { s -> File(b.dbFile.path + s).takeIf { it.exists() }?.renameTo(File(b.paths.previousDatabase.path + s)) }
        b.paths.previousMedia(StorageRoot.ATTACHMENTS).parentFile?.mkdirs()
        b.roots.dir(StorageRoot.ATTACHMENTS).renameTo(b.paths.previousMedia(StorageRoot.ATTACHMENTS))

        RestoreSwap.applyPending(b.paths, VERSION_CODE) { fail("settings must not be applied") }
        b.reopen()
        assertEquals(2, b.db.maintenanceDao().entryCount())
        assertTrue(b.roots.resolve(StorageRoot.ATTACHMENTS, "photos/camera/mine.jpg").isFile)
        assertEquals(RestoreState.ROLLED_BACK, restoreService(b).outcome())
    }

    @Test
    fun restoredDataThatNeverOpensIsRolledBack() = runBlocking {
        fill(b)
        val zip = backup(a, BackupOptions()) // phone A is empty
        restoreService(b).prepare { ByteArrayInputStream(zip) }
        restoreService(b).confirm()
        b.db.close()
        RestoreSwap.applyPending(b.paths, VERSION_CODE) { restoredSettings = it }
        // The app never reaches finish(): two more starts, then the previous data comes back.
        RestoreSwap.applyPending(b.paths, VERSION_CODE) { }
        assertTrue(RestoreSwap.awaitingFinish(b.paths))
        RestoreSwap.applyPending(b.paths, VERSION_CODE) { }
        b.reopen()
        assertEquals(2, b.db.maintenanceDao().entryCount())
        assertEquals(RestoreState.ROLLED_BACK, restoreService(b).outcome())
    }

    @Test
    fun aRestoreCheckedByAnOlderAppIsNotApplied() = runBlocking {
        fill(b)
        val zip = backup(a, BackupOptions())
        restoreService(b).prepare { ByteArrayInputStream(zip) }
        restoreService(b).confirm()
        b.db.close()
        RestoreSwap.applyPending(b.paths, VERSION_CODE + 1) { fail("not applied") }
        b.reopen()
        assertEquals(2, b.db.maintenanceDao().entryCount())
        assertEquals(RestoreState.FAILED, restoreService(b).outcome())
    }

    // --- helpers ---

    private suspend fun fill(p: Phone): String {
        val knowledge = KnowledgeRepository(p.db)
        val tasks = TaskRepository(p.db, knowledge, NoAlarms())
        val topic = knowledge.createTopic("Garden")
        val dao = p.db.captureDao()
        dao.insertCapture(CaptureEntity("voice", "VOICE", "SAVED", 1, "UTC", "en", null, null, null, 1000, false, 1, 1, null))
        p.roots.resolve(StorageRoot.RECORDINGS, "pending/voice.aac").apply { parentFile?.mkdirs(); writeBytes(AUDIO) }
        dao.insertAsset(MediaAssetEntity("audio", "voice", "AUDIO", "RECORDINGS", "pending/voice.aac", "audio/aac", AUDIO.size.toLong(), 1000, "PENDING", false, null, null, null))
        dao.insertJob(
            JobEntity("job", "voice", "TRANSCRIBE", "transcribe:voice", "RUNNING", 1, leaseUntil = 999_999, nextAttemptAt = null, errorCategory = null,
                inputRevision = 1, modelConfigRef = null, createdAt = 1, updatedAt = 1),
        )
        p.db.modelDao().insertTranscript(TranscriptEntity("t", "voice", 1, "plant roses", "en", null, "ORIGINAL", "whisper", "m", "1", 2))
        knowledge.fileCapture("voice", EntryType.NOTE, listOf(topic), "Roses", "plant roses")
        dao.insertCapture(CaptureEntity("photo", "PHOTO", "SAVED", 1, "UTC", "en", null, null, null, null, false, 1, 1, null))
        p.roots.resolve(StorageRoot.ATTACHMENTS, "photos/camera/photo.jpg").apply { parentFile?.mkdirs(); writeBytes(PHOTO) }
        dao.insertAsset(MediaAssetEntity("photo-a", "photo", "PHOTO", "ATTACHMENTS", "photos/camera/photo.jpg", "image/jpeg", PHOTO.size.toLong(), null, "KEPT", false, null, null, null))
        tasks.createTask("Water roses", reminderTimes = listOf(LocalDateTime.of(2030, 1, 1, 9, 0)))
        p.db.modelDao().upsert(model("whisper-a"))
        p.db.searchDao().insertDoc(SearchDocEntity(0, "entry:x", "ENTRY", "x", "sig", "hash", 1))
        return topic
    }

    private fun backup(p: Phone, options: BackupOptions): ByteArray {
        val out = ByteArrayOutputStream()
        BackupWriter(p.db, p.roots, p.dbFile, File(p.dir, "work"), "0.8.0", settings = { settings }).write(out, options)
        return out.toByteArray()
    }

    private fun restoreService(p: Phone, free: Long = Long.MAX_VALUE) = RestoreService(
        p.paths,
        openStaged = { f -> Room.databaseBuilder(context, Voi2TxDatabase::class.java, f.absolutePath).allowMainThreadQueries().build() },
        appVersionCode = VERSION_CODE,
        freeBytes = { free },
    )

    /** Confirms, then does what the next app start does: swap before the database opens, then finish. */
    private fun swap(p: Phone) {
        restoreService(p).confirm()
        p.db.close()
        RestoreSwap.applyPending(p.paths, VERSION_CODE) { restoredSettings = it }
        p.reopen()
        p.db.maintenanceDao().let { runBlocking { it.captureCount() } }
        RestoreSwap.finish(p.paths)
    }

    private fun expect(problem: RestoreProblem, free: Long = Long.MAX_VALUE, zip: () -> ByteArray) {
        try {
            restoreService(b, free).prepare { ByteArrayInputStream(zip()) }
            fail("expected $problem")
        } catch (e: RestoreException) {
            assertEquals(problem, e.problem)
        }
    }

    /** Builds an archive by hand, so tests can make it wrong in specific ways. */
    private fun archive(
        files: List<Pair<String, ByteArray>>,
        manifestText: String? = "",
        tamper: String? = null,
        extra: String? = null,
        sizeLie: String? = null,
        manifest: (JSONObject) -> Unit = {},
    ): ByteArray {
        val list = JSONArray()
        files.forEach { (name, bytes) ->
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
            list.put(JSONObject().put("name", name).put("size", if (name == sizeLie) bytes.size - 1L else bytes.size.toLong()).put("sha256", sha))
        }
        val m = JSONObject().put("format", BackupFormat.FORMAT).put("formatVersion", 1).put("appVersion", "0.8.0")
            .put("schemaVersion", Voi2TxDatabase.VERSION).put("createdAt", 1).put("files", list)
        manifest(m)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            files.forEach { (name, bytes) ->
                z.putNextEntry(ZipEntry(name))
                z.write(if (name == tamper) bytes.reversedArray() else bytes)
                z.closeEntry()
            }
            if (extra != null) {
                z.putNextEntry(ZipEntry(extra)); z.write(1); z.closeEntry()
            }
            if (manifestText != null) {
                z.putNextEntry(ZipEntry(BackupFormat.MANIFEST))
                z.write((manifestText.ifEmpty { m.toString() }).toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun zipNames(zip: ByteArray): List<String> = ZipInputStream(ByteArrayInputStream(zip)).use { z ->
        generateSequence { z.nextEntry }.map { it.name }.toList()
    }

    private fun zipEntry(zip: ByteArray, name: String): ByteArray = ZipInputStream(ByteArrayInputStream(zip)).use { z ->
        generateSequence { z.nextEntry }.first { it.name == name }
        z.readBytes()
    }

    private fun model(id: String) = ModelInventoryEntity(
        modelId = id, version = "1", task = "STT", runtimeId = "whisper.cpp", manifestDigest = null, root = "MODELS", path = "stt/$id/1/model.bin",
        status = "ACTIVE", bytes = 1, downloadedBytes = 1, active = true, origin = "CATALOG", acknowledged = true, displayName = id,
        verifiedAt = 1, activatedAt = 1, error = null, updatedAt = 1,
    )

    private companion object {
        const val VERSION_CODE = 8L
        val AUDIO = ByteArray(2048) { (it % 7).toByte() }
        val PHOTO = ByteArray(512) { (it % 5).toByte() }
    }
}
