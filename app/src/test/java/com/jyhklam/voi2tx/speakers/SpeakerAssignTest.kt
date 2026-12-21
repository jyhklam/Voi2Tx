package com.jyhklam.voi2tx.speakers

import com.jyhklam.voi2tx.stt.LineWord
import com.jyhklam.voi2tx.stt.TranscriptLine
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerAssignTest {
    // "So we move to March. OK, agreed." — words end at these offsets.
    private val reply = TranscriptLine(
        0, 0, 4_000, "So we move to March. OK, agreed.",
        words = listOf(
            LineWord(0, 300, 2), LineWord(300, 600, 5), LineWord(600, 1_000, 10), LineWord(1_000, 1_200, 13),
            LineWord(1_200, 2_000, 20), LineWord(2_600, 3_000, 24), LineWord(3_000, 4_000, 32),
        ),
    )

    @Test
    fun aReplyInsideALineGetsItsOwnSpeaker() {
        val out = SpeakerAssign.assign(listOf(reply), listOf(Turn(0, 2_300, 1), Turn(2_400, 4_100, 2)))
        assertEquals(listOf("So we move to March.", "OK, agreed."), out.map { it.text })
        assertEquals(listOf(1, 2), out.map { it.speaker })
        assertEquals(listOf(0, 1), out.map { it.index })
        assertEquals(listOf(0L to 2_000L, 2_600L to 4_000L), out.map { it.startMillis to it.endMillis })
        assertEquals(listOf(LineWord(2_600, 3_000, 3), LineWord(3_000, 4_000, 11)), out[1].words)
        assertEquals(false, out[1].manual)
    }

    @Test
    fun aChineseLineIsSplitBetweenCharacters() {
        val line = TranscriptLine(
            0, 0, 2_000, "我们同意",
            words = listOf(LineWord(0, 400, 1), LineWord(400, 800, 2), LineWord(1_200, 1_600, 3), LineWord(1_600, 2_000, 4)),
        )
        val out = SpeakerAssign.assign(listOf(line), listOf(Turn(0, 900, 1), Turn(1_000, 2_000, 2)))
        assertEquals(listOf("我们", "同意"), out.map { it.text })
        assertEquals(listOf(1, 2), out.map { it.speaker })
    }

    @Test
    fun aLineWithoutWordsTakesTheMainSpeaker() {
        val line = reply.copy(words = emptyList())
        val out = SpeakerAssign.assign(listOf(line), listOf(Turn(0, 2_300, 1), Turn(2_400, 4_100, 2)))
        assertEquals(listOf(line.text), out.map { it.text })
        assertEquals(listOf(1), out.map { it.speaker })
    }

    @Test
    fun manualLinesAreLeftAlone() {
        val line = reply.copy(speaker = 3, manual = true)
        val out = SpeakerAssign.assign(listOf(line), listOf(Turn(0, 2_300, 1), Turn(2_400, 4_100, 2)))
        assertEquals(listOf(line), out)
    }

    @Test
    fun aLineNoTurnTouchesStaysUnlabelled() {
        val far = TranscriptLine(1, 10_000, 12_000, "Later.")
        val out = SpeakerAssign.assign(listOf(reply, far), listOf(Turn(0, 4_000, 1)))
        assertEquals(listOf(1, null), out.map { it.speaker })
    }

    @Test
    fun oneVoiceGivesEveryLineTheSameSpeaker() {
        val lines = listOf(reply, TranscriptLine(1, 4_000, 6_000, "Next point."))
        val out = SpeakerAssign.assign(lines, listOf(Turn(0, 3_000, 1), Turn(3_100, 6_000, 1)))
        assertEquals(2, out.size)
        assertEquals(listOf(1, 1), out.map { it.speaker })
    }

    @Test
    fun editedTextIsNeverRewritten() {
        val edited = TranscriptLine(0, 0, 4_000, "So we move it to March. OK, agreed fully.")
        val out = SpeakerAssign.assign(listOf(edited), listOf(Turn(0, 2_300, 1), Turn(2_400, 4_100, 2)))
        assertEquals(listOf(edited.text), out.map { it.text })
    }

    @Test
    fun aOneWordPieceIsStillSplitOffButNotLess() {
        // The change falls inside the last word: nothing shorter than a word is split off.
        val out = SpeakerAssign.assign(listOf(reply), listOf(Turn(0, 3_700, 1), Turn(3_700, 4_100, 2)))
        assertEquals(1, out.size)
        assertEquals(1, out[0].speaker)
    }

    @Test
    fun oneCharacterOverABoundaryIsNotSplitOff() {
        // "我们下周发布吧": the next speaker's turn starts 150 ms early, inside the last character.
        val line = TranscriptLine(0, 0, 1_400, "我们下周发布吧", words = (0 until 7).map { LineWord(it * 200L, it * 200L + 200, it + 1) })
        val out = SpeakerAssign.assign(listOf(line), listOf(Turn(0, 1_250, 1), Turn(1_250, 3_000, 2)))
        assertEquals(listOf("我们下周发布吧"), out.map { it.text })
        assertEquals(listOf(1), out.map { it.speaker })
    }

    @Test
    fun aBackchannelInsideALineDoesNotTakeItsWords() {
        // Speaker 1 says "mm" (1.0-1.5 s) during speaker 2's sentence: a tie on that word goes to the longer turn.
        val line = TranscriptLine(0, 0, 2_500, "we ship it next week", words = (0 until 5).map { LineWord(it * 500L, it * 500L + 500, listOf(2, 7, 10, 15, 20)[it]) })
        val out = SpeakerAssign.assign(listOf(line), listOf(Turn(0, 2_500, 2), Turn(1_000, 1_500, 1)))
        assertEquals(listOf("we ship it next week"), out.map { it.text })
        assertEquals(listOf(2), out.map { it.speaker })
    }
}
