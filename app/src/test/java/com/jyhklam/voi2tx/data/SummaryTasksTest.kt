package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.ai.SummaryCodec
import com.jyhklam.voi2tx.data.db.CaptureEntity
import com.jyhklam.voi2tx.data.db.MeetingEntity
import com.jyhklam.voi2tx.data.db.MeetingSummaryEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private class NoAlarms : ReminderScheduler {
    override fun schedule(reminderId: String, version: Int, atMillis: Long) = Unit
    override fun cancel(reminderId: String) = Unit
}

@RunWith(RobolectricTestRunner::class)
class SummaryTasksTest {
    private val zone = "Asia/Kuala_Lumpur"
    // Monday 21 Dec 2026, 10:00 in Kuala Lumpur.
    private val meetingAt = LocalDateTime.of(2026, 12, 21, 10, 0).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
    private var now = meetingAt + 3_600_000
    private lateinit var db: Voi2TxDatabase
    private lateinit var knowledge: KnowledgeRepository
    private lateinit var tasks: TaskRepository
    private lateinit var summaryTasks: SummaryTasks

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        knowledge = KnowledgeRepository(db, clock = { now })
        tasks = TaskRepository(db, knowledge, NoAlarms(), clock = { now }, zone = { zone })
        summaryTasks = SummaryTasks(db, tasks, zone = { zone })
        runBlocking {
            db.captureDao().insertCapture(CaptureEntity("m", "VOICE", "SAVED", meetingAt, zone, "en", null, null, null, 60_000, false, meetingAt, 1, null))
            db.meetingDao().insert(MeetingEntity("m", "MEETING", "Weekly sync", meetingAt, meetingAt, 0))
            val s = MeetingSummary(
                "o",
                mapOf(
                    SectionKind.TODOS to listOf(
                        SummaryItem("Send budget sheet", owner = "Amy", due = "Friday"),
                        SummaryItem("Book venue", due = "next week"),
                        SummaryItem("Call printer"),
                    ),
                ),
                emptyList(),
            )
            db.summaryDao().upsert(MeetingSummaryEntity("m", SummaryCodec.encode(s), "[]", 1, false, "AS_SPOKEN", null, 1, 1, "", null, null, 1, 1))
        }
    }

    @After fun tearDown() = db.close()

    private suspend fun summary() = SummaryCodec.decode(db.summaryDao().get("m")!!.summaryJson!!)

    @Test
    fun addingATodoMakesATaskWithMeetingNotes() = runBlocking {
        val id = summaryTasks.add("m", 0)
        val entry = db.knowledgeDao().entry(id)!!
        assertEquals("Send budget sheet", entry.title)
        assertTrue(entry.body, entry.body.contains("From meeting: Weekly sync, 21 Dec 2026"))
        assertTrue(entry.body.contains("For Amy"))
        assertEquals(id, summary().items(SectionKind.TODOS)[0].taskId)
        assertFalse(db.summaryDao().get("m")!!.edited)
    }

    @Test
    fun aSpokenDayBecomesTheDueDate() = runBlocking {
        val id = summaryTasks.add("m", 0)
        assertEquals("2026-12-25", db.taskDao().task(id)!!.dueLocalDate)
        assertFalse(db.knowledgeDao().entry(id)!!.body.contains("Due:"))
    }

    @Test
    fun aVagueDueStaysInTheNotes() = runBlocking {
        val id = summaryTasks.add("m", 1)
        assertNull(db.taskDao().task(id)!!.dueLocalDate)
        assertTrue(db.knowledgeDao().entry(id)!!.body.contains("Due: next week"))
    }

    @Test
    fun addingTwiceMakesOneTask() = runBlocking {
        val first = summaryTasks.add("m", 2)
        assertEquals(first, summaryTasks.add("m", 2))
        assertEquals(1, db.taskDao().observeTasks().first().size)
    }

    @Test
    fun addAllSkipsOnesAlreadyAdded() = runBlocking {
        summaryTasks.add("m", 0)
        assertEquals(2, summaryTasks.addAll("m"))
        assertEquals(setOf(0, 1, 2), summaryTasks.inTasks("m", summary()))
        assertEquals(0, summaryTasks.addAll("m"))
    }

    @Test
    fun aDeletedTaskMakesTheTodoAddableAgain() = runBlocking {
        val id = summaryTasks.add("m", 0)
        tasks.deleteTask(id)
        assertEquals(emptySet<Int>(), summaryTasks.inTasks("m", summary()))
        val again = summaryTasks.add("m", 0)
        assertTrue(again != id)
        assertEquals(setOf(0), summaryTasks.inTasks("m", summary()))
    }

    @Test
    fun writingTheSummaryAgainDoesNotAddTheSameTodoTwice() = runBlocking {
        val id = summaryTasks.add("m", 0)
        // "Write again": a new summary with the same to-do, which no longer remembers its task.
        val row = db.summaryDao().get("m")!!
        val fresh = summary().let { s -> s.copy(sections = s.sections + (SectionKind.TODOS to s.items(SectionKind.TODOS).map { it.copy(taskId = null) })) }
        db.summaryDao().upsert(row.copy(summaryJson = SummaryCodec.encode(fresh)))
        assertEquals(setOf(0), summaryTasks.inTasks("m", summary()))
        assertEquals(id, summaryTasks.add("m", 0))
        assertEquals(2, summaryTasks.addAll("m"))
        assertEquals(3, db.taskDao().observeTasks().first().size)
    }

    @Test
    fun theTaskIsNotLinkedToTheMeeting() = runBlocking {
        summaryTasks.addAll("m")
        assertTrue(db.knowledgeDao().entriesForCapture("m").isEmpty())
    }

    @Test
    fun aDoneTaskStillCountsAsInTasks() = runBlocking {
        val id = summaryTasks.add("m", 0)
        tasks.completeTask(id)
        assertEquals(setOf(0), summaryTasks.inTasks("m", summary()))
    }

    private suspend fun todos(vararg owners: String?) {
        val s = MeetingSummary("o", mapOf(SectionKind.TODOS to owners.mapIndexed { i, o -> SummaryItem("Job $i", owner = o) }), emptyList())
        db.summaryDao().upsert(MeetingSummaryEntity("m", SummaryCodec.encode(s), "[]", 1, false, "AS_SPOKEN", null, 1, 1, "", null, null, 1, 1))
    }

    @Test
    fun myTodoBecomesMyTask() = runBlocking {
        db.speakerDao().upsertPerson(com.jyhklam.voi2tx.data.db.PersonEntity("me", "Joy", isMe = true, createdAt = 1, updatedAt = 1, deletedAt = null))
        todos("Me", "joy", null)
        for (i in 0..2) {
            val id = summaryTasks.add("m", i)
            assertNull(db.taskDao().task(id)!!.forName)
            assertFalse(db.knowledgeDao().entry(id)!!.body.contains("For "))
        }
    }

    @Test
    fun someoneElsesTodoIsMarkedForThem() = runBlocking {
        val id = summaryTasks.add("m", 0)
        assertEquals("Amy", db.taskDao().task(id)!!.forName)
        assertTrue(db.knowledgeDao().entry(id)!!.body.contains("For Amy"))
        assertEquals("Amy", tasks.observeTasks().first().single { it.id == id }.forName)
    }
}
