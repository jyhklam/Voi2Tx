package com.jyhklam.voi2tx.models

import androidx.room.withTransaction
import com.jyhklam.voi2tx.ai.EmbeddingEngine
import com.jyhklam.voi2tx.ai.LlmEngine
import com.jyhklam.voi2tx.ai.isUnitVector
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.ModelInventoryEntity
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.stt.EngineProblem
import com.jyhklam.voi2tx.stt.STT_SAMPLE_RATE
import com.jyhklam.voi2tx.stt.SpeechEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** A model as the UI sees it: a catalog entry merged with what is installed. */
data class ModelItem(
    val modelId: String,
    val version: String,
    val displayName: String,
    val task: ModelTask,
    val status: ModelStatus,
    val bytes: Long,
    val downloadedBytes: Long,
    val active: Boolean,
    val origin: ModelOrigin,
    val acknowledged: Boolean,
    val error: String?,
    val catalog: CatalogModel?,
)

/** Starts and stops background work; WorkManager in the app, a fake in tests. */
interface ModelWorkScheduler {
    fun download(modelId: String, version: String, wifiOnly: Boolean)
    fun cancelDownload(modelId: String, version: String)
    /** Runs queued speech-to-text and AI sorting, after [delayMillis] if given. */
    fun processQueue(delayMillis: Long = 0)
}

class ModelIncompatibleException(val problem: EngineProblem?, message: String) : Exception(message)
class InsufficientStorageException(val neededBytes: Long) : Exception("Not enough free space")
class ModelInUseException : Exception("The active model cannot be removed")
class UnverifiedModelException : Exception("Confirm the imported model's origin first")
class SmokeTestFailedException(cause: Throwable) : Exception("The model failed its test run", cause)

sealed interface DownloadOutcome {
    data object Done : DownloadOutcome
    data object Retry : DownloadOutcome
    data object Failed : DownloadOutcome
    data object Stopped : DownloadOutcome
}

/**
 * Installs, verifies, activates, rolls back and removes models (AI spec §2). A model becomes
 * active only after its hash matched the trusted catalog (or the user accepted an imported file)
 * and a short test transcription worked; the previously active one stays installed for rollback.
 */
