// The framework ExifInterface is reliable from API 24; minSdk is 26, so no extra library is needed.
@file:Suppress("ExifInterface")

package com.jyhklam.voi2tx.slides

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import com.jyhklam.voi2tx.ai.SummaryCodec
import com.jyhklam.voi2tx.data.MeetingRepository
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.models.ModelCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max

/** A slides file that was saved: where it is and the name it was saved under. */
data class SavedSlides(val uri: Uri, val name: String)

/** Where slides files go: a folder the person can reach from a PC and share from. */
interface DocumentSink {
    fun exists(name: String): Boolean
    fun save(name: String, write: (OutputStream) -> Unit): SavedSlides

    /** True while [uri] still opens the file saved as [name]; a link from another phone (a restored backup) may point elsewhere. */
    fun isAvailable(uri: Uri, name: String): Boolean

    companion object {
        const val FOLDER = "Meeting Notes"

        /** Documents/Voi2Tx/Meeting Notes on Android 10 and later; the app's own Documents folder before that. */
        fun forDevice(context: Context): DocumentSink =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStoreSink(context) else AppFilesSink(context)

        internal fun readable(context: Context, uri: Uri, name: String): Boolean = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                c.moveToFirst() && c.getString(0) == name
            } == true && context.contentResolver.openFileDescriptor(uri, "r")?.use { true } == true
        }.getOrDefault(false)
    }
}

/** Saves into the shared Documents/Voi2Tx/Meeting Notes folder through MediaStore; needs no storage permission. */
@RequiresApi(Build.VERSION_CODES.Q)
class MediaStoreSink(private val context: Context) : DocumentSink {
    private val folder = Environment.DIRECTORY_DOCUMENTS + "/Voi2Tx/" + DocumentSink.FOLDER + "/"
    private val collection get() = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    override fun exists(name: String): Boolean =
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(folder, name),
            null,
        )?.use { it.count > 0 } ?: false

    override fun save(name: String, write: (OutputStream) -> Unit): SavedSlides {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, SlidesExporter.MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Could not create $name")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Could not open $name")).use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        // MediaStore may have renamed it if another app's file has the same name.
        val saved = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return SavedSlides(uri, saved ?: name)
    }

    override fun isAvailable(uri: Uri, name: String) = DocumentSink.readable(context, uri, name)
}

/** Before Android 10: the app's own Documents/Meeting Notes folder (reachable over USB), shared through FileProvider. */
class AppFilesSink(private val context: Context) : DocumentSink {
    private fun dir(): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: throw IOException("Shared storage is not available")
        return File(base, DocumentSink.FOLDER).apply { mkdirs() }
    }

    override fun exists(name: String) = File(dir(), name).exists()

    override fun save(name: String, write: (OutputStream) -> Unit): SavedSlides {
        val target = File(dir(), name)
        val part = File(dir(), "$name.part")
        try {
            part.outputStream().use(write)
            if (!part.renameTo(target)) throw IOException("Could not save $name")
        } finally {
            part.delete()
        }
        return SavedSlides(FileProvider.getUriForFile(context, context.packageName + ".files", target), name)
    }

    override fun isAvailable(uri: Uri, name: String) = DocumentSink.readable(context, uri, name)
}

