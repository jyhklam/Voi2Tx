package com.jyhklam.voi2tx.models

/** What a model is for. Embeddings come with search (phase 7). */
enum class ModelTask { STT, LLM, EMBEDDING, SPEAKER_SEGMENTATION, SPEAKER_VOICE }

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
    /** Rough peak memory while running, for the low-memory warning. Not a measured value. */
    val estimatedMemoryMb: Int,
    val languages: String,
    val displayName: String,
    val recommended: Boolean = false,
    /** Vector length, for embedding models. Vectors of different models are never compared. */
    val embeddingDimension: Int? = null,
)

/**
 * The trusted model catalog, compiled into the app. Hashes and sizes were read from each Hugging
 * Face repository at the pinned revision, and each download is checked against them, never
 * against a checksum served alongside the file.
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

    const val LLAMA_RUNTIME = "llama.cpp"

    private fun qwen(
        id: String,
        name: String,
        repo: String,
        revision: String,
        file: String,
        quantisation: String,
        bytes: Long,
        sha256: String,
        memoryMb: Int,
        recommended: Boolean = false,
    ) = CatalogModel(
        modelId = id,
        packageVersion = "1",
        task = ModelTask.LLM,
        family = "qwen3",
        format = "gguf",
        quantisation = quantisation,
        sourceRevision = revision,
        file = ModelFile(file, bytes, sha256, "https://huggingface.co/$repo/resolve/$revision/$file"),
        licenseId = "Apache-2.0",
        licenseUrl = "https://huggingface.co/$repo",
        requiredRuntimeId = LLAMA_RUNTIME,
        abis = listOf("arm64-v8a"),
        estimatedMemoryMb = memoryMb,
        languages = "Multilingual (over 100 languages, including English, Chinese and Malay)",
        displayName = name,
        recommended = recommended,
    )

    /**
     * Multilingual E5 Small (MIT), converted to GGUF for llama.cpp by TwinSunsLLC. Checked on a
     * build machine against the official ONNX export: cosine similarity 0.9986–0.9997 per sentence.
     */
    /** sherpa-onnx (Apache 2.0, k2-fsa): speaker separation and voice profiles, on the phone. */
    const val SHERPA_RUNTIME = "sherpa-onnx"
    const val SHERPA_RUNTIME_VERSION = "1.13.8"

    private const val SEG_REVISION = "9403a6902bb58e3d5ae8c7e77c3422de279db2e0"
    private const val VOICE_REVISION = "7829dca2f727a909e19d85983779c16db91a8f98"
    private const val VOICE_FILE = "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"

    private const val E5_REPO = "TwinSunsLLC/multilingual-e5-small-gguf"
    private const val E5_REVISION = "b6cac9615d4ecce28d7f22539b7322d695fc2886"
    private const val E5_FILE = "multilingual-e5-small-q8_0.gguf"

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
        qwen(
            "qwen3-0.6b-q8_0", "Qwen3 0.6B (Lite)", "Qwen/Qwen3-0.6B-GGUF", "23749fefcc72300e3a2ad315e1317431b06b590a",
            "Qwen3-0.6B-Q8_0.gguf", "Q8_0", 639_446_688,
            "9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031", memoryMb = 1_000,
        ),
        qwen(
            "qwen3-1.7b-q4_k_m", "Qwen3 1.7B (Balanced)", "unsloth/Qwen3-1.7B-GGUF", "d7f544eead698dbd1f15126ef60b45a1e1933222",
            "Qwen3-1.7B-Q4_K_M.gguf", "Q4_K_M", 1_107_409_472,
            "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897", memoryMb = 1_700, recommended = true,
        ),
        qwen(
            "qwen3-4b-q4_k_m", "Qwen3 4B (Advanced)", "Qwen/Qwen3-4B-GGUF", "bc640142c66e1fdd12af0bd68f40445458f3869b",
            "Qwen3-4B-Q4_K_M.gguf", "Q4_K_M", 2_497_280_256,
            "7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5", memoryMb = 3_400,
        ),
        CatalogModel(
            modelId = "multilingual-e5-small-q8_0",
            packageVersion = "1",
            task = ModelTask.EMBEDDING,
            family = "multilingual-e5",
            format = "gguf",
            quantisation = "Q8_0",
            sourceRevision = E5_REVISION,
            file = ModelFile(
                E5_FILE, 132_439_008, "e011debc1208e31bf7b6aebee2d9fc8bd2ca11694a77ed66ac9d0c9d0a877c93",
                "https://huggingface.co/$E5_REPO/resolve/$E5_REVISION/$E5_FILE",
            ),
            licenseId = "MIT",
            licenseUrl = "https://huggingface.co/intfloat/multilingual-e5-small",
            requiredRuntimeId = LLAMA_RUNTIME,
            abis = listOf("arm64-v8a"),
            estimatedMemoryMb = 250,
            languages = "Multilingual (about 100 languages, including English, Chinese and Malay)",
            displayName = "Multilingual E5 Small",
            recommended = true,
            embeddingDimension = 384,
        ),
        CatalogModel(
            modelId = "pyannote-segmentation-3-0",
            packageVersion = "1",
            task = ModelTask.SPEAKER_SEGMENTATION,
            family = "pyannote-segmentation",
            format = "onnx",
            quantisation = "F32",
            sourceRevision = SEG_REVISION,
            file = ModelFile(
                "pyannote-segmentation-3-0.onnx", 5_992_913, "220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079",
                "https://huggingface.co/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/resolve/$SEG_REVISION/model.onnx",
            ),
            licenseId = "MIT",
            licenseUrl = "https://huggingface.co/pyannote/segmentation-3.0",
            requiredRuntimeId = SHERPA_RUNTIME,
            abis = listOf("arm64-v8a"),
            estimatedMemoryMb = 100,
            languages = "Any language",
            displayName = "Speaker changes (pyannote 3.0)",
            recommended = true,
        ),
        CatalogModel(
            modelId = "campplus-zh-en-advanced",
            packageVersion = "1",
            task = ModelTask.SPEAKER_VOICE,
            family = "3d-speaker-campplus",
            format = "onnx",
            quantisation = "F32",
            sourceRevision = VOICE_REVISION,
            file = ModelFile(
                VOICE_FILE, 28_281_165, "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
                "https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/$VOICE_REVISION/$VOICE_FILE",
            ),
            licenseId = "Apache-2.0",
            licenseUrl = "https://github.com/modelscope/3D-Speaker",
            requiredRuntimeId = SHERPA_RUNTIME,
            abis = listOf("arm64-v8a"),
            estimatedMemoryMb = 150,
            languages = "Chinese and English",
            displayName = "Voices (3D-Speaker CAM++)",
            recommended = true,
            embeddingDimension = 192,
        ),
    )

    fun find(modelId: String, version: String): CatalogModel? = all.firstOrNull { it.modelId == modelId && it.packageVersion == version }
}
