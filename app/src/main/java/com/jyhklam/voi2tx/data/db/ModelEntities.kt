package com.jyhklam.voi2tx.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * One installed (or installing) model package (Database spec: ModelInventory). Files live under
 * the models root at [path]; they are never deleted by an app update, only by an explicit remove.
 */
@Entity(
    tableName = "model_inventory",
    primaryKeys = ["modelId", "version"],
    indices = [Index("task", "active")],
)
data class ModelInventoryEntity(
    val modelId: String,
    val version: String,
    val task: String,
    val runtimeId: String,
    /** SHA-256 of the model file as verified on this phone. */
    val manifestDigest: String?,
    val root: String,
    /** Relative path in [root]: the final file once verified, the staging file while downloading. */
    val path: String,
    val status: String,
    val bytes: Long,
    val downloadedBytes: Long,
    val active: Boolean,
    /** TRUSTED (from the built-in catalog) or IMPORTED (picked by the user, origin unverified). */
    val origin: String,
    /** For imported models: the user accepted that the origin cannot be verified. */
    val acknowledged: Boolean,
    val displayName: String,
    val verifiedAt: Long?,
    val activatedAt: Long?,
    val error: String?,
    val updatedAt: Long,
)

/**
 * A transcript version. Version 1 is the original speech-to-text output and is never changed;
 * each user edit adds a higher version (Database spec: Transcript).
 */
@Entity(
    tableName = "transcript",
    foreignKeys = [
        ForeignKey(entity = CaptureEntity::class, parentColumns = ["id"], childColumns = ["captureId"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index(value = ["captureId", "version"], unique = true)],
)
data class TranscriptEntity(
    @androidx.room.PrimaryKey val id: String,
    val captureId: String,
    val version: Int,
    val text: String,
    val language: String?,
    /** JSON array of {start, end, text} in milliseconds, when the engine gives times. */
    val segmentsJson: String?,
    /** ORIGINAL (engine output) or EDIT (user correction). */
    val origin: String,
    val engine: String?,
    val modelId: String?,
    val modelVersion: String?,
    val createdAt: Long,
)
