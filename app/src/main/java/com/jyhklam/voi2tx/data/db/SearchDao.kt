package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** A source record and the signature of its current state. */
data class DocSig(val docKey: String, val sourceId: String, val sig: String)

data class FtsHit(val rowId: Long, val docKey: String, val kind: String, val sourceId: String, val title: String, val body: String, val topics: String)

data class ChunkVector(val docKey: String, val textStart: Int, val textEnd: Int, val vector: ByteArray)

data class CaptureText(
    val id: String,
    val kind: String,
    val capturedAt: Long,
    val sourceText: String?,
    val transcript: String?,
    val placeLabel: String?,
    val selectedTopicId: String?,
    val filedEntryId: String?,
    /** Set for meetings: found by their title and bookmark notes as well as their transcript. */
    val meetingTitle: String? = null,
    val markNotes: String? = null,
    /** A meeting's summary, as plain text. */
    val summaryText: String? = null,
    /** A meeting's named speakers (v1.2): found by who was there. */
    val speakerNames: String? = null,
)

data class ConversationRow(val conversationId: String, val firstQuestion: String, val startedAt: Long, val messages: Int)

@Dao
interface SearchDao {
    // ---- What should be indexed, with a signature of each record's current state ----

    @Query(
        """
        SELECT 'entry:' || e.id AS docKey, e.id AS sourceId,
            e.revision || '|' || e.updatedAt || '|' || IFNULL((SELECT group_concat(t.id || '.' || t.revision || '.' || t.updatedAt, ',')
                FROM entry_topic et JOIN topic t ON t.id = et.topicId WHERE et.entryId = e.id), '') AS sig
        FROM entry e WHERE e.deletedAt IS NULL
        """,
    )
    suspend fun entrySigs(): List<DocSig>

    @Query(
        """
        SELECT 'capture:' || c.id AS docKey, c.id AS sourceId,
            c.revision || '|' || IFNULL((SELECT MAX(t.version) FROM transcript t WHERE t.captureId = c.id), 0) || '|' ||
            IFNULL((SELECT group_concat(l.id, ',') FROM location l WHERE l.captureId = c.id), '') || '|' ||
            IFNULL((SELECT m.updatedAt || ':' || m.title FROM meeting m WHERE m.captureId = c.id), '') || '|' ||
            IFNULL((SELECT group_concat(k.id || ':' || IFNULL(k.note, ''), ',') FROM meeting_mark k WHERE k.captureId = c.id), '') AS sig
        FROM capture c WHERE c.deletedAt IS NULL AND c.state NOT IN ('RECORDING', 'CANCELED')
        """,
    )
    suspend fun captureSigs(): List<DocSig>

    @Query(
        """
        SELECT 'topic:' || t.id AS docKey, t.id AS sourceId,
            t.revision || '|' || t.updatedAt || '|' || IFNULL((SELECT group_concat(a.id, ',') FROM topic_alias a WHERE a.topicId = t.id), '') AS sig
        FROM topic t WHERE t.deletedAt IS NULL AND t.status != 'MERGED'
        """,
    )
    suspend fun topicSigs(): List<DocSig>

