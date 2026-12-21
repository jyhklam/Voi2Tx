package com.jyhklam.voi2tx.stt

import java.io.Closeable
import java.io.File

/** One word as speech-to-text timed it (a CJK character counts as a word). */
data class SttWord(val startMillis: Long, val endMillis: Long, val text: String)

/** One raw recogniser token: its bytes (a CJK character can span two tokens) and its times. */
class SttToken(val bytes: ByteArray, val startMillis: Long, val endMillis: Long)

data class SttSegment(val startMillis: Long, val endMillis: Long, val text: String, val words: List<SttWord> = emptyList())

data class SttResult(val text: String, val language: String?, val segments: List<SttSegment>)

/** Why speech-to-text cannot run on this phone, or null if it can. */
enum class EngineProblem { UNSUPPORTED_ABI, UNSUPPORTED_CPU, LIBRARY_MISSING }

class SttCancelledException : RuntimeException("Transcription cancelled")

/** A meeting stepping aside between pieces so a quick note can be transcribed first. */
class SttYieldException : RuntimeException("Transcription paused for a quick note")
class SttFailedException(message: String) : RuntimeException(message)

/** A loaded model, ready to transcribe 16 kHz mono float PCM. Not thread-safe: one call at a time. */
interface SpeechModel : Closeable {
    /**
     * @param language ISO 639-1 code, or null to detect it.
     * @param prompt optional vocabulary hint (topic names and the like), kept short.
     * @throws SttCancelledException if [isCancelled] turned true.
     */
    fun transcribe(
        pcm: FloatArray,
        language: String?,
        prompt: String?,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): SttResult
}

/** A speech-to-text runtime (AI spec §3). Whisper is the only one in this build. */
interface SpeechEngine {
    val runtimeId: String
    val runtimeVersion: String
    fun problem(): EngineProblem?
    fun load(modelFile: File): SpeechModel
}

const val STT_SAMPLE_RATE = 16_000
