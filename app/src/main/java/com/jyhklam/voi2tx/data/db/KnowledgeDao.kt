package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class TopicRow(
    val id: String,
    val parentId: String?,
    val title: String,
    val description: String,
    val status: String,
    val privacyPolicy: String,
    val retainedAudioDays: Int?,
    val revision: Int,
    val updatedAt: Long,
    val entryCount: Int,
    val childCount: Int,
)

data class EntryRow(
    val id: String,
    val captureId: String?,
    val parentEntryId: String?,
    val type: String,
    val title: String,
    val body: String,
    val state: String,
    val revision: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val decisionStatus: String?,
    val supersedesEntryId: String?,
    val sourceDurationMillis: Long?,
    val sourceAudioPath: String?,
)

private const val TOPIC_ROW = """
    SELECT t.id, t.parentId, t.title, t.description, t.status, t.privacyPolicy, t.retainedAudioDays, t.revision, t.updatedAt,
        (SELECT COUNT(*) FROM entry_topic et JOIN entry e ON e.id = et.entryId WHERE et.topicId = t.id AND e.deletedAt IS NULL) AS entryCount,
        (SELECT COUNT(*) FROM topic c WHERE c.parentId = t.id AND c.deletedAt IS NULL AND c.status != 'MERGED') AS childCount
    FROM topic t
"""

private const val ENTRY_ROW = """
    SELECT e.id, e.captureId, e.parentEntryId, e.type, e.title, e.body, e.state, e.revision, e.createdAt, e.updatedAt,
        d.status AS decisionStatus, d.supersedesEntryId,
        c.durationMillis AS sourceDurationMillis,
        (SELECT a.path FROM media_asset a WHERE a.captureId = e.captureId AND a.kind = 'AUDIO' AND a.removedAt IS NULL LIMIT 1) AS sourceAudioPath
    FROM entry e
    LEFT JOIN decision d ON d.entryId = e.id
    LEFT JOIN capture c ON c.id = e.captureId
"""

@Dao
interface KnowledgeDao {
    // Topics
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertTopic(topic: TopicEntity)
    @Update suspend fun updateTopic(topic: TopicEntity)
    @Query("SELECT * FROM topic WHERE id = :id") suspend fun topic(id: String): TopicEntity?

    @Query("$TOPIC_ROW WHERE t.deletedAt IS NULL AND t.status != 'MERGED' ORDER BY t.title COLLATE NOCASE")
    fun observeTopics(): Flow<List<TopicRow>>

    @Query("$TOPIC_ROW WHERE t.id = :id") fun observeTopic(id: String): Flow<TopicRow?>

    @Query("SELECT * FROM topic WHERE deletedAt IS NULL AND status != 'MERGED' AND normalisedTitle = :normalised AND ((:parentId IS NULL AND parentId IS NULL) OR parentId = :parentId)")
    suspend fun siblingsNamed(parentId: String?, normalised: String): List<TopicEntity>

    @Query("SELECT id FROM topic WHERE parentId = :id AND deletedAt IS NULL AND status != 'MERGED'") suspend fun childIds(id: String): List<String>

    // Aliases and relations
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertAlias(alias: TopicAliasEntity): Long
    @Query("DELETE FROM topic_alias WHERE id = :id") suspend fun deleteAlias(id: String)
    @Query("SELECT * FROM topic_alias WHERE topicId = :topicId ORDER BY alias COLLATE NOCASE") fun observeAliases(topicId: String): Flow<List<TopicAliasEntity>>
    @Query("SELECT * FROM topic_alias WHERE topicId = :topicId AND normalisedAlias = :normalised") suspend fun alias(topicId: String, normalised: String): TopicAliasEntity?
    /** Topics the AI may file into: not deleted, merged or archived. */
    @Query("SELECT * FROM topic WHERE deletedAt IS NULL AND status NOT IN ('MERGED', 'ARCHIVED') ORDER BY updatedAt DESC")
    suspend fun liveTopics(): List<TopicEntity>
    @Query("SELECT * FROM topic_alias") suspend fun allAliases(): List<TopicAliasEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertRelation(relation: TopicRelationEntity): Long
    @Query("DELETE FROM topic_relation WHERE fromTopicId = :from AND toTopicId = :to AND relationType = :type") suspend fun deleteRelation(from: String, to: String, type: String)

    @Query(
        """$TOPIC_ROW WHERE t.deletedAt IS NULL AND t.status != 'MERGED' AND t.id IN (
            SELECT toTopicId FROM topic_relation WHERE fromTopicId = :id UNION SELECT fromTopicId FROM topic_relation WHERE toTopicId = :id)
           ORDER BY t.title COLLATE NOCASE""",
    )
    fun observeRelated(id: String): Flow<List<TopicRow>>

