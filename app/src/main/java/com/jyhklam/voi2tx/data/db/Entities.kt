package com.jyhklam.voi2tx.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Schema version 1: the first slice of the logical schema (Database and Storage spec §2).
 * Later tables (Topic, Entry, Task, ...) are added with explicit, tested migrations.
 * Never use a destructive migration fallback.
 */
@Entity(
    tableName = "capture",
    indices = [Index("state"), Index("capturedAt")],
)
data class CaptureEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val state: String,
    /** UTC epoch milliseconds when the capture started. */
    val capturedAt: Long,
    /** IANA time zone at capture time, used later to interpret "tomorrow at 10". */
    val zone: String,
    val locale: String,
    val selectedTopicId: String?,
    val selectedEntryId: String?,
    /** Original typed text. Immutable once saved; edits become revisions. */
    val sourceText: String?,
    val durationMillis: Long?,
    /** True when the recording was cut short (app killed, phone restarted) and recovered. */
    val interrupted: Boolean,
    val createdAt: Long,
    val revision: Int,
    val deletedAt: Long?,
)

@Entity(
    tableName = "media_asset",
    foreignKeys = [
        ForeignKey(
            entity = CaptureEntity::class,
            parentColumns = ["id"],
            childColumns = ["captureId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("captureId"), Index(value = ["root", "path"], unique = true), Index("expiresAt")],
)
data class MediaAssetEntity(
    @PrimaryKey val id: String,
    val captureId: String,
    /** AUDIO, PHOTO, ... */
    val kind: String,
    /** A [com.jyhklam.voi2tx.data.StorageRoot] name. */
    val root: String,
    /** Safe path relative to the root. */
    val path: String,
    val mimeType: String,
    val bytes: Long,
    val durationMillis: Long?,
    val status: String,
    val isProtected: Boolean,
    val processedAt: Long?,
    val expiresAt: Long?,
    val removedAt: Long?,
)

/**
 * Where a capture was made (schema v2). Either a typed label, or a one-shot device fix the user
 * asked for, or both. Never tracked continuously (Master Build Prompt §4).
 */
@Entity(
    tableName = "location",
    foreignKeys = [
        ForeignKey(
            entity = CaptureEntity::class,
            parentColumns = ["id"],
            childColumns = ["captureId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("captureId")],
)
data class LocationEntity(
    @PrimaryKey val id: String,
    val captureId: String,
    /** Latitude and longitude are stored together or not at all. */
    val latitude: Double?,
    val longitude: Double?,
    val accuracyMeters: Float?,
    val timestamp: Long,
    val label: String?,
    /** MANUAL or DEVICE. */
    val provenance: String,
)

/**
 * Durable processing queue (schema v2). One row per unit of background work, keyed by a stable
 * idempotency key so the same capture is never processed twice by accident.
 */
@Entity(
    tableName = "job",
    foreignKeys = [
        ForeignKey(
            entity = CaptureEntity::class,
            parentColumns = ["id"],
            childColumns = ["captureId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("captureId"), Index(value = ["idempotencyKey"], unique = true), Index(value = ["state", "nextAttemptAt"])],
)
data class JobEntity(
    @PrimaryKey val id: String,
    val captureId: String?,
    /** TRANSCRIBE, EXTRACT, ... */
    val kind: String,
    val idempotencyKey: String,
    /** See [com.jyhklam.voi2tx.domain.JobState]. */
    val state: String,
    val attempt: Int,
    val leaseUntil: Long?,
    val nextAttemptAt: Long?,
    val errorCategory: String?,
    val inputRevision: Int,
    val modelConfigRef: String?,
    val createdAt: Long,
    val updatedAt: Long,
)
