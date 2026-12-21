package com.jyhklam.voi2tx.search

import androidx.room.withTransaction
import com.jyhklam.voi2tx.ai.Embedder
import com.jyhklam.voi2tx.ai.EmbeddingEngine
import com.jyhklam.voi2tx.data.db.ModelInventoryEntity
import com.jyhklam.voi2tx.data.db.SearchChunkEntity
import com.jyhklam.voi2tx.data.db.SearchDocEntity
import com.jyhklam.voi2tx.data.db.SearchFtsEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.PrivacyPolicy
import com.jyhklam.voi2tx.models.ModelCatalog
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.ModelTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

enum class SearchKind { ENTRY, CAPTURE, TOPIC }

/** How a result was found: by its words, by meaning (embedding model), or both. */
enum class MatchedBy { WORDS, MEANING, BOTH }

/** Structured filters (UI spec: date, topic, type, status). */
data class SearchFilters(
    /** An EntryType name, or "CAPTURE" / "TOPIC"; null for everything. */
    val type: String? = null,
    val topicId: String? = null,
    val sinceMillis: Long? = null,
    /** Task status (OPEN, DONE); only tasks match when set. */
    val taskStatus: String? = null,
)

data class SearchHit(
    val docKey: String,
    val kind: SearchKind,
    val sourceId: String,
    val title: String,
    val snippet: String,
    /** Entry type name, or CAPTURE / TOPIC. */
    val typeName: String,
    val date: Long,
    val taskStatus: String?,
    val taskDue: String?,
    val topicIds: List<String>,
    val topicTitles: String,
    /** Privacy settings of every topic the record belongs to (strictest applies). */
    val policies: List<PrivacyPolicy>,
    val matchedBy: MatchedBy,
    val score: Double,
    /** The record's full text, for the assistant. */
    val text: String,
    /** Entry to open when the result is tapped (a capture opens the entry it was filed into). */
    val entryId: String?,
    val topicId: String?,
) {
    /** A meeting opens its own page, not an entry or the Inbox. */
    val isMeeting: Boolean get() = typeName == MEETING_TYPE
}

const val MEETING_TYPE = "MEETING"

data class SearchResults(
    val hits: List<SearchHit>,
    /** False when no search model is active, so only words were matched. */
    val meaningUsed: Boolean,
    /** True when no record had every word and results with some of them are shown. */
    val broadened: Boolean,
)

/** Index coverage for the settings and search screens. */
data class IndexStatus(val records: Int, val embedded: Int, val modelName: String?)

