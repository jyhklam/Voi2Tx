package com.jyhklam.voi2tx.slides

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.ai.SummaryCodec
import com.jyhklam.voi2tx.data.MeetingRepository
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MeetingSummaryEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipInputStream

private class MemorySink : DocumentSink {
    val files = linkedMapOf<String, ByteArray>()
    override fun exists(name: String) = name in files
    override fun save(name: String, write: (OutputStream) -> Unit): SavedSlides {
        val out = ByteArrayOutputStream()
        write(out)
        files[name] = out.toByteArray()
        return SavedSlides(Uri.parse("content://test/" + Uri.encode(name)), name)
    }
    override fun isAvailable(uri: Uri, name: String) = true
}

@RunWith(RobolectricTestRunner::class)
class SlidesExporterTest {
    private val zone = "Asia/Kuala_Lumpur"
    private val meetingAt = LocalDateTime.of(2026, 12, 20, 10, 0).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
    private lateinit var db: Voi2TxDatabase
    private lateinit var exporter: SlidesExporter
    private val sink = MemorySink()

    @Before
    fun setUp() {
        com.jyhklam.voi2tx.FileProviderCache.reset()
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        val storage = StorageRoots(context.filesDir)
        exporter = SlidesExporter(db, MeetingRepository(db, storage), sink, { File(context.filesDir, it) }, { SlideLabels.ENGLISH }, clock = { meetingAt + 7_200_000 })
        runBlocking {
            db.captureDao().insertCapture(CaptureEntity("m", "VOICE", "READY", meetingAt, zone, "en", null, null, null, 60_000, false, meetingAt, 1, null))
            db.meetingDao().insert(MeetingEntity("m", "MEETING", "Weekly sync", meetingAt, meetingAt, 0))
            val s = MeetingSummary(
                "We agreed the budget.",
                mapOf(SectionKind.KEY_POINTS to listOf(SummaryItem("Budget is RM40k")), SectionKind.TODOS to listOf(SummaryItem("Send sheet", owner = "Amy"))),
                emptyList(),
            )
            db.summaryDao().upsert(
                MeetingSummaryEntity("m", SummaryCodec.encode(s), "[]", 1, false, "AS_SPOKEN", "llama.cpp:qwen3-1.7b@1", 1, 1, "", null, null, meetingAt, meetingAt + 3_600_000),
            )
        }
    }

    @After fun tearDown() = db.close()

    private val date = LocalDate.of(2026, 12, 20)

    @Test
    fun fileNameUsesTitleAndDate() {
        assertEquals("Weekly sync 2026-12-20.pptx", exporter.fileName("Weekly sync", date) { false })
    }

    @Test
    fun fileNameAvoidsOverwriting() {
        val taken = setOf("Weekly sync 2026-12-20.pptx", "Weekly sync 2026-12-20 (2).pptx")
        assertEquals("Weekly sync 2026-12-20 (3).pptx", exporter.fileName("Weekly sync", date) { it in taken })
    }

    @Test
    fun fileNameReplacesForbiddenCharacters() {
        assertEquals("Q1-Q2- plan- 2026-12-20.pptx", exporter.fileName("Q1/Q2: plan?", date) { false })
        val long = exporter.fileName("x".repeat(300), date) { false }
        assertEquals("x".repeat(120) + " 2026-12-20.pptx", long)
        assertEquals("a-b-c-d-e-f 2026-12-20.pptx", exporter.fileName("a\\b*c\"d<e>f", date) { false })
        assertEquals("ab- 2026-12-20.pptx", exporter.fileName("a\u0007b|", date) { false })
        assertEquals("Meeting 2026-12-20.pptx", exporter.fileName("  ", date) { false })
    }

    @Test
    fun makeSavesAValidDeckAndRemembersIt() = runBlocking {
        val saved = exporter.make("m")
        assertEquals("Weekly sync 2026-12-20.pptx", saved.name)
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(sink.files.getValue(saved.name))).use { z ->
            generateSequence { z.nextEntry }.forEach { names += it.name }
        }
        assertTrue(names.toString(), "ppt/presentation.xml" in names)
        val row = db.summaryDao().get("m")!!
        assertEquals(saved.uri.toString(), row.slidesUri)
        assertEquals(saved.name, row.slidesName)
        // Making them again keeps the first file and writes a second.
        assertEquals("Weekly sync 2026-12-20 (2).pptx", exporter.make("m").name)
    }

    @Test
    fun savedSlidesAreOnlyOfferedWhileTheSameFileIsThere() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sink = AppFilesSink(context)
        val saved = sink.save("Board 2026-12-20.pptx") { it.write(byteArrayOf(1, 2, 3)) }
        assertTrue(sink.isAvailable(saved.uri, saved.name))
        // Another file under the same link (a backup from another phone) is not offered.
        assertFalse(sink.isAvailable(saved.uri, "Other 2026-12-20.pptx"))
        assertFalse(sink.isAvailable(Uri.parse("content://media/external/file/42"), saved.name))
    }

    @Test
    fun photosAreTurnedTheWayTheCameraHeldThem() {
        assertEquals(0, SlidesExporter.rotationOf(android.media.ExifInterface.ORIENTATION_NORMAL))
        assertEquals(90, SlidesExporter.rotationOf(android.media.ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(180, SlidesExporter.rotationOf(android.media.ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(270, SlidesExporter.rotationOf(android.media.ExifInterface.ORIENTATION_ROTATE_270))
        assertEquals(0, SlidesExporter.rotationOf(android.media.ExifInterface.ORIENTATION_UNDEFINED))
    }

    @Test
    fun shareIntentCarriesTheFile() {
        val saved = SavedSlides(Uri.parse("content://test/a.pptx"), "a.pptx")
        val share = exporter.shareIntent(saved)
        assertEquals(Intent.ACTION_SEND, share.action)
        assertEquals(SlidesExporter.MIME, share.type)
        @Suppress("DEPRECATION")
        assertEquals(saved.uri, share.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertTrue(share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val open = exporter.openIntent(saved)
        assertEquals(Intent.ACTION_VIEW, open.action)
        assertEquals(saved.uri, open.data)
        assertEquals(SlidesExporter.MIME, open.type)
        assertTrue(open.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }
}
