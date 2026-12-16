package com.jyhklam.voi2tx.domain

import java.util.Locale

enum class TopicStatus { ACTIVE, PAUSED, COMPLETED, ARCHIVED, MERGED }

enum class PrivacyPolicy { FLEXIBLE, APPROVED_SERVER, PRIVATE }

/** Kinds of knowledge entry (R08). Tasks and reminders get their own fields in phase 6. */
enum class EntryType {
    NOTE, IDEA, DECISION, QUESTION, EVENT, PROGRESS, TASK, ACTION_ITEM, FOLLOW_UP, REMINDER;

    companion object {
        /** Types a person can pick by hand today. */
        val manual = listOf(NOTE, IDEA, DECISION, QUESTION, EVENT, PROGRESS)
    }
}

enum class AssociationOrigin { MANUAL, CONTEXT, AI }

enum class DecisionStatus { CURRENT, SUPERSEDED, REJECTED, CONFLICT }

data class Topic(
    val id: String,
    val parentId: String?,
    val title: String,
    val description: String,
    val status: TopicStatus,
    val privacyPolicy: PrivacyPolicy,
    val revision: Int,
    val updatedAt: Long,
    val entryCount: Int = 0,
    val childCount: Int = 0,
    /** Audio retention override in days (-1 forever); null uses the app default. */
    val retainedAudioDays: Int? = null,
)

data class Entry(
    val id: String,
    val captureId: String?,
    val parentEntryId: String?,
    val type: EntryType,
    val title: String,
    val body: String,
    val revision: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean,
    val decisionStatus: DecisionStatus? = null,
    val supersedesEntryId: String? = null,
    /** Duration of the source recording, when the entry came from one. */
    val sourceDurationMillis: Long? = null,
    val sourceAudioPath: String? = null,
)

data class Revision(val id: String, val priorVersion: Int, val newVersion: Int, val changes: String, val reason: String, val actor: String, val timestamp: Long)

data class Activity(val id: String, val action: String, val timestamp: Long, val undoable: Boolean, val undone: Boolean)

fun normaliseTitle(text: String): String = text.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
