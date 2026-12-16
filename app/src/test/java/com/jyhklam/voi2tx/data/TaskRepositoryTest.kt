package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.Due
import com.jyhklam.voi2tx.domain.RecurrenceRule
import com.jyhklam.voi2tx.domain.ReminderState
import com.jyhklam.voi2tx.domain.TaskStatus
import com.jyhklam.voi2tx.domain.toEpochMillis
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

private class FakeScheduler : ReminderScheduler {
    /** reminderId -> (version, at). One entry per reminder: a reschedule replaces, never duplicates. */
    val alarms = mutableMapOf<String, Pair<Int, Long>>()
    override fun schedule(reminderId: String, version: Int, atMillis: Long) { alarms[reminderId] = version to atMillis }
    override fun cancel(reminderId: String) { alarms.remove(reminderId) }
}

/** T08/T09: dates against capture zone, recurrence, snooze, completion, reboot reconcile, no duplicates. */
@RunWith(RobolectricTestRunner::class)
class TaskRepositoryTest {
    private val zone = "Asia/Kuala_Lumpur"
    private lateinit var db: Voi2TxDatabase
    private lateinit var knowledge: KnowledgeRepository
    private lateinit var tasks: TaskRepository
    private val scheduler = FakeScheduler()
    private var now = LocalDateTime.parse("2026-12-16T08:00").toEpochMillis(zone)

