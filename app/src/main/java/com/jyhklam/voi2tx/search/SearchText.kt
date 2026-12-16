package com.jyhklam.voi2tx.search

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/**
 * Text handling for the search index. SQLite's tokenizers do not split Chinese or Japanese into
 * words, so the index stores normalised text instead: lower case, punctuation turned into spaces,
 * and every CJK character as its own token. A CJK query becomes a phrase of single characters,
 * which matches the same characters in sequence.
 */
object SearchText {
    private val CJK_SCRIPTS = setOf(
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL, Character.UnicodeScript.BOPOMOFO,
    )

    fun isCjk(codePoint: Int): Boolean = Character.UnicodeScript.of(codePoint) in CJK_SCRIPTS

    /** Lower case, NFKC, letters/digits kept, CJK characters split, everything else a space. */
    fun normalise(text: String): String {
        val src = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val out = StringBuilder(src.length + 16)
        var i = 0
        var lastSpace = true
        while (i < src.length) {
            val cp = src.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            val keep = Character.isLetterOrDigit(cp) || type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()
            when {
                keep && isCjk(cp) -> {
                    if (!lastSpace) out.append(' ')
                    out.appendCodePoint(cp).append(' ')
                    lastSpace = true
                }
                keep -> {
                    out.appendCodePoint(cp)
                    lastSpace = false
                }
                !lastSpace -> {
                    out.append(' ')
                    lastSpace = true
                }
            }
        }
        return out.toString().trim()
    }

    /** Query tokens after normalisation; runs of CJK characters stay together as one token group. */
    fun terms(query: String): List<Term> {
        val tokens = normalise(query).split(' ').filter { it.isNotEmpty() }
        val terms = mutableListOf<Term>()
        var cjkRun = mutableListOf<String>()
        fun flush() {
            if (cjkRun.isNotEmpty()) terms += Term(cjkRun.joinToString(" "), cjk = true)
            cjkRun = mutableListOf()
        }
        tokens.forEach { t ->
            if (isCjk(t.codePointAt(0))) {
                cjkRun += t
            } else {
                flush()
                terms += Term(t, cjk = false)
            }
        }
        flush()
        return terms.distinct().take(MAX_TERMS)
    }

    data class Term(val text: String, val cjk: Boolean)

    /**
     * FTS4 MATCH expression: every term must appear (or any, with [anyTerm]). Words of two or more
     * letters also match as prefixes ("plumb" finds "plumber"). Returns null for an empty query.
     */
    fun matchExpression(terms: List<Term>, anyTerm: Boolean = false): String? {
        if (terms.isEmpty()) return null
        val parts = terms.map { t ->
            when {
                t.cjk || t.text.contains(' ') -> "\"${t.text}\""
                t.text.length >= 2 -> "${t.text}*"
                else -> t.text
            }
        }
        return parts.joinToString(if (anyTerm) " OR " else " ")
    }

    /**
     * Splits [text] into passages for the embedding model, at sentence or word boundaries, with a
     * little overlap so a sentence cut in two is still found. Short notes are one passage.
     */
    fun chunks(text: String, maxChars: Int = MAX_CHUNK_CHARS, overlap: Int = CHUNK_OVERLAP): List<IntRange> {
        if (text.isBlank()) return emptyList()
        if (text.length <= maxChars) return listOf(0 until text.length)
        val ranges = mutableListOf<IntRange>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + maxChars, text.length)
            if (end < text.length) {
                val window = text.substring(start, end)
                val sentence = window.indexOfLast { it in SENTENCE_ENDS }
                val space = window.lastIndexOf(' ')
                val cut = when {
                    sentence >= maxChars / 2 -> sentence + 1
                    space >= maxChars / 2 -> space + 1
                    else -> window.length
                }
                end = start + cut
            }
            ranges += start until end
            if (end >= text.length) break
            start = maxOf(end - overlap, start + 1)
            // Start the next passage at a word boundary when there is one nearby.
            val nextSpace = text.indexOf(' ', start)
            if (nextSpace in start until minOf(end, start + overlap)) start = nextSpace + 1
        }
        return ranges
    }

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun pack(vector: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        vector.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    fun unpack(bytes: ByteArray): FloatArray {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { buffer.getFloat() }
    }

    /** A short piece of [text] around the first query term, for result lists. */
    fun snippet(text: String, terms: List<Term>, length: Int = SNIPPET_CHARS): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= length) return flat
        val lower = flat.lowercase(Locale.ROOT)
        val at = terms.asSequence()
            .map { t -> lower.indexOf(t.text.replace(" ", "")) }
            .filter { it >= 0 }
            .minOrNull() ?: 0
        val start = (at - length / 3).coerceIn(0, maxOf(0, flat.length - length))
        val end = minOf(flat.length, start + length)
        return (if (start > 0) "…" else "") + flat.substring(start, end).trim() + (if (end < flat.length) "…" else "")
    }

    const val MAX_TERMS = 12
    /** Fits E5's 512-token limit even for Chinese text, where a character is roughly a token. */
    const val MAX_CHUNK_CHARS = 400
    const val CHUNK_OVERLAP = 60
    const val SNIPPET_CHARS = 160
    private val SENTENCE_ENDS = setOf('.', '!', '?', '\n', '。', '！', '？', '；')
}
