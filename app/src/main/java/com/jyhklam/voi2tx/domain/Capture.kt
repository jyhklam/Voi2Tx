package com.jyhklam.voi2tx.domain

/** What the user captured. All kinds share the same downstream pipeline (R04). */
enum class CaptureKind { VOICE, TEXT, PHOTO }

/**
 * Capture lifecycle (Architecture §4). Only the states this build can reach are used so far;
 * QUEUED/PROCESSING/READY/REVIEW_REQUIRED arrive with speech-to-text and AI processing.
 */
enum class CaptureState { RECORDING, SAVED, QUEUED, PROCESSING, READY, REVIEW_REQUIRED, FAILED_RETRYABLE, FAILED_PERMANENT, CANCELED }

/** Kinds of queued background work. */
enum class JobKind { TRANSCRIBE, EXTRACT, SUMMARIZE, SPEAKERS }

/**
 * Job lifecycle. WAITING means the work is queued but nothing can run it yet
 * (for example no speech-to-text model is installed); it is never dropped.
 */
enum class JobState { WAITING, READY, RUNNING, SUCCEEDED, FAILED_RETRYABLE, FAILED_PERMANENT, CANCELED }

enum class LocationProvenance { MANUAL, DEVICE }

/** A capture as the UI sees it. */
data class Capture(
    val id: String,
    val kind: CaptureKind,
    val state: CaptureState,
    val capturedAtMillis: Long,
    val zoneId: String,
    val text: String?,
    val durationMillis: Long?,
    val audioRelativePath: String?,
    val interrupted: Boolean,
    val photoPaths: List<String> = emptyList(),
    val placeLabel: String? = null,
    /** Latest transcript of a voice capture, or null before transcription. */
    val transcript: String? = null,
    val sttState: JobState? = null,
    /** When retention removed the recording; the transcript stays. */
    val audioRemovedAt: Long? = null,
    /** When the recording is due to be removed, once it is eligible. */
    val audioExpiresAt: Long? = null,
    /** The person chose to keep this recording. */
    val audioProtected: Boolean = false,
    /** Deleted from Home: notes made from it no longer show its transcript or audio. */
    val deleted: Boolean = false,
)
