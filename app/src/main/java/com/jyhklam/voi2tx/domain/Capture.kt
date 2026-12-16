package com.jyhklam.voi2tx.domain

/** What the user captured. Text and voice share the same downstream pipeline (R04). */
enum class CaptureKind { VOICE, TEXT }

/**
 * Capture lifecycle (Architecture §4). Only the states this build can reach are used so far;
 * QUEUED/PROCESSING/READY/REVIEW_REQUIRED arrive with speech-to-text and AI processing.
 */
enum class CaptureState { RECORDING, SAVED, QUEUED, PROCESSING, READY, REVIEW_REQUIRED, FAILED_RETRYABLE, FAILED_PERMANENT, CANCELED }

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
)
