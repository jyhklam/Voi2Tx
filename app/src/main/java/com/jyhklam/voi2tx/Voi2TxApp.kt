package com.jyhklam.voi2tx

import android.app.Application
import com.jyhklam.voi2tx.capture.CaptureIntents
import com.jyhklam.voi2tx.maintenance.RestoreSwap
import com.jyhklam.voi2tx.models.MaintenanceWorker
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
        // Saves where a crash happened (no messages), so Settings → Diagnostics can show it.
        container.crashLog.install()
        // Optional local diagnostics; everything stays off (nothing written) until switched on in Settings.
        com.jyhklam.voi2tx.diagnostics.Monitor.sink = container.diagnostics
        appScope.launch {
            // After a restore: the restored data opened, so finish it (search rebuilt, provider key asked for again).
            if (RestoreSwap.awaitingFinish(container.restorePaths)) {
                if (runCatching { container.database.maintenanceDao().captureCount() }.isSuccess) {
                    RestoreSwap.finish(container.restorePaths)
                    runCatching { container.secrets.put(AppContainer.PROVIDER_KEY, null) }
                    runCatching { container.search.rebuild() }
                }
            }
            container.captures.recoverInterruptedRecordings { id -> RecordingController.isRecording(id) }
            // Process start: any camera photo reserved earlier is settled (kept if the camera wrote it).
            container.captures.recoverPreparedPhotos { false }
            // Alarms do not survive every situation (force stop, some battery savers); re-set them on each start.
            container.tasks.reconcile()
            // Installed models are checked (not re-downloaded); interrupted downloads resume; queued recordings run.
            // Recordings past their retention period are removed (never transcripts or notes).
            runCatching { container.retention.sweep() }
            // Captures deleted just before the app was closed: their Undo time is over, so their files go now.
            runCatching { container.captureDeletion.purgeFiles() }
            // ...and those deleted in the last few seconds, once their Undo time is over.
            kotlinx.coroutines.delay(com.jyhklam.voi2tx.data.CaptureDeletion.UNDO_WINDOW_MILLIS + 500)
            runCatching { container.captureDeletion.purgeFiles() }
            runCatching {
                container.models.reconcile(container.preferences.wifiOnly.value)
                container.workScheduler.processQueue()
            }
        }
        // The search index follows every change to notes, topics and recordings.
        container.search.start(appScope) { container.workScheduler.processQueue() }
        // WorkManager starts through androidx.startup; where it is not available (tests) the daily sweep is skipped.
        runCatching { MaintenanceWorker.schedule(this) }
        ReminderNotifications.ensureChannel(this)
        CaptureIntents.publishShortcuts(this)
    }
}
