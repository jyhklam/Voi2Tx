package com.jyhklam.voi2tx.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.Voi2TxApp
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * User-started foreground microphone service (Architecture §4): recording continues with the
 * screen off and stays visible in a notification. The capture row exists before audio is written.
 */
class RecordingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var recorder: MediaRecorder? = null
    /** The meeting's title while a meeting records, shown in the notification. */
    @Volatile private var meetingTitle: String? = null

    private val repository get() = (application as Voi2TxApp).container.captures

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                // Must be called promptly after startForegroundService().
                goForeground(paused = false)
                val topicId = intent.getStringExtra(EXTRA_TOPIC_ID)
                val entryId = intent.getStringExtra(EXTRA_ENTRY_ID)
                val meeting = intent.getStringExtra(EXTRA_MEETING_TYPE)
                    ?.let { runCatching { com.jyhklam.voi2tx.domain.MeetingType.valueOf(it) }.getOrNull() }
                    ?.let { com.jyhklam.voi2tx.data.NewMeeting(it, intent.getStringExtra(EXTRA_MEETING_TITLE)) }
                scope.launch { lock.withLock { start(topicId, entryId, meeting) } }
            }
            ACTION_PAUSE -> scope.launch { lock.withLock { pause() } }
            ACTION_RESUME -> scope.launch { lock.withLock { resume() } }
            ACTION_STOP -> scope.launch { lock.withLock { stop() } }
            ACTION_DISCARD -> scope.launch { lock.withLock { discard() } }
        }
        return START_NOT_STICKY
    }

    private suspend fun start(topicId: String?, entryId: String?, meeting: com.jyhklam.voi2tx.data.NewMeeting? = null) {
        if (RecordingController.state.value is RecordingState.Active) return
        // A meeting or note playing back would be recorded too.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { RecordingController.stopPlayback() }
        try {
            // The topic or entry the user recorded from is stored before any audio (UI/UX §4).
            val (id, file) = repository.beginVoiceCapture(topicId, entryId, meeting)
            meetingTitle = if (meeting != null) (application as Voi2TxApp).container.database.meetingDao().get(id)?.title else null
            file.parentFile?.mkdirs()
            val mr = newRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                // ADTS AAC stays playable even if the app is killed mid-recording.
                setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(CaptureRepository.AUDIO_BIT_RATE)
                setAudioSamplingRate(CaptureRepository.AUDIO_SAMPLE_RATE)
                setAudioChannels(1)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mr
            RecordingController.set(
                RecordingState.Active(id, paused = false, accumulatedMillis = 0, runningSince = SystemClock.elapsedRealtime(), meeting = meeting != null),
            )
            if (meeting != null) goForeground(paused = false)
        } catch (e: Exception) {
            releaseRecorder()
            RecordingController.set(RecordingState.Failed(e.message ?: "Could not start the microphone"))
            finish()
        }
    }

    private fun pause() {
        val active = RecordingController.state.value as? RecordingState.Active ?: return
        if (active.paused) return
        recorder?.pause()
        RecordingController.set(active.copy(paused = true, accumulatedMillis = active.elapsedMillis()))
        goForeground(paused = true)
    }

    private fun resume() {
        val active = RecordingController.state.value as? RecordingState.Active ?: return
        if (!active.paused) return
        recorder?.resume()
        RecordingController.set(active.copy(paused = false, runningSince = SystemClock.elapsedRealtime()))
        goForeground(paused = false)
    }

    private suspend fun stop() {
        val active = RecordingController.state.value as? RecordingState.Active ?: return finish()
        val duration = active.elapsedMillis()
        val cleanStop = runCatching { recorder?.stop() }.isSuccess
        releaseRecorder()
        repository.finishVoiceCapture(active.captureId, duration, interrupted = !cleanStop)
        RecordingController.set(RecordingState.Saved(active.captureId, duration, meeting = active.meeting))
        meetingTitle = null
        finish()
    }

    private suspend fun discard() {
        val active = RecordingController.state.value as? RecordingState.Active ?: return finish()
        runCatching { recorder?.stop() }
        releaseRecorder()
        repository.discardVoiceCapture(active.captureId)
        RecordingController.set(RecordingState.Idle)
        finish()
    }

    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()

    private fun releaseRecorder() {
        runCatching { recorder?.release() }
        recorder = null
    }

    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // If the system stops the service, keep what was recorded rather than lose it.
        val active = RecordingController.state.value as? RecordingState.Active
        if (active != null) {
            runCatching { recorder?.stop() }
            releaseRecorder()
            val duration = active.elapsedMillis()
            RecordingController.set(RecordingState.Saved(active.captureId, duration, meeting = active.meeting))
            meetingTitle = null
            (application as Voi2TxApp).appScope.launch {
                repository.finishVoiceCapture(active.captureId, duration, interrupted = true)
            }
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun goForeground(paused: Boolean) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(paused), type)
    }

    private fun buildNotification(paused: Boolean): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel_recording), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val toggle = if (paused) {
            NotificationCompat.Action(R.drawable.ic_mic, getString(R.string.resume), actionIntent(ACTION_RESUME, 2))
        } else {
            NotificationCompat.Action(R.drawable.ic_pause, getString(R.string.pause), actionIntent(ACTION_PAUSE, 1))
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(if (paused) R.string.notif_paused_title else R.string.notif_recording_title))
            .setContentText(meetingTitle)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setUsesChronometer(!paused)
            .setWhen(System.currentTimeMillis() - ((RecordingController.state.value as? RecordingState.Active)?.elapsedMillis() ?: 0L))
            .addAction(R.drawable.ic_stop, getString(R.string.stop_and_save), actionIntent(ACTION_STOP, 3))
            .addAction(toggle)
            .build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this, requestCode, Intent(this, RecordingService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.jyhklam.voi2tx.action.START"
        const val ACTION_PAUSE = "com.jyhklam.voi2tx.action.PAUSE"
        const val ACTION_RESUME = "com.jyhklam.voi2tx.action.RESUME"
        const val ACTION_STOP = "com.jyhklam.voi2tx.action.STOP"
        const val ACTION_DISCARD = "com.jyhklam.voi2tx.action.DISCARD"

        const val EXTRA_TOPIC_ID = "topicId"
        const val EXTRA_ENTRY_ID = "entryId"
        const val EXTRA_MEETING_TYPE = "meetingType"
        const val EXTRA_MEETING_TITLE = "meetingTitle"

        /** Starts recording a meeting, lecture or other long session. */
        fun startMeeting(context: Context, type: com.jyhklam.voi2tx.domain.MeetingType, title: String?) =
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java).setAction(ACTION_START)
                    .putExtra(EXTRA_MEETING_TYPE, type.name)
                    .putExtra(EXTRA_MEETING_TITLE, title),
            )

        /** Starts recording, optionally inside a topic or appended to an entry. */
        fun start(context: Context, topicId: String? = null, entryId: String? = null) =
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java).setAction(ACTION_START)
                    .putExtra(EXTRA_TOPIC_ID, topicId)
                    .putExtra(EXTRA_ENTRY_ID, entryId),
            )

        fun send(context: Context, action: String) {
            context.startService(Intent(context, RecordingService::class.java).setAction(action))
        }
    }
}
