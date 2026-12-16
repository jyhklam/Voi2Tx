package com.jyhklam.voi2tx.data

import com.jyhklam.voi2tx.data.db.CaptureDao
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.MediaAssetEntity
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.CaptureKind
import com.jyhklam.voi2tx.domain.CaptureState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/** All capture writes go through here (Database and Storage spec §1: writes via repositories). */
class CaptureRepository(
    private val dao: CaptureDao,
    private val storage: StorageRoots,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    fun observeRecent(limit: Int = 30): Flow<List<Capture>> = dao.observeRecent(limit).map { rows ->
        rows.map { row ->
            Capture(
                id = row.id,
                kind = CaptureKind.valueOf(row.kind),
                state = CaptureState.valueOf(row.state),
                capturedAtMillis = row.capturedAt,
                zoneId = row.zone,
                text = row.sourceText,
                durationMillis = row.durationMillis,
                audioRelativePath = row.audioPath,
                interrupted = row.interrupted,
            )
        }
    }

    /** Saves typed text immediately. Never waits for AI (PRD §3: saving never waits for AI). */
    suspend fun saveText(text: String): String {
        val now = clock()
        val id = UUID.randomUUID().toString()
        dao.insertCapture(newCapture(id, CaptureKind.TEXT, CaptureState.SAVED, now, text))
        return id
    }

    /**
     * Records the capture and its audio file reference *before* any audio is written, so a crash
     * mid-recording still leaves a row that can be recovered on the next start.
     */
    suspend fun beginVoiceCapture(): Pair<String, File> {
        val now = clock()
        val id = UUID.randomUUID().toString()
        val relativePath = "pending/$id.aac"
        val file = storage.resolve(StorageRoot.RECORDINGS, relativePath)
        val asset = MediaAssetEntity(
            id = UUID.randomUUID().toString(),
            captureId = id,
            kind = "AUDIO",
            root = StorageRoot.RECORDINGS.name,
            path = relativePath,
            mimeType = "audio/aac",
            bytes = 0,
            durationMillis = null,
            status = "RECORDING",
            isProtected = false,
            processedAt = null,
            expiresAt = null, // Pending audio never expires (R13).
            removedAt = null,
        )
        dao.insertCaptureWithAsset(newCapture(id, CaptureKind.VOICE, CaptureState.RECORDING, now, null), asset)
        return id to file
    }

    suspend fun finishVoiceCapture(id: String, durationMillis: Long, interrupted: Boolean = false) {
        val bytes = audioFile(id)?.length() ?: 0L
        dao.finishAudio(id, status = "PENDING", bytes = bytes, durationMillis = durationMillis)
        dao.finish(id, CaptureState.SAVED.name, durationMillis, interrupted)
    }

    /** Explicit, confirmed discard of a recording in progress: deletes its audio file. */
    suspend fun discardVoiceCapture(id: String) {
        audioFile(id)?.delete()
        val now = clock()
        dao.markAssetsRemoved(id, now)
        dao.cancel(id, now)
    }

    /**
     * Captures left in RECORDING after the app was killed. The audio is written as AAC ADTS,
     * which stays playable when cut short, so it is kept and flagged as interrupted rather than lost.
     */
    suspend fun recoverInterruptedRecordings(isRecordingNow: (String) -> Boolean) {
        dao.findRecording().filterNot { isRecordingNow(it.id) }.forEach { capture ->
            val file = audioFile(capture.id)
            if (file != null && file.exists() && file.length() > 0) {
                finishVoiceCapture(capture.id, durationMillis = estimateDurationMillis(file.length()), interrupted = true)
            } else {
                dao.markAssetsRemoved(capture.id, clock())
                dao.cancel(capture.id, clock())
            }
        }
    }

    /** Duration estimate for a recovered file from its size at the fixed recording bit rate. */
    private fun estimateDurationMillis(bytes: Long): Long = bytes * 8 * 1000 / AUDIO_BIT_RATE

    suspend fun audioFile(captureId: String): File? =
        dao.assetsFor(captureId).firstOrNull { it.kind == "AUDIO" }?.let {
            storage.resolve(StorageRoot.valueOf(it.root), it.path)
        }

    fun resolveRecording(relativePath: String): File = storage.resolve(StorageRoot.RECORDINGS, relativePath)

    private fun newCapture(id: String, kind: CaptureKind, state: CaptureState, now: Long, text: String?) = CaptureEntity(
        id = id,
        kind = kind.name,
        state = state.name,
        capturedAt = now,
        zone = ZoneId.systemDefault().id,
        locale = Locale.getDefault().toLanguageTag(),
        selectedTopicId = null,
        selectedEntryId = null,
        sourceText = text,
        durationMillis = null,
        interrupted = false,
        createdAt = now,
        revision = 1,
        deletedAt = null,
    )

    companion object {
        /** AAC bit rate used for voice notes: about 0.5 MB per minute. */
        const val AUDIO_BIT_RATE = 64_000
        const val AUDIO_SAMPLE_RATE = 44_100
    }
}
