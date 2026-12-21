package com.jyhklam.voi2tx.stt

import android.os.Build
import com.jyhklam.voi2tx.models.ModelCatalog
import java.io.File
import kotlin.concurrent.thread

/** JNI surface of libvoi2tx_whisper (app/src/main/cpp/whisper_jni.cpp). */
internal object WhisperNative {
    external fun load(path: String): Long
    external fun free(handle: Long)
    external fun cancel(handle: Long)
    external fun progress(handle: Long): Int
    external fun transcribe(handle: Long, samples: FloatArray, language: String, prompt: String, threads: Int): Int
    external fun segmentCount(handle: Long): Int
    external fun segmentText(handle: Long, i: Int): String
    external fun segmentStart(handle: Long, i: Int): Long
    external fun segmentEnd(handle: Long, i: Int): Long
    external fun segmentNoSpeech(handle: Long, i: Int): Float
    external fun tokenCount(handle: Long, i: Int): Int
    external fun tokenIsText(handle: Long, i: Int, j: Int): Boolean
    external fun tokenBytes(handle: Long, i: Int, j: Int): ByteArray
    external fun tokenStart(handle: Long, i: Int, j: Int): Long
    external fun tokenEnd(handle: Long, i: Int, j: Int): Long
    external fun language(handle: Long): String
    external fun systemInfo(): String
}

/**
 * whisper.cpp on the phone's CPU. The library is built for ARMv8.2 with fp16 and dot-product
 * instructions, so the CPU's feature flags are checked first: loading it on an older core would
 * crash the app instead of failing cleanly.
 */
class WhisperEngine(
    private val cpuInfo: () -> String = { readCpuInfo() },
    private val abis: () -> Array<String> = { Build.SUPPORTED_ABIS },
    private val loadLibrary: () -> Unit = { System.loadLibrary("voi2tx_whisper") },
) : SpeechEngine {
    override val runtimeId = ModelCatalog.WHISPER_RUNTIME
    override val runtimeVersion = ModelCatalog.WHISPER_RUNTIME_VERSION

    private val loadProblem: EngineProblem? by lazy {
        when {
            "arm64-v8a" !in abis() -> EngineProblem.UNSUPPORTED_ABI
            !cpuSupported(cpuInfo()) -> EngineProblem.UNSUPPORTED_CPU
            else -> try {
                loadLibrary()
                null
            } catch (_: UnsatisfiedLinkError) {
                EngineProblem.LIBRARY_MISSING
            }
        }
    }

    override fun problem(): EngineProblem? = loadProblem

    override fun load(modelFile: File): SpeechModel {
        loadProblem?.let { throw SttFailedException("Speech-to-text is not available on this phone: $it") }
        val handle = WhisperNative.load(modelFile.absolutePath)
        if (handle == 0L) throw SttFailedException("The model file could not be loaded")
        return WhisperModel(handle)
    }

    companion object {
        /** Every core must report half-precision arithmetic and dot product (fphp/asimdhp, asimddp). */
        fun cpuSupported(cpuInfo: String): Boolean {
            val featureLines = cpuInfo.lineSequence().filter { it.trimStart().startsWith("Features", ignoreCase = true) }.toList()
            if (featureLines.isEmpty()) return false
            return featureLines.all { line ->
                val flags = line.substringAfter(':').trim().split(Regex("\\s+")).toSet()
                "asimdhp" in flags && "asimddp" in flags
            }
        }

        private fun readCpuInfo(): String = try { File("/proc/cpuinfo").readText() } catch (_: Exception) { "" }

        /** Big cores do the work; using every core makes whisper.cpp slower on phones. */
        fun threadCount(cores: Int = Runtime.getRuntime().availableProcessors()): Int = (cores - 2).coerceIn(2, 6)
    }
}

private class WhisperModel(private var handle: Long) : SpeechModel {
    override fun transcribe(
        pcm: FloatArray,
        language: String?,
        prompt: String?,
        onProgress: (Int) -> Unit,
        isCancelled: () -> Boolean,
    ): SttResult {
        check(handle != 0L) { "Model closed" }
        // Poll progress and cancellation from a helper thread while the native call blocks this one.
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val watcher = thread(name = "whisper-watch", isDaemon = true) {
            var last = -1
            while (running.get()) {
                if (isCancelled()) WhisperNative.cancel(handle)
                val p = WhisperNative.progress(handle)
                if (p != last) { last = p; onProgress(p) }
                try { Thread.sleep(250) } catch (_: InterruptedException) { break }
            }
        }
        val rc = try {
            WhisperNative.transcribe(handle, pcm, language ?: "auto", prompt.orEmpty(), WhisperEngine.threadCount())
        } finally {
            running.set(false)
            watcher.interrupt()
        }
        if (rc == 1) throw SttCancelledException()
        if (rc != 0) throw SttFailedException("Speech-to-text failed (code $rc)")
        val segments = (0 until WhisperNative.segmentCount(handle)).mapNotNull { i ->
            val text = WhisperNative.segmentText(handle, i).trim()
            // Segments whisper itself rates as almost certainly silence are dropped.
            if (text.isEmpty() || WhisperNative.segmentNoSpeech(handle, i) > 0.9f) null
            else SttSegment(WhisperNative.segmentStart(handle, i), WhisperNative.segmentEnd(handle, i), text, words(i))
        }
        return SttResult(joinSegments(segments.map { it.text }), WhisperNative.language(handle).ifEmpty { null }, segments)
    }

    private fun words(i: Int): List<SttWord> = runCatching {
        val tokens = (0 until WhisperNative.tokenCount(handle, i)).filter { WhisperNative.tokenIsText(handle, i, it) }.map { j ->
            SttToken(WhisperNative.tokenBytes(handle, i, j), WhisperNative.tokenStart(handle, i, j), WhisperNative.tokenEnd(handle, i, j))
        }
        TranscriptLines.words(tokens)
    }.getOrDefault(emptyList())

    override fun close() {
        if (handle != 0L) {
            WhisperNative.free(handle)
            handle = 0L
        }
    }
}

/** Joins segment texts: no spaces between CJK segments, single spaces otherwise. */
fun joinSegments(parts: List<String>): String {
    val sb = StringBuilder()
    for (p in parts.map { it.trim() }.filter { it.isNotEmpty() }) {
        if (sb.isNotEmpty() && !(isCjk(sb.last()) && isCjk(p.first()))) sb.append(' ')
        sb.append(p)
    }
    return sb.toString()
}

private fun isCjk(c: Char): Boolean {
    val block = Character.UnicodeBlock.of(c)
    return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
        block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
        block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS ||
        block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
}
