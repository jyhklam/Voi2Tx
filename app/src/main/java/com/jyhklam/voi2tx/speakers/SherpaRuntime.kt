package com.jyhklam.voi2tx.speakers

import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.stt.EngineProblem
import java.io.File

/** Whether the sherpa-onnx speaker runtime can run on this phone, and a quick check of a new model. */
object SherpaRuntime {
    private val loaded: Boolean by lazy {
        try {
            System.loadLibrary("sherpa-onnx-jni")
            true
        } catch (e: UnsatisfiedLinkError) {
            false
        }
    }

    fun problem(): EngineProblem? = when {
        android.os.Build.SUPPORTED_ABIS.none { it == "arm64-v8a" } -> EngineProblem.UNSUPPORTED_ABI
        !loaded -> EngineProblem.LIBRARY_MISSING
        else -> null
    }

    /** Loads a new voice model once before it is made active; throws when it can't be used. */
    fun check(task: ModelTask, file: File) {
        if (task != ModelTask.SPEAKER_VOICE) return
        val extractor = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor(
            config = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig(model = file.absolutePath),
        )
        try {
            check(extractor.dim() > 0) { "No voice dimension" }
        } finally {
            extractor.release()
        }
    }
}
