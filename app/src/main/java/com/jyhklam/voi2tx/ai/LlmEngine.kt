package com.jyhklam.voi2tx.ai

import android.os.Build
import com.jyhklam.voi2tx.llm.LlamaNative
import com.jyhklam.voi2tx.stt.EngineProblem
import com.jyhklam.voi2tx.stt.WhisperEngine
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class LlmCancelledException : RuntimeException("Generation cancelled")

/** Why local generation failed: the prompt did not fit, the grammar was rejected, or decoding broke. */
class LlmFailedException(val code: String) : RuntimeException("Local model failed: $code")

/** A loaded local language model. Not thread-safe: one call at a time. */
interface LlmModel : Closeable {
    /** Greedy, grammar-constrained generation. @throws LlmCancelledException, LlmFailedException */
    fun generate(prompt: String, grammar: String, maxTokens: Int, isCancelled: () -> Boolean = { false }): String
}

/** A local LLM runtime (AI spec §3). llama.cpp is the only one in this build. */
interface LlmEngine {
    val runtimeId: String
    fun problem(): EngineProblem?
    fun load(modelFile: File, contextTokens: Int = DEFAULT_CONTEXT): LlmModel

    companion object {
        /** Prompt (system rules, up to 40 topics, the capture) plus the answer fits in this. */
        const val DEFAULT_CONTEXT = 4096
    }
}

/**
 * llama.cpp on the phone's CPU, from the :llm module. Same CPU requirement as speech-to-text, so
 * the flags are checked before the library is loaded.
 */
class LlamaEngine(
    private val cpuInfo: () -> String = { readCpuInfo() },
    private val abis: () -> Array<String> = { Build.SUPPORTED_ABIS },
    private val loadLibrary: () -> Unit = { System.loadLibrary("voi2tx_llama") },
    private val threads: Int = WhisperEngine.threadCount(),
) : LlmEngine, EmbeddingEngine {
    override val runtimeId = RUNTIME

    private val loadProblem: EngineProblem? by lazy {
        when {
            "arm64-v8a" !in abis() -> EngineProblem.UNSUPPORTED_ABI
            !WhisperEngine.cpuSupported(cpuInfo()) -> EngineProblem.UNSUPPORTED_CPU
            else -> try {
                LlamaNative.ensureLoaded(loadLibrary)
                null
            } catch (_: UnsatisfiedLinkError) {
                EngineProblem.LIBRARY_MISSING
            }
        }
    }

    override fun problem(): EngineProblem? = loadProblem

    override fun load(modelFile: File, contextTokens: Int): LlmModel {
        loadProblem?.let { throw LlmFailedException("unavailable:$it") }
        val handle = LlamaNative.load(modelFile.absolutePath, contextTokens, threads)
        if (handle == 0L) throw LlmFailedException("load")
        return LlamaModel(handle)
    }

    override fun loadEmbedder(modelFile: File, contextTokens: Int): Embedder {
        loadProblem?.let { throw LlmFailedException("unavailable:$it") }
        val handle = LlamaNative.loadEmbedder(modelFile.absolutePath, contextTokens, threads)
        if (handle == 0L) throw LlmFailedException("load")
        return LlamaEmbedder(handle)
    }

    companion object {
        const val RUNTIME = "llama.cpp"
        /** The release the :llm module is built from (llm/src/main/cpp/CMakeLists.txt). */
        const val RUNTIME_VERSION = "1.1.1"
        private fun readCpuInfo(): String = try { File("/proc/cpuinfo").readText() } catch (_: Exception) { "" }
    }
}

private class LlamaModel(private var handle: Long) : LlmModel {
    override fun generate(prompt: String, grammar: String, maxTokens: Int, isCancelled: () -> Boolean): String {
        check(handle != 0L) { "Model closed" }
        val done = AtomicBoolean(false)
        // The native loop checks a flag; a small watcher turns the caller's check into that flag.
        val watcher = thread(isDaemon = true, name = "llm-cancel") {
            while (!done.get()) {
                if (isCancelled()) {
                    LlamaNative.cancel(handle)
                    break
                }
                Thread.sleep(100)
            }
        }
        try {
            return LlamaNative.generate(handle, prompt, grammar, maxTokens)
        } catch (e: IllegalStateException) {
            if (e.message == "cancelled") throw LlmCancelledException()
            throw LlmFailedException(e.message ?: "decode")
        } finally {
            done.set(true)
            watcher.join(500)
        }
    }

    override fun close() {
        if (handle != 0L) {
            LlamaNative.free(handle)
            handle = 0L
        }
    }
}

private class LlamaEmbedder(private var handle: Long) : Embedder {
    override val dimension: Int = LlamaNative.embeddingSize(handle)

    override fun embed(text: String): FloatArray {
        check(handle != 0L) { "Model closed" }
        return try {
            LlamaNative.embed(handle, text)
        } catch (e: IllegalStateException) {
            throw LlmFailedException(e.message ?: "decode")
        }
    }

    override fun close() {
        if (handle != 0L) {
            LlamaNative.free(handle)
            handle = 0L
        }
    }
}
