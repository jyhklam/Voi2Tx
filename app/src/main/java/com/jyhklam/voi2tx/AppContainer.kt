package com.jyhklam.voi2tx

import android.content.Context
import kotlinx.coroutines.launch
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
import com.jyhklam.voi2tx.maintenance.BackupWriter
import com.jyhklam.voi2tx.maintenance.Exporter
import com.jyhklam.voi2tx.maintenance.RestorePaths
import com.jyhklam.voi2tx.maintenance.RestoreService
import com.jyhklam.voi2tx.maintenance.RestoreSwap
import com.jyhklam.voi2tx.maintenance.RetentionService
import com.jyhklam.voi2tx.maintenance.StorageInspector
import com.jyhklam.voi2tx.maintenance.UpdateChecker
import com.jyhklam.voi2tx.recording.RecordingController
import kotlinx.coroutines.sync.Mutex
import java.io.File

/** Hand-written dependency wiring (a DI framework is optional per the architecture). */
class AppContainer(context: Context) {
    /** Work that must outlive a screen, such as removing a deleted recording's files after the Undo time. */
    val backgroundScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
    val versionName: String = packageInfo.versionName ?: "?"
    @Suppress("DEPRECATION")
    val versionCode: Long = if (android.os.Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong()
    private val databaseFile: File = context.getDatabasePath(Voi2TxDatabase.FILE_NAME)
    val restorePaths = RestorePaths(File(context.filesDir, "downloads/staging/restore"), StorageRoots(context.filesDir), databaseFile)

    init {
        // A confirmed restore is put in place before anything opens the database (R14).
        RestoreSwap.applyPending(restorePaths, versionCode) { settings -> AppPreferences(context).restore(settings) }
    }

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
        speakerProblem = { com.jyhklam.voi2tx.speakers.SherpaRuntime.problem() },
        speakerCheck = { task, file -> com.jyhklam.voi2tx.speakers.SherpaRuntime.check(task, file) },
    )
    /** Progress of the transcription running now, shown on Home. */
    val transcriptionProgress = com.jyhklam.voi2tx.stt.TranscriptionProgress()
    /** When this app process started: jobs left RUNNING before then were cut off when the app was killed. */
    private val processStartedAt = System.currentTimeMillis()

    val transcription = TranscriptionService(
        database, storage, models, sttEngine, MediaCodecAudioDecoder(), knowledge, workScheduler,
        language = { preferences.sttLanguage.value },
        // Jobs claimed before this process existed were cut off when the app was killed: resume them now.
        processStartedAt = processStartedAt,
        progress = transcriptionProgress,
        speakersReady = { speakersReady() },
    )

    /** True when "Tell speakers apart" is on and both speaker models are installed and can run. */
    private suspend fun speakersReady(): Boolean =
        preferences.tellSpeakersApart.value && com.jyhklam.voi2tx.speakers.SherpaRuntime.problem() == null &&
            models.active(ModelTask.SPEAKER_SEGMENTATION) != null && models.active(ModelTask.SPEAKER_VOICE) != null

    val speakerProgress = com.jyhklam.voi2tx.speakers.SpeakerProgress()

