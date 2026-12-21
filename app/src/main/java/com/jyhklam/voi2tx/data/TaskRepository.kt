package com.jyhklam.voi2tx.data

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.db.RecurrenceEntity
import com.jyhklam.voi2tx.data.db.ReminderEntity
import com.jyhklam.voi2tx.data.db.TaskEntity
import com.jyhklam.voi2tx.data.db.TaskRow
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.Due
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.RecurrenceRule
import com.jyhklam.voi2tx.domain.Reminder
import com.jyhklam.voi2tx.domain.ReminderState
import com.jyhklam.voi2tx.domain.TaskItem
import com.jyhklam.voi2tx.domain.TaskStatus
import com.jyhklam.voi2tx.domain.toEpochMillis
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** Sets and cancels the platform alarms for reminders. Faked in tests. */
interface ReminderScheduler {
    fun schedule(reminderId: String, version: Int, atMillis: Long)
    fun cancel(reminderId: String)
}

class ReminderInPastException : IllegalArgumentException("That time has already passed")

/** What to show when a reminder goes off. */
data class FiredReminder(val reminderId: String, val entryId: String?, val title: String, val isTask: Boolean)

/**
 * Tasks, reminders and recurrence (phase 6, R09). Alarms are native and independent of AI or
 * internet. Every reminder has a stable ID and a version, so retries, reboots and edits never
 * produce duplicate notifications (T08, T09).
 */
