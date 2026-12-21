package com.jyhklam.voi2tx.domain

import java.time.LocalDate
import java.time.LocalTime

enum class TaskStatus { OPEN, DONE, CANCELED }

enum class ReminderState { SCHEDULED, SNOOZED, FIRED, DONE, DISMISSED, MISSED, CANCELED }

/** A due date, optionally with a time. All-day when [time] is null (Architecture §5). */
data class Due(val date: LocalDate, val time: LocalTime? = null)

data class TaskItem(
    val id: String,
    val title: String,
    val notes: String,
    val status: TaskStatus,
    /** 0 none, 1 low, 2 medium, 3 high. */
    val priority: Int,
    val due: Due?,
    val zone: String,
    val dueAt: Long?,
    val completedAt: Long?,
    val parentTaskId: String?,
    val recurrence: RecurrenceRule?,
    val topicTitles: List<String>,
    val topicIds: List<String>,
    val subtaskCount: Int,
    val subtasksDone: Int,
    val nextReminderAt: Long?,
    /** Someone else's to-do from a meeting (v1.2). */
    val forName: String? = null,
)

data class Reminder(
    val id: String,
    val entryId: String?,
    val label: String,
    val occurrenceLocal: String,
    val zone: String,
    val scheduledAt: Long,
    val recurrence: RecurrenceRule?,
    val state: ReminderState,
)
