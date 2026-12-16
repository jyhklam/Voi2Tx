package com.jyhklam.voi2tx.models

/** What a model is for. Only speech-to-text exists in this build; AI and embeddings come later. */
enum class ModelTask { STT, LLM, EMBEDDING }

/** Install lifecycle (AI spec §2). */
enum class ModelStatus { AVAILABLE, DOWNLOADING, PAUSED, VERIFYING, READY, ACTIVE, FAILED, INCOMPATIBLE, REMOVING }

enum class ModelOrigin { TRUSTED, IMPORTED }

data class ModelFile(val relativeName: String, val bytes: Long, val sha256: String, val trustedDownloadUri: String)

/** One entry of the trusted catalog (AI spec §2 registry fields). */
data class CatalogModel(
    val modelId: String,
    val packageVersion: String,
    val task: ModelTask,
    val family: String,
    val format: String,
    val quantisation: String,
    val sourceRevision: String,
    val file: ModelFile,
    val licenseId: String,
    val licenseUrl: String,
    val requiredRuntimeId: String,
    val abis: List<String>,
    /** Rough peak memory while transcribing, for the low-memory warning. Not a measured value. */
    val estimatedMemoryMb: Int,
    val languages: String,
    val displayName: String,
    val recommended: Boolean = false,
)

/**
 * The trusted model catalog, compiled into the app. Hashes and sizes were read from the
 * Hugging Face repository ggerganov/whisper.cpp at the pinned revision below, and each download
 * is checked against them, never against a checksum served alongside the file.
 */
object ModelCatalog {
    const val WHISPER_RUNTIME = "whisper.cpp"
    /** Runtime the app's native library was built from (app/src/main/cpp/CMakeLists.txt). */
    const val WHISPER_RUNTIME_VERSION = "1.9.6"

    private const val REVISION = "5359861c739e955e79d9a303bcbc70fb988958b1"
    private fun hf(name: String) = "https://huggingface.co/ggerganov/whisper.cpp/resolve/$REVISION/$name"

    private fun whisper(
        id: String,
        name: String,
        file: String,
        bytes: Long,
        sha256: String,
        memoryMb: Int,
        recommended: Boolean = false,
    ) = CatalogModel(
        modelId = id,
        packageVersion = "1",
        task = ModelTask.STT,
        family = "whisper",
        format = "ggml",
        quantisation = "q5_1",
        sourceRevision = REVISION,
        file = ModelFile(file, bytes, sha256, hf(file)),
        licenseId = "MIT",
        licenseUrl = "https://huggingface.co/ggerganov/whisper.cpp",
        requiredRuntimeId = WHISPER_RUNTIME,
        abis = listOf("arm64-v8a"),
        estimatedMemoryMb = memoryMb,
        languages = "Multilingual (99 languages, including English, Chinese and Malay)",
        displayName = name,
        recommended = recommended,
    )

    val all: List<CatalogModel> = listOf(
        whisper(
            "whisper-tiny-q5_1", "Whisper Tiny", "ggml-tiny-q5_1.bin", 32_152_673,
            "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7", memoryMb = 150,
        ),
        whisper(
            "whisper-base-q5_1", "Whisper Base", "ggml-base-q5_1.bin", 59_707_625,
            "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898", memoryMb = 250, recommended = true,
        ),
        whisper(
            "whisper-small-q5_1", "Whisper Small", "ggml-small-q5_1.bin", 190_085_487,
            "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb", memoryMb = 600,
        ),
    )

    fun find(modelId: String, version: String): CatalogModel? = all.firstOrNull { it.modelId == modelId && it.packageVersion == version }
}