/** Makes a meeting's slides file, saves it where the person can find it, and builds the share and open intents. */
class SlidesExporter(
    private val db: Voi2TxDatabase,
    private val meetings: MeetingRepository,
    private val sink: DocumentSink,
    private val photoFile: (String) -> File,
    private val labels: () -> SlideLabels,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun make(captureId: String): SavedSlides = withContext(Dispatchers.IO) {
        val row = db.summaryDao().get(captureId) ?: error("No summary")
        val summary = SummaryCodec.decode(row.summaryJson ?: error("No summary"))
        val meeting = meetings.observe(captureId).first() ?: error("No meeting")
        val marks = meetings.observeMarks(captureId).first()
        val zone = db.captureDao().capture(captureId)?.zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
        val labels = labels()
        val speakerRows = db.speakerDao().speakers(captureId)
        val people = speakerRows.mapNotNull { it.personId }.distinct().mapNotNull { db.speakerDao().person(it) }
        val names = com.jyhklam.voi2tx.speakers.SpeakerNames.of(speakerRows, people, meAsMe = false) { labels.unnamed.format(it) }
        val deck = SlidesBuilder.build(
            meeting, summary, marks, ::photo, modelName(row.modelRef),
            Instant.ofEpochMilli(row.updatedAt).atZone(zone).toLocalDate(), labels, zone,
            speakers = com.jyhklam.voi2tx.speakers.SpeakerNames.shares(speakerRows, names),
        )
        val date = Instant.ofEpochMilli(meeting.capturedAt).atZone(zone).toLocalDate()
        val saved = sink.save(fileName(meeting.title, date, sink::exists)) { PptxWriter.write(deck, it) }
        db.summaryDao().setSlides(captureId, saved.uri.toString(), saved.name, clock())
        saved
    }

    /** True while the saved file can still be opened (the person may have deleted or moved it). */
    fun isAvailable(uri: Uri, name: String) = sink.isAvailable(uri, name)

    /** "<title> <yyyy-MM-dd>.pptx", then " (2)", " (3)" … so an earlier file is never overwritten. */
    fun fileName(title: String, date: LocalDate, exists: (String) -> Boolean): String {
        val clean = title.filterNot { it.isISOControl() }.map { if (it in FORBIDDEN) '-' else it }.joinToString("")
            .trim().take(MAX_TITLE).trim().ifEmpty { "Meeting" }
        val base = "$clean $date"
        var n = 1
        while (true) {
            val name = if (n == 1) "$base.pptx" else "$base ($n).pptx"
            if (!exists(name)) return name
            n++
        }
    }

    fun shareIntent(s: SavedSlides): Intent = Intent(Intent.ACTION_SEND)
        .setType(MIME)
        .putExtra(Intent.EXTRA_STREAM, s.uri)
        .putExtra(Intent.EXTRA_TITLE, s.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .also { it.clipData = ClipData.newRawUri(s.name, s.uri) }

    fun openIntent(s: SavedSlides): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(s.uri, MIME)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** The model's name as the catalog has it ("Qwen3 1.7B"), from a ref like "llama.cpp:qwen3-1.7b@1". */
    private fun modelName(ref: String?): String {
        if (ref == null) return "Voi2Tx"
        val idVersion = ref.substringAfter(':')
        val id = idVersion.substringBeforeLast('@')
        val version = idVersion.substringAfterLast('@', "")
        return ModelCatalog.find(id, version)?.displayName ?: ref
    }

    /** A photo moment's picture, at most [MAX_PHOTO] pixels on its long side, or null when the file is gone. */
    private fun photo(mark: MeetingMark): PhotoData? {
        val path = mark.photoPath ?: return null
        val file = runCatching { photoFile(path) }.getOrNull()?.takeIf { it.isFile } ?: return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PHOTO) sample *= 2
            val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            // Cameras often store a portrait photo sideways with an orientation tag; turn it upright.
            val rotation = runCatching {
                rotationOf(ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
            }.getOrDefault(0)
            val scale = (MAX_PHOTO.toFloat() / max(decoded.width, decoded.height)).coerceAtMost(1f)
            val bitmap = if (scale < 1f || rotation != 0) {
                val matrix = Matrix().apply { postScale(scale, scale); postRotate(rotation.toFloat()) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also { if (it !== decoded) decoded.recycle() }
            } else {
                decoded
            }
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            PhotoData(out.toByteArray(), bitmap.width, bitmap.height).also { bitmap.recycle() }
        }.getOrNull()
    }

    companion object {
        const val MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        private const val FORBIDDEN = "\\/:*?\"<>|"
        private const val MAX_TITLE = 120
        private const val MAX_PHOTO = 1920
        private const val JPEG_QUALITY = 85

        /** Degrees to turn a photo by, from its EXIF orientation. */
        fun rotationOf(orientation: Int): Int = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
            else -> 0
        }
    }
}
