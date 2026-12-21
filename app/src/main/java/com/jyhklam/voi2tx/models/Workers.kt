package com.jyhklam.voi2tx.models

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.Voi2TxApp
import java.util.concurrent.TimeUnit

/** WorkManager-backed scheduling: work survives the app being closed and the phone restarting. */
class WorkManagerModelScheduler(private val context: Context) : ModelWorkScheduler {
    private val wm get() = WorkManager.getInstance(context)

    override fun download(modelId: String, version: String, wifiOnly: Boolean) {
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(KEY_MODEL to modelId, KEY_VERSION to version))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        wm.enqueueUniqueWork(downloadName(modelId, version), ExistingWorkPolicy.KEEP, request)
    }

    override fun cancelDownload(modelId: String, version: String) {
        wm.cancelUniqueWork(downloadName(modelId, version))
    }

    override fun processQueue(delayMillis: Long) {
        val builder = OneTimeWorkRequestBuilder<TranscriptionWorker>()
        if (delayMillis > 0) {
            builder.setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
        } else {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }
        // APPEND_OR_REPLACE: a capture saved while a run is going gets its own run afterwards.
        wm.enqueueUniqueWork(TRANSCRIBE_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, builder.build())
    }

    companion object {
        const val KEY_MODEL = "model"
        const val KEY_VERSION = "version"
        const val TRANSCRIBE_WORK = "transcribe"
        fun downloadName(modelId: String, version: String) = "model-download:$modelId:$version"
    }
}

class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val modelId = inputData.getString(WorkManagerModelScheduler.KEY_MODEL) ?: return Result.failure()
        val version = inputData.getString(WorkManagerModelScheduler.KEY_VERSION) ?: return Result.failure()
        val container = (applicationContext as Voi2TxApp).container
        runCatching { setForeground(getForegroundInfo()) }
        return when (container.models.runDownload(modelId, version, isStopped = { isStopped })) {
            DownloadOutcome.Done -> Result.success()
            DownloadOutcome.Failed -> Result.failure()
            DownloadOutcome.Retry, DownloadOutcome.Stopped -> Result.retry()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(applicationContext, NOTIFICATION_DOWNLOAD, applicationContext.getString(R.string.model_downloading_notification))
}

/**
 * Background processing: speech-to-text, then AI sorting of what was transcribed or typed, then
 * search vectors for anything new. The class keeps its first name because WorkManager stores it
 * with queued work.
 */
class TranscriptionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as Voi2TxApp).container
        // A pinned "Transcribing" notification makes this a foreground service, so Android does not stop a
        // long recording's transcription in the background. Android may refuse while the app is in the
        // background; the work then runs as ordinary background work and still resumes where it stopped.
        runCatching { setForeground(getForegroundInfo()) }
        var shown = -1
        container.transcription.runPending(isStopped = { isStopped }) { percent ->
            // Keeps the notification's progress current, in steps of 5%.
            val step = percent / 5 * 5
            if (step != shown) {
                shown = step
                runCatching { setForegroundAsync(foregroundInfo(applicationContext, NOTIFICATION_TRANSCRIBE, applicationContext.getString(R.string.transcribing_notification), step)) }
            }
        }
        if (!isStopped) container.extraction.runPending(isStopped = { isStopped })
        // Meeting summaries come after quick notes are transcribed and sorted. When a summary steps aside
        // for a new quick note, that note goes next, then the summary carries on (a few rounds at most).
        var rounds = 0
        // Speakers are found before the summary (it waits for them), with the same stepping aside.
        while (!isStopped && rounds++ < 5) {
            container.speakers.runPending(isStopped = { isStopped })
            var aside = container.speakers.steppedAside
            if (!aside && !isStopped) {
                container.summaries.runPending(isStopped = { isStopped })
                aside = container.summaries.steppedAside
            }
            if (!aside || isStopped) break
            container.transcription.runPending(isStopped = { isStopped }) {}
            if (!isStopped) container.extraction.runPending(isStopped = { isStopped })
        }
        // Meaning search: vectors for new or edited records, when a search model is active.
        if (!isStopped) runCatching { container.search.embedPending(isStopped = { isStopped }) }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(applicationContext, NOTIFICATION_TRANSCRIBE, applicationContext.getString(R.string.transcribing_notification))
}

private const val CHANNEL = "processing"
private const val NOTIFICATION_DOWNLOAD = 2001
private const val NOTIFICATION_TRANSCRIBE = 2002

private fun foregroundInfo(context: Context, id: Int, text: String, percent: Int? = null): ForegroundInfo {
    val nm = context.getSystemService(NotificationManager::class.java)
    if (nm.getNotificationChannel(CHANNEL) == null) {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.processing_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }
    val notification: Notification = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_mic)
        .setContentTitle(text)
        .setOngoing(true)
        .setSilent(true)
        .setProgress(100, percent ?: 0, percent == null)
        .apply { if (percent != null) setContentText("$percent%") }
        .build()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
        ForegroundInfo(id, notification)
    }
}

/** Once a day: removes recordings whose retention period has ended (R13). Never touches transcripts or notes. */
class MaintenanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as Voi2TxApp).container
        runCatching { container.retention.sweep() }
        runCatching { container.captureDeletion.purgeFiles() }
        return Result.success()
    }

    companion object {
        private const val NAME = "maintenance-daily"

        fun schedule(context: Context) {
            val request = androidx.work.PeriodicWorkRequestBuilder<MaintenanceWorker>(1, java.util.concurrent.TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            androidx.work.WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(NAME, androidx.work.ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
