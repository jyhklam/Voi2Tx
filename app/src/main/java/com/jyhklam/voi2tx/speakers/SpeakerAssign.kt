package com.jyhklam.voi2tx.speakers

import com.jyhklam.voi2tx.stt.LineWord
import com.jyhklam.voi2tx.stt.TranscriptLine

/** A stretch of speech by one speaker. */
data class Turn(val startMillis: Long, val endMillis: Long, val speaker: Int)

/** Gives transcript lines their speakers, splitting a line at a word where the speaker changes. */
object SpeakerAssign {
    fun assign(lines: List<TranscriptLine>, turns: List<Turn>): List<TranscriptLine> {
        val out = mutableListOf<TranscriptLine>()
        for (line in lines) {
            out += when {
                line.manual -> listOf(line)
                line.words.isEmpty() -> listOf(line.copy(speaker = main(turns, line.startMillis, line.endMillis)))
                else -> split(line, turns)
            }
        }
        return out.mapIndexed { i, l -> l.copy(index = i) }
    }

    /** The speaker who covers most of [start, end), or null if nobody does. */
    private fun main(turns: List<Turn>, start: Long, end: Long): Int? {
        val talk = HashMap<Int, Long>()
        for (t in turns) {
            val overlap = minOf(end, t.endMillis) - maxOf(start, t.startMillis)
            if (overlap > 0) talk[t.speaker] = (talk[t.speaker] ?: 0) + overlap
        }
        // A zero-length span (a word with no duration) takes the turn it falls in.
        if (talk.isEmpty()) return turns.firstOrNull { start >= it.startMillis && start < it.endMillis }?.speaker
        val top = talk.values.max()
        val tied = talk.filterValues { it == top }.keys
        if (tied.size == 1) return tied.first()
        // A tie (a short "mm" inside someone's sentence) goes to the longer turn.
        return turns.filter { it.speaker in tied && minOf(end, it.endMillis) > maxOf(start, it.startMillis) }
            .maxBy { it.endMillis - it.startMillis }.speaker
    }

    /** A piece shorter than this many words and milliseconds is timing noise: it stays with its neighbour. */
    private const val MIN_WORDS = 2
    private const val MIN_MILLIS = 600L

    /** Joins too-short runs of one speaker into the run before them (or after, at the start of the line). */
    private fun smooth(line: TranscriptLine, speakers: MutableList<Int?>) {
        while (true) {
            val runs = runs(speakers)
            if (runs.size < 2) return
            val short = runs.indexOfFirst { r ->
                r.count() < MIN_WORDS && line.words[r.last].endMillis - line.words[r.first].startMillis < MIN_MILLIS
            }
            if (short < 0) return
            val into = if (short > 0) speakers[runs[short - 1].first] else speakers[runs[short + 1].first]
            for (i in runs[short]) speakers[i] = into
        }
    }

    private fun runs(speakers: List<Int?>): List<IntRange> {
        val groups = mutableListOf<IntRange>()
        var from = 0
        for (i in 1..speakers.size) {
            if (i == speakers.size || speakers[i] != speakers[from]) {
                groups += from until i
                from = i
            }
        }
        return groups
    }

    private fun split(line: TranscriptLine, turns: List<Turn>): List<TranscriptLine> {
        val speakers = line.words.map { main(turns, it.startMillis, it.endMillis) }.toMutableList()
        // Words nobody covers go with the word before them (or after, at the start).
        for (i in speakers.indices) if (speakers[i] == null && i > 0) speakers[i] = speakers[i - 1]
        for (i in speakers.indices.reversed()) if (speakers[i] == null && i < speakers.lastIndex) speakers[i] = speakers[i + 1]

        smooth(line, speakers)
        val groups = runs(speakers)
        if (groups.size == 1) return listOf(line.copy(speaker = speakers[0]))

        val pieces = mutableListOf<TranscriptLine>()
        var textFrom = 0
        for ((g, range) in groups.withIndex()) {
            val textTo = if (g == groups.lastIndex) line.text.length else line.words[range.last].charEnd
            val raw = line.text.substring(textFrom, textTo)
            val lead = raw.length - raw.trimStart().length
            val text = raw.trim()
            val offset = textFrom + lead
            textFrom = textTo
            if (text.isEmpty()) continue
            val words = range.map { line.words[it] }.map { w -> LineWord(w.startMillis, w.endMillis, (w.charEnd - offset).coerceIn(0, text.length)) }
            pieces += TranscriptLine(0, words.first().startMillis, words.last().endMillis, text, speaker = speakers[range.first], words = words)
        }
        return pieces
    }
}