    /** Who spoke when in meetings (v1.2); on the phone only. */
    val speakers by lazy {
        com.jyhklam.voi2tx.speakers.SpeakerService(
            database, MediaCodecAudioDecoder(),
            audioFile = { id ->
                database.captureDao().assetsFor(id).firstOrNull { it.kind == "AUDIO" && it.removedAt == null }
                    ?.let { runCatching { storage.resolve(com.jyhklam.voi2tx.data.StorageRoot.valueOf(it.root), it.path) }.getOrNull() }
                    ?.takeIf { it.isFile && it.length() > 0 }
            },
            engines = com.jyhklam.voi2tx.speakers.SpeakerEngineFactory {
                val segmentation = models.active(ModelTask.SPEAKER_SEGMENTATION)
                val voices = models.active(ModelTask.SPEAKER_VOICE)
                if (segmentation == null || voices == null || com.jyhklam.voi2tx.speakers.SherpaRuntime.problem() != null) null
                else com.jyhklam.voi2tx.speakers.SherpaSpeakerEngine(models.file(segmentation), models.file(voices), WhisperEngine.threadCount())
            },
            scheduler = workScheduler, progress = speakerProgress,
            voiceModel = { models.active(ModelTask.SPEAKER_VOICE)?.let { "${it.modelId}@${it.version}" } },
            processStartedAt = processStartedAt,
            othersWaiting = { modelWaiters.get() > 0 },
        )
    }
    /** Deleting captures from Home, with Undo. */
    val captureDeletion = com.jyhklam.voi2tx.data.CaptureDeletion(
        database, storage, knowledge, tasks, workScheduler,
        requestStop = transcription::requestStop, clearStop = transcription::clearStopRequest,
        later = { delayMillis, work ->
            backgroundScope.launch {
                kotlinx.coroutines.delay(delayMillis)
                runCatching { work() }
            }
        },
    )
    val extraction = ExtractionService(database, knowledge, tasks, ProviderFactory { openProvider() }, workScheduler)
    val search = SearchIndex(database, models, llmEngine)
    val assistant = AssistantService(database, search, ProviderFactory { openProvider() })
    val retention = RetentionService(
        database, storage,
        defaultDays = { preferences.retentionDays.value },
        aiActive = { preferences.aiMode.value != AiMode.OFF },
        isInUse = RecordingController::isInUse,
    )
    val storageInspector = StorageInspector(
        storage, File(context.applicationInfo.dataDir), context.cacheDir, databaseFile,
        appFiles = (listOf(context.applicationInfo.sourceDir) + context.applicationInfo.splitSourceDirs.orEmpty()).map(::File),
    )
    val backup = BackupWriter(
        database, storage, databaseFile, File(context.filesDir, "downloads/staging/backup"), versionName,
        settings = { preferences.snapshot() },
    )
    val restore = RestoreService(
        restorePaths,
        openStaged = { file -> Voi2TxDatabase.openFile(context, file) },
        appVersionCode = versionCode,
        freeBytes = { dir ->
            val sm = context.getSystemService(android.os.storage.StorageManager::class.java)
            sm.getAllocatableBytes(sm.getUuidForPath(dir))
        },
    )
    val exporter = Exporter(database, versionName)
    val updates = UpdateChecker(UrlConnectionSource(), versionName, development = context.packageName.endsWith(".dev"))
    val updateDir = File(context.filesDir, "downloads/pending/update")
    val diagnostics = com.jyhklam.voi2tx.diagnostics.Diagnostics(storage, settings = { preferences.diagnostics.value })
    val appLock = com.jyhklam.voi2tx.security.AppLock(
        enabled = { preferences.appLock.value },
        lockAfterMillis = { preferences.lockAfterSeconds.value * 1000L },
    )

    /** The last few crashes, kept on the phone (code locations only) so their cause can be found. */
    val crashLog = com.jyhklam.voi2tx.diagnostics.CrashLog(java.io.File(context.filesDir, "crashes"))

    /** One local language model in memory at a time: sorting and the assistant take turns. */
    private val localModelLock = Mutex()

    /** How many callers are waiting for the local model; a summary steps aside for them between parts. */
    private val modelWaiters = java.util.concurrent.atomic.AtomicInteger()

    private suspend fun lockModel() {
        if (localModelLock.tryLock()) return
        modelWaiters.incrementAndGet()
        try {
            localModelLock.lock()
        } finally {
            modelWaiters.decrementAndGet()
        }
    }
    val diagnosticsReport = com.jyhklam.voi2tx.diagnostics.DiagnosticsReport(
        diagnostics, settings = { preferences.diagnostics.value },
        device = com.jyhklam.voi2tx.diagnostics.DeviceFacts(android.os.Build.VERSION.SDK_INT, android.os.Build.SUPPORTED_ABIS.toList(), versionName),
        exits = { com.jyhklam.voi2tx.diagnostics.LastExits.read(context) },
        crashes = { crashLog.recent() },
    )
    val benchmark = com.jyhklam.voi2tx.diagnostics.Benchmark(
        stt = {
            models.active(ModelTask.STT)?.takeIf { sttEngine.problem() == null }
                ?.let { com.jyhklam.voi2tx.diagnostics.Loaded("${it.modelId}@${it.version}", sttEngine.load(models.file(it))) }
        },
        llm = {
            models.active(ModelTask.LLM)?.takeIf { llmEngine.problem() == null }?.let { row ->
                // Waits for sorting or the assistant to finish with the model, then holds the turn while it runs.
                lockModel()
                val model = try { llmEngine.load(models.file(row)) } catch (e: Throwable) { localModelLock.unlock(); throw e }
                com.jyhklam.voi2tx.diagnostics.Loaded("${row.modelId}@${row.version}", object : com.jyhklam.voi2tx.ai.LlmModel by model {
                    override fun close() { try { model.close() } finally { localModelLock.unlock() } }
                })
            }
        },
        embedder = {
            models.active(ModelTask.EMBEDDING)?.takeIf { llmEngine.problem() == null }
                ?.let { com.jyhklam.voi2tx.diagnostics.Loaded("${it.modelId}@${it.version}", llmEngine.loadEmbedder(models.file(it))) }
        },
    )
    /** Meeting type names in the person's language, for default meeting titles. */
    private val meetingLabel: (com.jyhklam.voi2tx.domain.MeetingType) -> String = { type ->
        context.getString(
            when (type) {
                com.jyhklam.voi2tx.domain.MeetingType.MEETING -> com.jyhklam.voi2tx.R.string.meeting_type_meeting
                com.jyhklam.voi2tx.domain.MeetingType.LECTURE -> com.jyhklam.voi2tx.R.string.meeting_type_lecture
                com.jyhklam.voi2tx.domain.MeetingType.OTHER -> com.jyhklam.voi2tx.R.string.meeting_type_other
            },
        )
    }
    val meetings = com.jyhklam.voi2tx.data.MeetingRepository(database, storage, label = meetingLabel)
    val captures = CaptureRepository(database.captureDao(), storage, onSaved = { id, type ->
        if (type == EntryType.TASK) tasks.fileCaptureAsTask(id) else knowledge.fileContextCapture(id, type ?: EntryType.NOTE)
        // Voice goes to speech-to-text; text goes straight to AI sorting (a no-op while AI is off).
        workScheduler.processQueue()
    }, meetingLabel = meetingLabel)

