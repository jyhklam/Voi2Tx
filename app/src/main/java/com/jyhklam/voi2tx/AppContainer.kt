package com.jyhklam.voi2tx

import android.content.Context
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.models.ModelDownloader
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.UrlConnectionSource
import com.jyhklam.voi2tx.models.WorkManagerModelScheduler
import com.jyhklam.voi2tx.stt.MediaCodecAudioDecoder
import com.jyhklam.voi2tx.stt.TranscriptionService
import com.jyhklam.voi2tx.stt.WhisperEngine
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.TaskRepository
import com.jyhklam.voi2tx.reminders.AlarmReminderScheduler
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.EntryType

/** Hand-written dependency wiring (a DI framework is optional per the architecture). */
class AppContainer(context: Context) {
    val storage = StorageRoots(context.filesDir).also { it.ensureCreated() }
    val database = Voi2TxDatabase.open(context)
    val knowledge = KnowledgeRepository(database)
    val reminderScheduler = AlarmReminderScheduler(context)
    val tasks = TaskRepository(database, knowledge, reminderScheduler)
    val preferences = AppPreferences(context)
    val sttEngine = WhisperEngine()
    val workScheduler = WorkManagerModelScheduler(context)
    val models = ModelRepository(
        database, storage, sttEngine, ModelDownloader(UrlConnectionSource()), workScheduler,
        freeBytes = { dir ->
            // Counts space Android can free by clearing other apps' caches, as recommended for large files.
            val sm = context.getSystemService(android.os.storage.StorageManager::class.java)
            sm.getAllocatableBytes(sm.getUuidForPath(dir))
        },
    )
    val transcription = TranscriptionService(
        database, storage, models, sttEngine, MediaCodecAudioDecoder(), knowledge, workScheduler,
        language = { preferences.sttLanguage.value },
    )
    val captures = CaptureRepository(database.captureDao(), storage, onSaved = { id, type ->
        if (type == EntryType.TASK) tasks.fileCaptureAsTask(id) else knowledge.fileContextCapture(id, type ?: EntryType.NOTE)
        if (database.captureDao().capture(id)?.kind == "VOICE") workScheduler.processQueue()
    })
}
