package com.jyhklam.voi2tx

import android.content.Context
import com.jyhklam.voi2tx.ai.AssistantService
import com.jyhklam.voi2tx.ai.ExtractionService
import com.jyhklam.voi2tx.ai.LlamaEngine
import com.jyhklam.voi2tx.ai.LocalLlmProvider
import com.jyhklam.voi2tx.ai.ProviderFactory
import com.jyhklam.voi2tx.ai.ProviderSession
import com.jyhklam.voi2tx.ai.remoteProvider
import com.jyhklam.voi2tx.data.AiMode
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.data.KeystoreSecretStore
import com.jyhklam.voi2tx.models.ModelTask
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
import com.jyhklam.voi2tx.search.SearchIndex
import kotlinx.coroutines.sync.Mutex

/** Hand-written dependency wiring (a DI framework is optional per the architecture). */
class AppContainer(context: Context) {
    val storage = StorageRoots(context.filesDir).also { it.ensureCreated() }
    val database = Voi2TxDatabase.open(context)
    val knowledge = KnowledgeRepository(database)
    val reminderScheduler = AlarmReminderScheduler(context)
    val tasks = TaskRepository(database, knowledge, reminderScheduler)
    val preferences = AppPreferences(context)
    val secrets = KeystoreSecretStore(context)
    val sttEngine = WhisperEngine()
    val llmEngine = LlamaEngine()
    val workScheduler = WorkManagerModelScheduler(context)
    val models = ModelRepository(
        database, storage, sttEngine, ModelDownloader(UrlConnectionSource()), workScheduler,
        freeBytes = { dir ->
            // Counts space Android can free by clearing other apps' caches, as recommended for large files.
            val sm = context.getSystemService(android.os.storage.StorageManager::class.java)
            sm.getAllocatableBytes(sm.getUuidForPath(dir))
        },
        llm = llmEngine,
        embeddings = llmEngine,
    )
    val transcription = TranscriptionService(
        database, storage, models, sttEngine, MediaCodecAudioDecoder(), knowledge, workScheduler,
        language = { preferences.sttLanguage.value },
    )
    val extraction = ExtractionService(database, knowledge, tasks, ProviderFactory { openProvider() }, workScheduler)
    val search = SearchIndex(database, models, llmEngine)
    val assistant = AssistantService(database, search, ProviderFactory { openProvider() })

    /** One local language model in memory at a time: sorting and the assistant take turns. */
    private val localModelLock = Mutex()
    val captures = CaptureRepository(database.captureDao(), storage, onSaved = { id, type ->
        if (type == EntryType.TASK) tasks.fileCaptureAsTask(id) else knowledge.fileContextCapture(id, type ?: EntryType.NOTE)
        // Voice goes to speech-to-text; text goes straight to AI sorting (a no-op while AI is off).
        workScheduler.processQueue()
    })

    /** The provider the person chose, or null while AI sorting is off or not set up. */
    private suspend fun openProvider(): ProviderSession? = when (preferences.aiMode.value) {
        AiMode.OFF -> null
        AiMode.LOCAL -> {
            val row = models.active(ModelTask.LLM)
            if (row == null || llmEngine.problem() != null) {
                null
            } else {
                localModelLock.lock()
                try {
                    val model = llmEngine.load(models.file(row))
                    ProviderSession(LocalLlmProvider(model, "${LlamaEngine.RUNTIME}:${row.modelId}@${row.version}")) {
                        model.close()
                        localModelLock.unlock()
                    }
                } catch (e: Throwable) {
                    localModelLock.unlock()
                    throw e
                }
            }
        }
        AiMode.PROVIDER -> preferences.provider.value?.let { ProviderSession(remoteProvider(it, secrets.get(PROVIDER_KEY))) }
    }

    companion object {
        const val PROVIDER_KEY = "ai.provider.apiKey"
    }
}
