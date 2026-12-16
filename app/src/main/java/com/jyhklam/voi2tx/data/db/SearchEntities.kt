package com.jyhklam.voi2tx.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Search and assistant (schema v7, Database and Storage spec §2 SearchChunk/Embedding, AI spec §7).
 * Everything here except assistant messages is derived from the knowledge tables and can be
 * rebuilt at any time; none of it is authoritative.
 */

/** One searchable record: an entry, a capture's own text, or a topic. */
@Entity(tableName = "search_doc", indices = [Index(value = ["docKey"], unique = true), Index("kind")])
data class SearchDocEntity(
    /** Also the rowid of the matching [SearchFtsEntity] row. */
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    /** "entry:<id>", "capture:<id>" or "topic:<id>". */
    val docKey: String,
    /** ENTRY, CAPTURE or TOPIC. */
    val kind: String,
    val sourceId: String,
    /** Cheap signature of the source rows; when it changes the document is re-read. */
    val sig: String,
    /** SHA-256 of the text given to the embedding model; vectors with another hash are stale. */
    val textHash: String,
    val indexedAt: Long,
)

/**
 * Full-text index. Holds normalised text only (lower case, punctuation removed, Chinese and
 * Japanese characters split apart) so the default tokenizer works for every language.
 */
@Fts4
@Entity(tableName = "search_fts")
data class SearchFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    val title: String,
    val body: String,
    val topics: String,
)

/** A passage of a document and its embedding in one model's vector space (namespace). */
@Entity(
    tableName = "search_chunk",
    indices = [Index(value = ["docKey", "namespace", "chunkIndex"], unique = true), Index("namespace")],
)
class SearchChunkEntity(
    @PrimaryKey val id: String,
    val docKey: String,
    val chunkIndex: Int,
    /** "<modelId>@<version>/<dimension>". Vectors from different namespaces are never compared. */
    val namespace: String,
    /** Character range of the passage in the document's embedding text. */
    val textStart: Int,
    val textEnd: Int,
    /** The [SearchDocEntity.textHash] the vector was made from. */
    val sourceHash: String,
    /** Little-endian float32 values, L2-normalised. */
    val vector: ByteArray,
    val createdAt: Long,
)

/** Assistant conversation history (UI spec: Assistant keeps conversation history). */
@Entity(tableName = "assistant_message", indices = [Index("conversationId"), Index("createdAt")])
data class AssistantMessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    /** USER or ASSISTANT. */
    val role: String,
    val text: String,
    /** JSON array of the sources shown with an answer: [{"key", "label", "excerpt", "cited"}]. */
    val sources: String?,
    /** For answers: ANSWERED, NO_EVIDENCE, AI_OFF, FAILED. */
    val status: String?,
    /** How many matching records were held back by their topic's privacy setting. */
    val withheld: Int,
    /** Provider and model that wrote the answer, e.g. "llama.cpp:qwen3-1.7b-q4_k_m@1". */
    val providerRef: String?,
    val promptVersion: String?,
    val createdAt: Long,
)
