package com.jyhklam.voi2tx.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.data.MeetingRepository
import com.jyhklam.voi2tx.recording.RecordingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

data class MeetingPlayState(
    val captureId: String,
    val playing: Boolean,
    val positionMillis: Long,
    val durationMillis: Long,
    val speed: Float,
)

/**
 * The meeting player the screens use. It talks to [MeetingPlaybackService], so playback carries on with the
 * screen off. Where you stopped listening is saved on pause and stop, and every 10 s while playing.
 * Call it on the main thread.
 */
class MeetingPlayer(
    private val context: Context,
    private val preferences: AppPreferences,
    private val meetings: MeetingRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<MeetingPlayState?>(null)
    val state: StateFlow<MeetingPlayState?> = _state.asStateFlow()

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var ticker: Job? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refresh()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) {
                if (player.isPlaying) tick() else save()
            }
        }
    }

    /**
     * Plays [captureId]; the same meeting resumes, a different one starts where it was last left, or at
     * [startAt] when given (a tapped transcript line or mark).
     */
    fun play(captureId: String, audioFile: File, title: String, startAt: Long? = null) {
        val current = _state.value
        val c = controller
        if (current?.captureId == captureId && c != null) {
            startAt?.let { c.seekTo(it) }
            c.play()
            return
        }
        scope.launch {
            if (current != null) stop()
            val meeting = meetings.observe(captureId).first()
            val start = startAt?.coerceAtLeast(0L) ?: PlaybackRules.resumeFrom(meeting?.listenedMillis ?: 0L, meeting?.durationMillis ?: 0L)
            RecordingController.claimPlayback(this@MeetingPlayer, captureId) { stop() }
            _state.value = MeetingPlayState(captureId, playing = false, positionMillis = start, durationMillis = meeting?.durationMillis ?: 0L, speed = preferences.playbackSpeed.value)
            withController { mc ->
                if (_state.value?.captureId != captureId) return@withController
                val item = MediaItem.Builder()
                    .setMediaId(captureId)
                    .setUri(Uri.fromFile(audioFile))
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                    .build()
                mc.setMediaItem(item, start)
                mc.setPlaybackSpeed(preferences.playbackSpeed.value)
                mc.prepare()
                mc.play()
            }
        }
    }

    fun pause() {
        controller?.pause()
    }

    fun seekTo(millis: Long) {
        val c = controller ?: return
        c.seekTo(millis.coerceAtLeast(0L))
        refresh()
    }

    fun skip(by: Long) {
        val c = controller ?: return
        val duration = c.duration.takeIf { it > 0 } ?: (_state.value?.durationMillis ?: 0L)
        seekTo(PlaybackRules.skip(c.currentPosition, by, duration))
    }

    fun setSpeed(speed: Float) {
        val s = PlaybackRules.nearestSpeed(speed)
        preferences.setPlaybackSpeed(s)
        controller?.setPlaybackSpeed(s)
        _state.value = _state.value?.copy(speed = s)
    }

    /** Stops and forgets the current meeting; deleting a meeting that is playing calls this. */
    fun stop() {
        if (_state.value == null) return
        save()
        ticker?.cancel()
        ticker = null
        _state.value = null
        controller?.let {
            it.removeListener(listener)
            it.stop()
            it.clearMediaItems()
        }
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
        RecordingController.releasePlayback(this)
    }

    /** Stops only if [captureId] is the one playing. */
    fun stopIf(captureId: String) {
        if (_state.value?.captureId == captureId) stop()
    }

    private fun withController(then: (MediaController) -> Unit) {
        controller?.let { return then(it) }
        val token = SessionToken(context, ComponentName(context, MeetingPlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        f.addListener({
            if (future !== f) return@addListener
            val mc = runCatching { f.get() }.getOrNull() ?: run { stop(); return@addListener }
            controller = mc
            mc.addListener(listener)
            then(mc)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun refresh() {
        val c = controller ?: return
        val s = _state.value ?: return
        _state.value = s.copy(
            playing = c.isPlaying,
            positionMillis = c.currentPosition.coerceAtLeast(0L),
            durationMillis = c.duration.takeIf { it > 0 } ?: s.durationMillis,
        )
    }

    private fun save() {
        val s = _state.value ?: return
        val position = controller?.currentPosition ?: s.positionMillis
        scope.launch { meetings.saveListened(s.captureId, position) }
    }

    /** Moves the position bar while playing and saves the position every 10 s. */
    private fun tick() {
        ticker?.cancel()
        ticker = scope.launch {
            var sinceSave = 0L
            while (controller?.isPlaying == true) {
                refresh()
                delay(TICK_MILLIS)
                sinceSave += TICK_MILLIS
                if (sinceSave >= SAVE_EVERY_MILLIS) {
                    sinceSave = 0
                    save()
                }
            }
        }
    }

    private companion object {
        const val TICK_MILLIS = 250L
        const val SAVE_EVERY_MILLIS = 10_000L
    }
}
