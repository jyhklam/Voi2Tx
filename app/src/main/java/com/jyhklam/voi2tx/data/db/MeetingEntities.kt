package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * A long recording kept in the Meetings section (schema v8). The recording itself is an ordinary
 * voice capture; this row says it is a meeting, lecture or other session and holds its title.
 */
@Entity(
    tableName = "meeting",
    foreignKeys = [ForeignKey(entity = CaptureEntity::class, parentColumns = ["id"], childColumns = ["captureId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("createdAt")],
)
data class MeetingEntity(
    @PrimaryKey val captureId: String,
    /** MEETING, LECTURE or OTHER. */
    val type: String,
    val title: String,
    val createdAt: Long,
    /** Changes on rename and on any bookmark note change, so search re-reads the meeting. */
    val updatedAt: Long,
    /** Where the person stopped listening, so playback carries on from there. */
    val listenedMillis: Long,
)

/** A moment in a meeting's audio: a bookmark (no photo) or a photo taken while recording. */
@Entity(
    tableName = "meeting_mark",
    foreignKeys = [
        ForeignKey(entity = CaptureEntity::class, parentColumns = ["id"], childColumns = ["captureId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = MediaAssetEntity::class, parentColumns = ["id"], childColumns = ["photoAssetId"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("captureId"), Index("photoAssetId")],
)
data class MeetingMarkEntity(
    @PrimaryKey val id: String,
    val captureId: String,
    /** Position in the audio, pauses excluded. */
    val atMillis: Long,
    val note: String?,
    val photoAssetId: String?,
    val createdAt: Long,
)

data class MeetingRow(
    val captureId: String,
    val type: String,
    val title: String,
    val listenedMillis: Long,
    val capturedAt: Long,
    val durationMillis: Long?,
    val state: String,
    val sttState: String?,
    val sttError: String?,
)

data class MarkRow(
    val id: String,
    val captureId: String,
    val atMillis: Long,
    val note: String?,
    val photoAssetId: String?,
    val photoPath: String?,
)

@Dao
interface MeetingDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(meeting: MeetingEntity)

    @Query(
        """
        SELECT m.captureId, m.type, m.title, m.listenedMillis, c.capturedAt, c.durationMillis, c.state,
            (SELECT j.state FROM job j WHERE j.captureId = c.id AND j.kind = 'TRANSCRIBE' ORDER BY j.createdAt DESC LIMIT 1) AS sttState,
            (SELECT j.errorCategory FROM job j WHERE j.captureId = c.id AND j.kind = 'TRANSCRIBE' ORDER BY j.createdAt DESC LIMIT 1) AS sttError
        FROM meeting m JOIN capture c ON c.id = m.captureId
        WHERE c.deletedAt IS NULL AND c.state != 'CANCELED'
        ORDER BY c.capturedAt DESC
        """,
    )
    fun observeAll(): Flow<List<MeetingRow>>

    @Query(
        """
        SELECT m.captureId, m.type, m.title, m.listenedMillis, c.capturedAt, c.durationMillis, c.state,
            (SELECT j.state FROM job j WHERE j.captureId = c.id AND j.kind = 'TRANSCRIBE' ORDER BY j.createdAt DESC LIMIT 1) AS sttState,
            (SELECT j.errorCategory FROM job j WHERE j.captureId = c.id AND j.kind = 'TRANSCRIBE' ORDER BY j.createdAt DESC LIMIT 1) AS sttError
        FROM meeting m JOIN capture c ON c.id = m.captureId
        WHERE m.captureId = :captureId AND c.deletedAt IS NULL
        """,
    )
    fun observe(captureId: String): Flow<MeetingRow?>

    @Query("SELECT * FROM meeting WHERE captureId = :captureId")
    suspend fun get(captureId: String): MeetingEntity?

    @Query("SELECT EXISTS (SELECT 1 FROM meeting WHERE captureId = :captureId)")
    suspend fun isMeeting(captureId: String): Boolean

    /** Bytes of live meeting recordings; backups always carry them. */
    @Query(
        "SELECT IFNULL(SUM(a.bytes), 0) FROM media_asset a JOIN meeting m ON m.captureId = a.captureId " +
            "WHERE a.kind = 'AUDIO' AND a.removedAt IS NULL AND a.path != ''",
    )
    suspend fun meetingAudioBytes(): Long

    @Query("UPDATE meeting SET title = :title, type = :type, updatedAt = :now WHERE captureId = :captureId")
    suspend fun rename(captureId: String, title: String, type: String, now: Long)

    @Query("UPDATE meeting SET listenedMillis = :millis WHERE captureId = :captureId")
    suspend fun setListened(captureId: String, millis: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMark(mark: MeetingMarkEntity)

    @Query(
        """
        SELECT k.id, k.captureId, k.atMillis, k.note, k.photoAssetId,
            (SELECT a.path FROM media_asset a WHERE a.id = k.photoAssetId AND a.removedAt IS NULL) AS photoPath
        FROM meeting_mark k WHERE k.captureId = :captureId ORDER BY k.atMillis, k.createdAt
        """,
    )
    fun observeMarks(captureId: String): Flow<List<MarkRow>>

    @Query("SELECT * FROM meeting_mark WHERE captureId = :captureId ORDER BY atMillis, createdAt")
    suspend fun marks(captureId: String): List<MeetingMarkEntity>

    @Query("SELECT * FROM meeting_mark WHERE id = :id")
    suspend fun mark(id: String): MeetingMarkEntity?

    @Query("UPDATE meeting_mark SET note = :note WHERE id = :id")
    suspend fun updateMarkNote(id: String, note: String?)

    @Query("UPDATE meeting SET updatedAt = :now WHERE captureId = (SELECT captureId FROM meeting_mark WHERE id = :markId)")
    suspend fun touchForMark(markId: String, now: Long)

    @Transaction
    suspend fun setMarkNote(id: String, note: String?, now: Long) {
        updateMarkNote(id, note)
        touchForMark(id, now)
    }

    @Query("UPDATE meeting SET updatedAt = :now WHERE captureId = :captureId")
    suspend fun touchMeeting(captureId: String, now: Long)

    @Query("DELETE FROM meeting_mark WHERE id = :id")
    suspend fun deleteMark(id: String)
}
