package com.jyhklam.voi2tx.data

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.db.ActivityEntity
import com.jyhklam.voi2tx.data.db.DecisionEntity
import com.jyhklam.voi2tx.data.db.EntryEntity
import com.jyhklam.voi2tx.data.db.EntryRow
import com.jyhklam.voi2tx.data.db.EntryTopicEntity
import com.jyhklam.voi2tx.data.db.RevisionEntity
import com.jyhklam.voi2tx.data.db.TopicAliasEntity
import com.jyhklam.voi2tx.data.db.TopicEntity
import com.jyhklam.voi2tx.data.db.TopicRelationEntity
import com.jyhklam.voi2tx.data.db.TopicRow
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.Activity
import com.jyhklam.voi2tx.domain.AssociationOrigin
import com.jyhklam.voi2tx.domain.DecisionStatus
import com.jyhklam.voi2tx.domain.Entry
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.PrivacyPolicy
import com.jyhklam.voi2tx.domain.Revision
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.domain.TopicStatus
import com.jyhklam.voi2tx.domain.normaliseTitle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class TopicNameTakenException(val title: String) : IllegalArgumentException("A topic called \"$title\" already exists here")
class TopicCycleException : IllegalArgumentException("A topic cannot be moved inside itself")

data class MergePreview(val entriesMoved: Int, val entriesAlreadyThere: Int, val subtopicsMoved: Int, val relatedLinks: Int)

/**
 * Topics, entries, links, decisions, revisions and undo (phase 5). All knowledge writes go through
 * here, each in one transaction, each recorded as a revision and as an undoable activity (R06, R07, R08).
 */