    private fun local(s: String) = LocalDateTime.parse(s)
    private fun at(s: String) = local(s).toEpochMillis(zone)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, Voi2TxDatabase::class.java).allowMainThreadQueries().build()
        knowledge = KnowledgeRepository(db, clock = { now })
        tasks = TaskRepository(db, knowledge, scheduler, clock = { now }, zone = { zone })
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun taskWithTimedDueAndReminderSchedulesOneAlarm() = runBlocking {
        val id = tasks.createTask("Pay rent", due = Due(LocalDate.parse("2026-12-20"), LocalTime.parse("09:00")), reminderTimes = listOf(local("2026-12-20T08:00")))
        val task = tasks.observeTask(id).first()!!
        assertEquals(at("2026-12-20T09:00"), task.dueAt)
        assertEquals(at("2026-12-20T08:00"), task.nextReminderAt)
        assertEquals(1, scheduler.alarms.size)
        assertEquals(at("2026-12-20T08:00"), scheduler.alarms.values.single().second)
    }

    @Test
    fun allDayTaskHasNoTime() = runBlocking {
        val id = tasks.createTask("Renew road tax", due = Due(LocalDate.parse("2026-12-31")))
        val task = tasks.observeTask(id).first()!!
        assertNull(task.due!!.time)
        assertEquals(at("2026-12-31T00:00"), task.dueAt)
    }

    @Test(expected = ReminderInPastException::class)
    fun reminderInThePastIsRefused() = runBlocking {
        tasks.addReminder(null, "Too late", local("2026-12-16T07:59"))
        Unit
    }

    @Test
    fun completingTaskSwitchesOffItsRemindersAndUndoBringsThemBack() = runBlocking {
        val id = tasks.createTask("Call plumber", reminderTimes = listOf(local("2026-12-17T10:00")))
        tasks.completeTask(id)
        assertEquals(TaskStatus.DONE, tasks.observeTask(id).first()!!.status)
        assertTrue(scheduler.alarms.isEmpty())
        assertTrue(knowledge.undo(knowledge.lastActivityId!!))
        assertEquals(TaskStatus.OPEN, tasks.observeTask(id).first()!!.status)
        assertEquals(1, scheduler.alarms.size)
    }

    @Test
    fun completingRepeatingTaskMovesItToNextOccurrenceWithoutCopies() = runBlocking {
        val weekly = RecurrenceRule(RecurrenceRule.Frequency.WEEKLY)
        val id = tasks.createTask(
            "Take out recycling",
            due = Due(LocalDate.parse("2026-12-17"), LocalTime.parse("19:00")),
            recurrence = weekly,
        )
        val reminder = tasks.addReminder(id, "", local("2026-12-17T18:30"), weekly)
        tasks.completeTask(id)
        val task = tasks.observeTask(id).first()!!
        assertEquals(TaskStatus.OPEN, task.status)
        assertEquals(LocalDate.parse("2026-12-24"), task.due!!.date)
        assertEquals(1, tasks.observeTasks().first().size)
        // The reminder for the finished occurrence moved on to the next one.
        assertEquals(at("2026-12-24T18:30"), scheduler.alarms.getValue(reminder).second)
    }

    @Test
    fun staleAlarmIsIgnoredSoNothingShowsTwice() = runBlocking {
        val id = tasks.addReminder(null, "Stretch", local("2026-12-16T09:00"))
        val (version, _) = scheduler.alarms.getValue(id)
        now = at("2026-12-16T09:00")
        assertNotNull(tasks.onAlarm(id, version))
        // The same alarm delivered again (retry, duplicate broadcast) shows nothing.
        assertNull(tasks.onAlarm(id, version))
    }

    @Test
    fun repeatingReminderReschedulesItselfAfterFiring() = runBlocking {
        val id = tasks.addReminder(null, "Vitamins", local("2026-12-16T09:00"), RecurrenceRule(RecurrenceRule.Frequency.DAILY))
        now = at("2026-12-16T09:00")
        val fired = tasks.onAlarm(id, scheduler.alarms.getValue(id).first)
        assertEquals("Vitamins", fired?.title)
        assertEquals(at("2026-12-17T09:00"), scheduler.alarms.getValue(id).second)
    }

    @Test
    fun snoozingOneOffMovesItAndSnoozingRepeatingAddsAOneOffCopy() = runBlocking {
        val once = tasks.addReminder(null, "Once", local("2026-12-16T09:00"))
        now = at("2026-12-16T09:00")
        tasks.onAlarm(once, scheduler.alarms.getValue(once).first)
        tasks.snooze(once, 10)
        assertEquals(now + 600_000, scheduler.alarms.getValue(once).second)

        val daily = tasks.addReminder(null, "Daily", local("2026-12-16T09:30"), RecurrenceRule(RecurrenceRule.Frequency.DAILY))
        now = at("2026-12-16T09:30")
        tasks.onAlarm(daily, scheduler.alarms.getValue(daily).first)
        val copy = tasks.snooze(daily, 15)
        assertTrue(copy != daily)
        assertEquals(at("2026-12-17T09:30"), scheduler.alarms.getValue(daily).second)
        assertEquals(now + 900_000, scheduler.alarms.getValue(copy).second)
    }

    @Test
    fun rebootReconcileReschedulesFutureAndSummarisesMissed() = runBlocking {
        val future = tasks.addReminder(null, "Later", local("2026-12-18T09:00"))
        val oneOff = tasks.addReminder(null, "Missed once", local("2026-12-16T09:00"))
        val daily = tasks.addReminder(null, "Daily", local("2026-12-16T10:00"), RecurrenceRule(RecurrenceRule.Frequency.DAILY))
        scheduler.alarms.clear() // a reboot wipes every alarm
        now = at("2026-12-17T12:00") // phone was off through both
        assertEquals(2, tasks.reconcile())
        assertEquals(at("2026-12-18T09:00"), scheduler.alarms.getValue(future).second)
        assertTrue(oneOff !in scheduler.alarms)
        assertEquals(at("2026-12-18T10:00"), scheduler.alarms.getValue(daily).second)
        assertEquals(ReminderState.MISSED, tasks.observeStandaloneReminders().first().first { it.id == oneOff }.state)
        // Running it again changes nothing and adds no duplicates.
        assertEquals(0, tasks.reconcile())
        assertEquals(2, scheduler.alarms.size)
    }

    @Test
    fun deletingTaskCancelsRemindersAndSubtasksAreCounted() = runBlocking {
        val parent = tasks.createTask("Move house", reminderTimes = listOf(local("2026-12-20T09:00")))
        val child = tasks.createTask("Book movers", parentTaskId = parent)
        tasks.completeTask(child)
        val p = tasks.observeTask(parent).first()!!
        assertEquals(1, p.subtaskCount)
        assertEquals(1, p.subtasksDone)
        tasks.deleteTask(parent)
        assertTrue(scheduler.alarms.isEmpty())
        assertTrue(tasks.observeTasks().first().none { it.id == parent })
        assertTrue(knowledge.undo(knowledge.lastActivityId!!))
        assertEquals(1, scheduler.alarms.size)
    }

    @Test
    fun editingTaskCanBeUndone() = runBlocking {
        val id = tasks.createTask("Draft", priority = 1)
        tasks.updateTask(id, "Final", "notes", 3, Due(LocalDate.parse("2026-12-30")), null)
        assertEquals(3, tasks.observeTask(id).first()!!.priority)
        assertTrue(knowledge.undo(knowledge.lastActivityId!!))
        val t = tasks.observeTask(id).first()!!
        assertEquals("Draft", t.title)
        assertEquals(1, t.priority)
        assertNull(t.due)
    }

    @Test
    fun alarmForDeletedTaskIsDropped() = runBlocking {
        val id = tasks.createTask("Gone", reminderTimes = listOf(local("2026-12-16T09:00")))
        val reminderId = scheduler.alarms.keys.single()
        val version = scheduler.alarms.getValue(reminderId).first
        // Simulate an alarm already handed to the system before the delete cancelled it.
        db.knowledgeDao().entry(id)!!.let { db.knowledgeDao().updateEntry(it.copy(deletedAt = now, state = "DELETED")) }
        now = at("2026-12-16T09:00")
        assertNull(tasks.onAlarm(reminderId, version))
    }

    @Test
    fun typedCaptureInATopicIsFiledAsATaskOnce() = runBlocking {
        val topic = knowledge.createTopic("House")
        val storage = StorageRoots(java.nio.file.Files.createTempDirectory("t").toFile()).also { it.ensureCreated() }
        val captures = CaptureRepository(db.captureDao(), storage, clock = { now }, zone = { zone }, onSaved = { id, _ -> tasks.fileCaptureAsTask(id) })
        val captureId = captures.saveText("Fix the gate\nHinge is loose", topicId = topic, fileAs = com.jyhklam.voi2tx.domain.EntryType.TASK)
        val first = tasks.fileCaptureAsTask(captureId)
        val all = tasks.observeTasks().first()
        assertEquals(1, all.size)
        assertEquals(first, all.single().id)
        assertEquals("Fix the gate", all.single().title)
        assertEquals(1, knowledge.observeEntriesForTopic(topic).first().size)
    }
}
