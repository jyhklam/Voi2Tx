package com.jyhklam.voi2tx.data

import com.jyhklam.voi2tx.data.db.CaptureDao
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.JobEntity
import com.jyhklam.voi2tx.data.db.LocationEntity
import com.jyhklam.voi2tx.data.db.MediaAssetEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.CaptureKind
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.LocationProvenance
import com.jyhklam.voi2tx.domain.MeetingType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.InputStream
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/** A camera photo whose file is reserved before the camera app writes it. */
data class PreparedPhoto(
    val captureId: String,
    val assetId: String,
    val relativePath: String,
    /** True when the photo is its own capture (not attached to a recording or note). */
    val ownCapture: Boolean,
)

/** All capture writes go through here (Database and Storage spec §1: writes via repositories). */
class CaptureRepository(
    private val dao: CaptureDao,
    private val storage: StorageRoots,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> String = { ZoneId.systemDefault().id },
    /** Called after a capture is saved; files captures made inside a topic or entry. */
    private val onSaved: suspend (captureId: String, fileAs: EntryType?) -> Unit = { _, _ -> },
    /** The name of a meeting type in the person's language, for default meeting titles. */
    private val meetingLabel: (MeetingType) -> String = MeetingTitles::englishLabel,
) {

    fun observeRecent(limit: Int = 50): Flow<List<Capture>> = dao.observeRecent(limit).map { rows -> rows.map { it.toCapture() } }

    fun observeCapture(id: String): Flow<Capture?> = dao.observeCapture(id).map { it?.toCapture() }

    private fun com.jyhklam.voi2tx.data.db.CaptureWithAudio.toCapture() = this.let { row ->
            Capture(
                id = row.id,
                kind = CaptureKind.valueOf(row.kind),
                state = CaptureState.valueOf(row.state),
                capturedAtMillis = row.capturedAt,
                zoneId = row.zone,
                // Typed text, or for a recording its transcript: what Inbox filing and AI sorting work from.
                text = row.sourceText ?: row.transcript,
                transcript = row.transcript,
                sttState = row.sttState?.let { JobState.valueOf(it) },
                durationMillis = row.durationMillis,
                audioRelativePath = row.audioPath,
                audioRemovedAt = row.audioRemovedAt,
                audioExpiresAt = row.audioExpiresAt,
                audioProtected = row.audioProtected,
                deleted = row.deletedAt != null,
                interrupted = row.interrupted,
                photoPaths = row.photoPaths?.split('|')?.filter { it.isNotEmpty() }.orEmpty(),
                placeLabel = row.placeLabel ?: if (row.placeLatitude != null && row.placeLongitude != null) {
                    String.format(Locale.ROOT, "%.4f, %.4f", row.placeLatitude, row.placeLongitude)
                } else {
                    null
                },
            )
        }

    /** Waiting/running/failed job counts, keyed by kind then state. */
    fun observeQueue(): Flow<Map<JobKind, Map<JobState, Int>>> = dao.observeJobCounts().map { rows ->
        rows.groupBy { JobKind.valueOf(it.kind) }
            .mapValues { (_, list) -> list.associate { JobState.valueOf(it.state) to it.count } }
    }

    /** Saves typed text immediately and queues it for AI sorting. Never waits for AI (PRD §3). */
    suspend fun saveText(text: String, topicId: String? = null, entryId: String? = null, fileAs: EntryType? = null): String {
        val now = clock()
        val id = UUID.randomUUID().toString()
        dao.insertCaptureWithJob(
            newCapture(id, CaptureKind.TEXT, CaptureState.SAVED, now, text, topicId, entryId),
            newJob(id, JobKind.EXTRACT, now),
        )
        afterSave(id, fileAs)
        return id
    }

    /** Filing into a topic must never undo a save that already happened, so failures are swallowed here. */
    private suspend fun afterSave(id: String, fileAs: EntryType? = null) {
        runCatching { onSaved(id, fileAs) }
        com.jyhklam.voi2tx.diagnostics.Monitor.usage("capture_saved")
    }

    /**
     * Records the capture and its audio file reference *before* any audio is written, so a crash
     * mid-recording still leaves a row that can be recovered on the next start.
     */
    suspend fun beginVoiceCapture(topicId: String? = null, entryId: String? = null, meeting: NewMeeting? = null): Pair<String, File> {
        val now = clock()
        val id = UUID.randomUUID().toString()
        val relativePath = "pending/$id.aac"
        val file = storage.resolve(StorageRoot.RECORDINGS, relativePath)
        // A meeting's recording is kept until the meeting is deleted (never removed by retention).
        val asset = newAsset(id, "AUDIO", StorageRoot.RECORDINGS, relativePath, "audio/aac", status = "RECORDING")
            .copy(isProtected = meeting != null)
        val meetingRow = meeting?.let { MeetingEntity(id, it.type.name, MeetingTitles.clean(it.title, it.type, now, meetingLabel), now, now, 0) }
        dao.insertCaptureWithAsset(newCapture(id, CaptureKind.VOICE, CaptureState.RECORDING, now, null, topicId, entryId), asset, meetingRow)
        return id to file
    }

    /** Marks the recording saved and queues it for speech-to-text, in one transaction. */
    suspend fun finishVoiceCapture(id: String, durationMillis: Long, interrupted: Boolean = false) {
        val bytes = audioFile(id)?.length() ?: 0L
        dao.finishVoice(id, bytes, durationMillis, interrupted, newJob(id, JobKind.TRANSCRIBE, clock()))
        afterSave(id)
    }

    /** Explicit, confirmed discard of a recording in progress: deletes its audio file. */
    suspend fun discardVoiceCapture(id: String) {
        audioFile(id)?.delete()
        dao.discard(id, clock())
    }

    /**
     * Captures left in RECORDING after the app was killed. The audio is written as AAC ADTS,
     * which stays playable when cut short, so it is kept and flagged as interrupted rather than lost.
     * Also settles camera photos whose result never came back.
     */
    suspend fun recoverInterruptedRecordings(isRecordingNow: (String) -> Boolean) {
        dao.findRecording().filterNot { isRecordingNow(it.id) }.forEach { capture ->
            val file = audioFile(capture.id)
            if (file != null && file.exists() && file.length() > 0) {
                finishVoiceCapture(capture.id, durationMillis = estimateDurationMillis(file.length()), interrupted = true)
            } else {
                dao.discard(capture.id, clock())
            }
        }
    }

    /** Camera photos reserved before the process died: keep any that were written. */
    suspend fun recoverPreparedPhotos(isInProgress: (String) -> Boolean) {
        dao.preparingAssets().filterNot { isInProgress(it.id) }.forEach { asset ->
            val file = storage.resolve(StorageRoot.valueOf(asset.root), asset.path)
            val ownCapture = dao.capture(asset.captureId)?.kind == CaptureKind.PHOTO.name &&
                dao.assetsFor(asset.captureId).none { it.id != asset.id && it.removedAt == null }
            settlePhoto(asset.id, asset.captureId, file, ownCapture)
        }
    }

    /**
     * Reserves a file for the camera app to write. With [attachTo] the photo joins that capture;
     * otherwise it becomes its own photo capture.
     */
    suspend fun preparePhoto(attachTo: String?): PreparedPhoto {
        val now = clock()
        val captureId = attachTo ?: UUID.randomUUID().toString()
        val asset = newAsset(captureId, "PHOTO", StorageRoot.ATTACHMENTS, "", "image/jpeg", status = "PREPARING")
            .let { it.copy(path = "photos/camera/${it.id}.jpg") }
        dao.insertPhoto(
            capture = if (attachTo == null) newCapture(captureId, CaptureKind.PHOTO, CaptureState.SAVED, now, null, null) else null,
            asset = asset,
        )
        return PreparedPhoto(captureId, asset.id, asset.path, ownCapture = attachTo == null)
    }

    fun photoFile(relativePath: String): File = storage.resolve(StorageRoot.ATTACHMENTS, relativePath)

    /** Called with the camera result. Keeps the photo only if the camera actually wrote it. */
    suspend fun completePhoto(prepared: PreparedPhoto, taken: Boolean) {
        val file = photoFile(prepared.relativePath)
        if (!taken) file.delete()
        settlePhoto(prepared.assetId, prepared.captureId, file, prepared.ownCapture)
    }

    private suspend fun settlePhoto(assetId: String, captureId: String, file: File, ownCapture: Boolean) {
        if (file.exists() && file.length() > 0) {
            dao.updateAsset(assetId, status = "KEPT", bytes = file.length())
        } else {
            file.delete()
            dao.dropPreparedPhoto(assetId, captureIdToCancel = if (ownCapture) captureId else null, now = clock())
        }
    }

    /** Copies a picked image into app storage, so it survives the original being deleted. */
    suspend fun importPhoto(attachTo: String?, mimeType: String?, open: () -> InputStream?): String? {
        val mime = mimeType?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
        val ext = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic", "image/heif" -> "heic"
            else -> "jpg"
        }
        val now = clock()
        val captureId = attachTo ?: UUID.randomUUID().toString()
        val draft = newAsset(captureId, "PHOTO", StorageRoot.ATTACHMENTS, "", mime, status = "KEPT")
        val path = "photos/imported/${draft.id}.$ext"
        val file = photoFile(path)
        val bytes = runCatching {
            (open() ?: return null).use { input -> file.outputStream().use { input.copyTo(it) } }
        }.getOrElse { file.delete(); return null }
        if (bytes <= 0) {
            file.delete()
            return null
        }
        try {
            dao.insertPhoto(
                capture = if (attachTo == null) newCapture(captureId, CaptureKind.PHOTO, CaptureState.SAVED, now, null, null) else null,
                asset = draft.copy(path = path, bytes = bytes),
            )
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return captureId
    }

    /** Adds where a capture was made: a typed label, a one-shot device fix, or both. */
    suspend fun addPlace(captureId: String, label: String?, latitude: Double?, longitude: Double?, accuracyMeters: Float?) {
        val cleanLabel = label?.trim()?.take(MAX_PLACE_LABEL)?.ifEmpty { null }
        val hasFix = latitude != null && longitude != null
        require(cleanLabel != null || hasFix) { "A place needs a label or coordinates" }
        if (hasFix) {
            require(latitude!! in -90.0..90.0 && longitude!! in -180.0..180.0) { "Coordinates out of range" }
        }
        dao.insertLocation(
            LocationEntity(
                id = UUID.randomUUID().toString(),
                captureId = captureId,
                latitude = if (hasFix) latitude else null,
                longitude = if (hasFix) longitude else null,
                accuracyMeters = if (hasFix) accuracyMeters else null,
                timestamp = clock(),
                label = cleanLabel,
                provenance = (if (hasFix) LocationProvenance.DEVICE else LocationProvenance.MANUAL).name,
            ),
        )
    }

    /** Duration estimate for a recovered file from its size at the fixed recording bit rate. */
    private fun estimateDurationMillis(bytes: Long): Long = bytes * 8 * 1000 / AUDIO_BIT_RATE

    suspend fun audioFile(captureId: String): File? =
        dao.assetsFor(captureId).firstOrNull { it.kind == "AUDIO" }?.let {
            storage.resolve(StorageRoot.valueOf(it.root), it.path)
        }

    fun resolveRecording(relativePath: String): File = storage.resolve(StorageRoot.RECORDINGS, relativePath)

    private fun newCapture(
        id: String,
        kind: CaptureKind,
        state: CaptureState,
        now: Long,
        text: String?,
        topicId: String?,
        entryId: String? = null,
    ) = CaptureEntity(
        id = id,
        kind = kind.name,
        state = state.name,
        capturedAt = now,
        zone = zone(),
        locale = Locale.getDefault().toLanguageTag(),
        selectedTopicId = topicId,
        selectedEntryId = entryId,
        sourceText = text,
        durationMillis = null,
        interrupted = false,
        createdAt = now,
        revision = 1,
        deletedAt = null,
    )

    private fun newAsset(captureId: String, kind: String, root: StorageRoot, path: String, mime: String, status: String) = MediaAssetEntity(
        id = UUID.randomUUID().toString(),
        captureId = captureId,
        kind = kind,
        root = root.name,
        path = path,
        mimeType = mime,
        bytes = 0,
        durationMillis = null,
        status = status,
        isProtected = false,
        processedAt = null,
        expiresAt = null, // Pending audio and photos never expire on their own (R13).
        removedAt = null,
    )

    private fun newJob(captureId: String, kind: JobKind, now: Long) = JobEntity(
        id = UUID.randomUUID().toString(),
        captureId = captureId,
        kind = kind.name,
        idempotencyKey = "${kind.name.lowercase(Locale.ROOT)}:$captureId:r1",
        // Nothing can run these yet: speech-to-text and AI arrive in later phases.
        state = JobState.WAITING.name,
        attempt = 0,
        leaseUntil = null,
        nextAttemptAt = null,
        errorCategory = null,
        inputRevision = 1,
        modelConfigRef = null,
        createdAt = now,
        updatedAt = now,
    )

    companion object {
        /** AAC bit rate used for voice notes: about 0.5 MB per minute. */
        const val AUDIO_BIT_RATE = 64_000
        const val AUDIO_SAMPLE_RATE = 44_100
        const val MAX_PLACE_LABEL = 120
    }
}