    /** Bookmarks and photos while a meeting records, at the recording's own position. */
    val meetingMarks = com.jyhklam.voi2tx.recording.MeetingMarks(meetings, captures) {
        com.jyhklam.voi2tx.recording.MeetingMarks.positionOf(com.jyhklam.voi2tx.recording.RecordingController.state.value)
    }

    /** Meeting playback; main thread, and it carries on with the screen off. */
    val meetingPlayer by lazy {
        com.jyhklam.voi2tx.playback.MeetingPlayer(context, preferences, meetings, kotlinx.coroutines.MainScope())
    }

    /** The provider the person chose, or null while AI sorting is off or not set up. */
    private suspend fun openProvider(): ProviderSession? = when (preferences.aiMode.value) {
        AiMode.OFF -> null
        AiMode.LOCAL -> openLocalModel()
        AiMode.PROVIDER -> preferences.provider.value?.let { ProviderSession(remoteProvider(it, secrets.get(PROVIDER_KEY))) }
    }

    /** The on-phone model, or null when none is installed or it can't run here. Never an online provider. */
    private suspend fun openLocalModel(): ProviderSession? {
        val row = models.active(ModelTask.LLM)
        if (row == null || llmEngine.problem() != null) return null
        lockModel()
        try {
            val model = llmEngine.load(models.file(row))
            return ProviderSession(LocalLlmProvider(model, "${LlamaEngine.RUNTIME}:${row.modelId}@${row.version}")) {
                model.close()
                localModelLock.unlock()
            }
        } catch (e: Throwable) {
            localModelLock.unlock()
            throw e
        }
    }

    /** True when meeting summaries can be written: AI is on and an on-phone model can run. */
    private suspend fun localModelReady(): Boolean =
        preferences.aiMode.value != AiMode.OFF && models.active(ModelTask.LLM) != null && llmEngine.problem() == null

    val summaryProgress = com.jyhklam.voi2tx.ai.SummaryProgress()

    /** Meeting summaries: the on-phone model only, even when an online provider is set up for AI sorting. */
    val summaries = com.jyhklam.voi2tx.ai.SummaryService(
        database,
        ProviderFactory { if (preferences.aiMode.value == AiMode.OFF) null else openLocalModel() },
        workScheduler, summaryProgress, available = { localModelReady() },
        processStartedAt = processStartedAt,
        othersWaiting = { modelWaiters.get() > 0 },
    )

    /** Naming and fixing meeting speakers, and the People list (v1.2). */
    val speakerNames by lazy {
        com.jyhklam.voi2tx.speakers.SpeakerRepository(database, voiceModel = { models.active(ModelTask.SPEAKER_VOICE)?.let { "${it.modelId}@${it.version}" } })
    }

