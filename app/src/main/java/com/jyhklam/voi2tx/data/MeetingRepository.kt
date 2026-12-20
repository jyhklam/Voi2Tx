package com.jyhklam.voi2tx.data

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.MediaAssetEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MeetingMarkEntity
import com.jyhklam.voi2tx.data.db.MeetingRow
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.domain.MeetingType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** A meeting to create with a new recording. A blank title gets the default "<Type> · <date, time>". */
data class NewMeeting(val type: MeetingType, val title: String?)

sealed interface ImportResult {
    data class Imported(val captureId: String) : ImportResult
    data object Empty : ImportResult
    data object TooLarge : ImportResult
    data object Unreadable : ImportResult
}

/** Default titles: the type's name and when it was made, e.g. "Meeting · 20 Dec, 2:15 pm". */
object MeetingTitles {
    fun englishLabel(type: MeetingType): String = when (type) {
        MeetingType.MEETING -> "Meeting"
        MeetingType.LECTURE -> "Lecture"
        MeetingType.OTHER -> "Other"
    }

    fun default(type: MeetingType, at: Long, label: (MeetingType) -> String = ::englishLabel, zone: ZoneId = ZoneId.systemDefault()): String =
        label(type) + " · " + DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.getDefault()).format(Instant.ofEpochMilli(at).atZone(zone))

    /** The title to store: the person's, trimmed and shortened, or the default. */
    fun clean(title: String?, type: MeetingType, at: Long, label: (MeetingType) -> String = ::englishLabel): String =
        title?.trim()?.take(MAX_TITLE)?.ifEmpty { null } ?: default(type, at, label)

    const val MAX_TITLE = 120
}

/** How far an import's copy has got; [totalBytes] is null when the file does not say its size. */
data class ImportProgress(val copiedBytes: Long, val totalBytes: Long?)

