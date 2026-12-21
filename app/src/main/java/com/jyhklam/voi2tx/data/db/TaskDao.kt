package com.jyhklam.voi2tx.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class TaskRow(
    val entryId: String,
    val title: String,
    val body: String,
    val status: String,
    val priority: Int,
    val dueLocalDate: String?,
    val dueLocalTime: String?,
    val zone: String,
    val dueAt: Long?,
    val completedAt: Long?,
    val parentTaskId: String?,
    val recurrenceRule: String?,
    val topicTitles: String?,
    val topicIds: String?,
    val subtaskCount: Int,
    val subtasksDone: Int,
    val nextReminderAt: Long?,
    val forName: String? = null,
)

private const val TASK_ROW = """
    SELECT t.entryId, e.title, e.body, t.status, t.priority, t.dueLocalDate, t.dueLocalTime, t.zone, t.dueAt, t.completedAt,
        t.parentTaskId, r.rule AS recurrenceRule,
        (SELECT group_concat(tp.title, '|') FROM entry_topic et JOIN topic tp ON tp.id = et.topicId WHERE et.entryId = e.id AND tp.deletedAt IS NULL) AS topicTitles,
        (SELECT group_concat(et.topicId, '|') FROM entry_topic et WHERE et.entryId = e.id) AS topicIds,
        (SELECT COUNT(*) FROM task s JOIN entry se ON se.id = s.entryId WHERE s.parentTaskId = t.entryId AND se.deletedAt IS NULL AND s.status != 'CANCELED') AS subtaskCount,
        (SELECT COUNT(*) FROM task s JOIN entry se ON se.id = s.entryId WHERE s.parentTaskId = t.entryId AND se.deletedAt IS NULL AND s.status = 'DONE') AS subtasksDone,
        (SELECT MIN(m.scheduledAt) FROM reminder m WHERE m.entryId = t.entryId AND m.state IN ('SCHEDULED', 'SNOOZED')) AS nextReminderAt,
        t.forName
    FROM task t
    JOIN entry e ON e.id = t.entryId
    LEFT JOIN recurrence r ON r.id = t.recurrenceId
"""

@Dao
interface TaskDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertTask(task: TaskEntity)
    @Update suspend fun updateTask(task: TaskEntity)
    @Query("SELECT * FROM task WHERE entryId = :id") suspend fun task(id: String): TaskEntity?

    @Query("$TASK_ROW WHERE e.deletedAt IS NULL AND t.status != 'CANCELED' ORDER BY t.dueAt IS NULL, t.dueAt, t.priority DESC, e.createdAt DESC")
    fun observeTasks(): Flow<List<TaskRow>>

    @Query("$TASK_ROW WHERE t.entryId = :id") fun observeTask(id: String): Flow<TaskRow?>

    @Query("$TASK_ROW WHERE e.deletedAt IS NULL AND t.parentTaskId = :id AND t.status != 'CANCELED' ORDER BY t.status = 'DONE', e.createdAt")
    fun observeSubtasks(id: String): Flow<List<TaskRow>>

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertRecurrence(recurrence: RecurrenceEntity)
    @Update suspend fun updateRecurrence(recurrence: RecurrenceEntity)
    @Query("SELECT * FROM recurrence WHERE id = :id") suspend fun recurrence(id: String): RecurrenceEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertReminder(reminder: ReminderEntity)
    @Update suspend fun updateReminder(reminder: ReminderEntity)
    @Query("SELECT * FROM reminder WHERE id = :id") suspend fun reminder(id: String): ReminderEntity?
    @Query("SELECT * FROM reminder WHERE entryId = :entryId") suspend fun remindersFor(entryId: String): List<ReminderEntity>

    @Query("SELECT * FROM reminder WHERE entryId = :entryId AND state NOT IN ('CANCELED') ORDER BY scheduledAt")
    fun observeRemindersFor(entryId: String): Flow<List<ReminderEntity>>

    /** Reminders that should have an alarm set. */
    @Query("SELECT * FROM reminder WHERE state IN ('SCHEDULED', 'SNOOZED')") suspend fun pendingReminders(): List<ReminderEntity>

    @Query("SELECT * FROM reminder WHERE entryId IS NULL AND state NOT IN ('CANCELED', 'DONE', 'DISMISSED') ORDER BY scheduledAt")
    fun observeStandaloneReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminder WHERE state IN ('SCHEDULED', 'SNOOZED') ORDER BY scheduledAt LIMIT :limit")
    fun observeUpcomingReminders(limit: Int): Flow<List<ReminderEntity>>
}
