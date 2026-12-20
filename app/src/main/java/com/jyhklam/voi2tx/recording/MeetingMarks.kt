package com.jyhklam.voi2tx.recording

import android.os.SystemClock
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.data.MeetingRepository
import com.jyhklam.voi2tx.data.PreparedPhoto

/** A camera photo reserved during a meeting, with the moment Photo was tapped. */
data class PendingPhotoMark(val photo: PreparedPhoto, val atMillis: Long)

/**
 * Bookmarks and photos taken while a meeting records. Their time is the recording's own position
 * (pauses excluded), so a mark lines up with the audio when played back.
 */
class MeetingMarks(
    private val meetings: MeetingRepository,
    private val captures: CaptureRepository,
    private val elapsed: () -> Long,
) {
    suspend fun bookmark(captureId: String): String = meetings.addBookmark(captureId, elapsed())

    suspend fun preparePhoto(captureId: String): PendingPhotoMark = PendingPhotoMark(captures.preparePhoto(attachTo = captureId), elapsed())

    /** Keeps the photo and its mark only if the camera actually wrote the picture. */
    suspend fun completePhoto(pending: PendingPhotoMark, taken: Boolean) {
        captures.completePhoto(pending.photo, taken)
        val kept = taken && captures.photoFile(pending.photo.relativePath).let { it.isFile && it.length() > 0 }
        if (kept) meetings.addPhotoMark(pending.photo.captureId, pending.photo.assetId, pending.atMillis)
    }

    companion object {
        /** The recording position now: frozen while paused, 0 when nothing is recording. */
        fun positionOf(state: RecordingState, now: Long = SystemClock.elapsedRealtime()): Long =
            (state as? RecordingState.Active)?.elapsedMillis(now) ?: 0L
    }
}
