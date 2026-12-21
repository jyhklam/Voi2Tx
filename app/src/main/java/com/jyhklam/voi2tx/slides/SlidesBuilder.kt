package com.jyhklam.voi2tx.slides

import com.jyhklam.voi2tx.ai.SummaryContract
import com.jyhklam.voi2tx.domain.MapBranch
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import com.jyhklam.voi2tx.domain.sections
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A photo ready for a slide: JPEG bytes and its size in pixels. */
class PhotoData(val jpeg: ByteArray, val widthPx: Int, val heightPx: Int)

/** Every heading and fixed line on the slides, so they can come from string resources. */
data class SlideLabels(
    val types: Map<MeetingType, String>,
    val overview: String,
    val sections: Map<SectionKind, String>,
    /** "%1$s (cont.)": the title of a slide that carries on a list. */
    val continued: String,
    val todoHeader: List<String>,
    val bookmarks: String,
    val photo: String,
    val details: String,
    /** "%1$d min" and "%1$d h %2$d min". */
    val minutes: String,
    val hoursMinutes: String,
    /** "Summary written on the phone by %1$s on %2$s". */
    val writtenBy: String,
    val mistakes: String,
    val locale: Locale = Locale.ENGLISH,
    /** "%1$s — agreed by %2$s": a decision and who agreed (v1.2). */
    val agreedBy: String = "%1\$s — agreed by %2\$s",
    /** "Speakers: %1$s" on the details slide. */
    val speakers: String = "Speakers: %1\$s",
    /** "Speaker %1$d": a speaker nobody has named. */
    val unnamed: String = "Speaker %1\$d",
) {
    companion object {
        val ENGLISH = SlideLabels(
            types = mapOf(MeetingType.MEETING to "Meeting", MeetingType.LECTURE to "Lecture", MeetingType.OTHER to "Other"),
            overview = "Overview",
            sections = mapOf(
                SectionKind.KEY_POINTS to "Key points",
                SectionKind.DECISIONS to "Decisions",
                SectionKind.TODOS to "To-dos",
                SectionKind.OPEN_QUESTIONS to "Open questions",
                SectionKind.KEY_IDEAS to "Key ideas",
                SectionKind.DEFINITIONS to "Definitions",
                SectionKind.REVISION_QUESTIONS to "Revision questions",
            ),
            continued = "%1\$s (cont.)",
            todoHeader = listOf("To-do", "Owner", "Due"),
            bookmarks = "Bookmarks",
            photo = "Photo",
            details = "Details",
            minutes = "%1\$d min",
            hoursMinutes = "%1\$d h %2\$d min",
            writtenBy = "Summary written on the phone by %1\$s on %2\$s",
            mistakes = "May contain mistakes — check against the recording.",
        )
    }
}

/** Turns a meeting and its summary into a [Deck], in the order the design sets out. Empty slides are left out. */
object SlidesBuilder {
    private const val PER_SLIDE = 7
    private const val BRANCHES = 8
    private const val LEAVES = 3