/** Meetings: their list, titles, bookmarks and photo moments, listening position and imported audio. */
class MeetingRepository(
    private val db: Voi2TxDatabase,
    private val storage: StorageRoots,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> String = { ZoneId.systemDefault().id },
    private val label: (MeetingType) -> String = MeetingTitles::englishLabel,
) {
    private val dao = db.meetingDao()

    fun observeAll(): Flow<List<Meeting>> = dao.observeAll().map { rows -> rows.map { it.toMeeting() } }

    fun observe(id: String): Flow<Meeting?> = dao.observe(id).map { it?.toMeeting() }

    fun observeMarks(id: String): Flow<List<MeetingMark>> =
        dao.observeMarks(id).map { rows -> rows.map { MeetingMark(it.id, it.captureId, it.atMillis, it.note, it.photoPath) } }

    suspend fun isMeeting(id: String): Boolean = dao.isMeeting(id)

    suspend fun rename(id: String, title: String, type: MeetingType) {
        val existing = dao.get(id) ?: return
        dao.rename(id, MeetingTitles.clean(title, type, existing.createdAt, label), type.name, clock())
    }

    suspend fun addBookmark(id: String, atMillis: Long): String {
        val markId = UUID.randomUUID().toString()
        dao.insertMark(MeetingMarkEntity(markId, id, atMillis.coerceAtLeast(0), null, null, clock()))
        return markId
    }

    suspend fun setNote(markId: String, note: String?) {
        dao.setMarkNote(markId, note?.trim()?.take(MAX_NOTE)?.ifEmpty { null }, clock())
    }

    suspend fun addPhotoMark(id: String, photoAssetId: String, atMillis: Long) {
        dao.insertMark(MeetingMarkEntity(UUID.randomUUID().toString(), id, atMillis.coerceAtLeast(0), null, photoAssetId, clock()))
    }

    /** Deletes a bookmark, or a photo moment together with its photo. */
    suspend fun deleteMark(markId: String) {
        val mark = dao.mark(markId) ?: return
        val photo = mark.photoAssetId?.let { assetId -> db.captureDao().assetsFor(mark.captureId).firstOrNull { it.id == assetId } }
        db.withTransaction {
            dao.deleteMark(markId)
            dao.touchMeeting(mark.captureId, clock())
            if (photo != null) db.captureDao().markAssetRemoved(photo.id, clock())
        }
        photo?.let { runCatching { storage.resolve(StorageRoot.valueOf(it.root), it.path).delete() } }
    }

    /** The meeting's recording for playback, or null when it has none or it is gone. */
    suspend fun audioFile(id: String): File? =
        db.captureDao().assetsFor(id).firstOrNull { it.kind == "AUDIO" && it.removedAt == null && it.path.isNotEmpty() }
            ?.let { storage.resolve(StorageRoot.valueOf(it.root), it.path) }

    suspend fun saveListened(id: String, millis: Long) = dao.setListened(id, millis.coerceAtLeast(0))

    /**
     * Copies a picked audio file into the app and queues it for transcription as a meeting. The rows are
     * written only once the copy is complete, so a failed or refused import leaves nothing behind.
     */
    suspend fun importAudio(
        type: MeetingType,
        title: String?,
        displayName: String,
        mime: String?,
        open: () -> InputStream?,
        durationOf: (File) -> Long?,
        onCopied: (Long) -> Unit = {},
    ): ImportResult {
        val id = UUID.randomUUID().toString()
        val path = "imported/$id.${extension(displayName, mime)}"
        val file = storage.resolve(StorageRoot.RECORDINGS, path)
        file.parentFile?.mkdirs()
        val bytes = try {
            val input = open() ?: return ImportResult.Unreadable
            input.use { copyLimited(it, file, onCopied) } ?: run { file.delete(); return ImportResult.TooLarge }
        } catch (e: Exception) {
            file.delete()
            return ImportResult.Unreadable
        }
        if (bytes <= 0L) {
            file.delete()
            return ImportResult.Empty
        }
        val duration = runCatching { durationOf(file) }.getOrNull()?.takeIf { it > 0 }
        val now = clock()
        try {
            db.withTransaction {
                db.captureDao().insertCapture(
                    CaptureEntity(id, "VOICE", CaptureState.SAVED.name, now, zone(), Locale.getDefault().toLanguageTag(), null, null, null, duration, false, now, 1, null),
                )
                db.captureDao().insertAsset(
                    MediaAssetEntity(UUID.randomUUID().toString(), id, "AUDIO", StorageRoot.RECORDINGS.name, path, mime ?: "audio/*", bytes, duration, "PENDING", true, null, null, null),
                )
                dao.insert(MeetingEntity(id, type.name, MeetingTitles.clean(title, type, now, label), now, now, 0))
                db.captureDao().insertJob(
                    JobEntity(
                        UUID.randomUUID().toString(), id, JobKind.TRANSCRIBE.name, "transcribe:$id:r1", JobState.WAITING.name,
                        0, null, null, null, 1, null, now, now,
                    ),
                )
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return ImportResult.Imported(id)
    }

    /** Copies at most [MAX_IMPORT_BYTES]; returns null when the file is larger. */
    private fun copyLimited(input: InputStream, file: File, onCopied: (Long) -> Unit): Long? {
        var total = 0L
        file.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_IMPORT_BYTES) return null
                out.write(buffer, 0, n)
                onCopied(total)
            }
        }
        return total
    }

    private fun MeetingRow.toMeeting() = Meeting(
        captureId = captureId,
        type = runCatching { MeetingType.valueOf(type) }.getOrDefault(MeetingType.OTHER),
        title = title,
        capturedAt = capturedAt,
        durationMillis = durationMillis,
        state = runCatching { CaptureState.valueOf(state) }.getOrDefault(CaptureState.SAVED),
        sttState = sttState?.let { runCatching { JobState.valueOf(it) }.getOrNull() },
        listenedMillis = listenedMillis,
        sttError = sttError,
    )

    companion object {
        const val MAX_NOTE = 200
        const val MAX_IMPORT_BYTES = 2L shl 30
        private val EXT = Regex("[a-z0-9]{1,5}")

        fun extension(displayName: String, mime: String?): String {
            displayName.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { displayName.contains('.') && EXT.matches(it) }?.let { return it }
            return when (mime?.lowercase(Locale.ROOT)) {
                "audio/mpeg", "audio/mp3" -> "mp3"
                "audio/mp4", "audio/x-m4a", "audio/m4a", "audio/aac-adts" -> "m4a"
                "audio/aac" -> "aac"
                "audio/ogg", "audio/opus" -> "ogg"
                "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
                "audio/amr" -> "amr"
                "audio/flac", "audio/x-flac" -> "flac"
                "audio/webm" -> "webm"
                else -> "audio"
            }
        }
    }
}

/** The length of an audio file from its own metadata, or null when the file does not say. */
fun mediaDurationMillis(file: File): Long? = runCatching {
    val r = android.media.MediaMetadataRetriever()
    try {
        r.setDataSource(file.absolutePath)
        r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    } finally {
        r.release()
    }
}.getOrNull()?.takeIf { it > 0 }
