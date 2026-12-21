package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A meeting's summary (schema v9): the result, the parts finished so far, and the last slides made from it. */
@Entity(
    tableName = "meeting_summary",
    foreignKeys = [ForeignKey(entity = CaptureEntity::class, parentColumns = ["id"], childColumns = ["captureId"], onDelete = ForeignKey.RESTRICT)],
)
data class MeetingSummaryEntity(
    @PrimaryKey val captureId: String,
    /** The summary ([com.jyhklam.voi2tx.ai.SummaryCodec]), or null while it is being written. */
    val summaryJson: String?,
    /** Results of the parts finished so far, so a stopped run carries on. */
    val partsJson: String,
    val partCount: Int,
    /** True once the person changed the summary: it is never replaced without their asking. */
    val edited: Boolean,
    /** A [com.jyhklam.voi2tx.domain.SummaryLanguage] name. */
    val language: String,
    val modelRef: String?,
    val promptVersion: Int,
    /** The transcript version the summary was written from, to tell when it was corrected since. */
    val transcriptVersion: Int?,
    /** Plain text for search. */
    val searchText: String,
    val slidesUri: String?,
    val slidesName: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** The speaker names the summary was written with ([com.jyhklam.voi2tx.speakers.SpeakerNames.fingerprint]), to tell when they changed since. */
    val speakerNames: String? = null,
)

@Dao
interface SummaryDao {
    @Query("SELECT * FROM meeting_summary WHERE captureId = :captureId")
    fun observe(captureId: String): Flow<MeetingSummaryEntity?>

    @Query("SELECT * FROM meeting_summary WHERE captureId = :captureId")
    suspend fun get(captureId: String): MeetingSummaryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(summary: MeetingSummaryEntity)

    @Query("UPDATE meeting_summary SET language = :language, updatedAt = :now WHERE captureId = :captureId")
    suspend fun setLanguage(captureId: String, language: String, now: Long)

    @Query("UPDATE meeting_summary SET slidesUri = :uri, slidesName = :name, updatedAt = :now WHERE captureId = :captureId")
    suspend fun setSlides(captureId: String, uri: String?, name: String?, now: Long)

    /** Removes the summaries of meetings deleted at or before [cutoff] (after the Undo time). */
    @Query("DELETE FROM meeting_summary WHERE captureId IN (SELECT id FROM capture WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff)")
    suspend fun deleteForDeleted(cutoff: Long): Int
}