    @Query("SELECT * FROM topic_relation WHERE fromTopicId = :id OR toTopicId = :id") suspend fun relationsOf(id: String): List<TopicRelationEntity>

    // Entries
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertEntry(entry: EntryEntity)
    @Update suspend fun updateEntry(entry: EntryEntity)
    @Query("SELECT * FROM entry WHERE id = :id") suspend fun entry(id: String): EntryEntity?
    @Query("SELECT * FROM entry WHERE extractionKey = :key") suspend fun entryByExtractionKey(key: String): EntryEntity?

    /** A live task titled [title] whose notes start with [notesStart] (a meeting to-do's task). */
    @Query(
        """
        SELECT e.id FROM entry e JOIN task t ON t.entryId = e.id
        WHERE e.type = 'TASK' AND e.deletedAt IS NULL AND e.title = :title AND substr(e.body, 1, length(:notesStart)) = :notesStart
        ORDER BY e.createdAt LIMIT 1
        """,
    )
    suspend fun liveTaskFrom(title: String, notesStart: String): String?
    @Query("$ENTRY_ROW WHERE e.id = :id") fun observeEntry(id: String): Flow<EntryRow?>

    @Query("$ENTRY_ROW WHERE e.deletedAt IS NULL AND e.id IN (SELECT entryId FROM entry_topic WHERE topicId = :topicId) ORDER BY e.createdAt DESC")
    fun observeEntriesForTopic(topicId: String): Flow<List<EntryRow>>

    @Query("$ENTRY_ROW WHERE e.deletedAt IS NULL AND e.parentEntryId = :entryId ORDER BY e.createdAt")
    fun observeAppended(entryId: String): Flow<List<EntryRow>>

    @Query("$ENTRY_ROW WHERE e.deletedAt IS NULL AND e.captureId = :captureId ORDER BY e.createdAt")
    fun observeEntriesForCapture(captureId: String): Flow<List<EntryRow>>

    @Query("SELECT * FROM entry WHERE captureId = :captureId AND deletedAt IS NULL")
    suspend fun entriesForCapture(captureId: String): List<EntryEntity>

    // Entry-topic links
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertLink(link: EntryTopicEntity): Long
    @Query("DELETE FROM entry_topic WHERE entryId = :entryId AND topicId = :topicId") suspend fun deleteLink(entryId: String, topicId: String)
    @Query("SELECT * FROM entry_topic WHERE topicId = :topicId") suspend fun linksForTopic(topicId: String): List<EntryTopicEntity>
    @Query("SELECT * FROM entry_topic WHERE entryId = :entryId") suspend fun linksForEntry(entryId: String): List<EntryTopicEntity>
    @Query("SELECT * FROM entry_topic WHERE entryId = :entryId AND topicId = :topicId") suspend fun link(entryId: String, topicId: String): EntryTopicEntity?

    @Query("$TOPIC_ROW WHERE t.deletedAt IS NULL AND t.id IN (SELECT topicId FROM entry_topic WHERE entryId = :entryId) ORDER BY t.title COLLATE NOCASE")
    fun observeTopicsForEntry(entryId: String): Flow<List<TopicRow>>

    // Decisions
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertDecision(decision: DecisionEntity)
    @Query("SELECT * FROM decision WHERE entryId = :entryId") suspend fun decision(entryId: String): DecisionEntity?
    @Query("DELETE FROM decision WHERE entryId = :entryId") suspend fun deleteDecision(entryId: String)

    // History
    @Insert suspend fun insertRevision(revision: RevisionEntity)
    @Query("SELECT * FROM revision WHERE entityType = :type AND entityId = :id ORDER BY timestamp DESC")
    fun observeRevisions(type: String, id: String): Flow<List<RevisionEntity>>

    @Insert suspend fun insertActivity(activity: ActivityEntity)
    @Query("SELECT * FROM activity WHERE id = :id") suspend fun activity(id: String): ActivityEntity?
    @Query("UPDATE activity SET state = 'UNDONE' WHERE id = :id") suspend fun markUndone(id: String)
    @Query("SELECT * FROM activity ORDER BY timestamp DESC LIMIT :limit") fun observeActivity(limit: Int): Flow<List<ActivityEntity>>

    // Inbox: saved captures that are not yet part of any entry.
    @Query(
        """
        SELECT c.id FROM capture c
        WHERE c.deletedAt IS NULL AND c.state NOT IN ('RECORDING', 'CANCELED')
          AND NOT EXISTS (SELECT 1 FROM entry e WHERE e.captureId = c.id AND e.deletedAt IS NULL)
          AND NOT EXISTS (SELECT 1 FROM meeting m WHERE m.captureId = c.id)
        ORDER BY c.capturedAt DESC
        """,
    )
    fun observeUnfiledCaptureIds(): Flow<List<String>>
}