class TaskRepository(
    private val db: Voi2TxDatabase,
    private val knowledge: KnowledgeRepository,
    private val scheduler: ReminderScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> String = { ZoneId.systemDefault().id },
) {
    private val dao = db.taskDao()
    private val kdao = db.knowledgeDao()

    init {
        knowledge.registerUndo("restoreTask") { restoreTask(it) }
        knowledge.registerUndo("restoreReminder") { restoreReminder(it.getJSONObject("reminder")) }
    }

    // ---------- Reading ----------

    fun observeTasks(): Flow<List<TaskItem>> = dao.observeTasks().map { rows -> rows.map { it.toItem() } }
    fun observeTask(id: String): Flow<TaskItem?> = dao.observeTask(id).map { it?.toItem() }
    fun observeSubtasks(id: String): Flow<List<TaskItem>> = dao.observeSubtasks(id).map { rows -> rows.map { it.toItem() } }
    fun observeReminders(entryId: String): Flow<List<Reminder>> = dao.observeRemindersFor(entryId).map { l -> l.map { it.toReminder() } }
    fun observeStandaloneReminders(): Flow<List<Reminder>> = dao.observeStandaloneReminders().map { l -> l.map { it.toReminder() } }
    fun observeUpcomingReminders(limit: Int = 20): Flow<List<Reminder>> = dao.observeUpcomingReminders(limit).map { l -> l.map { it.toReminder() } }

    // ---------- Tasks ----------

    suspend fun createTask(
        title: String,
        notes: String = "",
        topicIds: List<String> = emptyList(),
        priority: Int = 0,
        due: Due? = null,
        recurrence: RecurrenceRule? = null,
        reminderTimes: List<LocalDateTime> = emptyList(),
        parentTaskId: String? = null,
        captureId: String? = null,
        extractionKey: String? = null,
        origin: com.jyhklam.voi2tx.domain.AssociationOrigin = com.jyhklam.voi2tx.domain.AssociationOrigin.MANUAL,
        /** Someone else's to-do from a meeting: shown "For <name>" (v1.2). */
        forName: String? = null,
    ): String = db.withTransaction {
        if (extractionKey != null) kdao.entryByExtractionKey(extractionKey)?.let { return@withTransaction it.id }
        require(title.isNotBlank() || notes.isNotBlank()) { "A task needs a title" }
        require(priority in 0..3) { "Priority out of range" }
        require(recurrence == null || due != null) { "A repeating task needs a due date" }
        if (parentTaskId != null) requireNotNull(dao.task(parentTaskId)) { "Parent task not found" }
        val z = zone()
        val now = clock()
        val reminders = reminderTimes.distinct()
        reminders.forEach { requireFuture(it, z) }
        val id = knowledge.createEntry(
            EntryType.TASK, notes, topicIds, title = title, captureId = captureId, recordActivity = false, extractionKey = extractionKey,
            origin = origin,
        )
        val recurrenceId = recurrence?.let { newRecurrence(it, dueAnchor(due!!), z) }
        dao.insertTask(
            TaskEntity(
                entryId = id, status = TaskStatus.OPEN.name, priority = priority,
                dueLocalDate = due?.date?.toString(), dueLocalTime = due?.time?.toString(), zone = z, dueAt = due?.let { dueMillis(it, z) },
                completedAt = null, parentTaskId = parentTaskId, recurrenceId = recurrenceId, revision = 1, updatedAt = now,
                forName = forName?.trim()?.takeIf { it.isNotEmpty() },
            ),
        )
        reminders.forEach { insertReminder(id, "", it, z, recurrence) }
        knowledge.record("Added task \"${title.trim()}\"", listOf(id), JSONObject().put("op", "restoreTask").put("snapshot", snapshot(id, deleted = true)))
        id
    }

    /** Edits title, notes, priority, due date and repeat rule. The old values stay in history and can be restored. */
    suspend fun updateTask(id: String, title: String, notes: String, priority: Int, due: Due?, recurrence: RecurrenceRule?) = db.withTransaction {
        require(title.isNotBlank() || notes.isNotBlank()) { "A task needs a title" }
        require(recurrence == null || due != null) { "A repeating task needs a due date" }
        val task = dao.task(id) ?: error("Task not found")
        val entry = kdao.entry(id) ?: error("Task not found")
        val before = snapshot(id, deleted = false)
        val now = clock()
        val z = task.zone
        val recurrenceId = when {
            recurrence == null -> null
            task.recurrenceId != null -> task.recurrenceId.also {
                dao.updateRecurrence(dao.recurrence(it)!!.copy(rule = recurrence.format(), anchorLocal = dueAnchor(due!!).toString()))
            }
            else -> newRecurrence(recurrence, dueAnchor(due!!), z)
        }
        kdao.updateEntry(entry.copy(title = title.trim().take(KnowledgeRepository.MAX_TITLE), body = notes.trim(), revision = entry.revision + 1, updatedAt = now))
        dao.updateTask(
            task.copy(
                priority = priority, dueLocalDate = due?.date?.toString(), dueLocalTime = due?.time?.toString(),
                dueAt = due?.let { dueMillis(it, z) }, recurrenceId = recurrenceId, revision = task.revision + 1, updatedAt = now,
            ),
        )
        knowledge.revision("entry", id, entry.revision, JSONObject().put("task", before), "Edited task", now)
        knowledge.record("Edited task", listOf(id), JSONObject().put("op", "restoreTask").put("snapshot", before))
    }

    /**
     * Completes a task. A repeating task moves to its next occurrence instead (one row, never
     * duplicated), and its reminders move with it.
     */
    suspend fun completeTask(id: String) = db.withTransaction {
        val task = dao.task(id) ?: error("Task not found")
        if (task.status != TaskStatus.OPEN.name) return@withTransaction
        val before = snapshot(id, deleted = false)
        val now = clock()
        val recurrence = task.recurrenceId?.let { dao.recurrence(it) }
        val oldDue = currentDueLocal(task)
        if (recurrence != null && oldDue != null) {
            val rule = RecurrenceRule.parse(recurrence.rule)
            val next = rule.next(LocalDateTime.parse(recurrence.anchorLocal), oldDue, recurrence.endLocalDate?.let(LocalDate::parse))
            if (next != null) {
                dao.updateTask(
                    task.copy(
                        dueLocalDate = next.toLocalDate().toString(),
                        dueLocalTime = task.dueLocalTime?.let { next.toLocalTime().toString() },
                        dueAt = dueMillis(Due(next.toLocalDate(), task.dueLocalTime?.let { next.toLocalTime() }), task.zone),
                        revision = task.revision + 1, updatedAt = now,
                    ),
                )
                // Reminders for the occurrence just completed must not fire any more.
                dao.remindersFor(id).filter { it.state in LIVE && it.recurrenceId != null }.forEach { r ->
                    val rr = dao.recurrence(r.recurrenceId!!)!!
                    val occurrence = LocalDateTime.parse(r.occurrenceLocal)
                    if (!occurrence.isAfter(oldDue)) advance(r, rr, after = maxOf(oldDue, occurrence))
                }
                knowledge.record("Completed one occurrence", listOf(id), JSONObject().put("op", "restoreTask").put("snapshot", before))
                return@withTransaction
            }
        }
        dao.updateTask(task.copy(status = TaskStatus.DONE.name, completedAt = now, revision = task.revision + 1, updatedAt = now))
        dao.remindersFor(id).filter { it.state in LIVE }.forEach { r ->
            dao.updateReminder(r.copy(state = ReminderState.DONE.name, version = r.version + 1, updatedAt = now))
            scheduler.cancel(r.id)
        }
        knowledge.record("Completed task", listOf(id), JSONObject().put("op", "restoreTask").put("snapshot", before))
    }

    suspend fun reopenTask(id: String) = db.withTransaction {
        val task = dao.task(id) ?: error("Task not found")
        if (task.status == TaskStatus.OPEN.name) return@withTransaction
        val before = snapshot(id, deleted = false)
        dao.updateTask(task.copy(status = TaskStatus.OPEN.name, completedAt = null, revision = task.revision + 1, updatedAt = clock()))
        knowledge.record("Reopened task", listOf(id), JSONObject().put("op", "restoreTask").put("snapshot", before))
    }

    /** Deletes a task (a recoverable tombstone) and switches off its reminders. */
    suspend fun deleteTask(id: String) = db.withTransaction {
        val entry = kdao.entry(id) ?: error("Task not found")
        if (entry.deletedAt != null) return@withTransaction
        val before = snapshot(id, deleted = false)
        val now = clock()
        kdao.updateEntry(entry.copy(state = "DELETED", deletedAt = now, revision = entry.revision + 1, updatedAt = now))
        dao.remindersFor(id).filter { it.state in LIVE }.forEach { r ->
            dao.updateReminder(r.copy(state = ReminderState.CANCELED.name, version = r.version + 1, updatedAt = now))
            scheduler.cancel(r.id)
        }
        knowledge.record("Deleted task", listOf(id), JSONObject().put("op", "restoreTask").put("snapshot", before))
    }

    // ---------- Reminders ----------

    /** Adds a reminder for an entry, or a standalone one when [entryId] is null. Times must be in the future. */
    suspend fun addReminder(entryId: String?, label: String, at: LocalDateTime, recurrence: RecurrenceRule? = null): String = db.withTransaction {
        require(entryId != null || label.isNotBlank()) { "A reminder needs some text" }
        val z = entryId?.let { dao.task(it)?.zone } ?: zone()
        requireFuture(at, z)
        val id = insertReminder(entryId, label.trim(), at, z, recurrence)
        knowledge.record(
            "Added reminder",
            listOfNotNull(id, entryId),
            JSONObject().put("op", "restoreReminder").put("reminder", reminderJson(dao.reminder(id)!!, state = ReminderState.CANCELED.name)),
        )
        id
    }

    suspend fun cancelReminder(id: String) = db.withTransaction {
        val r = dao.reminder(id) ?: return@withTransaction
        if (r.state !in LIVE && r.state != ReminderState.FIRED.name && r.state != ReminderState.MISSED.name) return@withTransaction
        dao.updateReminder(r.copy(state = ReminderState.CANCELED.name, version = r.version + 1, updatedAt = clock()))
        scheduler.cancel(id)
        knowledge.record("Removed reminder", listOfNotNull(id, r.entryId), JSONObject().put("op", "restoreReminder").put("reminder", reminderJson(r)))
    }

    /**
     * Snoozes an occurrence (an explicit override, Architecture §5). For a repeating reminder the
     * series keeps its schedule and a one-off copy is added for the snoozed occurrence.
     */
    suspend fun snooze(id: String, minutes: Int): String = db.withTransaction {
        require(minutes in 1..(7 * 24 * 60)) { "Snooze out of range" }
        val r = dao.reminder(id) ?: error("Reminder not found")
        val at = clock() + minutes * 60_000L
        if (r.recurrenceId != null) {
            val local = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.of(r.zone)).withNano(0)
            insertReminder(r.entryId, r.label, local, r.zone, null, state = ReminderState.SNOOZED, scheduledAt = at)
        } else {
            val updated = r.copy(state = ReminderState.SNOOZED.name, scheduledAt = at, version = r.version + 1, updatedAt = clock())
            dao.updateReminder(updated)
            scheduler.schedule(id, updated.version, at)
            id
        }
    }

    /** Done or dismissed from the notification. A repeating reminder simply carries on. */
    suspend fun acknowledge(id: String, done: Boolean) = db.withTransaction {
        val r = dao.reminder(id) ?: return@withTransaction
        if (r.recurrenceId != null) return@withTransaction
        if (r.state in setOf(ReminderState.FIRED.name, ReminderState.MISSED.name, ReminderState.SCHEDULED.name, ReminderState.SNOOZED.name)) {
            dao.updateReminder(r.copy(state = (if (done) ReminderState.DONE else ReminderState.DISMISSED).name, version = r.version + 1, updatedAt = clock()))
            scheduler.cancel(id)
        }
    }

    /**
     * Called when an alarm goes off. Returns what to show, or null when the alarm is stale
     * (edited, snoozed, completed or deleted since it was set), so nothing is shown twice.
     */
    suspend fun onAlarm(id: String, version: Int): FiredReminder? = db.withTransaction {
        val r = dao.reminder(id) ?: return@withTransaction null
        if (r.version != version || r.state !in LIVE) return@withTransaction null
        val entry = r.entryId?.let { kdao.entry(it) }
        val task = r.entryId?.let { dao.task(it) }
        if (entry?.deletedAt != null || task?.status == TaskStatus.DONE.name || task?.status == TaskStatus.CANCELED.name) {
            dao.updateReminder(r.copy(state = ReminderState.CANCELED.name, version = r.version + 1, updatedAt = clock()))
            return@withTransaction null
        }
        val recurrence = r.recurrenceId?.let { dao.recurrence(it) }
        if (recurrence != null && r.state == ReminderState.SCHEDULED.name) {
            advance(r, recurrence, after = maxOf(LocalDateTime.parse(r.occurrenceLocal), nowLocal(r.zone)))
        } else {
            dao.updateReminder(r.copy(state = ReminderState.FIRED.name, version = r.version + 1, updatedAt = clock()))
        }
        val title = when {
            entry == null -> r.label
            entry.title.isNotBlank() -> entry.title
            else -> entry.body.take(120)
        }
        FiredReminder(r.id, r.entryId, title.ifBlank { r.label }, isTask = task != null)
    }

    /**
     * Re-sets every pending alarm (after reboot, app update, time or zone change, or permission
     * change). Alarms missed while the phone was off are not replayed one by one: one-off
     * reminders become MISSED, repeating ones jump to their next future occurrence.
     * Returns how many were missed, for a single summary notification.
     */
    suspend fun reconcile(): Int = db.withTransaction {
        val now = clock()
        var missed = 0
        dao.pendingReminders().forEach { r ->
            val recurrence = r.recurrenceId?.let { dao.recurrence(it) }
            val target = if (r.state == ReminderState.SNOOZED.name) r.scheduledAt else LocalDateTime.parse(r.occurrenceLocal).toEpochMillis(r.zone)
            when {
                target > now - GRACE_MS -> {
                    if (target != r.scheduledAt) dao.updateReminder(r.copy(scheduledAt = target, updatedAt = now))
                    scheduler.schedule(r.id, r.version, maxOf(target, now))
                }
                recurrence != null && r.state == ReminderState.SCHEDULED.name -> {
                    missed++
                    advance(r, recurrence, after = nowLocal(r.zone))
                }
                else -> {
                    missed++
                    dao.updateReminder(r.copy(state = ReminderState.MISSED.name, version = r.version + 1, updatedAt = now))
                }
            }
        }
        missed
    }

    /**
     * Files a typed capture made inside a topic or task as a new task (a subtask when typed on a
     * task). Idempotent per capture.
     */
    suspend fun fileCaptureAsTask(captureId: String): String? {
        val capture = db.captureDao().capture(captureId) ?: return null
        val text = capture.sourceText.orEmpty().trim()
        val parent = capture.selectedEntryId?.takeIf { dao.task(it) != null }
        val topics = when {
            capture.selectedEntryId != null -> kdao.linksForEntry(capture.selectedEntryId).map { it.topicId }
            capture.selectedTopicId != null -> listOf(capture.selectedTopicId)
            else -> emptyList()
        }
        val title = text.lineSequence().first().take(KnowledgeRepository.MAX_TITLE)
        val notes = if (text.length > title.length) text else ""
        return createTask(title.ifBlank { "Task" }, notes, topics, parentTaskId = parent, captureId = captureId, extractionKey = "context:$captureId")
    }

    suspend fun reminderEntry(reminderId: String): String? = dao.reminder(reminderId)?.entryId

    suspend fun isOpenTask(entryId: String): Boolean = dao.task(entryId)?.status == TaskStatus.OPEN.name

    // ---------- Internals ----------

    private suspend fun insertReminder(
        entryId: String?,
        label: String,
        at: LocalDateTime,
        z: String,
        recurrence: RecurrenceRule?,
        state: ReminderState = ReminderState.SCHEDULED,
        scheduledAt: Long = at.toEpochMillis(z),
    ): String {
        val id = UUID.randomUUID().toString()
        val now = clock()
        val recurrenceId = recurrence?.let { newRecurrence(it, at, z) }
        dao.insertReminder(ReminderEntity(id, entryId, label, at.toString(), z, scheduledAt, recurrenceId, state.name, 1, now, now))
        scheduler.schedule(id, 1, scheduledAt)
        return id
    }

    /** Moves a repeating reminder to its next occurrence after [after], or ends it when the series is over. */
    private suspend fun advance(r: ReminderEntity, recurrence: RecurrenceEntity, after: LocalDateTime) {
        val rule = RecurrenceRule.parse(recurrence.rule)
        val next = rule.next(LocalDateTime.parse(recurrence.anchorLocal), after, recurrence.endLocalDate?.let(LocalDate::parse))
        val now = clock()
        if (next == null) {
            dao.updateReminder(r.copy(state = ReminderState.DONE.name, version = r.version + 1, updatedAt = now))
            scheduler.cancel(r.id)
        } else {
            val updated = r.copy(
                occurrenceLocal = next.toString(), scheduledAt = next.toEpochMillis(r.zone), state = ReminderState.SCHEDULED.name,
                version = r.version + 1, updatedAt = now,
            )
            dao.updateReminder(updated)
            scheduler.schedule(r.id, updated.version, updated.scheduledAt)
        }
    }

    private suspend fun newRecurrence(rule: RecurrenceRule, anchor: LocalDateTime, z: String): String {
        val id = UUID.randomUUID().toString()
        dao.insertRecurrence(RecurrenceEntity(id, rule.format(), anchor.toString(), z, null))
        return id
    }

    private fun requireFuture(at: LocalDateTime, z: String) {
        if (at.toEpochMillis(z) <= clock() + 30_000) throw ReminderInPastException()
    }

    private fun nowLocal(z: String): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(clock()), ZoneId.of(z))

    private fun dueAnchor(due: Due): LocalDateTime = due.date.atTime(due.time ?: LocalTime.MIDNIGHT)

    private fun dueMillis(due: Due, z: String): Long = dueAnchor(due).toEpochMillis(z)

    private fun currentDueLocal(task: TaskEntity): LocalDateTime? =
        task.dueLocalDate?.let { LocalDate.parse(it).atTime(task.dueLocalTime?.let(LocalTime::parse) ?: LocalTime.MIDNIGHT) }

    /** Everything needed to put a task and its reminders back exactly as they were. */
    private suspend fun snapshot(id: String, deleted: Boolean): JSONObject {
        val task = dao.task(id)
        val entry = kdao.entry(id)!!
        val reminders = JSONArray()
        dao.remindersFor(id).forEach { reminders.put(reminderJson(it, state = if (deleted) ReminderState.CANCELED.name else it.state)) }
        return JSONObject()
            .put("id", id)
            .put("title", entry.title).put("body", entry.body)
            .put("deleted", deleted || entry.deletedAt != null)
            .put("task", task?.let { taskJson(it) } ?: JSONObject.NULL)
            .put("recurrence", task?.recurrenceId?.let { dao.recurrence(it) }?.let { JSONObject().put("id", it.id).put("rule", it.rule).put("anchor", it.anchorLocal) } ?: JSONObject.NULL)
            .put("reminders", reminders)
    }

    private suspend fun restoreTask(cmd: JSONObject) {
        val s = cmd.getJSONObject("snapshot")
        val id = s.getString("id")
        val now = clock()
        kdao.entry(id)?.let { e ->
            kdao.updateEntry(
                e.copy(
                    title = s.getString("title"), body = s.getString("body"),
                    state = if (s.getBoolean("deleted")) "DELETED" else "ACTIVE",
                    deletedAt = if (s.getBoolean("deleted")) (e.deletedAt ?: now) else null,
                    revision = e.revision + 1, updatedAt = now,
                ),
            )
        }
        if (!s.isNull("recurrence")) {
            val rj = s.getJSONObject("recurrence")
            dao.recurrence(rj.getString("id"))?.let { dao.updateRecurrence(it.copy(rule = rj.getString("rule"), anchorLocal = rj.getString("anchor"))) }
        }
        if (!s.isNull("task")) {
            val t = s.getJSONObject("task")
            dao.task(id)?.let { current ->
                dao.updateTask(
                    current.copy(
                        status = t.getString("status"), priority = t.getInt("priority"),
                        dueLocalDate = t.optStr("dueLocalDate"), dueLocalTime = t.optStr("dueLocalTime"),
                        dueAt = if (t.isNull("dueAt")) null else t.getLong("dueAt"),
                        completedAt = if (t.isNull("completedAt")) null else t.getLong("completedAt"),
                        recurrenceId = t.optStr("recurrenceId"), revision = current.revision + 1, updatedAt = now,
                    ),
                )
            }
        }
        val reminders = s.getJSONArray("reminders")
        for (i in 0 until reminders.length()) restoreReminder(reminders.getJSONObject(i))
    }

    private suspend fun restoreReminder(j: JSONObject) {
        val r = dao.reminder(j.getString("id")) ?: return
        val restored = r.copy(
            state = j.getString("state"), occurrenceLocal = j.getString("occurrenceLocal"), scheduledAt = j.getLong("scheduledAt"),
            version = r.version + 1, updatedAt = clock(),
        )
        dao.updateReminder(restored)
        if (restored.state in LIVE && restored.scheduledAt > clock()) {
            scheduler.schedule(restored.id, restored.version, restored.scheduledAt)
        } else {
            if (restored.state in LIVE) dao.updateReminder(restored.copy(state = ReminderState.MISSED.name))
            scheduler.cancel(restored.id)
        }
    }

    private fun taskJson(t: TaskEntity) = JSONObject()
        .put("status", t.status).put("priority", t.priority)
        .put("dueLocalDate", t.dueLocalDate ?: JSONObject.NULL).put("dueLocalTime", t.dueLocalTime ?: JSONObject.NULL)
        .put("dueAt", t.dueAt ?: JSONObject.NULL).put("completedAt", t.completedAt ?: JSONObject.NULL)
        .put("recurrenceId", t.recurrenceId ?: JSONObject.NULL)

    private fun reminderJson(r: ReminderEntity, state: String = r.state) = JSONObject()
        .put("id", r.id).put("state", state).put("occurrenceLocal", r.occurrenceLocal).put("scheduledAt", r.scheduledAt)

    private fun JSONObject.optStr(key: String): String? = if (isNull(key)) null else getString(key)

    private suspend fun ReminderEntity.toReminder() = Reminder(
        id = id, entryId = entryId, label = label, occurrenceLocal = occurrenceLocal, zone = zone, scheduledAt = scheduledAt,
        recurrence = recurrenceId?.let { dao.recurrence(it) }?.let { RecurrenceRule.parse(it.rule) }, state = ReminderState.valueOf(state),
    )

    private fun TaskRow.toItem() = TaskItem(
        id = entryId, title = title, notes = body, status = TaskStatus.valueOf(status), priority = priority,
        due = dueLocalDate?.let { Due(LocalDate.parse(it), dueLocalTime?.let(LocalTime::parse)) }, zone = zone, dueAt = dueAt,
        completedAt = completedAt, parentTaskId = parentTaskId, recurrence = recurrenceRule?.let { RecurrenceRule.parse(it) },
        topicTitles = topicTitles?.split('|').orEmpty(), topicIds = topicIds?.split('|').orEmpty(),
        subtaskCount = subtaskCount, subtasksDone = subtasksDone, nextReminderAt = nextReminderAt, forName = forName,
    )

    companion object {
        private val LIVE = setOf(ReminderState.SCHEDULED.name, ReminderState.SNOOZED.name)
        private const val GRACE_MS = 60_000L
    }
}
