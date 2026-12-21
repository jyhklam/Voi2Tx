package com.jyhklam.voi2tx.stt

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Where a word ends in its line's text ([charEnd], exclusive) and when it was said. */
data class LineWord(val startMillis: Long, val endMillis: Long, val charEnd: Int)

/**
 * One timed line of a transcript, as speech-to-text gave it (or as the person corrected it).
 * [speaker] is the meeting's speaker number (null: not known); [manual] means the person set the
 * speaker or split the line by hand, so automatic speaker runs leave it alone. [words] are the
 * word timings speech-to-text gave; a line whose text was edited has none.
 */
data class TranscriptLine(
    val index: Int,
    val startMillis: Long,
    val endMillis: Long,
    val text: String,
    val speaker: Int? = null,
    val manual: Boolean = false,
    val words: List<LineWord> = emptyList(),
)

/** Reads and writes the timed lines kept with each transcript version ({start, end, text, spk, manual, w} in milliseconds). */
object TranscriptLines {
    /** The lines of [segmentsJson]; without times, the whole [fallbackText] is one line at 0. Blank lines are left out. */
    fun parse(segmentsJson: String?, fallbackText: String): List<TranscriptLine> {
        val array = segmentsJson?.let { runCatching { JSONArray(it) }.getOrNull() }
        if (array == null || array.length() == 0) {
            val text = fallbackText.trim()
            return if (text.isEmpty()) emptyList() else listOf(TranscriptLine(0, 0, 0, text))
        }
        val out = mutableListOf<TranscriptLine>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val raw = o.optString("text")
            val text = raw.trim()
            if (text.isEmpty()) continue
            val lead = raw.length - raw.trimStart().length
            out += TranscriptLine(
                out.size, o.optLong("start"), o.optLong("end"), text,
                speaker = if (o.has("spk") && !o.isNull("spk")) o.optInt("spk") else null,
                manual = o.optBoolean("manual", false),
                words = parseWords(o.optJSONArray("w"), lead, text.length),
            )
        }
        return out
    }

    private fun parseWords(w: JSONArray?, lead: Int, length: Int): List<LineWord> {
        if (w == null) return emptyList()
        val out = ArrayList<LineWord>(w.length())
        for (i in 0 until w.length()) {
            val a = w.optJSONArray(i) ?: return emptyList()
            out += LineWord(a.optLong(0), a.optLong(1), (a.optInt(2) - lead).coerceIn(0, length))
        }
        return out
    }

    fun toJson(lines: List<TranscriptLine>): String = JSONArray(lines.map { toJson(it) }).toString()

    fun toJson(line: TranscriptLine): JSONObject = JSONObject()
        .put("start", line.startMillis).put("end", line.endMillis).put("text", line.text).apply {
            line.speaker?.let { put("spk", it) }
            if (line.manual) put("manual", true)
            if (line.words.isNotEmpty()) put("w", JSONArray(line.words.map { JSONArray().put(it.startMillis).put(it.endMillis).put(it.charEnd) }))
        }

    fun join(lines: List<TranscriptLine>): String = joinSegments(lines.map { it.text })

    /**
     * Groups recogniser tokens into words. Bytes are carried over until they form whole
     * characters; a word starts after a space, and each CJK character is a word of its own.
     */
    fun words(tokens: List<SttToken>): List<SttWord> {
        val out = mutableListOf<SttWord>()
        val pending = java.io.ByteArrayOutputStream()
        val pendingStarts = mutableListOf<Pair<Int, Long>>() // (byte offset in pending, token start)
        val current = StringBuilder()
        var start = 0L
        var end = 0L
        fun flush() {
            if (current.isNotEmpty()) out += SttWord(start, end, current.toString())
            current.clear()
        }
        for (t in tokens) {
            pendingStarts += pending.size() to t.startMillis
            pending.write(t.bytes)
            val piece = decodeWhole(pending.toByteArray()) ?: continue
            pending.reset()
            var offset = 0
            for (ch in piece) {
                // A character is timed from the token its first byte came in.
                val charStart = pendingStarts.last { it.first <= offset }.second
                offset += ch.toString().toByteArray().size
                when {
                    ch.isWhitespace() -> flush()
                    isCjk(ch) -> {
                        flush()
                        out += SttWord(charStart, t.endMillis, ch.toString())
                    }
                    else -> {
                        if (current.isEmpty()) start = charStart
                        current.append(ch)
                        end = t.endMillis
                    }
                }
            }
            pendingStarts.clear()
        }
        flush()
        return out
    }

    /** Where each of [words] ends in [text], found in order (words not found are left out). */
    fun lineWords(text: String, words: List<SttWord>): List<LineWord> {
        var cursor = 0
        val out = mutableListOf<LineWord>()
        for (w in words) {
            val at = text.indexOf(w.text, cursor)
            if (at < 0) continue
            cursor = at + w.text.length
            out += LineWord(w.startMillis, w.endMillis, cursor)
        }
        return out
    }

    private fun decodeWhole(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    fun isCjk(c: Char): Boolean {
        val block = Character.UnicodeBlock.of(c)
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
            block == Character.UnicodeBlock.HIRAGANA || block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.HANGUL_SYLLABLES
    }
}
