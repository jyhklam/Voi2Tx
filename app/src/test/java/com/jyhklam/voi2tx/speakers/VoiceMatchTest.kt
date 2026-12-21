package com.jyhklam.voi2tx.speakers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceMatchTest {
    private val a = floatArrayOf(1f, 0f, 0f)
    private val a2 = floatArrayOf(0.95f, 0.1f, 0f)
    private val b = floatArrayOf(0f, 1f, 0f)
    private val c = floatArrayOf(0f, 0f, 1f)

    private fun wc(window: Int, cluster: Int, v: FloatArray, first: Long, talk: Long = 10_000) = WindowCluster(window, cluster, v, talk, first)

    @Test
    fun theSameVoiceInTwoWindowsIsOneSpeaker() {
        val groups = VoiceMatch.link(listOf(wc(0, 0, a, 0), wc(0, 1, b, 5_000), wc(1, 0, a2, 600_000), wc(1, 1, b, 610_000)), threshold = 0.6f)
        assertEquals(2, groups.size)
        assertEquals(setOf(setOf(0 to 0, 1 to 0), setOf(0 to 1, 1 to 1)), groups.map { g -> g.map { it.window to it.cluster }.toSet() }.toSet())
    }

    @Test
    fun twoClustersOfOneWindowAreNeverMerged() {
        val groups = VoiceMatch.link(listOf(wc(0, 0, a, 0), wc(0, 1, a2, 5_000)), threshold = 0.5f)
        assertEquals(2, groups.size)
    }

    @Test
    fun aKnownVoiceIsNamedAutomatically() {
        val groups = VoiceMatch.link(listOf(wc(0, 0, b, 0), wc(0, 1, a2, 1_000)), threshold = 0.6f)
        val picks = VoiceMatch.pick(groups, listOf(Profile("tan", a)), emptyList(), match = 0.8f)
        val tan = picks.single { it.personId == "tan" }
        assertEquals("AUTO", tan.source)
        assertEquals(2, tan.number) // b speaks first
        assertEquals(0.994f, tan.similarity!!, 0.01f)
        assertNull(picks.single { it.number == 1 }.personId)
    }

    @Test
    fun aWeakMatchStaysUnnamed() {
        val groups = VoiceMatch.link(listOf(wc(0, 0, floatArrayOf(0.6f, 0.8f, 0f), 0)), threshold = 0.6f)
        val picks = VoiceMatch.pick(groups, listOf(Profile("tan", a)), emptyList(), match = 0.8f)
        assertNull(picks.single().personId)
    }

    @Test
    fun onePersonNamesOnlyOneSpeaker() {
        val groups = VoiceMatch.link(listOf(wc(0, 0, a, 0), wc(0, 1, a2, 1_000)), threshold = 0.99f)
        val picks = VoiceMatch.pick(groups, listOf(Profile("tan", a)), emptyList(), match = 0.8f)
        assertEquals(1, picks.count { it.personId == "tan" })
        assertEquals("tan", picks.single { it.number == 1 }.personId) // the closer one
    }

    @Test
    fun aHandNamedSpeakerKeepsItsNameOnFindAgain() {
        val groups = VoiceMatch.link(listOf(wc(0, 0, b, 0), wc(0, 1, a2, 1_000)), threshold = 0.6f)
        // Speaker 1 was named Ali by hand; a profile for Tan matches the same voice better.
        val old = listOf(OldSpeaker(number = 1, personId = "ali", vector = a, manual = true), OldSpeaker(2, "zed", c, manual = false))
        val picks = VoiceMatch.pick(groups, listOf(Profile("tan", a)), old, match = 0.8f)
        val ali = picks.single { it.personId == "ali" }
        assertEquals("MANUAL", ali.source)
        assertEquals(1, ali.oldNumber)
        assertEquals(0, picks.count { it.personId == "tan" })
        assertEquals(0, picks.count { it.personId == "zed" })
    }

    @Test
    fun aHandNamedSpeakerNotHeardAgainIsKept() {
        val groups = VoiceMatch.link(listOf(wc(0, 0, b, 0)), threshold = 0.6f)
        val picks = VoiceMatch.pick(groups, emptyList(), listOf(OldSpeaker(4, "ali", c, manual = true)), match = 0.8f)
        assertEquals(2, picks.size)
        val ali = picks.single { it.personId == "ali" }
        assertEquals(2, ali.number)
        assertEquals(4, ali.oldNumber)
        assertEquals(emptyList<Pair<Int, Int>>(), ali.members)
    }

    @Test
    fun speakersAreNumberedByFirstSpeech() {
        val groups = VoiceMatch.link(listOf(wc(0, 0, a, 9_000), wc(0, 1, b, 2_000), wc(0, 2, c, 5_000)), threshold = 0.6f)
        val picks = VoiceMatch.pick(groups, emptyList(), emptyList(), match = 0.8f)
        assertEquals(listOf(1, 2, 3), picks.map { it.number })
        assertEquals(listOf(listOf(0 to 1), listOf(0 to 2), listOf(0 to 0)), picks.map { it.members })
    }

    @Test
    fun learnThenUnlearnRestoresTheProfile() {
        val p = floatArrayOf(1f, 3f)
        val learned = VoiceMatch.learn(p, 2, floatArrayOf(4f, 0f))
        assertArrayEquals(floatArrayOf(2f, 2f), learned, 1e-6f)
        assertArrayEquals(p, VoiceMatch.unlearn(learned, 3, floatArrayOf(4f, 0f))!!, 1e-5f)
        assertArrayEquals(floatArrayOf(4f, 0f), VoiceMatch.learn(null, 0, floatArrayOf(4f, 0f)), 0f)
        assertNull(VoiceMatch.unlearn(p, 1, p))
    }

    @Test
    fun aboutNPeopleJoinsTheClosestGroups() {
        val groups = VoiceMatch.limit(listOf(listOf(wc(0, 0, a, 0)), listOf(wc(0, 1, b, 1_000)), listOf(wc(0, 2, a2, 2_000))), 2)
        assertEquals(2, groups.size)
        assertEquals(setOf(0, 2), groups.single { it.size == 2 }.map { it.cluster }.toSet())
        assertEquals(3, VoiceMatch.limit(groups + listOf(listOf(wc(1, 0, b, 9_000))), -1).size)
    }
}
