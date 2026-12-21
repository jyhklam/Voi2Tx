package com.jyhklam.voi2tx.speakers

/** One speaker cluster of one audio window, with its voice profile and when it first spoke. */
class WindowCluster(val window: Int, val cluster: Int, val vector: FloatArray, val talkMillis: Long, val firstMillis: Long)

/** A known person's voice profile. */
class Profile(val personId: String, val vector: FloatArray)

/** A speaker of the meeting's previous speaker run ([manual]: named by the person). */
class OldSpeaker(val number: Int, val personId: String?, val vector: FloatArray?, val manual: Boolean)

/**
 * A speaker of the meeting after this run: its number (by first speech), who it is (null: not
 * known), AUTO or MANUAL, the similarity of an automatic match, its voice profile and talk time,
 * the window clusters it is made of, and the number it had before if it was named by hand.
 */
class SpeakerPick(
    val number: Int,
    val personId: String?,
    val source: String,
    val similarity: Float?,
    val vector: FloatArray,
    val talkMillis: Long,
    val members: List<Pair<Int, Int>>,
    val oldNumber: Int? = null,
)

/** Joins speakers across audio windows, recognises known voices, and keeps voice profiles up to date. */
object VoiceMatch {
    const val AUTO = "AUTO"
    const val MANUAL = "MANUAL"

    /**
     * Joins clusters of different windows that are the same voice: repeatedly the two groups with
     * the highest average similarity (at least [threshold]) merge, never two clusters of one window.
     */
    fun link(clusters: List<WindowCluster>, threshold: Float = SpeakerTuning.LINK_THRESHOLD): List<List<WindowCluster>> {
        val groups = clusters.map { mutableListOf(it) }.toMutableList()
        while (true) {
            var best = -2f
            var bi = -1
            var bj = -1
            for (i in groups.indices) for (j in i + 1 until groups.size) {
                val wi = groups[i].map { it.window }.toSet()
                if (groups[j].any { it.window in wi }) continue
                val sim = average(groups[i], groups[j])
                if (sim > best) { best = sim; bi = i; bj = j }
            }
            if (bi < 0 || best < threshold) break
            groups[bi].addAll(groups[bj])
            groups.removeAt(bj)
        }
        return groups
    }

    /**
     * "About [people] people": joins the two most alike groups, even from one window, until there are
     * no more than [people]. Long meetings are clustered freely per window and limited here, since
     * forcing the number on a window where fewer spoke splits voices. A value below 1 changes nothing.
     */
    fun limit(groups: List<List<WindowCluster>>, people: Int): List<List<WindowCluster>> {
        if (people < 1) return groups
        val out = groups.map { it.toMutableList() }.toMutableList()
        while (out.size > people) {
            var best = -2f
            var bi = 0
            var bj = 1
            for (i in out.indices) for (j in i + 1 until out.size) {
                val sim = average(out[i], out[j])
                if (sim > best) { best = sim; bi = i; bj = j }
            }
            out[bi].addAll(out[bj])
            out.removeAt(bj)
        }
        return out
    }

    private fun average(a: List<WindowCluster>, b: List<WindowCluster>): Float {
        var sum = 0f
        for (x in a) for (y in b) sum += Vectors.cosine(x.vector, y.vector)
        return sum / (a.size * b.size)
    }

    /**
     * Names the groups: first the speakers the person named by hand last time ([old] with manual)
     * claim the group closest to their voice, then known [profiles] do (AUTO). A group gets at most
     * one person and a person at most one group, best pairs first, each at least [match] similar.
     * A hand-named speaker not heard this time is kept (no members) so its lines keep their name.
     */
    fun pick(
        groups: List<List<WindowCluster>>,
        profiles: List<Profile>,
        old: List<OldSpeaker>,
        match: Float = SpeakerTuning.MATCH_THRESHOLD,
    ): List<SpeakerPick> {
        val sorted = groups.sortedBy { g -> g.minOf { it.firstMillis } }
        val vectors = sorted.map { g -> weightedMean(g) }
        val person = arrayOfNulls<String>(sorted.size)
        val source = Array(sorted.size) { AUTO }
        val similarity = arrayOfNulls<Float>(sorted.size)
        val oldNumber = arrayOfNulls<Int>(sorted.size)
        val usedPeople = mutableSetOf<String>()

        val manual = old.filter { it.manual && it.personId != null }
        val manualClaimed = mutableSetOf<Int>()
        pairs(manual.indices.toList(), sorted.indices.toList()) { m, g -> manual[m].vector?.let { Vectors.cosine(it, vectors[g]) } }
            .forEach { (m, g, sim) ->
                if (sim < match || m in manualClaimed || person[g] != null || manual[m].personId in usedPeople) return@forEach
                person[g] = manual[m].personId
                source[g] = MANUAL
                oldNumber[g] = manual[m].number
                manualClaimed += m
                usedPeople += manual[m].personId!!
            }
        pairs(profiles.indices.toList(), sorted.indices.toList()) { p, g -> Vectors.cosine(profiles[p].vector, vectors[g]) }
            .forEach { (p, g, sim) ->
                if (sim < match || person[g] != null || profiles[p].personId in usedPeople) return@forEach
                person[g] = profiles[p].personId
                similarity[g] = sim
                usedPeople += profiles[p].personId
            }

        val picks = sorted.mapIndexed { i, g ->
            SpeakerPick(
                number = i + 1, personId = person[i], source = source[i], similarity = similarity[i], vector = vectors[i],
                talkMillis = g.sumOf { it.talkMillis }, members = g.map { it.window to it.cluster }, oldNumber = oldNumber[i],
            )
        }.toMutableList()
        manual.filterIndexed { m, s -> m !in manualClaimed && s.personId !in usedPeople }.forEach { s ->
            usedPeople += s.personId!!
            picks += SpeakerPick(picks.size + 1, s.personId, MANUAL, null, s.vector ?: FloatArray(0), 0, emptyList(), s.number)
        }
        return picks
    }

    private fun pairs(a: List<Int>, b: List<Int>, sim: (Int, Int) -> Float?): List<Triple<Int, Int, Float>> =
        a.flatMap { x -> b.mapNotNull { y -> sim(x, y)?.let { Triple(x, y, it) } } }.sortedByDescending { it.third }

    private fun weightedMean(g: List<WindowCluster>): FloatArray {
        val out = FloatArray(g.first().vector.size)
        val total = g.sumOf { it.talkMillis }.coerceAtLeast(1)
        for (c in g) {
            val w = if (g.all { it.talkMillis == 0L }) 1f / g.size else c.talkMillis.toFloat() / total
            for (i in out.indices) out[i] += c.vector[i] * w
        }
        return out
    }

    /** Adds one meeting's voice to a profile made of [meetings] meetings (a running average). */
    fun learn(current: FloatArray?, meetings: Int, add: FloatArray): FloatArray {
        if (current == null || meetings <= 0 || current.size != add.size) return add.copyOf()
        return FloatArray(add.size) { (current[it] * meetings + add[it]) / (meetings + 1) }
    }

    /** Takes one meeting's voice back out of a profile; null when nothing would be left. */
    fun unlearn(current: FloatArray, meetings: Int, remove: FloatArray): FloatArray? {
        if (meetings <= 1 || current.size != remove.size) return null
        return FloatArray(current.size) { (current[it] * meetings - remove[it]) / (meetings - 1) }
    }
}