    /**
     * Touches every table the index reads, so Room re-emits whenever any of them changes. The
     * value itself is not used.
     */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM entry) + (SELECT COUNT(*) FROM entry_topic) + (SELECT COUNT(*) FROM topic)
            + (SELECT COUNT(*) FROM topic_alias) + (SELECT COUNT(*) FROM capture) + (SELECT COUNT(*) FROM transcript)
            + (SELECT COUNT(*) FROM location) + (SELECT COUNT(*) FROM task)
            + (SELECT COUNT(*) FROM meeting) + (SELECT COUNT(*) FROM meeting_mark)
        """,
    )
    fun observeSourceChanges(): Flow<Long>

    /**
     * Changes whenever any indexed record changes (every edit bumps a revision; deletes are
     * tombstones). Cheap enough to check before each search.
     */
    @Query(
        """
        SELECT (SELECT COUNT(*) || '.' || IFNULL(SUM(revision), 0) || '.' || IFNULL(MAX(updatedAt), 0) FROM entry) || '|' ||
            (SELECT COUNT(*) || '.' || IFNULL(SUM(createdAt), 0) FROM entry_topic) || '|' ||
            (SELECT COUNT(*) || '.' || IFNULL(SUM(revision), 0) || '.' || IFNULL(MAX(updatedAt), 0) FROM topic) || '|' ||
            (SELECT COUNT(*) FROM topic_alias) || '|' ||
            (SELECT COUNT(*) || '.' || IFNULL(SUM(revision), 0) FROM capture) || '|' ||
            (SELECT COUNT(*) FROM transcript) || '|' || (SELECT COUNT(*) FROM location) || '|' ||
            (SELECT COUNT(*) || '.' || IFNULL(SUM(updatedAt), 0) FROM meeting) || '|' || (SELECT COUNT(*) FROM meeting_mark)
        """,
    )
    suspend fun sourceStamp(): String

    // ---- Source text ----

    @Query("SELECT group_concat(t.title, ' · ') FROM entry_topic et JOIN topic t ON t.id = et.topicId WHERE et.entryId = :entryId AND t.deletedAt IS NULL")
    suspend fun topicTitlesForEntry(entryId: String): String?

    @Query(
        """
        SELECT c.id, c.kind, c.capturedAt, c.sourceText, c.selectedTopicId,
            (SELECT t.text FROM transcript t WHERE t.captureId = c.id ORDER BY t.version DESC LIMIT 1) AS transcript,
            (SELECT l.label FROM location l WHERE l.captureId = c.id AND l.label IS NOT NULL ORDER BY l.timestamp DESC LIMIT 1) AS placeLabel,
            (SELECT e.id FROM entry e WHERE e.captureId = c.id AND e.deletedAt IS NULL ORDER BY e.createdAt LIMIT 1) AS filedEntryId,
            (SELECT m.title FROM meeting m WHERE m.captureId = c.id) AS meetingTitle,
            (SELECT group_concat(k.note, ' · ') FROM meeting_mark k WHERE k.captureId = c.id AND k.note IS NOT NULL) AS markNotes,
            (SELECT s.searchText FROM meeting_summary s WHERE s.captureId = c.id) AS summaryText,
            (SELECT group_concat(p.name, ' · ') FROM meeting_speaker ms JOIN person p ON p.id = ms.personId
                WHERE ms.captureId = c.id AND p.deletedAt IS NULL) AS speakerNames
        FROM capture c WHERE c.id = :id
        """,
    )
    suspend fun captureText(id: String): CaptureText?

    @Query("SELECT alias FROM topic_alias WHERE topicId = :topicId ORDER BY alias COLLATE NOCASE")
    suspend fun aliases(topicId: String): List<String>

    // ---- Index maintenance ----

    @Query("SELECT * FROM search_doc") suspend fun docs(): List<SearchDocEntity>
    @Query("SELECT * FROM search_doc WHERE docKey = :key") suspend fun doc(key: String): SearchDocEntity?
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertDoc(doc: SearchDocEntity): Long
    @Query("UPDATE search_doc SET sig = :sig, textHash = :textHash, indexedAt = :now WHERE rowId = :rowId")
    suspend fun updateDoc(rowId: Long, sig: String, textHash: String, now: Long)
    @Query("DELETE FROM search_doc WHERE rowId = :rowId") suspend fun deleteDoc(rowId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertFts(row: SearchFtsEntity)
    @Query("DELETE FROM search_fts WHERE rowid = :rowId") suspend fun deleteFts(rowId: Long)

    @Transaction
    suspend fun clearAll() {
        clearFts()
        clearDocs()
        clearChunks()
    }

    @Query("DELETE FROM search_fts") suspend fun clearFts()
    @Query("DELETE FROM search_doc") suspend fun clearDocs()
    @Query("DELETE FROM search_chunk") suspend fun clearChunks()

    // ---- Full-text search ----

    @Query(
        """
        SELECT f.rowid AS rowId, d.docKey, d.kind, d.sourceId, f.title, f.body, f.topics
        FROM search_fts f JOIN search_doc d ON d.rowId = f.rowid
        WHERE search_fts MATCH :match LIMIT :limit
        """,
    )
    suspend fun match(match: String, limit: Int): List<FtsHit>

    @Query("SELECT COUNT(*) FROM search_doc") fun observeDocCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM search_doc") suspend fun docCount(): Int

    // ---- Embeddings ----

    /** Documents with no current vectors in [namespace]. */
    @Query(
        """
        SELECT * FROM search_doc d WHERE NOT EXISTS (
            SELECT 1 FROM search_chunk c WHERE c.docKey = d.docKey AND c.namespace = :namespace AND c.sourceHash = d.textHash)
        ORDER BY d.indexedAt DESC LIMIT :limit
        """,
    )
    suspend fun unembedded(namespace: String, limit: Int): List<SearchDocEntity>

    @Query(
        """
        SELECT COUNT(DISTINCT c.docKey) FROM search_chunk c JOIN search_doc d ON d.docKey = c.docKey AND d.textHash = c.sourceHash
        WHERE c.namespace = :namespace
        """,
    )
    fun observeEmbeddedCount(namespace: String): Flow<Int>

    @Query(
        """
        SELECT COUNT(DISTINCT c.docKey) FROM search_chunk c JOIN search_doc d ON d.docKey = c.docKey AND d.textHash = c.sourceHash
        WHERE c.namespace = :namespace
        """,
    )
    suspend fun embeddedCount(namespace: String): Int

    /** Current vectors of [namespace]; stale ones (text changed since) are left out by the join. */
    @Query(
        """
        SELECT c.docKey, c.textStart, c.textEnd, c.vector FROM search_chunk c
        JOIN search_doc d ON d.docKey = c.docKey AND d.textHash = c.sourceHash
        WHERE c.namespace = :namespace
        """,
    )
    suspend fun vectors(namespace: String): List<ChunkVector>

    /** Changes whenever vectors are added or removed, to refresh the in-memory copy. */
    @Query("SELECT COUNT(*) || ':' || IFNULL(MAX(createdAt), 0) FROM search_chunk WHERE namespace = :namespace")
    suspend fun vectorStamp(namespace: String): String

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertChunks(chunks: List<SearchChunkEntity>)
    @Query("DELETE FROM search_chunk WHERE docKey = :docKey AND namespace = :namespace") suspend fun deleteChunks(docKey: String, namespace: String)

    @Transaction
    suspend fun replaceChunks(docKey: String, namespace: String, chunks: List<SearchChunkEntity>) {
        deleteChunks(docKey, namespace)
        insertChunks(chunks)
    }

    /** Vectors of records that no longer exist. */
    @Query("DELETE FROM search_chunk WHERE docKey NOT IN (SELECT docKey FROM search_doc)") suspend fun deleteOrphanChunks(): Int

    /** Vectors from other models, once the active model covers everything. */
    @Query("DELETE FROM search_chunk WHERE namespace != :keep") suspend fun deleteOtherNamespaces(keep: String): Int

    @Query("SELECT DISTINCT namespace FROM search_chunk") suspend fun namespaces(): List<String>
    @Query("DELETE FROM search_chunk WHERE namespace = :namespace") suspend fun deleteNamespace(namespace: String): Int

    // ---- Assistant ----

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertMessage(message: AssistantMessageEntity)

    @Query("SELECT * FROM assistant_message WHERE conversationId = :conversationId ORDER BY createdAt, role DESC")
    fun observeConversation(conversationId: String): Flow<List<AssistantMessageEntity>>

    @Query("SELECT * FROM assistant_message WHERE conversationId = :conversationId ORDER BY createdAt DESC, role LIMIT :limit")
    suspend fun recentMessages(conversationId: String, limit: Int): List<AssistantMessageEntity>

    @Query(
        """
        SELECT m.conversationId, (SELECT f.text FROM assistant_message f WHERE f.conversationId = m.conversationId AND f.role = 'USER'
            ORDER BY f.createdAt LIMIT 1) AS firstQuestion, MIN(m.createdAt) AS startedAt, COUNT(*) AS messages
        FROM assistant_message m GROUP BY m.conversationId ORDER BY startedAt DESC LIMIT :limit
        """,
    )
    fun observeConversations(limit: Int): Flow<List<ConversationRow>>

    @Query("SELECT conversationId FROM assistant_message ORDER BY createdAt DESC LIMIT 1") suspend fun latestConversation(): String?

    @Query("DELETE FROM assistant_message WHERE conversationId = :conversationId") suspend fun deleteConversation(conversationId: String)
}
