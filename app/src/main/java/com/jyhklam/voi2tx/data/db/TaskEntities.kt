package com.jyhklam.voi2tx.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Tasks and reminders (schema v4, Database and Storage spec §2; Architecture §5).
 * Dates are stored as local values plus an IANA zone, with a computed UTC instant for sorting
 * and scheduling, so "9:00 every Monday" stays 9:00 through daylight saving changes.
 */

@Entity(
    tableName = "recurrence",
)
data class RecurrenceEntity(
    @PrimaryKey val id: String,
    /** RRULE subset, see [com.jyhklam.voi2tx.domain.RecurrenceRule]. */
    val rule: String,
    /** First occurrence, local ISO date-time ("2026-12-20T09:00"). */
    val anchorLocal: String,
    val zone: String,
    /** Last allowed local date (inclusive), ISO; null for no end. */
    val endLocalDate: String?,
)

@Entity(
    tableName = "task",
    foreignKeys = [
        ForeignKey(entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["entryId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = TaskEntity::class, parentColumns = ["entryId"], childColumns = ["parentTaskId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = RecurrenceEntity::class, parentColumns = ["id"], childColumns = ["recurrenceId"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("parentTaskId"), Index("recurrenceId"), Index(value = ["status", "dueAt"])],
)
data class TaskEntity(
    @PrimaryKey val entryId: String,
    /** OPEN, DONE, CANCELED. */
    val status: String,
    /** 0 none, 1 low, 2 medium, 3 high. */
    val priority: Int,
    /** Local due date (ISO), null when unscheduled. */
    val dueLocalDate: String?,
    /** Local due time ("HH:mm"); null means all day. */
    val dueLocalTime: String?,
    val zone: String,
    /** UTC instant of the due date-time (start of day for all-day), for sorting. */
    val dueAt: Long?,
    val completedAt: Long?,
    val parentTaskId: String?,
    val recurrenceId: String?,
    val revision: Int,
    val updatedAt: Long,
    /** A meeting to-do someone else owns: shown as "For <name>" (null: the person's own). */
    val forName: String? = null,
)

@Entity(
    tableName = "reminder",
    foreignKeys = [
        ForeignKey(entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["entryId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = RecurrenceEntity::class, parentColumns = ["id"], childColumns = ["recurrenceId"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("entryId"), Index("recurrenceId"), Index(value = ["state", "scheduledAt"])],
)
data class ReminderEntity(
    @PrimaryKey val id: String,
    /** The task or entry this reminds about; null for a standalone reminder. */
    val entryId: String?,
    /** Text for a standalone reminder. */
    val label: String,
    /** The current occurrence, local ISO date-time in [zone]. */
    val occurrenceLocal: String,
    val zone: String,
    /** When the alarm should fire (UTC millis). Differs from the occurrence while snoozed. */
    val scheduledAt: Long,
    val recurrenceId: String?,
    /** SCHEDULED, SNOOZED, FIRED, DONE, DISMISSED, MISSED, CANCELED. */
    val state: String,
    /** Increases on every change, so a stale alarm from an older schedule is ignored. */
    val version: Int,
    val createdAt: Long,
    val updatedAt: Long,
)
