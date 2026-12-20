package com.jyhklam.voi2tx.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRulesTest {
    @Test
    fun skipIsClampedToTheRecording() {
        assertEquals(0L, PlaybackRules.skip(position = 3_000, by = -10_000, duration = 60_000))
        assertEquals(60_000L, PlaybackRules.skip(position = 50_000, by = 20_000, duration = 60_000))
        assertEquals(35_000L, PlaybackRules.skip(position = 30_000, by = 5_000, duration = 60_000))
        assertEquals(listOf(-10_000L, -5_000L, 5_000L, 10_000L, 20_000L), PlaybackRules.SKIPS)
    }

    @Test
    fun nearTheEndStartsAgainFromTheBeginning() {
        assertEquals(0L, PlaybackRules.resumeFrom(saved = 57_000, duration = 60_000))
        assertEquals(40_000L, PlaybackRules.resumeFrom(saved = 40_000, duration = 60_000))
        assertEquals(0L, PlaybackRules.resumeFrom(saved = -5, duration = 60_000))
    }

    @Test
    fun speedsAreTheAgreedSix() {
        assertEquals(listOf(0.8f, 1.0f, 1.1f, 1.25f, 1.5f, 2.0f), PlaybackRules.SPEEDS)
    }

    @Test
    fun anUnknownSavedSpeedFallsBackToTheNearest() {
        assertEquals(1.25f, PlaybackRules.nearestSpeed(1.3f))
        assertEquals(2.0f, PlaybackRules.nearestSpeed(3f))
        assertEquals(0.8f, PlaybackRules.nearestSpeed(0.5f))
        assertEquals(1.1f, PlaybackRules.nearestSpeed(1.1f))
    }
}
