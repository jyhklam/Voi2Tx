package com.jyhklam.voi2tx.speakers

import com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity
import com.jyhklam.voi2tx.data.db.PersonEntity
import com.jyhklam.voi2tx.stt.TranscriptLine

/** How a meeting's speakers are written in prompts, shared text and slides. */
object SpeakerNames {
    /** How the summary prompt names the person who recorded (their to-dos become their own tasks). */
    const val ME = "Me"

    /**
     * Names by speaker number: the person's name ("Me" for the person in prompts when [meAsMe]), or
     * [unnamed] for a speaker nobody has named.
     */
    fun of(
        speakers: List<MeetingSpeakerEntity>,
        people: List<PersonEntity>,
        meAsMe: Boolean,
        unnamed: (Int) -> String,
    ): Map<Int, String> {
        val byId = people.filter { it.deletedAt == null }.associateBy { it.id }
        return speakers.associate { s ->
            val p = s.personId?.let(byId::get)
            s.number to when {
                p == null -> unnamed(s.number)
                p.isMe && meAsMe -> ME
                else -> p.name
            }
        }
    }

    /** A transcript as plain text to copy or share: "time  Name: text" lines under the title. */
    fun transcriptText(title: String, lines: List<TranscriptLine>, names: Map<Int, String>, stamp: (Long) -> String): String =
        title + "\n\n" + lines.joinToString("\n") { line ->
            val who = line.speaker?.let { n -> names[n] }?.let { "$it: " }.orEmpty()
            stamp(line.startMillis) + "  " + who + line.text
        }

    /** Each speaker's share of the talking, in whole percent, most first. */
    fun shares(speakers: List<MeetingSpeakerEntity>, names: Map<Int, String>): List<Pair<String, Int>> {
        val total = speakers.sumOf { it.talkMillis }
        if (total <= 0) return emptyList()
        return speakers.sortedByDescending { it.talkMillis }
            .map { (names[it.number] ?: "") to Math.round(it.talkMillis * 100.0 / total).toInt() }
            .filter { it.first.isNotEmpty() && it.second > 0 }
    }

    /** The names a summary was written with, in a form to compare later: "1=Mr Tan\n2=Speaker 2". */
    fun fingerprint(names: Map<Int, String>): String =
        names.toSortedMap().entries.joinToString("\n") { "${it.key}=${it.value}" }

    /** True when a summary written with [stored] names would now read differently (a speaker was named, renamed or merged). */
    fun namesChanged(stored: String?, now: List<NamedSpeaker>): Boolean {
        if (stored.isNullOrEmpty()) return false
        val current = now.associate { s ->
            s.number to when {
                s.name == null -> "Speaker ${s.number}"
                s.isMe -> ME
                else -> s.name
            }
        }
        return fingerprint(current) != stored
    }
}
