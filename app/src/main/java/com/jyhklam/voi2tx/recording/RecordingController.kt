package com.jyhklam.voi2tx.recording

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the recording UI shows. Owned by [RecordingService], observed by the screens. */
sealed interface RecordingState {
    data object Idle : RecordingState

    data class Active(
        val captureId: String,
        val paused: Boolean,
        /** Recorded time before the current running stretch. */
        val accumulatedMillis: Long,
        /** elapsedRealtime when the current running stretch started; ignored while paused. */
        val runningSince: Long,
        /** True for a meeting recording (its own screen, with bookmarks and photos). */
        val meeting: Boolean = false,
    ) : RecordingState {
        fun elapsedMillis(now: Long = SystemClock.elapsedRealtime()): Long =
            if (paused) accumulatedMillis else accumulatedMillis + (now - runningSince)
    }

    data class Saved(val captureId: String, val durationMillis: Long, val meeting: Boolean = false) : RecordingState

    data class Failed(val message: String) : RecordingState
}

object RecordingController {
    private val _state = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    fun isRecording(captureId: String): Boolean =
        (_state.value as? RecordingState.Active)?.captureId == captureId

    /** The recording being played back, so retention never removes it mid-play. */
    @Volatile
    var playingCaptureId: String? = null

    private var playbackOwner: Any? = null
    private var stopPlaybackOwner: (() -> Unit)? = null

    /** A player starts: any other player stops first, so only one recording plays at a time. */
    @Synchronized
    fun claimPlayback(owner: Any, captureId: String, stop: () -> Unit) {
        val previous = playbackOwner
        val stopPrevious = stopPlaybackOwner
        if (previous != null && previous !== owner) stopPrevious?.invoke()
        playbackOwner = owner
        stopPlaybackOwner = stop
        playingCaptureId = captureId
    }

    /** Recording starts: whatever is playing stops, so the microphone does not pick it up. Main thread. */
    fun stopPlayback() {
        val stop = synchronized(this) { stopPlaybackOwner }
        stop?.invoke()
        synchronized(this) {
            playbackOwner = null
            stopPlaybackOwner = null
            playingCaptureId = null
        }
    }

    @Synchronized
    fun releasePlayback(owner: Any) {
        if (playbackOwner !== owner) return
        playbackOwner = null
        stopPlaybackOwner = null
        playingCaptureId = null
    }

    fun isInUse(captureId: String): Boolean = isRecording(captureId) || playingCaptureId == captureId

    internal fun set(state: RecordingState) {
        _state.value = state
    }

    /** The UI calls this after showing the "Saved" screen. */
    fun acknowledge() {
        if (_state.value is RecordingState.Saved || _state.value is RecordingState.Failed) {
            _state.value = RecordingState.Idle
        }
    }
}
