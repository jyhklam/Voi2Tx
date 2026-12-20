package com.jyhklam.voi2tx.domain

/** What kind of long recording a meeting is. Lectures get their own summary style later (v1.1.1). */
enum class MeetingType { MEETING, LECTURE, OTHER }

/** A meeting as the screens see it. */
data class Meeting(
    val captureId: String,
    val type: MeetingType,
    val title: String,
    val capturedAt: Long,
    val durationMillis: Long?,
    val state: CaptureState,
    val sttState: JobState?,
    val listenedMillis: Long,
    /** Why the last transcription failed (DECODE, STT, MEMORY), or null. */
    val sttError: String? = null,
)

/** A bookmark (no photo) or a photo moment in a meeting's audio. */
data class MeetingMark(
    val id: String,
    val captureId: String,
    val atMillis: Long,
    val note: String?,
    val photoPath: String?,
)