    /** Speakers on the meeting screen: finding, naming, and the one-time download offer. */
    val speakerFeature by lazy {
        val installed = kotlinx.coroutines.flow.combine(
            models.observeActive(ModelTask.SPEAKER_SEGMENTATION), models.observeActive(ModelTask.SPEAKER_VOICE),
        ) { a, b -> a != null && b != null && com.jyhklam.voi2tx.speakers.SherpaRuntime.problem() == null }
        com.jyhklam.voi2tx.speakers.SpeakerFeature(
            names = speakerNames,
            service = { speakers },
            progress = speakerProgress.current,
            available = kotlinx.coroutines.flow.combine(preferences.tellSpeakersApart, installed) { on, ok -> on && ok },
            offerDownload = kotlinx.coroutines.flow.combine(preferences.tellSpeakersApart, preferences.speakerOfferDismissed, installed) { on, dismissed, ok ->
                on && !dismissed && !ok && com.jyhklam.voi2tx.speakers.SherpaRuntime.problem() == null
            },
            download = { downloadSpeakerModels() },
            dismissOffer = preferences::dismissSpeakerOffer,
        )
    }

    /** Downloads both speaker models (they work only together). */
    suspend fun downloadSpeakerModels() {
        for (task in listOf(ModelTask.SPEAKER_SEGMENTATION, ModelTask.SPEAKER_VOICE)) {
            if (models.active(task) != null) continue
            val entry = com.jyhklam.voi2tx.models.ModelCatalog.all.first { it.task == task && it.recommended }
            runCatching { models.requestDownload(entry.modelId, entry.packageVersion, preferences.wifiOnly.value) }
        }
    }

    /** Sends a summary's to-dos to Tasks when the person taps. */
    val summaryTasks = com.jyhklam.voi2tx.data.SummaryTasks(database, tasks)

    /** Meeting slides: written as editable PowerPoint files into Documents/Voi2Tx/Meeting Notes. */
    val slidesExporter = com.jyhklam.voi2tx.slides.SlidesExporter(
        database, meetings, com.jyhklam.voi2tx.slides.DocumentSink.forDevice(context), captures::photoFile,
        labels = { slideLabels(context) },
    )

    private fun slideLabels(context: Context): com.jyhklam.voi2tx.slides.SlideLabels {
        fun t(id: Int) = context.getString(id)
        return com.jyhklam.voi2tx.slides.SlideLabels(
            types = com.jyhklam.voi2tx.domain.MeetingType.entries.associateWith(meetingLabel),
            overview = t(com.jyhklam.voi2tx.R.string.summary_overview),
            sections = mapOf(
                com.jyhklam.voi2tx.domain.SectionKind.KEY_POINTS to t(com.jyhklam.voi2tx.R.string.summary_key_points),
                com.jyhklam.voi2tx.domain.SectionKind.DECISIONS to t(com.jyhklam.voi2tx.R.string.summary_decisions),
                com.jyhklam.voi2tx.domain.SectionKind.TODOS to t(com.jyhklam.voi2tx.R.string.summary_todos),
                com.jyhklam.voi2tx.domain.SectionKind.OPEN_QUESTIONS to t(com.jyhklam.voi2tx.R.string.summary_open_questions),
                com.jyhklam.voi2tx.domain.SectionKind.KEY_IDEAS to t(com.jyhklam.voi2tx.R.string.summary_key_ideas),
                com.jyhklam.voi2tx.domain.SectionKind.DEFINITIONS to t(com.jyhklam.voi2tx.R.string.summary_definitions),
                com.jyhklam.voi2tx.domain.SectionKind.REVISION_QUESTIONS to t(com.jyhklam.voi2tx.R.string.summary_revision_questions),
            ),
            continued = t(com.jyhklam.voi2tx.R.string.slides_continued),
            todoHeader = listOf(
                t(com.jyhklam.voi2tx.R.string.slides_todo),
                t(com.jyhklam.voi2tx.R.string.slides_owner),
                t(com.jyhklam.voi2tx.R.string.slides_due),
            ),
            bookmarks = t(com.jyhklam.voi2tx.R.string.slides_bookmarks),
            photo = t(com.jyhklam.voi2tx.R.string.slides_photo),
            details = t(com.jyhklam.voi2tx.R.string.slides_details),
            minutes = t(com.jyhklam.voi2tx.R.string.length_min),
            hoursMinutes = t(com.jyhklam.voi2tx.R.string.length_hours),
            writtenBy = t(com.jyhklam.voi2tx.R.string.slides_written_by),
            mistakes = t(com.jyhklam.voi2tx.R.string.slides_mistakes),
            agreedBy = t(com.jyhklam.voi2tx.R.string.slides_agreed_by),
            speakers = t(com.jyhklam.voi2tx.R.string.slides_speakers),
            unnamed = t(com.jyhklam.voi2tx.R.string.speaker_n),
        )
    }

    companion object {
        const val PROVIDER_KEY = "ai.provider.apiKey"
    }
}
