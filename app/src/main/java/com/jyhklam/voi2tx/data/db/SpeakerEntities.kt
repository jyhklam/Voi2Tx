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

/** Someone who speaks in meetings: named by the person, or the person themself ([isMe]). */
@Entity(tableName = "person")
data class PersonEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isMe: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
)

/** A person's voice profile for one voice model: numbers describing the voice, never audio. Stays on the phone. */
@Entity(
    tableName = "voice_profile",
    primaryKeys = ["personId", "modelId"],
    foreignKeys = [ForeignKey(entity = PersonEntity::class, parentColumns = ["id"], childColumns = ["personId"], onDelete = ForeignKey.CASCADE)],
)
data class VoiceProfileEntity(
    val personId: String,
    val modelId: String,
    /** Little-endian floats (see speakers.Vectors). */
    val vector: ByteArray,
    /** How many meetings went into the profile (for the running average). */
    val meetings: Int,
    val updatedAt: Long,
)

/**
 * One speaker of one meeting. Transcript lines refer to [number]; the name comes from [personId]
 * (null: "Speaker N"). [source] is AUTO (recognised by voice) or MANUAL (named by the person).
 */
@Entity(
    tableName = "meeting_speaker",
    primaryKeys = ["captureId", "number"],
    foreignKeys = [ForeignKey(entity = CaptureEntity::class, parentColumns = ["id"], childColumns = ["captureId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("personId")],
)
data class MeetingSpeakerEntity(
    val captureId: String,
    val number: Int,
    val personId: String?,
    /** This meeting's voice profile for the speaker; null after "Forget all voices". */
    val vector: ByteArray?,
    val talkMillis: Long,
    val source: String,
    /** Similarity of an automatic match (null when named by hand or not matched). */
    val similarity: Float?,
)

@Dao
interface SpeakerDao {
    @Query("SELECT * FROM person WHERE deletedAt IS NULL ORDER BY name COLLATE NOCASE")
    fun people(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM person WHERE id = :id")
    suspend fun person(id: String): PersonEntity?

    @Query("SELECT * FROM person WHERE isMe = 1 AND deletedAt IS NULL LIMIT 1")
    suspend fun me(): PersonEntity?

    /** An update in place: a REPLACE would delete the row first and take its voice profiles with it. */
    @androidx.room.Upsert
    suspend fun upsertPerson(person: PersonEntity)

    @Query("SELECT * FROM voice_profile WHERE personId = :personId AND modelId = :modelId")
    suspend fun profile(personId: String, modelId: String): VoiceProfileEntity?

    @Query("SELECT voice_profile.* FROM voice_profile JOIN person ON person.id = voice_profile.personId WHERE modelId = :modelId AND person.deletedAt IS NULL")
    suspend fun profiles(modelId: String): List<VoiceProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: VoiceProfileEntity)

    @Query("DELETE FROM voice_profile WHERE personId = :personId")
    suspend fun deleteProfiles(personId: String)

    @Query("DELETE FROM voice_profile")
    suspend fun deleteAllProfiles()

    @Query("UPDATE meeting_speaker SET vector = NULL")
    suspend fun clearSpeakerVectors()

    /** "Forget all voices": every voice profile and every meeting's speaker vectors; names stay. */
    @Transaction
    suspend fun deleteAllVoiceData() {
        deleteAllProfiles()
        clearSpeakerVectors()
    }

    @Query("SELECT * FROM meeting_speaker WHERE captureId = :captureId ORDER BY number")
    suspend fun speakers(captureId: String): List<MeetingSpeakerEntity>

    @Query("SELECT * FROM meeting_speaker WHERE captureId = :captureId ORDER BY number")
    fun observeSpeakers(captureId: String): Flow<List<MeetingSpeakerEntity>>

    @Query("DELETE FROM meeting_speaker WHERE captureId = :captureId")
    suspend fun deleteSpeakers(captureId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSpeakers(speakers: List<MeetingSpeakerEntity>)

    @Transaction
    suspend fun replaceSpeakers(captureId: String, speakers: List<MeetingSpeakerEntity>) {
        deleteSpeakers(captureId)
        insertSpeakers(speakers)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSpeaker(speaker: MeetingSpeakerEntity)

    @Query(
        """
        SELECT p.id, p.name, p.isMe, (SELECT COUNT(DISTINCT s.captureId) FROM meeting_speaker s WHERE s.personId = p.id) AS meetings
        FROM person p WHERE p.deletedAt IS NULL ORDER BY p.name COLLATE NOCASE
        """,
    )
    fun peopleRows(): Flow<List<PersonRow>>

    @Query("SELECT * FROM meeting_speaker WHERE captureId = :captureId AND number = :number")
    suspend fun speaker(captureId: String, number: Int): MeetingSpeakerEntity?

    @Query("DELETE FROM meeting_speaker WHERE captureId = :captureId AND number = :number")
    suspend fun deleteSpeaker(captureId: String, number: Int)

    @Query("SELECT * FROM voice_profile WHERE personId = :personId")
    suspend fun profilesOf(personId: String): List<VoiceProfileEntity>

    @Query("DELETE FROM voice_profile WHERE personId = :personId AND modelId = :modelId")
    suspend fun deleteProfile(personId: String, modelId: String)

    @Query("UPDATE meeting_speaker SET personId = :into WHERE personId = :from")
    suspend fun repointSpeakers(from: String, into: String?)

    /** Marks the meetings a person spoke in as changed, so search picks up a new name. */
    @Query("UPDATE meeting SET updatedAt = :now WHERE captureId IN (SELECT captureId FROM meeting_speaker WHERE personId = :personId)")
    suspend fun touchMeetingsOf(personId: String, now: Long)

    @Query("UPDATE person SET isMe = 0, updatedAt = :now WHERE isMe = 1 AND id != :keep")
    suspend fun clearMe(keep: String, now: Long)

    /** Removes the speakers of meetings deleted at or before [cutoff] (after the Undo time). */
    @Query("DELETE FROM meeting_speaker WHERE captureId IN (SELECT id FROM capture WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff)")
    suspend fun deleteForDeleted(cutoff: Long): Int
}

/** A person in the People list, with how many meetings they were heard in. */
data class PersonRow(val id: String, val name: String, val isMe: Boolean, val meetings: Int)
