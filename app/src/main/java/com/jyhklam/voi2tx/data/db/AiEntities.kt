package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * What the AI suggested for one capture (AI spec §4 steps 5–7). Kept whether it was applied
 * automatically or waits for review, so every AI change can be traced to its prompt and model.
 */
@Entity(
    tableName = "ai_proposal",
    indices = [Index("captureId"), Index("status"), Index(value = ["captureId", "inputRevision"], unique = true)],
)
data class AiProposalEntity(
    @PrimaryKey val id: String,
    val captureId: String,
    /** Revision of the capture text the proposal was made from. */
    val inputRevision: Int,
    /** Validated proposal as JSON (entries with real topic IDs, questions). */
    val payloadJson: String,
    /** PENDING, APPLIED (automatically), ACCEPTED, DISMISSED. */
    val status: String,
    /** e.g. "llama.cpp:qwen3-1.7b-q4_k_m@1" or "anthropic:claude-opus-5-5". */
    val providerRef: String,
    val promptVersion: String,
    /** Why it waits for review, e.g. NEEDS_REVIEW, NEW_TOPIC, UNCERTAIN_TOPIC, QUESTIONS. */
    val reviewReason: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

@Dao
interface AiDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertProposal(p: AiProposalEntity): Long

    @Update
    suspend fun updateProposal(p: AiProposalEntity)

    @Query("SELECT * FROM ai_proposal WHERE id = :id")
    suspend fun proposal(id: String): AiProposalEntity?

    @Query("SELECT * FROM ai_proposal WHERE captureId = :captureId AND inputRevision = :revision")
    suspend fun proposalFor(captureId: String, revision: Int): AiProposalEntity?

    @Query("SELECT * FROM ai_proposal WHERE status = 'PENDING' ORDER BY createdAt")
    fun observePending(): Flow<List<AiProposalEntity>>
}
