package com.jyhklam.voi2tx.ai

import com.jyhklam.voi2tx.domain.MapBranch
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import com.jyhklam.voi2tx.domain.sections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SummaryCodecTest {
    private val full = MeetingSummary(
        overview = "We agreed the budget.",
        sections = mapOf(
            SectionKind.KEY_POINTS to listOf(SummaryItem("预算是四万", fromMillis = 0, toMillis = 60_000)),
            SectionKind.TODOS to listOf(SummaryItem("Send sheet", owner = "Amy", due = "Friday", fromMillis = 10, toMillis = 20, taskId = "t1")),
            SectionKind.DEFINITIONS to listOf(SummaryItem("Osmosis", detail = "Water moving across a membrane")),
        ),
        map = listOf(MapBranch("Budget", listOf("40k", "Q1"))),
        skippedParts = listOf(2),
    )

    @Test
    fun roundTripKeepsEveryField() {
        assertEquals(full, SummaryCodec.decode(SummaryCodec.encode(full)))
    }

    @Test
    fun searchTextHoldsOverviewItemsAndDetails() {
        val text = SummaryCodec.searchText(full)
        listOf("We agreed the budget.", "预算是四万", "Send sheet", "Osmosis", "Water moving across a membrane").forEach {
            assertTrue(it, text.contains(it))
        }
    }

    @Test
    fun decodeIgnoresUnknownKeys() {
        val json = org.json.JSONObject(SummaryCodec.encode(full)).put("future", 1).toString()
        assertEquals(full, SummaryCodec.decode(json))
    }

    @Test
    fun eachTypeHasItsSections() {
        assertEquals(listOf(SectionKind.KEY_IDEAS, SectionKind.DEFINITIONS, SectionKind.REVISION_QUESTIONS), MeetingType.LECTURE.sections())
        assertEquals(listOf(SectionKind.KEY_POINTS, SectionKind.DECISIONS, SectionKind.TODOS, SectionKind.OPEN_QUESTIONS), MeetingType.MEETING.sections())
        assertEquals(listOf(SectionKind.KEY_POINTS, SectionKind.TODOS), MeetingType.OTHER.sections())
    }

    @Test
    fun oldSummariesWithoutAgreedByStillDecode() {
        val old = """{"overview":"o","sections":{"DECISIONS":[{"text":"Launch in March"}]},"map":[]}"""
        assertEquals(emptyList<String>(), SummaryCodec.decode(old).items(SectionKind.DECISIONS).single().agreedBy)
        val s = MeetingSummary("o", mapOf(SectionKind.DECISIONS to listOf(SummaryItem("Launch", agreedBy = listOf("Mr Tan", "Amy")))), emptyList())
        assertEquals(s, SummaryCodec.decode(SummaryCodec.encode(s)))
        assertTrue(SummaryCodec.searchText(s).contains("Mr Tan"))
    }
}