    fun build(
        meeting: Meeting,
        summary: MeetingSummary,
        marks: List<MeetingMark>,
        photo: (MeetingMark) -> PhotoData?,
        modelName: String,
        writtenOn: LocalDate,
        labels: SlideLabels,
        zone: ZoneId = ZoneId.systemDefault(),
        /** Speaker names and their share of the talking in percent, when speakers were found. */
        speakers: List<Pair<String, Int>> = emptyList(),
    ): Deck {
        val slides = mutableListOf<Slide>()
        val type = labels.types.getValue(meeting.type)
        val start = Instant.ofEpochMilli(meeting.capturedAt).atZone(zone)
        val whenText = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", labels.locale).format(start)
        val length = meeting.durationMillis?.let { duration(it, labels) }
        fun title(base: String, i: Int) = if (i == 0) base else labels.continued.format(base)

        slides += TitleSlide(meeting.title, listOfNotNull("$type · $whenText", length))
        if (summary.overview.isNotBlank()) slides += BulletSlide(labels.overview, listOf(Bullet(summary.overview.trim())))

        val kinds = meeting.type.sections()
        val branches = summary.map.filter { it.topic.isNotBlank() }.takeIf { it.isNotEmpty() }
            ?.map { MapBranch(it.topic, it.leaves.filter(String::isNotBlank).take(LEAVES)) }
            ?: kinds.filter { summary.items(it).isNotEmpty() }
                .map { MapBranch(labels.sections.getValue(it), summary.items(it).take(LEAVES).map(SummaryItem::text)) }
        if (branches.isNotEmpty()) slides += MindMapSlide(meeting.title, branches.take(BRANCHES))

        for (kind in kinds.filter { it != SectionKind.TODOS }) {
            summary.items(kind).chunked(PER_SLIDE).forEachIndexed { i, chunk ->
                val bullets = chunk.map { item ->
                    val text = if (item.agreedBy.isEmpty()) item.text else labels.agreedBy.format(item.text, item.agreedBy.joinToString(", "))
                    Bullet(text, item.detail)
                }
                slides += BulletSlide(title(labels.sections.getValue(kind), i), bullets, ranges(chunk))
            }
        }
        if (SectionKind.TODOS in kinds) {
            summary.items(SectionKind.TODOS).chunked(PER_SLIDE).forEachIndexed { i, chunk ->
                slides += TableSlide(
                    title(labels.sections.getValue(SectionKind.TODOS), i),
                    labels.todoHeader,
                    chunk.map { listOf(it.text, it.owner.orEmpty(), it.due.orEmpty()) },
                    ranges(chunk),
                )
            }
        }

        val sorted = marks.sortedBy { it.atMillis }
        sorted.filter { it.photoPath == null }.chunked(PER_SLIDE).forEachIndexed { i, chunk ->
            slides += BulletSlide(title(labels.bookmarks, i), chunk.map { Bullet(caption(it)) })
        }
        for (mark in sorted.filter { it.photoPath != null }) {
            val p = photo(mark) ?: continue
            slides += PictureSlide("${labels.photo} · ${SummaryContract.stamp(mark.atMillis)}", p.jpeg, p.widthPx, p.heightPx, caption(mark))
        }

        val written = DateTimeFormatter.ofPattern("d MMM yyyy", labels.locale).format(writtenOn)
        slides += BulletSlide(
            labels.details,
            listOfNotNull(
                "$type · $whenText", length,
                speakers.takeIf { it.isNotEmpty() }?.let { s -> labels.speakers.format(s.joinToString(", ") { "${it.first} ${it.second}%" }) },
                labels.writtenBy.format(modelName, written), labels.mistakes,
            ).map { Bullet(it) },
        )
        return Deck(meeting.title, slides)
    }

    private fun caption(m: MeetingMark): String {
        val time = SummaryContract.stamp(m.atMillis)
        return m.note?.trim()?.takeIf { it.isNotEmpty() }?.let { "$time · $it" } ?: time
    }

    private fun duration(millis: Long, labels: SlideLabels): String {
        val minutes = ((millis + 30_000) / 60_000).coerceAtLeast(1)
        return if (minutes < 60) labels.minutes.format(minutes) else labels.hoursMinutes.format(minutes / 60, minutes % 60)
    }

    /** The distinct stretches of the recording a slide's points came from, for its speaker notes. */
    private fun ranges(items: List<SummaryItem>): String? =
        items.mapNotNull { i ->
            val from = i.fromMillis ?: return@mapNotNull null
            val to = i.toMillis
            if (to == null || to == from) SummaryContract.stamp(from) else "${SummaryContract.stamp(from)}–${SummaryContract.stamp(to)}"
        }.distinct().joinToString(", ").ifEmpty { null }
}