class ModelRepository(
    private val db: Voi2TxDatabase,
    private val storage: StorageRoots,
    private val engine: SpeechEngine,
    private val downloader: ModelDownloader,
    private val scheduler: ModelWorkScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Bytes the app can still write where [File] lives (StorageManager allocatable bytes in the app). */
    private val freeBytes: (File) -> Long,
    private val catalog: List<CatalogModel> = ModelCatalog.all,
    /** Local language-model runtime; null where the app has none (some tests). */
    private val llm: LlmEngine? = null,
    /** Local embedding runtime for search; null where the app has none (some tests). */
    private val embeddings: EmbeddingEngine? = null,
    /** Speaker separation runtime: why it cannot run (null if it can), and a test run of one model file. */
    private val speakerProblem: (() -> EngineProblem?)? = null,
    private val speakerCheck: (ModelTask, File) -> Unit = { _, _ -> },
) {
    /** Why models of [task] cannot run on this phone, or null if they can. */
    fun problemFor(task: ModelTask): EngineProblem? = when (task) {
        ModelTask.STT -> engine.problem()
        ModelTask.LLM -> llm?.problem() ?: if (llm == null) EngineProblem.LIBRARY_MISSING else null
        ModelTask.EMBEDDING -> embeddings?.problem() ?: if (embeddings == null) EngineProblem.LIBRARY_MISSING else null
        ModelTask.SPEAKER_SEGMENTATION, ModelTask.SPEAKER_VOICE -> speakerProblem?.invoke() ?: if (speakerProblem == null) EngineProblem.LIBRARY_MISSING else null
    }

    private fun unsupported(task: ModelTask) =
        ModelIncompatibleException(problemFor(task), if (task == ModelTask.STT) "Speech-to-text is not supported on this phone" else "Local AI is not supported on this phone")

    private fun find(modelId: String, version: String) = catalog.firstOrNull { it.modelId == modelId && it.packageVersion == version }

    private val dao = db.modelDao()

    fun observeModels(): Flow<List<ModelItem>> = dao.observeAll().map { rows ->
        val byKey = rows.associateBy { it.modelId to it.version }
        val catalog = catalog.map { c ->
            val row = byKey[c.modelId to c.packageVersion]
            if (row != null) {
                row.toItem(c)
            } else {
                ModelItem(
                    c.modelId, c.packageVersion, c.displayName, c.task,
                    if (problemFor(c.task) != null) ModelStatus.INCOMPATIBLE else ModelStatus.AVAILABLE,
                    c.file.bytes, 0, false, ModelOrigin.TRUSTED, true, null, c,
                )
            }
        }
        val imported = rows.filter { find(it.modelId, it.version) == null }.map { it.toItem(null) }
        catalog + imported
    }

    fun observeActiveStt(): Flow<ModelInventoryEntity?> = dao.observeActive(ModelTask.STT.name)

    suspend fun activeStt(): ModelInventoryEntity? = dao.active(ModelTask.STT.name)

    fun observeActive(task: ModelTask): Flow<ModelInventoryEntity?> = dao.observeActive(task.name)

    suspend fun active(task: ModelTask): ModelInventoryEntity? = dao.active(task.name)

    fun file(row: ModelInventoryEntity): File = storage.resolve(StorageRoot.valueOf(row.root), row.path)

    // ---------- Download ----------

    /** Queues a catalog model for download after checking compatibility and free space. */
    suspend fun requestDownload(modelId: String, version: String, wifiOnly: Boolean) {
        val c = find(modelId, version) ?: error("Unknown model")
        if (problemFor(c.task) != null) throw unsupported(c.task)
        val existing = dao.get(modelId, version)
        if (existing != null && existing.status in setOf(ModelStatus.READY.name, ModelStatus.ACTIVE.name)) return
        val part = storage.resolve(StorageRoot.DOWNLOADS, stagingPath(c))
        // Room for the rest of the download plus a margin, so the phone is never filled up.
        val needed = c.file.bytes - part.length().coerceAtMost(c.file.bytes) + SPACE_MARGIN
        if (freeBytes(storage.dir(StorageRoot.DOWNLOADS)) < needed) throw InsufficientStorageException(needed)
        dao.upsert(
            ModelInventoryEntity(
                modelId = modelId, version = version, task = c.task.name, runtimeId = c.requiredRuntimeId,
                manifestDigest = null, root = StorageRoot.DOWNLOADS.name, path = stagingPath(c),
                status = ModelStatus.DOWNLOADING.name, bytes = c.file.bytes, downloadedBytes = part.length(),
                active = false, origin = ModelOrigin.TRUSTED.name, acknowledged = true, displayName = c.displayName,
                verifiedAt = null, activatedAt = null, error = null, updatedAt = clock(),
            ),
        )
        scheduler.download(modelId, version, wifiOnly)
    }

    /** "Speaker voices": queues both speaker models (they work only together), skipping one already installed. */
    suspend fun requestSpeakerVoices(wifiOnly: Boolean) {
        for (task in listOf(ModelTask.SPEAKER_SEGMENTATION, ModelTask.SPEAKER_VOICE)) {
            if (active(task) != null) continue
            val entry = catalog.firstOrNull { it.task == task && it.recommended } ?: continue
            requestDownload(entry.modelId, entry.packageVersion, wifiOnly)
        }
    }

    /** Stops a download and deletes what was downloaded so far. */
    suspend fun cancelDownload(modelId: String, version: String) {
        scheduler.cancelDownload(modelId, version)
        val row = dao.get(modelId, version) ?: return
        if (row.status in setOf(ModelStatus.READY.name, ModelStatus.ACTIVE.name)) return
        find(modelId, version)?.let { storage.resolve(StorageRoot.DOWNLOADS, stagingPath(it)).delete() }
        dao.delete(modelId, version)
    }

    /**
     * Does the download (called by the background worker). Verifies size and SHA-256 against the
     * catalog, moves the file into the models folder and, if no model is active yet, activates it.
     */
    suspend fun runDownload(modelId: String, version: String, isStopped: () -> Boolean): DownloadOutcome = withContext(Dispatchers.IO) {
        val c = find(modelId, version) ?: return@withContext DownloadOutcome.Failed
        val row = dao.get(modelId, version) ?: return@withContext DownloadOutcome.Failed // cancelled meanwhile
        if (row.status == ModelStatus.READY.name || row.status == ModelStatus.ACTIVE.name) return@withContext DownloadOutcome.Done
        dao.upsert(row.copy(status = ModelStatus.DOWNLOADING.name, error = null, updatedAt = clock()))
        val part = storage.resolve(StorageRoot.DOWNLOADS, stagingPath(c))
        try {
            downloader.download(c.file, part, onProgress = { dao.progressBlocking(modelId, version, it) }, isCancelled = isStopped)
        } catch (e: DownloadCancelledException) {
            dao.get(modelId, version)?.let { dao.upsert(it.copy(status = ModelStatus.PAUSED.name, downloadedBytes = part.length(), updatedAt = clock())) }
            return@withContext DownloadOutcome.Stopped
        } catch (e: ChecksumMismatchException) {
            fail(modelId, version, ERROR_CHECKSUM)
            return@withContext DownloadOutcome.Failed
        } catch (e: DownloadException) {
            if (!e.retryable) { fail(modelId, version, ERROR_NETWORK); return@withContext DownloadOutcome.Failed }
            dao.get(modelId, version)?.let { dao.upsert(it.copy(status = ModelStatus.PAUSED.name, downloadedBytes = part.length(), error = ERROR_NETWORK, updatedAt = clock())) }
            return@withContext DownloadOutcome.Retry
        } catch (e: java.io.IOException) {
            dao.get(modelId, version)?.let { dao.upsert(it.copy(status = ModelStatus.PAUSED.name, downloadedBytes = part.length(), error = ERROR_NETWORK, updatedAt = clock())) }
            return@withContext DownloadOutcome.Retry
        }
        // Verified: move into place with a rename (same filesystem, so it is atomic).
        val finalPath = installPath(c.task, modelId, version, c.file.relativeName)
        val target = storage.resolve(StorageRoot.MODELS, finalPath)
        target.parentFile?.mkdirs()
        if (!part.renameTo(target)) {
            fail(modelId, version, ERROR_STORAGE)
            return@withContext DownloadOutcome.Failed
        }
        val now = clock()
        val current = dao.get(modelId, version)
        if (current == null) { // cancelled during verification
            target.delete()
            return@withContext DownloadOutcome.Done
        }
        dao.upsert(
            current.copy(
                status = ModelStatus.READY.name, root = StorageRoot.MODELS.name, path = finalPath, manifestDigest = c.file.sha256,
                downloadedBytes = c.file.bytes, verifiedAt = now, error = null, updatedAt = now,
            ),
        )
        if (dao.active(c.task.name) == null) runCatching { activate(modelId, version) }
        DownloadOutcome.Done
    }

    private suspend fun fail(modelId: String, version: String, error: String) {
        dao.get(modelId, version)?.let { dao.upsert(it.copy(status = ModelStatus.FAILED.name, error = error, updatedAt = clock())) }
    }

    // ---------- Activate, roll back, remove ----------

    /**
     * Makes a verified model the active one for its task, after a short test run (one second of
     * silence for speech-to-text, a two-token answer for a language model). If the test fails,
     * the previously active model stays active.
     */
    suspend fun activate(modelId: String, version: String) {
        val row = dao.get(modelId, version) ?: error("Model not installed")
        if (row.active) return
        check(row.status == ModelStatus.READY.name) { "Model is not ready" }
        if (row.origin == ModelOrigin.IMPORTED.name && !row.acknowledged) throw UnverifiedModelException()
        val task = ModelTask.valueOf(row.task)
        if (problemFor(task) != null) throw unsupported(task)
        try {
            withContext(Dispatchers.Default) {
                when (task) {
                    ModelTask.LLM -> llm!!.load(file(row), SMOKE_CONTEXT).use {
                        val out = it.generate(SMOKE_PROMPT, SMOKE_GRAMMAR, 4)
                        check(out == "ok") { "Unexpected test output" }
                    }
                    ModelTask.EMBEDDING -> embeddings!!.loadEmbedder(file(row)).use {
                        val expected = find(row.modelId, row.version)?.embeddingDimension
                        val v = it.embed(SMOKE_QUERY)
                        check(expected == null || v.size == expected) { "Unexpected vector size ${v.size}" }
                        check(v.isUnitVector()) { "Vector not normalised" }
                    }
                    ModelTask.SPEAKER_SEGMENTATION, ModelTask.SPEAKER_VOICE -> speakerCheck(task, file(row))
                    else -> engine.load(file(row)).use { it.transcribe(FloatArray(STT_SAMPLE_RATE), "en", null) }
                }
            }
        } catch (e: Exception) {
            dao.upsert(row.copy(error = ERROR_SMOKE, updatedAt = clock()))
            throw SmokeTestFailedException(e)
        }
        val now = clock()
        db.withTransaction {
            dao.active(row.task)?.let { old -> dao.upsert(old.copy(active = false, status = ModelStatus.READY.name, updatedAt = now)) }
            dao.upsert(row.copy(active = true, status = ModelStatus.ACTIVE.name, activatedAt = now, error = null, updatedAt = now))
        }
        scheduler.processQueue()
    }

    /** Deletes an installed model that is not active. Catalog models can be downloaded again. */
    suspend fun remove(modelId: String, version: String) {
        val row = dao.get(modelId, version) ?: return
        if (row.active) throw ModelInUseException()
        if (row.status == ModelStatus.DOWNLOADING.name || row.status == ModelStatus.PAUSED.name) return cancelDownload(modelId, version)
        dao.upsert(row.copy(status = ModelStatus.REMOVING.name, updatedAt = clock()))
        withContext(Dispatchers.IO) {
            val f = runCatching { file(row) }.getOrNull()
            f?.delete()
            f?.parentFile?.delete()
        }
        dao.delete(modelId, version)
    }

    // ---------- Import ----------

    /**
     * Copies a model file the user picked into private storage. If its hash matches a catalog
     * model it is installed as that model; otherwise it is marked as of unverified origin and
     * cannot be used until the user accepts that. Only whisper.cpp ggml files are accepted.
     */
    suspend fun importModel(input: InputStream, displayName: String): ModelItem = withContext(Dispatchers.IO) {
        if (problemFor(ModelTask.STT) != null) throw unsupported(ModelTask.STT)
        val staging = storage.resolve(StorageRoot.DOWNLOADS, "staging/import-${clock()}.part")
        staging.parentFile?.mkdirs()
        val md = MessageDigest.getInstance("SHA-256")
        var size = 0L
        val header = ByteArray(4)
        try {
            input.use { inp ->
                staging.outputStream().use { out ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = inp.read(buffer)
                        if (n < 0) break
                        if (size < 4) for (i in 0 until minOf(n, (4 - size).toInt())) header[(size + i).toInt()] = buffer[i]
                        size += n
                        if (size > MAX_IMPORT_BYTES) throw ModelIncompatibleException(null, "The file is too large")
                        if (freeBytes(staging.parentFile!!) < SPACE_MARGIN) throw InsufficientStorageException(SPACE_MARGIN)
                        md.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
            if (size < MIN_IMPORT_BYTES || !header.contentEquals(GGML_MAGIC)) {
                throw ModelIncompatibleException(null, "Not a whisper.cpp model file (ggml format)")
            }
            val sha = md.digest().joinToString("") { "%02x".format(it) }
            val match = catalog.firstOrNull { it.file.sha256.equals(sha, true) && it.file.bytes == size }
            val modelId = match?.modelId ?: "imported-${sha.take(12)}"
            val version = match?.packageVersion ?: "1"
            dao.get(modelId, version)?.takeIf { it.status == ModelStatus.READY.name || it.status == ModelStatus.ACTIVE.name }?.let {
                // Same model and hash already installed: nothing to copy.
                staging.delete()
                return@withContext it.toItem(match)
            }
            val fileName = match?.file?.relativeName ?: "model.bin"
            val finalPath = installPath(ModelTask.STT, modelId, version, fileName)
            val target = storage.resolve(StorageRoot.MODELS, finalPath)
            target.parentFile?.mkdirs()
            if (!staging.renameTo(target)) throw java.io.IOException("Could not move the model into place")
            val now = clock()
            val row = ModelInventoryEntity(
                modelId = modelId, version = version, task = ModelTask.STT.name, runtimeId = ModelCatalog.WHISPER_RUNTIME,
                manifestDigest = sha, root = StorageRoot.MODELS.name, path = finalPath, status = ModelStatus.READY.name,
                bytes = size, downloadedBytes = size, active = false,
                origin = if (match != null) ModelOrigin.TRUSTED.name else ModelOrigin.IMPORTED.name,
                acknowledged = match != null, displayName = match?.displayName ?: displayName.take(80).ifBlank { "Imported model" },
                verifiedAt = now, activatedAt = null, error = null, updatedAt = now,
            )
            dao.upsert(row)
            row.toItem(match)
        } finally {
            staging.delete()
        }
    }

    /** The user accepts that an imported model's origin cannot be verified. */
    suspend fun acknowledge(modelId: String, version: String) {
        dao.get(modelId, version)?.let { dao.upsert(it.copy(acknowledged = true, updatedAt = clock())) }
    }

    // ---------- Start-up check ----------

    /**
     * Checks installed files still exist with the right size (no re-download when they do), resumes
     * interrupted downloads and clears stray staging files. Never deletes an installed model.
     */
    suspend fun reconcile(wifiOnly: Boolean) = withContext(Dispatchers.IO) {
        val rows = dao.all()
        val now = clock()
        for (row in rows) {
            when (row.status) {
                ModelStatus.READY.name, ModelStatus.ACTIVE.name -> {
                    val f = runCatching { file(row) }.getOrNull()
                    if (f == null || !f.isFile || f.length() != row.bytes) {
                        dao.upsert(row.copy(status = ModelStatus.FAILED.name, active = false, error = ERROR_MISSING, updatedAt = now))
                    }
                }
                ModelStatus.DOWNLOADING.name, ModelStatus.VERIFYING.name, ModelStatus.PAUSED.name ->
                    if (find(row.modelId, row.version) != null) scheduler.download(row.modelId, row.version, wifiOnly)
                ModelStatus.REMOVING.name -> {
                    runCatching { file(row).delete() }
                    dao.delete(row.modelId, row.version)
                }
            }
        }
        val keep = rows.filter { it.root == StorageRoot.DOWNLOADS.name }.map { it.path }.toSet()
        storage.resolve(StorageRoot.DOWNLOADS, "staging").listFiles()?.forEach { f ->
            if ("staging/${f.name}" !in keep) f.delete()
        }
    }

    private fun ModelInventoryEntity.toItem(c: CatalogModel?) = ModelItem(
        modelId, version, displayName, ModelTask.valueOf(task),
        if (problemFor(ModelTask.valueOf(task)) != null && status != ModelStatus.ACTIVE.name) ModelStatus.INCOMPATIBLE else ModelStatus.valueOf(status),
        bytes, downloadedBytes, active, ModelOrigin.valueOf(origin), acknowledged, error, c,
    )

    private fun com.jyhklam.voi2tx.data.db.ModelDao.progressBlocking(modelId: String, version: String, bytes: Long) =
        kotlinx.coroutines.runBlocking { progress(modelId, version, bytes, clock()) }

    companion object {
        const val ERROR_CHECKSUM = "checksum"
        const val ERROR_NETWORK = "network"
        const val ERROR_STORAGE = "storage"
        const val ERROR_SMOKE = "smoke"
        const val ERROR_MISSING = "missing"
        private const val SPACE_MARGIN = 200L * 1024 * 1024
        private const val MAX_IMPORT_BYTES = 4L * 1024 * 1024 * 1024
        private const val MIN_IMPORT_BYTES = 1024L * 1024
        /** whisper.cpp model files start with the uint32 0x67676d6c ("ggml"), stored little-endian. */
        private val GGML_MAGIC = byteArrayOf(0x6c, 0x6d, 0x67, 0x67)
        internal const val SMOKE_CONTEXT = 256
        internal const val SMOKE_PROMPT = "<|im_start|>user\nSay ok.<|im_end|>\n<|im_start|>assistant\n"
        internal const val SMOKE_GRAMMAR = "root ::= \"ok\""
        internal const val SMOKE_QUERY = "query: ok"

        fun stagingPath(c: CatalogModel) = "staging/${c.modelId}-${c.packageVersion}.part"
        fun installPath(task: ModelTask, modelId: String, version: String, file: String) =
            "${task.name.lowercase()}/$modelId/$version/$file"
    }
}
