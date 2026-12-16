package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.AssociationOrigin
import com.jyhklam.voi2tx.domain.DecisionStatus
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.TopicStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Topics, entries, links, decisions, merge and undo (T06, T07: stable IDs and provenance). */
@RunWith(RobolectricTestRunner::class)
class KnowledgeRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: Voi2TxDatabase
    private lateinit var knowledge: KnowledgeRepository
    private lateinit var captures: CaptureRepository
    private var now = 1_700_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        knowledge = KnowledgeRepository(db, clock = { now++ })
        val storage = StorageRoots(tmp.newFolder("files")).also { it.ensureCreated() }
        captures = CaptureRepository(db.captureDao(), storage, clock = { now++ }, onSaved = { id, type ->
            knowledge.fileContextCapture(id, type ?: EntryType.NOTE)
        })
    }

    @After
    fun tearDown() = db.close()

    private suspend fun undoLast() = assertTrue(knowledge.undo(knowledge.lastActivityId!!))

    @Test
    fun topicsFormAHierarchyWithoutDuplicateSiblingNamesOrLoops() = runBlocking {
        val home = knowledge.createTopic("Home")
        val kitchen = knowledge.createTopic("Kitchen", parentId = home)
        knowledge.createTopic("Kitchen") // same name at a different level is fine
        assertThrows<TopicNameTakenException> { knowledge.createTopic("  kitchen ", parentId = home) }
        assertThrows<TopicCycleException> { knowledge.moveTopic(home, kitchen) }
        assertThrows<IllegalArgumentException> { knowledge.createTopic("   ") }
        val topics = knowledge.observeTopics().first().associateBy { it.id }
        assertEquals(1, topics.getValue(home).childCount)
        assertEquals(home, topics.getValue(kitchen).parentId)
    }

    @Test
    fun renameKeepsTheSameIdAndCanBeUndone() = runBlocking {
        val id = knowledge.createTopic("ESP32 scanner")
        knowledge.renameTopic(id, "ESP32 QR scanner")
        assertEquals("ESP32 QR scanner", knowledge.observeTopic(id).first()?.title)
        undoLast()
        assertEquals("ESP32 scanner", knowledge.observeTopic(id).first()?.title)
        assertEquals(2, knowledge.observeRevisions("topic", id).first().size)
    }

    @Test
    fun oneEntryInTwoTopicsIsStoredOnce() = runBlocking {
        val a = knowledge.createTopic("House move")
        val b = knowledge.createTopic("Budget")
        val entry = knowledge.createEntry(EntryType.NOTE, "Movers quoted RM 1,200", listOf(a, b))
        assertEquals(listOf(entry), knowledge.observeEntriesForTopic(a).first().map { it.id })
        assertEquals(listOf(entry), knowledge.observeEntriesForTopic(b).first().map { it.id })
        knowledge.unlinkEntry(entry, b)
        assertTrue(knowledge.observeEntriesForTopic(b).first().isEmpty())
        undoLast()
        assertEquals(listOf(entry), knowledge.observeEntriesForTopic(b).first().map { it.id })
    }

    @Test
    fun editKeepsOldTextAsRevisionAndUndoRestoresIt() = runBlocking {
        val t = knowledge.createTopic("Ideas")
        val e = knowledge.createEntry(EntryType.NOTE, "first", listOf(t))
        knowledge.editEntry(e, EntryType.IDEA, "Title", "second")
        val edited = knowledge.observeEntry(e).first()!!
        assertEquals(EntryType.IDEA, edited.type)
        assertEquals("second", edited.body)
        val revision = knowledge.observeRevisions("entry", e).first().single()
        assertTrue(revision.changes.contains("first"))
        undoLast()
        val restored = knowledge.observeEntry(e).first()!!
        assertEquals(EntryType.NOTE, restored.type)
        assertEquals("first", restored.body)
    }

    @Test
    fun deleteIsATombstoneAndCanBeUndone() = runBlocking {
        val t = knowledge.createTopic("T")
        val e = knowledge.createEntry(EntryType.NOTE, "keep me", listOf(t))
        knowledge.deleteEntry(e)
        assertTrue(knowledge.observeEntriesForTopic(t).first().isEmpty())
        assertTrue(knowledge.observeEntry(e).first()!!.deleted)
        undoLast()
        assertEquals(listOf(e), knowledge.observeEntriesForTopic(t).first().map { it.id })
    }

    @Test
    fun newDecisionSupersedesOldOneWithoutErasingIt() = runBlocking {
        val t = knowledge.createTopic("Car")
        val old = knowledge.createEntry(EntryType.DECISION, "Buy the blue one", listOf(t))
        val new = knowledge.createEntry(EntryType.DECISION, "Buy the red one", listOf(t), supersedesEntryId = old)
        assertEquals(DecisionStatus.SUPERSEDED, knowledge.observeEntry(old).first()!!.decisionStatus)
        assertEquals(DecisionStatus.CURRENT, knowledge.observeEntry(new).first()!!.decisionStatus)
        assertEquals("Buy the blue one", knowledge.observeEntry(old).first()!!.body)
        undoLast()
        assertEquals(DecisionStatus.CURRENT, knowledge.observeEntry(old).first()!!.decisionStatus)
        assertTrue(knowledge.observeEntry(new).first()!!.deleted)
    }

    @Test
    fun mergeMovesEverythingAndUndoPutsItBack() = runBlocking {
        val source = knowledge.createTopic("QR scanner")
        val target = knowledge.createTopic("ESP32 QR scanner")
        val other = knowledge.createTopic("Electronics")
        val child = knowledge.createTopic("Camera module", parentId = source)
        val onlySource = knowledge.createEntry(EntryType.NOTE, "a", listOf(source))
        val both = knowledge.createEntry(EntryType.NOTE, "b", listOf(source, target))
        knowledge.relateTopics(source, other)

        val preview = knowledge.mergePreview(source, target)
        assertEquals(1, preview.entriesMoved)
        assertEquals(1, preview.entriesAlreadyThere)
        assertEquals(1, preview.subtopicsMoved)
        assertEquals(1, preview.relatedLinks)

        knowledge.mergeTopics(source, target)
        assertEquals(setOf(onlySource, both), knowledge.observeEntriesForTopic(target).first().map { it.id }.toSet())
        assertEquals(target, knowledge.observeTopic(child).first()?.parentId)
        assertEquals(TopicStatus.MERGED, knowledge.observeTopic(source).first()?.status)
        assertEquals(listOf("QR scanner"), knowledge.observeAliases(target).first().map { it.second })
        assertEquals(listOf(other), knowledge.observeRelated(target).first().map { it.id })
        assertFalse(knowledge.observeTopics().first().any { it.id == source })

        undoLast()
        assertEquals(TopicStatus.ACTIVE, knowledge.observeTopic(source).first()?.status)
        assertEquals(setOf(onlySource, both), knowledge.observeEntriesForTopic(source).first().map { it.id }.toSet())
        assertEquals(listOf(both), knowledge.observeEntriesForTopic(target).first().map { it.id })
        assertEquals(source, knowledge.observeTopic(child).first()?.parentId)
        assertTrue(knowledge.observeAliases(target).first().isEmpty())
        assertEquals(listOf(other), knowledge.observeRelated(source).first().map { it.id })
    }

    @Test
    fun captureMadeInsideATopicIsFiledThereExactlyOnce() = runBlocking {
        val t = knowledge.createTopic("Groceries")
        val captureId = captures.saveText("Oat milk", topicId = t, fileAs = EntryType.IDEA)
        val entries = knowledge.observeEntriesForTopic(t).first()
        assertEquals(1, entries.size)
        assertEquals(EntryType.IDEA, entries.single().type)
        assertEquals(captureId, entries.single().captureId)
        // Filing again (e.g. after a retry) must not duplicate it.
        knowledge.fileContextCapture(captureId)
        assertEquals(1, knowledge.observeEntriesForTopic(t).first().size)
        assertTrue(knowledge.observeUnfiledCaptureIds().first().isEmpty())
    }

    @Test
    fun recordingAppendedToAnEntryBecomesAChildInTheSameTopics() = runBlocking {
        val t = knowledge.createTopic("Garden")
        val parent = knowledge.createEntry(EntryType.NOTE, "Plant tomatoes", listOf(t))
        val (id, file) = captures.beginVoiceCapture(entryId = parent)
        file.writeBytes(ByteArray(8_000))
        captures.finishVoiceCapture(id, 1_000)
        val children = knowledge.observeAppended(parent).first()
        assertEquals(1, children.size)
        assertEquals(id, children.single().captureId)
        assertEquals(1_000L, children.single().sourceDurationMillis)
        assertEquals(2, knowledge.observeEntriesForTopic(t).first().size)
    }

    @Test
    fun unfiledCapturesWaitInTheInboxUntilFiled() = runBlocking {
        val loose = captures.saveText("Call the bank")
        assertEquals(listOf(loose), knowledge.observeUnfiledCaptureIds().first())
        val t = knowledge.createTopic("Money")
        knowledge.fileCapture(loose, EntryType.NOTE, listOf(t), "", "Call the bank")
        assertTrue(knowledge.observeUnfiledCaptureIds().first().isEmpty())
        val entry = knowledge.observeEntriesForTopic(t).first().single()
        assertEquals(loose, entry.captureId)
    }

    @Test
    fun manualLinkOriginIsRecorded() = runBlocking {
        val t = knowledge.createTopic("A")
        val e = knowledge.createEntry(EntryType.NOTE, "x", emptyList())
        knowledge.linkEntry(e, t, AssociationOrigin.MANUAL)
        assertEquals("MANUAL", db.knowledgeDao().link(e, t)?.associationOrigin)
        assertNull(db.knowledgeDao().link(e, "missing"))
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return
            throw AssertionError("Expected ${T::class.simpleName}, got $e")
        }
        throw AssertionError("Expected ${T::class.simpleName}")
    }
}
