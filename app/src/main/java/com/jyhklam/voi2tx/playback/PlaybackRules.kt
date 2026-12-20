package com.jyhklam.voi2tx.playback

import kotlin.math.abs

/** The agreed player controls for meetings and lectures. */
object PlaybackRules {
    val SPEEDS = listOf(0.8f, 1.0f, 1.1f, 1.25f, 1.5f, 2.0f)

    /** In milliseconds, in the order shown: −10 −5 ▶ +5 +10 +20. */
    val SKIPS = listOf(-10_000L, -5_000L, 5_000L, 10_000L, 20_000L)

    /** Within this of the end, listening again starts from the beginning. */
    const val NEAR_END_MILLIS = 5_000L

    fun skip(position: Long, by: Long, duration: Long): Long = (position + by).coerceIn(0L, duration.coerceAtLeast(0L))

    fun resumeFrom(saved: Long, duration: Long): Long =
        if (saved <= 0L || (duration > 0L && saved >= duration - NEAR_END_MILLIS)) 0L else saved

    fun nearestSpeed(s: Float): Float = SPEEDS.minBy { abs(it - s) }
}
