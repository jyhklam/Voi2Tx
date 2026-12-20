package com.jyhklam.voi2tx.data

import androidx.room.withTransaction
import com.jyhklam.voi2tx.ai.SpokenDue
import com.jyhklam.voi2tx.ai.SummaryCodec
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.Due
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.SectionKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Sends a summary's to-dos to Tasks, only when the person taps. The tasks are ordinary tasks, not
 * items linked to the meeting; each to-do remembers its task so it is never added twice.
 */
class SummaryTasks(
    private val db: Voi2TxDatabase,
    private val tasks: TaskRepository,
    private val zone: () -> String = { ZoneId.systemDefault().id },
) {
    private val dao = db.summaryDao()

    /** Adds the to-do at [index] (unless its task still exists) and returns its task's id. */
    suspend fun add(captureId: String, index: Int): String = db.withTransaction {
        val row = dao.get(captureId) ?: error("No summary")
        val summary = SummaryCodec.decode(row.summaryJson ?: error("No summary"))
        val todos = summary.items(SectionKind.TODOS)
        val todo = todos.getOrNull(index) ?: error("No such to-do")
        todo.taskId?.takeIf { exists(it) }?.let { return@withTransaction it }

        val meeting = db.meetingDao().get(captureId)
        val capture = db.captureDao().capture(captureId)
        val z = ZoneId.of(capture?.zone ?: zone())
        val date = Instant.ofEpochMilli(capture?.capturedAt ?: meeting?.createdAt ?: 0L).atZone(z).toLocalDate()
        val dueDate = todo.due?.let { SpokenDue.parse(it, date) }
        val notes = buildList {
            add("From meeting: ${meeting?.title.orEmpty()}, ${DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).format(date)}")
            todo.owner?.let { add("Owner: $it") }
            if (todo.due != null && dueDate == null) add("Due: ${todo.due}")
        }.joinToString("\n")
        val id = tasks.createTask(title = todo.text, notes = notes, due = dueDate?.let { Due(it) })
        val updated = todos.toMutableList().also { it[index] = todo.copy(taskId = id) }
        // Remembering the task is not an edit by the person.
        dao.upsert(row.copy(summaryJson = SummaryCodec.encode(summary.copy(sections = summary.sections + (SectionKind.TODOS to updated)))))
        id
    }

    /** Adds every to-do not already in Tasks; returns how many were added. */
    suspend fun addAll(captureId: String): Int {
        val summary = dao.get(captureId)?.summaryJson?.let(SummaryCodec::decode) ?: return 0
        val already = inTasks(summary)
        val todo = summary.items(SectionKind.TODOS).indices.filter { it !in already }
        todo.forEach { add(captureId, it) }
        return todo.size
    }

    /** Indexes of to-dos whose task still exists (open or done, not deleted). */
    suspend fun inTasks(summary: MeetingSummary): Set<Int> =
        summary.items(SectionKind.TODOS).withIndex().filter { (_, t) -> t.taskId != null && exists(t.taskId) }.map { it.index }.toSet()

    private suspend fun exists(taskId: String): Boolean {
        val entry = db.knowledgeDao().entry(taskId) ?: return false
        return entry.deletedAt == null && db.taskDao().task(taskId) != null
    }
}
