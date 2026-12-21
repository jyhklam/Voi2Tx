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

    @Test
    fun speakerManualAndWordsRoundTrip() {
        val line = TranscriptLine(
            0, 1_000, 3_000, "OK, agreed.", speaker = 2, manual = true,
            words = listOf(LineWord(1_000, 1_400, 3), LineWord(1_500, 3_000, 11)),
        )
        val back = TranscriptLines.parse(TranscriptLines.toJson(listOf(line)), "")
        assertEquals(listOf(line), back)
        val o = JSONArray(TranscriptLines.toJson(listOf(line.copy(manual = false)))).getJSONObject(0)
        assertEquals(false, o.has("manual"))
    }

    @Test
    fun oldLinesWithoutSpeakersStillParse() {
        val lines = TranscriptLines.parse(json, "ignored")
        assertEquals(listOf(null, null), lines.map { it.speaker })
        assertEquals(listOf(false, false), lines.map { it.manual })
        assertEquals(listOf(emptyList<LineWord>(), emptyList()), lines.map { it.words })
    }

    @Test
    fun chineseWordsAreOneCharacterEach() {
        val bytes = "我们".toByteArray()
        val tokens = listOf(
            SttToken(" OK".toByteArray(), 0, 300),
            SttToken(",".toByteArray(), 300, 350),
            SttToken(bytes.copyOfRange(0, 2), 400, 450), // first half of 我
            SttToken(bytes.copyOfRange(2, 6), 450, 700), // rest of 我, then 们
            SttToken(" agreed".toByteArray(), 800, 1_200),
        )
        val words = TranscriptLines.words(tokens)
        assertEquals(listOf("OK,", "我", "们", "agreed"), words.map { it.text })
        assertEquals(listOf(0L, 400L, 450L, 800L), words.map { it.startMillis })
        assertEquals(listOf(350L, 700L, 700L, 1_200L), words.map { it.endMillis })
    }

    @Test
    fun lineWordsPointIntoTheLineText() {
        val words = listOf(SttWord(0, 300, "OK,"), SttWord(400, 700, "我"), SttWord(700, 900, "们"))
        assertEquals(
            listOf(LineWord(0, 300, 3), LineWord(400, 700, 5), LineWord(700, 900, 6)),
            TranscriptLines.lineWords("OK, 我们", words),
        )
    }
}