class KnowledgeRepository(
    private val db: Voi2TxDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.knowledgeDao()

    /** Undo operations owned by other repositories (tasks and reminders), keyed by op name. */
    private val undoHandlers = mutableMapOf<String, suspend (JSONObject) -> Unit>()

    fun registerUndo(op: String, handler: suspend (JSONObject) -> Unit) {
        undoHandlers[op] = handler
    }

    /** The most recent operation recorded by this repository, for an immediate "Undo" button. */
    @Volatile var lastActivityId: String? = null
        private set

    // ---------- Reading ----------

    fun observeTopics(): Flow<List<Topic>> = dao.observeTopics().map { rows -> rows.map { it.toTopic() } }
    fun observeTopic(id: String): Flow<Topic?> = dao.observeTopic(id).map { it?.toTopic() }
    fun observeRelated(id: String): Flow<List<Topic>> = dao.observeRelated(id).map { rows -> rows.map { it.toTopic() } }
    fun observeAliases(topicId: String): Flow<List<Pair<String, String>>> = dao.observeAliases(topicId).map { l -> l.map { it.id to it.alias } }
    fun observeEntriesForTopic(topicId: String): Flow<List<Entry>> = dao.observeEntriesForTopic(topicId).map { rows -> rows.map { it.toEntry() } }
    fun observeEntry(id: String): Flow<Entry?> = dao.observeEntry(id).map { it?.toEntry() }
    fun observeAppended(entryId: String): Flow<List<Entry>> = dao.observeAppended(entryId).map { rows -> rows.map { it.toEntry() } }
    fun observeEntriesForCapture(captureId: String): Flow<List<Entry>> = dao.observeEntriesForCapture(captureId).map { rows -> rows.map { it.toEntry() } }
    fun observeTopicsForEntry(entryId: String): Flow<List<Topic>> = dao.observeTopicsForEntry(entryId).map { rows -> rows.map { it.toTopic() } }
    fun observeUnfiledCaptureIds(): Flow<List<String>> = dao.observeUnfiledCaptureIds()

    fun observeRevisions(entityType: String, id: String): Flow<List<Revision>> = dao.observeRevisions(entityType, id).map { rows ->
        rows.map { Revision(it.id, it.priorVersion, it.newVersion, it.changes, it.reason, it.actor, it.timestamp) }
    }

    fun observeActivity(limit: Int = 30): Flow<List<Activity>> = dao.observeActivity(limit).map { rows ->
        rows.map { Activity(it.id, it.action, it.timestamp, undoable = it.undoInverse != null, undone = it.state == "UNDONE") }
    }

    // ---------- Topics ----------

    suspend fun createTopic(title: String, parentId: String? = null, description: String = ""): String = db.withTransaction {
        val clean = cleanTitle(title)
        if (parentId != null) requireLiveTopic(parentId)
        ensureNameFree(parentId, clean, exceptId = null)
        val now = clock()
        val id = UUID.randomUUID().toString()
        dao.insertTopic(
            TopicEntity(
                id = id, parentId = parentId, title = clean, normalisedTitle = normaliseTitle(clean),
                description = description.trim(), status = TopicStatus.ACTIVE.name, privacyPolicy = PrivacyPolicy.FLEXIBLE.name,
                retainedAudioDays = null, mergedIntoId = null, revision = 1, createdAt = now, updatedAt = now, deletedAt = null,
            ),
        )
        record("Created topic \"$clean\"", listOf(id), JSONObject().put("op", "tombstoneTopic").put("id", id))
        id
    }

    suspend fun renameTopic(id: String, title: String) = changeTopic(id, "Renamed topic") { t ->
        val clean = cleanTitle(title)
        ensureNameFree(t.parentId, clean, exceptId = id)
        t.copy(title = clean, normalisedTitle = normaliseTitle(clean))
    }

    suspend fun setTopicDescription(id: String, description: String) =
        changeTopic(id, "Edited topic summary") { it.copy(description = description.trim().take(MAX_BODY)) }

    suspend fun setTopicStatus(id: String, status: TopicStatus) {
        require(status != TopicStatus.MERGED) { "Use mergeTopics" }
        changeTopic(id, "Topic ${status.name.lowercase()}") { it.copy(status = status.name) }
    }

    suspend fun setTopicPrivacy(id: String, policy: PrivacyPolicy) =
        changeTopic(id, "Topic privacy set to ${policy.name.lowercase()}") { it.copy(privacyPolicy = policy.name) }

    /** Sets how long processed audio filed in this topic is kept; null follows the app default. */
    suspend fun setTopicRetention(id: String, days: Int?) =
        changeTopic(id, "Audio retention set to ${days?.let { if (it < 0) "forever" else "$it days" } ?: "the default"}") { it.copy(retainedAudioDays = days) }

    /** Moves a topic under [newParentId] (null for top level). Refuses moves that would create a loop. */
    suspend fun moveTopic(id: String, newParentId: String?) = changeTopic(id, "Moved topic") { t ->
        if (newParentId != null) {
            requireLiveTopic(newParentId)
            var cursor: String? = newParentId
            while (cursor != null) {
                if (cursor == id) throw TopicCycleException()
                cursor = dao.topic(cursor)?.parentId
            }
        }
        ensureNameFree(newParentId, t.title, exceptId = id)
        t.copy(parentId = newParentId)
    }

    suspend fun addAlias(topicId: String, alias: String) = db.withTransaction {
        requireLiveTopic(topicId)
        val clean = cleanTitle(alias)
        val normalised = normaliseTitle(clean)
        if (dao.alias(topicId, normalised) != null) return@withTransaction
        val id = UUID.randomUUID().toString()
        dao.insertAlias(TopicAliasEntity(id, topicId, clean, normalised, clock()))
        record("Added alias \"$clean\"", listOf(topicId), JSONObject().put("op", "deleteAlias").put("id", id))
    }

    suspend fun removeAlias(topicId: String, aliasId: String, alias: String) = db.withTransaction {
        dao.deleteAlias(aliasId)
        record(
            "Removed alias \"$alias\"",
            listOf(topicId),
            JSONObject().put("op", "insertAlias").put("id", aliasId).put("topicId", topicId).put("alias", alias),
        )
    }

    suspend fun relateTopics(a: String, b: String) = db.withTransaction {
        require(a != b) { "A topic cannot be related to itself" }
        requireLiveTopic(a)
        requireLiveTopic(b)
        val (from, to) = ordered(a, b)
        if (dao.insertRelation(TopicRelationEntity(from, to, RELATED, clock())) != -1L) {
            record("Related two topics", listOf(a, b), JSONObject().put("op", "unrelate").put("a", from).put("b", to))
        }
    }

    suspend fun unrelateTopics(a: String, b: String) = db.withTransaction {
        val (from, to) = ordered(a, b)
        dao.deleteRelation(from, to, RELATED)
        record("Removed topic link", listOf(a, b), JSONObject().put("op", "relate").put("a", from).put("b", to))
    }

    suspend fun mergePreview(sourceId: String, targetId: String): MergePreview {
        val sourceLinks = dao.linksForTopic(sourceId).map { it.entryId }.toSet()
        val targetLinks = dao.linksForTopic(targetId).map { it.entryId }.toSet()
        return MergePreview(
            entriesMoved = (sourceLinks - targetLinks).size,
            entriesAlreadyThere = (sourceLinks intersect targetLinks).size,
            subtopicsMoved = dao.childIds(sourceId).size,
            relatedLinks = dao.relationsOf(sourceId).count { it.fromTopicId != targetId && it.toTopicId != targetId },
        )
    }

    /**
     * Merges [sourceId] into [targetId] (user-confirmed, R08): entries, subtopics and related links move,
     * the old name becomes an alias, and the source is kept as MERGED so the merge can be undone.
     */
    suspend fun mergeTopics(sourceId: String, targetId: String) = db.withTransaction {
        require(sourceId != targetId) { "Cannot merge a topic into itself" }
        val source = requireLiveTopic(sourceId)
        val target = requireLiveTopic(targetId)
        // The target must not sit inside the source, or the moved subtopics would form a loop.
        var cursor: String? = target.parentId
        while (cursor != null) {
            if (cursor == sourceId) throw TopicCycleException()
            cursor = dao.topic(cursor)?.parentId
        }
        val now = clock()
        val added = JSONArray()
        val removed = JSONArray()
        dao.linksForTopic(sourceId).forEach { link ->
            if (dao.insertLink(EntryTopicEntity(link.entryId, targetId, link.associationOrigin, now)) != -1L) added.put(link.entryId)
            dao.deleteLink(link.entryId, sourceId)
            removed.put(JSONObject().put("entryId", link.entryId).put("origin", link.associationOrigin).put("createdAt", link.createdAt))
        }
        val children = JSONArray()
        dao.childIds(sourceId).forEach { childId ->
            dao.topic(childId)?.let { dao.updateTopic(it.copy(parentId = targetId, revision = it.revision + 1, updatedAt = now)) }
            children.put(childId)
        }
        val relations = JSONArray()
        dao.relationsOf(sourceId).forEach { r ->
            dao.deleteRelation(r.fromTopicId, r.toTopicId, r.relationType)
            relations.put(JSONObject().put("from", r.fromTopicId).put("to", r.toTopicId))
            val other = if (r.fromTopicId == sourceId) r.toTopicId else r.fromTopicId
            if (other != targetId) {
                val (f, t) = ordered(other, targetId)
                dao.insertRelation(TopicRelationEntity(f, t, RELATED, now))
            }
        }
        val aliasId = UUID.randomUUID().toString()
        val aliasAdded = dao.alias(targetId, source.normalisedTitle) == null &&
            dao.insertAlias(TopicAliasEntity(aliasId, targetId, source.title, source.normalisedTitle, now)) != -1L
        dao.updateTopic(source.copy(status = TopicStatus.MERGED.name, mergedIntoId = targetId, revision = source.revision + 1, updatedAt = now))
        revision("topic", sourceId, source.revision, JSONObject().put("status", change(source.status, "MERGED")), "Merged into \"${target.title}\"", now)
        record(
            "Merged \"${source.title}\" into \"${target.title}\"",
            listOf(sourceId, targetId),
            JSONObject().put("op", "unmerge").put("source", sourceId).put("target", targetId).put("priorStatus", source.status)
                .put("added", added).put("removed", removed).put("children", children).put("relations", relations)
                .put("aliasId", if (aliasAdded) aliasId else JSONObject.NULL),
        )
    }

    // ---------- Entries ----------

    /** Creates an entry and links it to topics. Originals are never overwritten: appends are new entries. */
    suspend fun createEntry(
        type: EntryType,
        body: String,
        topicIds: List<String>,
        title: String = "",
        captureId: String? = null,
        parentEntryId: String? = null,
        origin: AssociationOrigin = AssociationOrigin.MANUAL,
        supersedesEntryId: String? = null,
        extractionKey: String? = null,
        recordActivity: Boolean = true,
    ): String = db.withTransaction {
        if (extractionKey != null) dao.entryByExtractionKey(extractionKey)?.let { return@withTransaction it.id }
        require(body.isNotBlank() || title.isNotBlank() || captureId != null) { "An entry needs some content" }
        topicIds.forEach { requireLiveTopic(it) }
        val now = clock()
        val id = UUID.randomUUID().toString()
        dao.insertEntry(
            EntryEntity(
                id = id, captureId = captureId, parentEntryId = parentEntryId, type = type.name,
                title = title.trim().take(MAX_TITLE), body = body.trim().take(MAX_BODY), state = ACTIVE, revision = 1,
                createdAt = now, updatedAt = now, deletedAt = null, sourceSpan = null, extractionKey = extractionKey,
            ),
        )
        topicIds.distinct().forEach { dao.insertLink(EntryTopicEntity(id, it, origin.name, now)) }
        val inverse = JSONObject().put("op", "tombstoneEntry").put("id", id)
        if (type == EntryType.DECISION) {
            dao.upsertDecision(DecisionEntity(id, DecisionStatus.CURRENT.name, supersedesEntryId))
            if (supersedesEntryId != null) {
                val old = dao.decision(supersedesEntryId)
                dao.upsertDecision(DecisionEntity(supersedesEntryId, DecisionStatus.SUPERSEDED.name, old?.supersedesEntryId))
                inverse.put("restoreDecision", decisionJson(supersedesEntryId, old))
            }
        }
        if (recordActivity) {
            record(
                if (supersedesEntryId != null) "Replaced a decision" else "Added ${type.label()}",
                listOf(id) + topicIds,
                inverse,
            )
        }
        id
    }

    /** Edits an entry in place. The old text is kept as a revision and can be restored. */
    suspend fun editEntry(id: String, type: EntryType, title: String, body: String) = db.withTransaction {
        val e = dao.entry(id) ?: error("Entry not found")
        val newTitle = title.trim().take(MAX_TITLE)
        val newBody = body.trim().take(MAX_BODY)
        if (e.type == type.name && e.title == newTitle && e.body == newBody) return@withTransaction
        val now = clock()
        val changes = JSONObject()
        if (e.type != type.name) changes.put("type", change(e.type, type.name))
        if (e.title != newTitle) changes.put("title", change(e.title, newTitle))
        if (e.body != newBody) changes.put("body", change(e.body, newBody))
        val priorDecision = dao.decision(id)
        dao.updateEntry(e.copy(type = type.name, title = newTitle, body = newBody, revision = e.revision + 1, updatedAt = now))
        if (type == EntryType.DECISION && priorDecision == null) dao.upsertDecision(DecisionEntity(id, DecisionStatus.CURRENT.name, null))
        if (type != EntryType.DECISION && priorDecision != null) dao.deleteDecision(id)
        revision("entry", id, e.revision, changes, "Edited", now)
        record(
            "Edited ${EntryType.valueOf(e.type).label()}",
            listOf(id),
            JSONObject().put("op", "restoreEntry").put("id", id).put("type", e.type).put("title", e.title).put("body", e.body)
                .put("decision", decisionJson(id, priorDecision)),
        )
    }

    suspend fun deleteEntry(id: String) = db.withTransaction {
        val e = dao.entry(id) ?: error("Entry not found")
        if (e.deletedAt != null) return@withTransaction
        val now = clock()
        dao.updateEntry(e.copy(state = DELETED, deletedAt = now, revision = e.revision + 1, updatedAt = now))
        revision("entry", id, e.revision, JSONObject().put("state", change(ACTIVE, DELETED)), "Deleted", now)
        record("Deleted ${EntryType.valueOf(e.type).label()}", listOf(id), JSONObject().put("op", "untombstoneEntry").put("id", id))
    }

    suspend fun linkEntry(entryId: String, topicId: String, origin: AssociationOrigin = AssociationOrigin.MANUAL) = db.withTransaction {
        requireLiveTopic(topicId)
        if (dao.insertLink(EntryTopicEntity(entryId, topicId, origin.name, clock())) != -1L) {
            record("Linked to a topic", listOf(entryId, topicId), JSONObject().put("op", "unlink").put("entryId", entryId).put("topicId", topicId))
        }
    }

    suspend fun unlinkEntry(entryId: String, topicId: String) = db.withTransaction {
        val link = dao.link(entryId, topicId) ?: return@withTransaction
        dao.deleteLink(entryId, topicId)
        record(
            "Removed from a topic",
            listOf(entryId, topicId),
            JSONObject().put("op", "link").put("entryId", entryId).put("topicId", topicId).put("origin", link.associationOrigin),
        )
    }

    suspend fun setDecisionStatus(entryId: String, status: DecisionStatus) = db.withTransaction {
        val old = dao.decision(entryId) ?: error("Not a decision")
        if (old.status == status.name) return@withTransaction
        dao.upsertDecision(old.copy(status = status.name))
        revision("entry", entryId, 0, JSONObject().put("decisionStatus", change(old.status, status.name)), "Decision status", clock())
        record("Marked decision ${status.name.lowercase()}", listOf(entryId), JSONObject().put("op", "restoreDecision").put("decision", decisionJson(entryId, old)))
    }

    // ---------- Captures into knowledge ----------

    /**
     * Files a capture made inside a topic or entry (contextual capture, UI/UX §4). Idempotent:
     * a capture is filed at most once this way, keyed by its ID.
     */
    suspend fun fileContextCapture(captureId: String, type: EntryType = EntryType.NOTE): String? {
        val capture = db.captureDao().capture(captureId) ?: return null
        val entryId = capture.selectedEntryId
        val topicIds = when {
            entryId != null -> dao.linksForEntry(entryId).map { it.topicId }
            capture.selectedTopicId != null -> listOf(capture.selectedTopicId)
            else -> return null
        }.filter { id -> dao.topic(id)?.let { it.deletedAt == null && it.status != TopicStatus.MERGED.name } == true }
        return createEntry(
            type = type,
            body = capture.sourceText.orEmpty(),
            topicIds = topicIds,
            captureId = captureId,
            parentEntryId = entryId,
            origin = AssociationOrigin.CONTEXT,
            extractionKey = "context:$captureId",
        )
    }

    /**
     * Fills in entries made from a recording before it was transcribed (recorded inside a topic or
     * entry) with the transcript. Only empty bodies are filled, so nothing the user typed is replaced.
     */
    suspend fun fillFromTranscript(captureId: String, text: String) = db.withTransaction {
        if (text.isBlank()) return@withTransaction
        val now = clock()
        dao.entriesForCapture(captureId).filter { it.body.isBlank() }.forEach { e ->
            val body = text.trim().take(MAX_BODY)
            dao.updateEntry(e.copy(body = body, revision = e.revision + 1, updatedAt = now))
            revision("entry", e.id, e.revision, JSONObject().put("body", JSONObject().put("from", e.body).put("to", body)), "transcript", now, actor = "STT")
        }
    }

    /** Files an unsorted capture by hand from the Inbox. */
    suspend fun fileCapture(captureId: String, type: EntryType, topicIds: List<String>, title: String, body: String): String =
        createEntry(type, body, topicIds, title = title, captureId = captureId)

    // ---------- Undo ----------

    /** Reverses one recorded operation. Returns false if it was already undone or cannot be. */
    suspend fun undo(activityId: String): Boolean = db.withTransaction {
        val activity = dao.activity(activityId) ?: return@withTransaction false
        if (activity.state != DONE || activity.undoInverse == null) return@withTransaction false
        apply(JSONObject(activity.undoInverse))
        dao.markUndone(activityId)
        true
    }

    private suspend fun apply(cmd: JSONObject) {
        val now = clock()
        when (cmd.getString("op")) {
            "tombstoneTopic" -> dao.topic(cmd.getString("id"))?.let { dao.updateTopic(it.copy(deletedAt = now, revision = it.revision + 1, updatedAt = now)) }
            "restoreTopic" -> dao.topic(cmd.getString("id"))?.let { t ->
                val f = cmd.getJSONObject("fields")
                val restored = t.copy(
                    title = f.getString("title"),
                    normalisedTitle = normaliseTitle(f.getString("title")),
                    description = f.getString("description"),
                    status = f.getString("status"),
                    privacyPolicy = f.getString("privacyPolicy"),
                    parentId = f.optStringOrNull("parentId"),
                    // Undo records made before audio retention existed leave the setting as it is.
                    retainedAudioDays = if (!f.has("retainedAudioDays")) t.retainedAudioDays else if (f.isNull("retainedAudioDays")) null else f.getInt("retainedAudioDays"),
                    revision = t.revision + 1,
                    updatedAt = now,
                )
                dao.updateTopic(restored)
                revision("topic", t.id, t.revision, JSONObject().put("undo", true), "Undo", now)
            }
            "deleteAlias" -> dao.deleteAlias(cmd.getString("id"))
            "insertAlias" -> {
                val alias = cmd.getString("alias")
                dao.insertAlias(TopicAliasEntity(cmd.getString("id"), cmd.getString("topicId"), alias, normaliseTitle(alias), now))
            }
            "relate" -> dao.insertRelation(TopicRelationEntity(cmd.getString("a"), cmd.getString("b"), RELATED, now))
            "unrelate" -> dao.deleteRelation(cmd.getString("a"), cmd.getString("b"), RELATED)
            "tombstoneEntry" -> {
                dao.entry(cmd.getString("id"))?.let { dao.updateEntry(it.copy(state = DELETED, deletedAt = now, revision = it.revision + 1, updatedAt = now)) }
                cmd.optJSONObject("restoreDecision")?.let { restoreDecision(it) }
            }
            "untombstoneEntry" -> dao.entry(cmd.getString("id"))?.let {
                dao.updateEntry(it.copy(state = ACTIVE, deletedAt = null, revision = it.revision + 1, updatedAt = now))
                revision("entry", it.id, it.revision, JSONObject().put("state", change(DELETED, ACTIVE)), "Undo delete", now)
            }
            "restoreEntry" -> dao.entry(cmd.getString("id"))?.let {
                dao.updateEntry(
                    it.copy(type = cmd.getString("type"), title = cmd.getString("title"), body = cmd.getString("body"), revision = it.revision + 1, updatedAt = now),
                )
                revision("entry", it.id, it.revision, JSONObject().put("undo", true), "Undo edit", now)
                restoreDecision(cmd.getJSONObject("decision"))
            }
            "restoreDecision" -> restoreDecision(cmd.getJSONObject("decision"))
            "link" -> dao.insertLink(EntryTopicEntity(cmd.getString("entryId"), cmd.getString("topicId"), cmd.getString("origin"), now))
            "unlink" -> dao.deleteLink(cmd.getString("entryId"), cmd.getString("topicId"))
            "unmerge" -> unmerge(cmd, now)
            else -> undoHandlers[cmd.getString("op")]?.invoke(cmd) ?: error("Unknown undo operation")
        }
    }

    private suspend fun unmerge(cmd: JSONObject, now: Long) {
        val sourceId = cmd.getString("source")
        val targetId = cmd.getString("target")
        val added = cmd.getJSONArray("added")
        for (i in 0 until added.length()) dao.deleteLink(added.getString(i), targetId)
        val removed = cmd.getJSONArray("removed")
        for (i in 0 until removed.length()) {
            val l = removed.getJSONObject(i)
            dao.insertLink(EntryTopicEntity(l.getString("entryId"), sourceId, l.getString("origin"), l.getLong("createdAt")))
        }
        val children = cmd.getJSONArray("children")
        for (i in 0 until children.length()) {
            dao.topic(children.getString(i))?.let { dao.updateTopic(it.copy(parentId = sourceId, revision = it.revision + 1, updatedAt = now)) }
        }
        val relations = cmd.getJSONArray("relations")
        for (i in 0 until relations.length()) {
            val r = relations.getJSONObject(i)
            dao.insertRelation(TopicRelationEntity(r.getString("from"), r.getString("to"), RELATED, now))
        }
        cmd.optStringOrNull("aliasId")?.let { dao.deleteAlias(it) }
        dao.topic(sourceId)?.let {
            dao.updateTopic(it.copy(status = cmd.getString("priorStatus"), mergedIntoId = null, revision = it.revision + 1, updatedAt = now))
            revision("topic", sourceId, it.revision, JSONObject().put("status", change("MERGED", cmd.getString("priorStatus"))), "Undo merge", now)
        }
    }

    private suspend fun restoreDecision(json: JSONObject) {
        val entryId = json.getString("entryId")
        if (json.isNull("status")) {
            dao.deleteDecision(entryId)
        } else {
            dao.upsertDecision(DecisionEntity(entryId, json.getString("status"), json.optStringOrNull("supersedes")))
        }
    }

    // ---------- Helpers ----------

    private suspend fun changeTopic(id: String, reason: String, transform: suspend (TopicEntity) -> TopicEntity) = db.withTransaction {
        val before = requireLiveTopic(id)
        val after = transform(before)
        if (after == before) return@withTransaction
        val now = clock()
        dao.updateTopic(after.copy(revision = before.revision + 1, updatedAt = now))
        val changes = JSONObject()
        if (before.title != after.title) changes.put("title", change(before.title, after.title))
        if (before.description != after.description) changes.put("description", change(before.description, after.description))
        if (before.status != after.status) changes.put("status", change(before.status, after.status))
        if (before.privacyPolicy != after.privacyPolicy) changes.put("privacyPolicy", change(before.privacyPolicy, after.privacyPolicy))
        if (before.parentId != after.parentId) changes.put("parentId", change(before.parentId, after.parentId))
        if (before.retainedAudioDays != after.retainedAudioDays) {
            changes.put("retainedAudioDays", change(before.retainedAudioDays?.toString(), after.retainedAudioDays?.toString()))
        }
        revision("topic", id, before.revision, changes, reason, now)
        val fields = JSONObject()
            .put("title", before.title).put("description", before.description).put("status", before.status)
            .put("privacyPolicy", before.privacyPolicy).put("parentId", before.parentId ?: JSONObject.NULL)
            .put("retainedAudioDays", before.retainedAudioDays ?: JSONObject.NULL)
        record("$reason \"${before.title}\"", listOf(id), JSONObject().put("op", "restoreTopic").put("id", id).put("fields", fields))
    }

    private suspend fun requireLiveTopic(id: String): TopicEntity {
        val t = dao.topic(id) ?: throw IllegalArgumentException("Topic not found")
        require(t.deletedAt == null && t.status != TopicStatus.MERGED.name) { "Topic is no longer available" }
        return t
    }

    private suspend fun ensureNameFree(parentId: String?, title: String, exceptId: String?) {
        if (dao.siblingsNamed(parentId, normaliseTitle(title)).any { it.id != exceptId }) throw TopicNameTakenException(title)
    }

    private fun cleanTitle(title: String): String {
        val clean = title.trim().replace(Regex("\\s+"), " ")
        require(clean.isNotEmpty()) { "A name is needed" }
        require(clean.length <= MAX_TITLE) { "Name is too long" }
        return clean
    }

    internal suspend fun revision(type: String, id: String, prior: Int, changes: JSONObject, reason: String, now: Long, actor: String = USER) {
        dao.insertRevision(RevisionEntity(UUID.randomUUID().toString(), type, id, prior, prior + 1, changes.toString(), reason, actor, null, now))
    }

    internal suspend fun record(action: String, affected: List<String>, inverse: JSONObject?) {
        val id = UUID.randomUUID().toString()
        lastActivityId = id
        dao.insertActivity(
            ActivityEntity(
                id = id, operationId = UUID.randomUUID().toString(), affectedIds = affected.joinToString(","),
                action = action, actor = USER, timestamp = clock(), undoInverse = inverse?.toString(), state = DONE,
            ),
        )
    }

    private fun decisionJson(entryId: String, d: DecisionEntity?): JSONObject =
        JSONObject().put("entryId", entryId).put("status", d?.status ?: JSONObject.NULL).put("supersedes", d?.supersedesEntryId ?: JSONObject.NULL)

    private fun change(from: String?, to: String?): JSONObject = JSONObject().put("from", from ?: JSONObject.NULL).put("to", to ?: JSONObject.NULL)

    private fun ordered(a: String, b: String) = if (a < b) a to b else b to a

    private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else optString(key)

    private fun TopicRow.toTopic() = Topic(
        id, parentId, title, description, TopicStatus.valueOf(status), PrivacyPolicy.valueOf(privacyPolicy), revision, updatedAt, entryCount, childCount,
        retainedAudioDays,
    )

    private fun EntryRow.toEntry() = Entry(
        id = id, captureId = captureId, parentEntryId = parentEntryId, type = EntryType.valueOf(type), title = title, body = body,
        revision = revision, createdAt = createdAt, updatedAt = updatedAt, deleted = state == DELETED,
        decisionStatus = decisionStatus?.let { DecisionStatus.valueOf(it) }, supersedesEntryId = supersedesEntryId,
        sourceDurationMillis = sourceDurationMillis, sourceAudioPath = sourceAudioPath,
    )

    companion object {
        const val MAX_TITLE = 120
        const val MAX_BODY = 20_000
        private const val RELATED = "RELATED"
        private const val ACTIVE = "ACTIVE"
        private const val DELETED = "DELETED"
        private const val DONE = "DONE"
        private const val USER = "USER"
    }
}

fun EntryType.label(): String = name.lowercase().replace('_', ' ')
