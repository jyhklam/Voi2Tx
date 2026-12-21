package com.jyhklam.voi2tx.domain

/** Which language a meeting's summary is written in. As spoken: the language most of the meeting is in. */
enum class SummaryLanguage { AS_SPOKEN, ENGLISH, CHINESE }

/** A list in a summary. Which ones a meeting gets depends on its type ([sections]). */
enum class SectionKind { KEY_POINTS, DECISIONS, TODOS, OPEN_QUESTIONS, KEY_IDEAS, DEFINITIONS, REVISION_QUESTIONS }

/** The lists a summary of this type holds, in the order they are shown. The overview comes first, always. */
fun MeetingType.sections(): List<SectionKind> = when (this) {
    MeetingType.MEETING -> listOf(SectionKind.KEY_POINTS, SectionKind.DECISIONS, SectionKind.TODOS, SectionKind.OPEN_QUESTIONS)
    MeetingType.LECTURE -> listOf(SectionKind.KEY_IDEAS, SectionKind.DEFINITIONS, SectionKind.REVISION_QUESTIONS)
    MeetingType.OTHER -> listOf(SectionKind.KEY_POINTS, SectionKind.TODOS)
}

/** One point of a summary list. */
data class SummaryItem(
    val text: String,
    /** A definition's meaning, or a revision question's answer. */
    val detail: String? = null,
    /** A to-do's owner, as said. */
    val owner: String? = null,
    /** A to-do's due date, in the words that were said ("Friday", "next week"). */
    val due: String? = null,
    /** The stretch of the recording the point came from. */
    val fromMillis: Long? = null,
    val toMillis: Long? = null,
    /** The task made from this to-do, if the person added it to Tasks. */
    val taskId: String? = null,
    /** A decision's speakers who agreed to it, by name or "Speaker N" (v1.2). */
    val agreedBy: List<String> = emptyList(),
)

/** A branch of the mind map: a topic and up to three short points. */
data class MapBranch(val topic: String, val leaves: List<String>)

/** A meeting's summary, written on the phone and editable by the person. */
data class MeetingSummary(
    val overview: String,
    val sections: Map<SectionKind, List<SummaryItem>>,
    val map: List<MapBranch>,
    /** Parts (1-based) the model could not summarise. */
    val skippedParts: List<Int> = emptyList(),
) {
    fun items(kind: SectionKind): List<SummaryItem> = sections[kind].orEmpty()
}
