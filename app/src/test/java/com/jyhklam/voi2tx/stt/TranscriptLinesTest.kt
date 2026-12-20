package com.jyhklam.voi2tx.stt

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TranscriptLinesTest {
    private val json = """[{"start":0,"end":4000,"text":" Okay let's start."},{"start":4000,"end":6000,"text":"  "},{"start":312000,"end":318000,"text":"The budget for Q1 is"}]"""

    @Test
    fun parseKeepsTimesAndDropsBlanks() {
        val lines = TranscriptLines.parse(json, "ignored")
        assertEquals(listOf(0L, 312_000L), lines.map { it.startMillis })
        assertEquals(listOf("Okay let's start.", "The budget for Q1 is"), lines.map { it.text })
        assertEquals(listOf(0, 1), lines.map { it.index })
        assertEquals(318_000L, lines[1].endMillis)
    }

    @Test
    fun aTranscriptWithoutTimesIsOneLine() {
        val lines = TranscriptLines.parse(null, "hello world")
        assertEquals(listOf(TranscriptLine(0, 0, 0, "hello world")), lines)
        assertEquals(emptyList<TranscriptLine>(), TranscriptLines.parse(null, "  "))
    }

    @Test
    fun linesGoBackToJsonAndText() {
        val lines = TranscriptLines.parse(json, "")
        val again = TranscriptLines.parse(TranscriptLines.toJson(lines), "")
        assertEquals(lines, again)
        assertEquals(2, JSONArray(TranscriptLines.toJson(lines)).length())
        assertEquals("Okay let's start. The budget for Q1 is", TranscriptLines.join(lines))
    }
}