/**
 * Local search (R10, AI spec §7): SQLite full-text search plus cosine similarity over stored
 * vectors, merged by reciprocal rank fusion. The index is derived data: [sync] rebuilds whatever
 * changed from the knowledge tables, and [rebuild] starts over. Works without any model; meaning
 * search joins in once a search model is active and has indexed the records.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SearchIndex(
    private val db: Voi2TxDatabase,
    private val models: ModelRepository?,
    private val engine: EmbeddingEngine?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val catalogDimension: (String, String) -> Int? = { id, v -> ModelCatalog.find(id, v)?.embeddingDimension },
) {
    private val dao = db.searchDao()
    private val knowledge = db.knowledgeDao()
    private val tasks = db.taskDao()
    private val syncLock = Mutex()
    private val embedLock = Mutex()
    @Volatile private var dirty = true
    @Volatile private var syncedStamp: String? = null
    private var loaded: Pair<String, Embedder>? = null
    private var lastUsed = 0L
    private var releaseJob: Job? = null
    private var cache: VectorCache? = null

    /** Keeps the index in step with the notes while the app runs; [onPending] asks for background embedding. */
    fun start(scope: CoroutineScope, onPending: () -> Unit) {
        scope.launch {
            dao.observeSourceChanges().map { dirty = true }.debounce(SYNC_DEBOUNCE_MS).collect {
                runCatching {
                    if (sync() > 0 || hasUnembedded()) onPending()
                }
            }
        }
    }

    fun namespace(row: ModelInventoryEntity): String = "${row.modelId}@${row.version}/${catalogDimension(row.modelId, row.version) ?: 0}"

    fun observeStatus(): Flow<IndexStatus> {
        val active = models?.observeActive(ModelTask.EMBEDDING) ?: kotlinx.coroutines.flow.flowOf(null)
        return active.flatMapLatest { row ->
            if (row == null) {
                dao.observeDocCount().map { IndexStatus(it, 0, null) }
            } else {
                combine(dao.observeDocCount(), dao.observeEmbeddedCount(namespace(row))) { docs, done -> IndexStatus(docs, done, row.displayName) }
            }
        }
    }

    // ---------- Keeping the index current ----------

    /** Re-reads records that changed since the last run. Returns how many documents changed. */
    suspend fun sync(): Int = syncLock.withLock {
        withContext(Dispatchers.IO) {
            dirty = false
            syncedStamp = dao.sourceStamp()
            val wanted = (dao.entrySigs() + dao.captureSigs() + dao.topicSigs()).associateBy { it.docKey }
            val existing = dao.docs().associateBy { it.docKey }
            val removed = existing.values.filter { it.docKey !in wanted }
            val changed = wanted.values.filter { existing[it.docKey]?.sig != it.sig }
            var count = 0
            removed.chunked(BATCH).forEach { batch ->
                db.withTransaction { batch.forEach { dao.deleteFts(it.rowId); dao.deleteDoc(it.rowId) } }
                count += batch.size
            }
            changed.chunked(BATCH).forEach { batch ->
                db.withTransaction {
                    batch.forEach { w ->
                        val old = existing[w.docKey]
                        val content = read(kindOf(w.docKey), w.sourceId)
                        if (content == null || content.indexText.isBlank()) {
                            if (old != null) {
                                dao.deleteFts(old.rowId)
                                dao.deleteDoc(old.rowId)
                            }
                        } else {
                            val hash = SearchText.sha256(content.embedText)
                            val rowId = if (old == null) {
                                dao.insertDoc(SearchDocEntity(docKey = w.docKey, kind = kindOf(w.docKey).name, sourceId = w.sourceId, sig = w.sig, textHash = hash, indexedAt = clock()))
                            } else {
                                dao.updateDoc(old.rowId, w.sig, hash, clock())
                                old.rowId
                            }
                            dao.upsertFts(SearchFtsEntity(rowId, SearchText.normalise(content.title), SearchText.normalise(content.body), SearchText.normalise(content.topics)))
                        }
                    }
                }
                count += batch.size
            }
            if (removed.isNotEmpty()) dao.deleteOrphanChunks()
            count
        }
    }

    /** Forgets the whole index and builds it again from the notes. Vectors are made again in the background. */
    suspend fun rebuild() {
        syncLock.withLock { withContext(Dispatchers.IO) { dao.clearAll() } }
        cache = null
        syncedStamp = null
        sync()
    }

    /** Syncs first if anything changed since the last sync, so results never lag behind an edit. */
    private suspend fun syncIfChanged() {
        if (dirty || dao.sourceStamp() != syncedStamp) sync()
    }

    private suspend fun hasUnembedded(): Boolean {
        val row = models?.active(ModelTask.EMBEDDING) ?: return false
        return dao.unembedded(namespace(row), 1).isNotEmpty()
    }

    /**
     * Embeds every record that has no current vectors for the active search model. Runs in the
     * background worker. Old vectors of another model are removed only once the new model covers
     * every record, so meaning search keeps working while a replacement model indexes.
     */
    suspend fun embedPending(isStopped: () -> Boolean = { false }): Int {
        val row = models?.active(ModelTask.EMBEDDING) ?: return 0
        if (engine == null || engine.problem() != null) return 0
        syncIfChanged()
        val ns = namespace(row)
        var done = 0
        val tried = mutableSetOf<String>()
        while (!isStopped()) {
            val batch = dao.unembedded(ns, EMBED_BATCH).filter { it.docKey !in tried }
            if (batch.isEmpty()) break
            for (doc in batch) {
                if (isStopped()) break
                tried += doc.docKey
                val content = withContext(Dispatchers.IO) { read(kindOf(doc.docKey), doc.sourceId) } ?: continue
                val text = content.embedText
                // The record changed after it was indexed; the next sync re-reads it.
                if (SearchText.sha256(text) != doc.textHash) {
                    dirty = true
                    continue
                }
                val ranges = SearchText.chunks(text)
                val vectors = withEmbedder(row) { e -> ranges.map { r -> e.embed(PASSAGE + text.substring(r.first, r.last + 1)) } }
                val now = clock()
                dao.replaceChunks(
                    doc.docKey, ns,
                    ranges.mapIndexed { i, r ->
                        SearchChunkEntity(UUID.randomUUID().toString(), doc.docKey, i, ns, r.first, r.last + 1, doc.textHash, SearchText.pack(vectors[i]), now)
                    },
                )
                done++
            }
        }
        if (!isStopped() && dao.embeddedCount(ns) >= dao.docCount()) dao.deleteOtherNamespaces(ns)
        return done
    }

    // ---------- Searching ----------

    suspend fun search(query: String, filters: SearchFilters = SearchFilters(), limit: Int = DEFAULT_LIMIT): SearchResults {
        val started = System.nanoTime()
        return searchInner(query, filters, limit).also { r ->
            com.jyhklam.voi2tx.diagnostics.Monitor.metric("search", "query", (System.nanoTime() - started) / 1e6, "ms", mapOf("results" to r.hits.size, "meaning" to r.meaningUsed))
            com.jyhklam.voi2tx.diagnostics.Monitor.usage("searched")
        }
    }

    private suspend fun searchInner(query: String, filters: SearchFilters, limit: Int): SearchResults {
        syncIfChanged()
        val terms = SearchText.terms(query)
        if (terms.isEmpty()) return SearchResults(emptyList(), meaningUsed = false, broadened = false)

        // Words: every term, or failing that any term.
        var broadened = false
        var lexical = SearchText.matchExpression(terms)?.let { dao.match(it, LEXICAL_CANDIDATES) }.orEmpty()
        if (lexical.isEmpty() && terms.size > 1) {
            lexical = SearchText.matchExpression(terms, anyTerm = true)?.let { dao.match(it, LEXICAL_CANDIDATES) }.orEmpty()
            broadened = lexical.isNotEmpty()
        }
        val lexicalRanked = lexical
            .map { hit -> hit.docKey to wordScore(hit.title, hit.topics, hit.body, terms) }
            .sortedByDescending { it.second }
            .map { it.first }

        // Meaning: cosine similarity with the active model's vectors.
        val semanticRanked = runCatching { semantic(query) }.getOrNull()
        val fused = HashMap<String, Double>()
        lexicalRanked.forEachIndexed { i, key -> fused.merge(key, 1.0 / (RRF_K + i + 1), Double::plus) }
        semanticRanked?.forEachIndexed { i, key -> fused.merge(key, 1.0 / (RRF_K + i + 1), Double::plus) }
        val lexicalSet = lexicalRanked.toHashSet()
        val semanticSet = semanticRanked?.toHashSet() ?: emptySet()

        val hits = mutableListOf<SearchHit>()
        val seenEntries = HashSet<String>()
        val ordered = fused.entries.sortedByDescending { it.value }
        withContext(Dispatchers.IO) {
            for ((key, score) in ordered) {
                if (hits.size >= limit) break
                val kind = kindOf(key)
                val sourceId = key.substringAfter(':')
                val c = read(kind, sourceId) ?: continue
                if (!c.matches(filters)) continue
                // A capture already shown through the entry it was filed into is not repeated.
                val entryId = if (kind == SearchKind.ENTRY) sourceId else c.entryId
                if (kind != SearchKind.TOPIC && entryId != null && !seenEntries.add(entryId)) continue
                val by = when {
                    key in lexicalSet && key in semanticSet -> MatchedBy.BOTH
                    key in lexicalSet -> MatchedBy.WORDS
                    else -> MatchedBy.MEANING
                }
                hits += SearchHit(
                    docKey = key, kind = kind, sourceId = sourceId, title = c.title,
                    snippet = SearchText.snippet(c.body.ifBlank { c.topics }, terms), typeName = c.typeName, date = c.date,
                    taskStatus = c.taskStatus, taskDue = c.taskDue, topicIds = c.topicIds, topicTitles = c.topicTitles,
                    policies = c.policies, matchedBy = by, score = score, text = c.embedText, entryId = entryId, topicId = c.topicId,
                )
            }
        }
        return SearchResults(hits, meaningUsed = semanticRanked != null, broadened = broadened)
    }

    private fun wordScore(title: String, topics: String, body: String, terms: List<SearchText.Term>): Double {
        fun count(field: String, t: SearchText.Term): Int {
            if (field.isEmpty()) return 0
            return if (t.cjk) Regex(Regex.escape(t.text)).findAll(field).count()
            else field.split(' ').count { it.startsWith(t.text) }
        }
        return terms.sumOf { t -> 3.0 * count(title, t) + 2.0 * count(topics, t) + minOf(count(body, t), 5).toDouble() }
    }

    /** Document keys ranked by meaning, or null when no search model is active. */
    private suspend fun semantic(query: String): List<String>? {
        val row = models?.active(ModelTask.EMBEDDING) ?: return null
        if (engine == null || engine.problem() != null) return null
        val ns = namespace(row)
        val vectors = vectorsFor(ns)
        if (vectors.keys.isEmpty()) return null
        val q = withEmbedder(row) { it.embed(QUERY + query.take(MAX_QUERY_CHARS)) }
        if (q.size != vectors.dimension) return null
        val best = HashMap<String, Float>()
        val m = vectors.matrix
        val d = vectors.dimension
        for (i in vectors.keys.indices) {
            var dot = 0f
            val base = i * d
            for (j in 0 until d) dot += m[base + j] * q[j]
            val key = vectors.keys[i]
            if (dot > (best[key] ?: -1f)) best[key] = dot
        }
        val top = best.values.maxOrNull() ?: return emptyList()
        // E5 scores unrelated text around 0.75, so rank relative to the best match, with a floor.
        val floor = maxOf(MIN_SIMILARITY, top - SIMILARITY_WINDOW)
        return best.entries.filter { it.value >= floor }.sortedByDescending { it.value }.take(SEMANTIC_CANDIDATES).map { it.key }
    }

    private class VectorCache(val namespace: String, val stamp: String, val keys: Array<String>, val matrix: FloatArray, val dimension: Int)

    private suspend fun vectorsFor(ns: String): VectorCache = withContext(Dispatchers.IO) {
        val stamp = dao.vectorStamp(ns)
        cache?.takeIf { it.namespace == ns && it.stamp == stamp }?.let { return@withContext it }
        val rows = dao.vectors(ns)
        val dim = rows.firstOrNull()?.vector?.size?.div(4) ?: 0
        val usable = rows.filter { it.vector.size == dim * 4 }
        val matrix = FloatArray(usable.size * dim)
        usable.forEachIndexed { i, r -> SearchText.unpack(r.vector).copyInto(matrix, i * dim) }
        VectorCache(ns, stamp, Array(usable.size) { usable[it].docKey }, matrix, dim).also { cache = it }
    }

    /** Runs [block] with the active search model loaded, loading it if needed; unloads it after a minute idle. */
    private suspend fun <T> withEmbedder(row: ModelInventoryEntity, block: (Embedder) -> T): T = embedLock.withLock {
        withContext(Dispatchers.Default) {
            val ns = namespace(row)
            val current = loaded?.takeIf { it.first == ns }?.second ?: run {
                loaded?.second?.close()
                loaded = null
                val e = engine!!.loadEmbedder(models!!.file(row))
                loaded = ns to e
                e
            }
            lastUsed = clock()
            try {
                block(current)
            } finally {
                scheduleRelease()
            }
        }
    }

    private fun scheduleRelease() {
        releaseJob?.cancel()
        releaseJob = CoroutineScope(Dispatchers.Default).launch {
            delay(IDLE_RELEASE_MS)
            embedLock.withLock {
                if (clock() - lastUsed >= IDLE_RELEASE_MS) {
                    loaded?.second?.close()
                    loaded = null
                }
            }
        }
    }

    // ---------- Reading records ----------

    private class Content(
        val title: String,
        val body: String,
        /** Topic titles and aliases. */
        val topics: String,
        val typeName: String,
        val date: Long,
        val topicIds: List<String>,
        val topicTitles: String,
        val taskStatus: String?,
        val taskDue: String?,
        val policies: List<PrivacyPolicy>,
        val entryId: String?,
        val topicId: String?,
        /** Ancestors are included so a filter on a topic also finds its subtopics' records. */
        val filterTopicIds: Set<String>,
    ) {
        val indexText get() = listOf(title, body, topics).joinToString(" ").trim()
        val embedText get() = listOf(title, body).filter { it.isNotBlank() }.joinToString("\n").ifBlank { topics }

        fun matches(f: SearchFilters): Boolean {
            if (f.type != null && f.type != typeName) return false
            if (f.taskStatus != null && taskStatus != f.taskStatus) return false
            if (f.sinceMillis != null && date < f.sinceMillis) return false
            if (f.topicId != null && f.topicId !in filterTopicIds) return false
            return true
        }
    }

    private suspend fun topicChain(topicId: String): Set<String> {
        val out = LinkedHashSet<String>()
        var id: String? = topicId
        while (id != null && out.add(id) && out.size < 10) id = knowledge.topic(id)?.parentId
        return out
    }

    private fun policyOf(p: String) = runCatching { PrivacyPolicy.valueOf(p) }.getOrDefault(PrivacyPolicy.PRIVATE)

    private suspend fun read(kind: SearchKind, id: String): Content? = when (kind) {
        SearchKind.ENTRY -> {
            val e = knowledge.entry(id)?.takeIf { it.deletedAt == null }
            if (e == null) null else {
                val topics = knowledge.linksForEntry(id).mapNotNull { knowledge.topic(it.topicId) }.filter { it.deletedAt == null }
                val task = tasks.task(id)
                val due = task?.dueLocalDate?.let { d -> d + (task.dueLocalTime?.let { " $it" } ?: "") }
                Content(
                    title = e.title, body = e.body,
                    topics = topics.joinToString(" · ") { it.title }, typeName = e.type, date = e.createdAt,
                    topicIds = topics.map { it.id }, topicTitles = topics.joinToString(" · ") { it.title },
                    taskStatus = task?.status, taskDue = due,
                    policies = topics.map { policyOf(it.privacyPolicy) }.ifEmpty { listOf(PrivacyPolicy.FLEXIBLE) },
                    entryId = id, topicId = null,
                    filterTopicIds = topics.flatMap { topicChain(it.id) }.toSet(),
                )
            }
        }
        SearchKind.CAPTURE -> {
            val c = dao.captureText(id)
            if (c == null) null else {
                val text = (c.transcript ?: c.sourceText).orEmpty()
                val body = listOfNotNull(text.takeIf { it.isNotBlank() }, c.markNotes?.takeIf { it.isNotBlank() }, c.summaryText?.takeIf { it.isNotBlank() }, c.speakerNames?.takeIf { it.isNotBlank() }, c.placeLabel?.takeIf { it.isNotBlank() }).joinToString("\n")
                val filedTopics = knowledge.entriesForCapture(id).flatMap { knowledge.linksForEntry(it.id) }.map { it.topicId }
                val topicRows = (listOfNotNull(c.selectedTopicId) + filedTopics).distinct().mapNotNull { knowledge.topic(it) }
                Content(
                    title = c.meetingTitle.orEmpty(), body = body, topics = "", typeName = if (c.meetingTitle != null) MEETING_TYPE else "CAPTURE", date = c.capturedAt,
                    topicIds = topicRows.map { it.id }, topicTitles = topicRows.joinToString(" · ") { it.title },
                    taskStatus = null, taskDue = null,
                    policies = topicRows.map { policyOf(it.privacyPolicy) }.ifEmpty { listOf(PrivacyPolicy.FLEXIBLE) },
                    entryId = c.filedEntryId, topicId = null,
                    filterTopicIds = topicRows.flatMap { topicChain(it.id) }.toSet(),
                )
            }
        }
        SearchKind.TOPIC -> {
            val t = knowledge.topic(id)?.takeIf { it.deletedAt == null && it.status != "MERGED" }
            if (t == null) null else {
                val aliases = dao.aliases(id)
                Content(
                    title = t.title, body = t.description, topics = aliases.joinToString(" · "), typeName = "TOPIC", date = t.updatedAt,
                    topicIds = listOf(id), topicTitles = t.title, taskStatus = null, taskDue = null,
                    policies = listOf(policyOf(t.privacyPolicy)), entryId = null, topicId = id,
                    filterTopicIds = topicChain(id),
                )
            }
        }
    }

    private fun kindOf(docKey: String): SearchKind = when (docKey.substringBefore(':')) {
        "entry" -> SearchKind.ENTRY
        "capture" -> SearchKind.CAPTURE
        else -> SearchKind.TOPIC
    }

    companion object {
        const val QUERY = "query: "
        const val PASSAGE = "passage: "
        const val DEFAULT_LIMIT = 40
        private const val BATCH = 200
        private const val EMBED_BATCH = 32
        private const val LEXICAL_CANDIDATES = 300
        private const val SEMANTIC_CANDIDATES = 50
        private const val RRF_K = 60
        private const val MAX_QUERY_CHARS = 400
        internal const val MIN_SIMILARITY = 0.77f
        internal const val SIMILARITY_WINDOW = 0.06f
        private const val SYNC_DEBOUNCE_MS = 1_500L
        private const val IDLE_RELEASE_MS = 60_000L
    }
}
