package com.jyhklam.voi2tx.ai

import com.jyhklam.voi2tx.domain.MapBranch
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import com.jyhklam.voi2tx.domain.SummaryLanguage
import com.jyhklam.voi2tx.stt.TranscriptLine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SummaryContractTest {
    private fun lines(n: Int, text: (Int) -> String) = List(n) { TranscriptLine(it, it * 10_000L, it * 10_000L + 9_000, text(it)) }

    @Test
    fun estimateCountsChineseAsOneTokenEach() {
        assertEquals(4, SummaryContract.estimateTokens("会议记录"))
        assertEquals(2, SummaryContract.estimateTokens("abcdefg"))
    }

    @Test
    fun partsCutBetweenLinesWithinBudget() {
        val all = lines(300) { "Line number $it of the weekly sync about budgets." }
        val parts = SummaryContract.parts(all, budgetTokens = 400)
        assertTrue(parts.size > 1)
        parts.forEach { assertTrue(SummaryContract.estimateTokens(it.text) <= 400) }
        // Every line is in exactly one part, in order, and parts carry their time span.
        assertEquals(300, parts.sumOf { it.text.lines().size })
        assertEquals(0L, parts.first().fromMillis)
        assertEquals(all.last().endMillis, parts.last().toMillis)
        assertEquals(parts.indices.toList(), parts.map { it.index })
        assertTrue(parts[0].text.startsWith("00:00 Line number 0"))
    }

    @Test
    fun chineseTextMakesSmallerParts() {
        val english = SummaryContract.parts(lines(200) { "a".repeat(40) })
        val chinese = SummaryContract.parts(lines(200) { "会".repeat(40) })
        assertTrue("${english.size} < ${chinese.size}", english.size < chinese.size)
        chinese.forEach { assertTrue(SummaryContract.estimateTokens(it.text) <= SummaryContract.PART_BUDGET) }
    }

    @Test
    fun aSingleHugeLineIsCut() {
        val parts = SummaryContract.parts(lines(1) { "词".repeat(5_000) }, budgetTokens = 1_000)
        assertTrue(parts.size >= 5)
        parts.forEach { assertTrue(SummaryContract.estimateTokens(it.text) <= 1_000) }
    }

    private val part = SummaryPart(0, 60_000, 120_000, "01:00 hello")

    @Test
    fun lectureGrammarHasOnlyLectureKeys() {
        val g = SummaryContract.partPrompt(MeetingType.LECTURE, SummaryLanguage.AS_SPOKEN, part, 1).grammar
        assertTrue(g.contains("keyIdeas"))
        assertTrue(g.contains("definitions"))
        assertTrue(g.contains("revisionQuestions"))
        assertFalse(g.contains("todos"))
        val m = SummaryContract.partPrompt(MeetingType.MEETING, SummaryLanguage.AS_SPOKEN, part, 1).grammar
        assertTrue(m.contains("todos"))
        assertFalse(m.contains("keyIdeas"))
    }

    @Test
    fun promptCarriesTheLanguageRule() {
        fun sys(l: SummaryLanguage) = SummaryContract.partPrompt(MeetingType.MEETING, l, part, 3).system
        assertTrue(sys(SummaryLanguage.AS_SPOKEN).contains("most of the transcript"))
        assertTrue(sys(SummaryLanguage.ENGLISH).contains("Write in English"))
        assertTrue(sys(SummaryLanguage.CHINESE).contains("Simplified Chinese"))
        assertTrue(SummaryContract.partPrompt(MeetingType.MEETING, SummaryLanguage.AS_SPOKEN, part, 3).user.contains("01:00 hello"))
        assertTrue(SummaryContract.overviewPrompt(MeetingType.MEETING, SummaryLanguage.CHINESE, listOf("a", "b")).system.contains("Simplified Chinese"))
    }

    @Test
    fun parseStampsPartTimesAndCapsLists() {
        val json = JSONObject()
            .put("overview", "Budget talk.")
            .put("keyPoints", JSONArray(List(12) { "Point $it" } + " "))
            .put("decisions", JSONArray())
            .put("todos", JSONArray().put(JSONObject().put("text", "Send sheet").put("owner", "Amy").put("due", JSONObject.NULL)))
            .put("openQuestions", JSONArray())
            .put("map", JSONArray().put(JSONObject().put("topic", "Budget").put("points", JSONArray(listOf("40k", "Q1", "Plan", "Extra")))))
        val s = SummaryContract.parsePart(json.toString(), MeetingType.MEETING, part)
        assertEquals("Budget talk.", s.overview)
        assertEquals(8, s.items(SectionKind.KEY_POINTS).size)
        assertTrue(s.items(SectionKind.KEY_POINTS).all { it.fromMillis == 60_000L && it.toMillis == 120_000L })
        assertEquals(SummaryItem("Send sheet", owner = "Amy", fromMillis = 60_000, toMillis = 120_000), s.items(SectionKind.TODOS).single())
        assertEquals(listOf(MapBranch("Budget", listOf("40k", "Q1", "Plan"))), s.map)
    }

    @Test(expected = SummaryInvalidException::class)
    fun parseRejectsWrongShape() {
        SummaryContract.parsePart("""{"overview": "x"}""", MeetingType.MEETING, part)
    }

    @Test
    fun parseReadsLectureItems() {
        val json = JSONObject().put("overview", "o")
            .put("keyIdeas", JSONArray(listOf("Cells")))
            .put("definitions", JSONArray().put(JSONObject().put("term", "Osmosis").put("meaning", "Water moves")))
            .put("revisionQuestions", JSONArray().put(JSONObject().put("question", "What is osmosis?").put("answer", "Water moving")))
            .put("map", JSONArray())
        val s = SummaryContract.parsePart(json.toString(), MeetingType.LECTURE, part)
        assertEquals("Water moves", s.items(SectionKind.DEFINITIONS).single().detail)
        assertEquals("What is osmosis?", s.items(SectionKind.REVISION_QUESTIONS).single().text)
    }

    private fun partSummary(p: Int, points: List<String>) = MeetingSummary(
        "Overview $p.", mapOf(SectionKind.KEY_POINTS to points.map { SummaryItem(it, fromMillis = p * 1000L, toMillis = p * 1000L + 999) }),
        listOf(MapBranch("Topic $p", listOf("a"))),
    )

    @Test
    fun mergeDropsDuplicatesAndSpreadsAcrossParts() {
        val parts = listOf(
            partSummary(0, List(6) { "Part zero point $it" }),
            partSummary(1, List(5) { "Part one point $it" } + "part ZERO point 0!"),
            partSummary(2, List(6) { "Part two point $it" }),
        )
        val m = SummaryContract.merge(MeetingType.MEETING, parts, null)
        val points = m.items(SectionKind.KEY_POINTS)
        assertEquals(8, points.size)
        assertEquals(points.size, points.map { it.text.lowercase() }.distinct().size)
        listOf("zero", "one", "two").forEach { w -> assertTrue(w, points.any { it.text.contains(w) }) }
        // Kept in recording order.
        assertEquals(points.sortedBy { it.fromMillis }, points)
        assertEquals("Overview 0. Overview 1. Overview 2.", m.overview)
        assertEquals(3, m.map.size)
    }

    @Test
    fun aLongRecordingIsCoveredFromStartToEnd() {
        // 18 parts (a three-hour lecture): the 8 points and 8 branches come from across the whole recording.
        val parts = List(18) { p -> partSummary(p, listOf("Point of part $p")) }
        val m = SummaryContract.merge(MeetingType.MEETING, parts, null)
        val from = m.items(SectionKind.KEY_POINTS).map { (it.fromMillis!! / 1000).toInt() }
        assertEquals(8, from.size)
        assertEquals(0, from.first())
        assertEquals(17, from.last())
        assertTrue(from.toString(), from.zipWithNext().all { (a, b) -> b - a in 2..3 })
        assertEquals(listOf("Topic 0", "Topic 17"), listOf(m.map.first().topic, m.map.last().topic))
    }

    @Test
    fun aPartAnswerAlwaysFitsItsOutputLimit() {
        // Short lists per part and no runs of blank space keep a lecture's answer within PART_MAX_TOKENS.
        val g = SummaryContract.partGrammar(MeetingType.LECTURE)
        assertTrue(g, g.contains("{0,${SummaryContract.PART_ITEMS - 1}}"))
        assertFalse(g, g.contains("{0,${SummaryContract.MAX_ITEMS - 1}}"))
        assertTrue(g, g.contains("ws ::= \" \"?"))
        assertTrue(SummaryContract.PART_ITEMS <= 5)
        val sys = SummaryContract.partPrompt(MeetingType.LECTURE, SummaryLanguage.AS_SPOKEN, part, 3).system
        assertTrue(sys, sys.contains("at most ${SummaryContract.PART_ITEMS} items"))
    }

    @Test
    fun mergeUsesTheOverviewWhenGiven() {
        val m = SummaryContract.merge(MeetingType.MEETING, listOf(partSummary(0, listOf("a")), partSummary(1, listOf("b"))), "Whole meeting.")
        assertEquals("Whole meeting.", m.overview)
    }

    @Test
    fun promptLinesCarryNames() {
        val lines = listOf(
            TranscriptLine(0, 1_000, 2_000, "Budget is fine", speaker = 1),
            TranscriptLine(1, 3_000, 4_000, "Agreed", speaker = 2),
            TranscriptLine(2, 5_000, 6_000, "I will send it", speaker = 3),
            TranscriptLine(3, 7_000, 8_000, "nobody yet"),
        )
        val text = SummaryContract.parts(lines, names = mapOf(1 to "Mr Tan", 3 to "Me")).single().text
        assertEquals("00:01 Mr Tan: Budget is fine\n00:03 Speaker 2: Agreed\n00:05 Me: I will send it\n00:07 nobody yet", text)
        val p = SummaryContract.partPrompt(MeetingType.MEETING, SummaryLanguage.AS_SPOKEN, part, 1, withSpeakers = true)
        assertTrue(p.system.contains("agreedBy"))
        assertTrue(p.system.contains("written exactly as their name appears"))
        assertTrue(p.grammar.contains("agreedBy"))
        assertFalse(SummaryContract.partPrompt(MeetingType.MEETING, SummaryLanguage.AS_SPOKEN, part, 1).grammar.contains("agreedBy"))
        assertEquals(2, SummaryContract.PROMPT_VERSION)
    }

    @Test
    fun decisionsParseAgreedBy() {
        val json = JSONObject()
            .put("overview", "o")
            .put("keyPoints", JSONArray())
            .put("decisions", JSONArray().put(JSONObject().put("text", "Launch in March").put("agreedBy", JSONArray(listOf("Mr Tan", " Me ", "")))).put("Old shape"))
            .put("todos", JSONArray())
            .put("openQuestions", JSONArray())
            .put("map", JSONArray())
        val s = SummaryContract.parsePart(json.toString(), MeetingType.MEETING, part)
        assertEquals(
            listOf(
                SummaryItem("Launch in March", agreedBy = listOf("Mr Tan", "Me"), fromMillis = 60_000, toMillis = 120_000),
                SummaryItem("Old shape", fromMillis = 60_000, toMillis = 120_000),
            ),
            s.items(SectionKind.DECISIONS),
        )
    }
}
