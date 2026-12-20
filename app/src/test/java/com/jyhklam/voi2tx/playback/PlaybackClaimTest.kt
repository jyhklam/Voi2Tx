package com.jyhklam.voi2tx.playback

import com.jyhklam.voi2tx.recording.RecordingController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Home's quick player and the meeting player stop each other, and what plays is kept from retention. */
class PlaybackClaimTest {
    private val home = Any()
    private val meeting = Any()

    @After
    fun tearDown() {
        RecordingController.releasePlayback(home)
        RecordingController.releasePlayback(meeting)
    }

    @Test
    fun startingOnePlayerStopsTheOther() {
        var homeStopped = 0
        RecordingController.claimPlayback(home, "note") { homeStopped++; RecordingController.releasePlayback(home) }
        assertEquals("note", RecordingController.playingCaptureId)

        RecordingController.claimPlayback(meeting, "meet") {}
        assertEquals(1, homeStopped)
        assertEquals("meet", RecordingController.playingCaptureId)

        RecordingController.releasePlayback(home)
        assertEquals("meet", RecordingController.playingCaptureId)
        RecordingController.releasePlayback(meeting)
        assertNull(RecordingController.playingCaptureId)
    }

    @Test
    fun theSamePlayerMovingToAnotherRecordingDoesNotStopItself() {
        var stopped = 0
        RecordingController.claimPlayback(meeting, "a") { stopped++ }
        RecordingController.claimPlayback(meeting, "b") { stopped++ }
        assertEquals(0, stopped)
        assertEquals("b", RecordingController.playingCaptureId)
    }

    @Test
    fun startingARecordingStopsWhateverIsPlaying() {
        var stopped = 0
        RecordingController.claimPlayback(meeting, "lecture") { stopped++; RecordingController.releasePlayback(meeting) }
        RecordingController.stopPlayback()
        assertEquals(1, stopped)
        assertNull(RecordingController.playingCaptureId)
        RecordingController.stopPlayback()
        assertEquals(1, stopped)
    }
}
