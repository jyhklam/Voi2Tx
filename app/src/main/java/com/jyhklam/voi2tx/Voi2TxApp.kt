package com.jyhklam.voi2tx

import android.app.Application
import com.jyhklam.voi2tx.capture.CaptureIntents
import com.jyhklam.voi2tx.recording.RecordingController
import com.jyhklam.voi2tx.reminders.ReminderNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class Voi2TxApp : Application() {
    lateinit var container: AppContainer
        private set

    /** Lives as long as the process; used for short background writes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            container.captures.recoverInterruptedRecordings { id -> RecordingController.isRecording(id) }
            // Process start: any camera photo reserved earlier is settled (kept if the camera wrote it).
            container.captures.recoverPreparedPhotos { false }
            // Alarms do not survive every situation (force stop, some battery savers); re-set them on each start.
            container.tasks.reconcile()
            // Installed models are checked (not re-downloaded); interrupted downloads resume; queued recordings run.
            runCatching {
                container.models.reconcile(container.preferences.wifiOnly.value)
                container.workScheduler.processQueue()
            }
        }
        // The search index follows every change to notes, topics and recordings.
        container.search.start(appScope) { container.workScheduler.processQueue() }
        ReminderNotifications.ensureChannel(this)
        CaptureIntents.publishShortcuts(this)
    }
}
