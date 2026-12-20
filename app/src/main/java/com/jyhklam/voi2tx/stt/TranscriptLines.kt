package com.jyhklam.voi2tx.stt

import org.json.JSONArray
import org.json.JSONObject

/** One timed line of a transcript, as speech-to-text gave it (or as the person corrected it). */
data class TranscriptLine(val index: Int, val startMillis: Long, val endMillis: Long, val text: String)

/** Reads and writes the timed lines kept with each transcript version ({start, end, text} in milliseconds). */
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
            val text = o.optString("text").trim()
            if (text.isEmpty()) continue
            out += TranscriptLine(out.size, o.optLong("start"), o.optLong("end"), text)
        }
        return out
    }

    fun toJson(lines: List<TranscriptLine>): String =
        JSONArray(lines.map { JSONObject().put("start", it.startMillis).put("end", it.endMillis).put("text", it.text) }).toString()

    fun join(lines: List<TranscriptLine>): String = joinSegments(lines.map { it.text })
}
