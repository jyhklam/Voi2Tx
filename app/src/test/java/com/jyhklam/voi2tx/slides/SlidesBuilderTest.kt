package com.jyhklam.voi2tx.slides

import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.MapBranch
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class SlidesBuilderTest {
    private val zone = ZoneId.of("Asia/Kuala_Lumpur")
    private val at = ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun meeting(type: MeetingType = MeetingType.MEETING) =
        Meeting("c1", type, "Weekly sync", at, 48 * 60_000L, CaptureState.READY, null, 0)

    private val labels = SlideLabels.ENGLISH
    private val photo = PhotoData(byteArrayOf(1, 2, 3), 40, 30)

    private fun build(
        summary: MeetingSummary,
        type: MeetingType = MeetingType.MEETING,
        marks: List<MeetingMark> = emptyList(),
        photos: (MeetingMark) -> PhotoData? = { photo },
    ) = SlidesBuilder.build(meeting(type), summary, marks, photos, "Qwen3 1.7B", LocalDate.of(2026, 12, 21), labels, zone)

    private fun items(vararg t: String) = t.map { SummaryItem(it) }

    private val meetingSummary = MeetingSummary(
        overview = "We agreed the budget.",
        sections = mapOf(
            SectionKind.KEY_POINTS to items("Budget is RM40k"),
            SectionKind.DECISIONS to items("Launch in March"),
            SectionKind.TODOS to listOf(SummaryItem("Send the sheet", owner = "Amy", due = "Friday")),
            SectionKind.OPEN_QUESTIONS to items("Who runs marketing?"),
        ),
        map = listOf(MapBranch("Budget", listOf("RM40k"))),
    )

    private fun titles(d: Deck) = d.slides.map {
        when (it) {
            is TitleSlide -> "T:" + it.title
            is BulletSlide -> it.title
            is TableSlide -> it.title
            is MindMapSlide -> "Map"
            is PictureSlide -> it.title
        }
    }

    @Test
    fun meetingDeckFollowsTheSpecOrder() {
        val marks = listOf(
            MeetingMark("m2", "c1", 760_000, "Whiteboard", "photos/a.jpg"),
            MeetingMark("m1", "c1", 125_000, "Good idea", null),
        )
        val d = build(meetingSummary, marks = marks)
        assertEquals("Weekly sync", d.title)
        assertEquals(
            listOf("T:Weekly sync", "Overview", "Map", "Key points", "Decisions", "Open questions", "To-dos", "Bookmarks", "Photo · 12:40", "Details"),
            titles(d),
        )
        val title = d.slides[0] as TitleSlide
        assertTrue(title.lines[0], title.lines[0].startsWith("Meeting · "))
        assertTrue(title.lines[0], title.lines[0].contains("21 Dec 2026"))
        assertEquals("48 min", title.lines[1])
        val table = d.slides.filterIsInstance<TableSlide>().single()
        assertEquals(listOf("To-do", "Owner", "Due"), table.header)
        assertEquals(listOf(listOf("Send the sheet", "Amy", "Friday")), table.rows)
        val bookmarks = d.slides.filterIsInstance<BulletSlide>().single { it.title == "Bookmarks" }
        assertEquals(listOf("02:05 · Good idea"), bookmarks.bullets.map { it.text })
        val pic = d.slides.filterIsInstance<PictureSlide>().single()
        assertEquals("12:40 · Whiteboard", pic.caption)
        assertEquals(40, pic.widthPx)
    }

    @Test
    fun lectureDeckHasDefinitionsAndQuestions() {
        val s = MeetingSummary(
            overview = "Osmosis.",
            sections = mapOf(
                SectionKind.KEY_IDEAS to items("Water moves"),
                SectionKind.DEFINITIONS to listOf(SummaryItem("Osmosis", detail = "Water across a membrane")),
                SectionKind.REVISION_QUESTIONS to listOf(SummaryItem("What is osmosis?", detail = "Water moving across a membrane")),
            ),
            map = emptyList(),
        )
        val d = build(s, MeetingType.LECTURE)
        assertEquals(listOf("T:Weekly sync", "Overview", "Map", "Key ideas", "Definitions", "Revision questions", "Details"), titles(d))
        val defs = d.slides.filterIsInstance<BulletSlide>().single { it.title == "Definitions" }
        assertEquals(listOf(Bullet("Osmosis", "Water across a membrane")), defs.bullets)
        val qs = d.slides.filterIsInstance<BulletSlide>().single { it.title == "Revision questions" }
        assertEquals(listOf(Bullet("What is osmosis?", "Water moving across a membrane")), qs.bullets)
        assertTrue((d.slides[0] as TitleSlide).lines[0].startsWith("Lecture · "))
    }

    @Test
    fun emptySectionsHaveNoSlide() {
        val s = MeetingSummary("", mapOf(SectionKind.KEY_POINTS to items("Only point")), emptyList())
        val d = build(s)
        assertEquals(listOf("T:Weekly sync", "Map", "Key points", "Details"), titles(d))
    }

    @Test
    fun longListsContinue() {
        val s = MeetingSummary("", mapOf(SectionKind.KEY_POINTS to (1..10).map { SummaryItem("Point $it") }), emptyList())
        val slides = build(s).slides.filterIsInstance<BulletSlide>().filter { it.title.startsWith("Key points") }
        assertEquals(listOf("Key points", "Key points (cont.)"), slides.map { it.title })
        assertEquals(7, slides[0].bullets.size)
        assertEquals(listOf("Point 8", "Point 9", "Point 10"), slides[1].bullets.map { it.text })
    }

    @Test
    fun notesCarryTimeRanges() {
        val s = MeetingSummary(
            "",
            mapOf(
                SectionKind.KEY_POINTS to listOf(
                    SummaryItem("A", fromMillis = 720_000, toMillis = 1_470_000),
                    SummaryItem("B", fromMillis = 720_000, toMillis = 1_470_000),
                    SummaryItem("C", fromMillis = 3_600_000, toMillis = 3_725_000),
                ),
                SectionKind.DECISIONS to items("No times"),
            ),
            emptyList(),
        )
        val d = build(s).slides.filterIsInstance<BulletSlide>()
        assertEquals("12:00–24:30, 1:00:00–1:02:05", d.single { it.title == "Key points" }.notes)
        assertNull(d.single { it.title == "Decisions" }.notes)
    }

    @Test
    fun mindMapFallsBackToSections() {
        val s = MeetingSummary(
            "",
            mapOf(
                SectionKind.KEY_POINTS to items("One", "Two", "Three", "Four"),
                SectionKind.TODOS to items("Do it"),
            ),
            emptyList(),
        )
        val map = build(s).slides.filterIsInstance<MindMapSlide>().single()
        assertEquals("Weekly sync", map.centre)
        assertEquals(listOf(MapBranch("Key points", listOf("One", "Two", "Three")), MapBranch("To-dos", listOf("Do it"))), map.branches)
    }

    @Test
    fun mindMapKeepsAtMostEightBranchesOfThree() {
        val s = MeetingSummary("", emptyMap(), (1..10).map { b -> MapBranch("B$b", (1..5).map { "L$it" }) })
        val map = build(s).slides.filterIsInstance<MindMapSlide>().single()
        assertEquals(8, map.branches.size)
        assertTrue(map.branches.all { it.leaves.size == 3 })
    }

    @Test
    fun missingPhotoIsSkipped() {
        val marks = listOf(
            MeetingMark("m1", "c1", 1_000, null, "photos/gone.jpg"),
            MeetingMark("m2", "c1", 2_000, "Kept", "photos/here.jpg"),
        )
        val d = build(meetingSummary, marks = marks, photos = { if (it.id == "m1") null else photo })
        val pics = d.slides.filterIsInstance<PictureSlide>()
        assertEquals(listOf("00:02 · Kept"), pics.map { it.caption })
        assertFalse(titles(d).contains("Bookmarks"))
    }

    @Test
    fun detailsNameTheModelAndDate() {
        val details = build(meetingSummary).slides.last() as BulletSlide
        assertEquals("Details", details.title)
        val text = details.bullets.map { it.text }
        assertTrue(text.toString(), text.contains("Summary written on the phone by Qwen3 1.7B on 21 Dec 2026"))
        assertTrue(text.toString(), text.contains("May contain mistakes — check against the recording."))
        assertTrue(text.toString(), text.any { it.contains("48 min") })
        assertTrue(text.toString(), text.any { it.contains("Meeting") })
    }

    @Test
    fun decisionSlidesNameWhoAgreed() {
        val s = meetingSummary.copy(sections = meetingSummary.sections + (SectionKind.DECISIONS to listOf(SummaryItem("Launch in March", agreedBy = listOf("Mr Tan", "Amy")))))
        val decisions = build(s).slides.filterIsInstance<BulletSlide>().single { it.title == "Decisions" }
        assertEquals("Launch in March — agreed by Mr Tan, Amy", decisions.bullets.single().text)
    }

    @Test
    fun detailsSlideListsSpeakers() {
        val deck = SlidesBuilder.build(meeting(), meetingSummary, emptyList(), { photo }, "Qwen3 1.7B", LocalDate.of(2026, 12, 21), labels, zone, speakers = listOf("Mr Tan" to 60, "Speaker 2" to 40))
        val details = deck.slides.filterIsInstance<BulletSlide>().last()
        assertTrue(details.bullets.any { it.text == "Speakers: Mr Tan 60%, Speaker 2 40%" })
        assertTrue(build(meetingSummary).slides.filterIsInstance<BulletSlide>().last().bullets.none { it.text.startsWith("Speakers") })
    }
}
