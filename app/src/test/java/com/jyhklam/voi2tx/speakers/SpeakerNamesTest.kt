package com.jyhklam.voi2tx.speakers

import com.jyhklam.voi2tx.data.db.MeetingSpeakerEntity
import com.jyhklam.voi2tx.data.db.PersonEntity
import com.jyhklam.voi2tx.stt.TranscriptLine
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerNamesTest {
    private val people = listOf(
        PersonEntity("tan", "Mr Tan", false, 1, 1, null),
        PersonEntity("me", "Joy", true, 1, 1, null),
    )
    private val speakers = listOf(
        MeetingSpeakerEntity("m", 1, "tan", null, 1, "AUTO", 0.9f),
        MeetingSpeakerEntity("m", 2, null, null, 1, "AUTO", null),
        MeetingSpeakerEntity("m", 3, "me", null, 1, "MANUAL", null),
    )

    @Test
    fun namesForPromptsSayMe() {
        assertEquals(mapOf(1 to "Mr Tan", 2 to "Speaker 2", 3 to "Me"), SpeakerNames.of(speakers, people, meAsMe = true) { "Speaker $it" })
        assertEquals("Joy", SpeakerNames.of(speakers, people, meAsMe = false) { "Speaker $it" }[3])
    }

    @Test
    fun sharedTranscriptCarriesNames() {
        val lines = listOf(
            TranscriptLine(0, 1_000, 2_000, "Hello", speaker = 1),
            TranscriptLine(1, 3_000, 4_000, "Hi", speaker = 2),
            TranscriptLine(2, 5_000, 6_000, "Plain"),
        )
        val names = SpeakerNames.of(speakers, people, meAsMe = false) { "Speaker $it" }
        assertEquals(
            "Weekly\n\n0:01  Mr Tan: Hello\n0:03  Speaker 2: Hi\n0:05  Plain",
            SpeakerNames.transcriptText("Weekly", lines, names) { "0:%02d".format(it / 1000) },
        )
    }

    @Test
    fun aSummaryIsOutOfDateOnlyWhenANameItUsedChanged() {
        val now = listOf(
            NamedSpeaker(1, "tan", "Mr Tan", false, false, 1),
            NamedSpeaker(2, null, null, false, false, 1),
            NamedSpeaker(3, "me", "Joy", true, false, 1),
        )
        assertEquals(false, SpeakerNames.namesChanged("1=Mr Tan\n2=Speaker 2\n3=Me", now))
        assertEquals(true, SpeakerNames.namesChanged("1=Speaker 1\n2=Speaker 2\n3=Me", now))
        // Written before v1.2, or without speakers: nothing to compare.
        assertEquals(false, SpeakerNames.namesChanged(null, now))
        assertEquals(false, SpeakerNames.namesChanged("", now))
    }
}
