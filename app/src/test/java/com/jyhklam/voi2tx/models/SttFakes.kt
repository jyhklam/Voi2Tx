package com.jyhklam.voi2tx.models

import com.jyhklam.voi2tx.stt.AudioDecoder
import com.jyhklam.voi2tx.stt.EngineProblem
import com.jyhklam.voi2tx.stt.SpeechEngine
import com.jyhklam.voi2tx.stt.SpeechModel
import com.jyhklam.voi2tx.stt.SttFailedException
import com.jyhklam.voi2tx.stt.SttResult
import com.jyhklam.voi2tx.stt.SttSegment
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** A ggml-looking model body: the magic number, then filler. */
fun fakeModelBytes(size: Int, seed: Int = 1): ByteArray =
    ByteArray(size) { i -> if (i < 4) byteArrayOf(0x6c, 0x6d, 0x67, 0x67)[i] else ((i * 31 + seed) % 251).toByte() }

fun testCatalogModel(id: String, bytes: ByteArray) = CatalogModel(
    modelId = id, packageVersion = "1", task = ModelTask.STT, family = "whisper", format = "ggml", quantisation = "q5_1",
    sourceRevision = "test", file = ModelFile("$id.bin", bytes.size.toLong(), sha256(bytes), "https://example.test/$id.bin"),
    licenseId = "MIT", licenseUrl = "https://example.test", requiredRuntimeId = ModelCatalog.WHISPER_RUNTIME,
    abis = listOf("arm64-v8a"), estimatedMemoryMb = 100, languages = "all", displayName = id,
)

/** Serves files from memory. Can ignore Range requests and cut a transfer short. */
class FakeHttp(private val files: Map<String, ByteArray>) : HttpSource {
    var honourRange = true
    var failAfterBytes: Long? = null
    val requests = mutableListOf<Pair<String, Long>>()

    override fun open(url: String, fromByte: Long): HttpBody {
        requests += url to fromByte
        val data = files[url] ?: throw DownloadException("404", retryable = false)
        val partial = honourRange && fromByte > 0
        val body = if (partial) data.copyOfRange(fromByte.toInt(), data.size) else data
        val limit = failAfterBytes
        val stream: InputStream = if (limit == null) ByteArrayInputStream(body) else object : InputStream() {
            var n = 0L
            val inner = ByteArrayInputStream(body)
            override fun read(): Int {
                if (n >= limit) throw IOException("connection reset")
                n++
                return inner.read()
            }
        }
        return HttpBody(if (partial) 206 else 200, body.size.toLong(), stream)
    }
}

class FakeScheduler : ModelWorkScheduler {
    val downloads = mutableListOf<String>()
    val canceled = mutableListOf<String>()
    var queueRuns = 0
    val delays = mutableListOf<Long>()
    override fun download(modelId: String, version: String, wifiOnly: Boolean) { downloads += modelId }
    override fun cancelDownload(modelId: String, version: String) { canceled += modelId }
    override fun processQueue(delayMillis: Long) { queueRuns++; if (delayMillis > 0) delays += delayMillis }
}

/** Speech engine that "transcribes" with canned text; models whose file contains BAD fail to load. */
class FakeEngine : SpeechEngine {
    override val runtimeId = "whisper.cpp"
    override val runtimeVersion = "test"
    var problem: EngineProblem? = null
    var text = "hello world"
    var failTranscribe = false
    /** Word timings returned with the single segment (empty: none). */
    var words: List<com.jyhklam.voi2tx.stt.SttWord> = emptyList()
    val loaded = mutableListOf<String>()
    val languages = mutableListOf<String?>()

    override fun problem() = problem
    override fun load(modelFile: File): SpeechModel {
        val head = modelFile.readBytes().take(16).toByteArray()
        if (String(head, Charsets.ISO_8859_1).contains("BAD")) throw SttFailedException("cannot load")
        loaded += modelFile.name
        return object : SpeechModel {
            override fun transcribe(pcm: FloatArray, language: String?, prompt: String?, onProgress: (Int) -> Unit, isCancelled: () -> Boolean): SttResult {
                if (failTranscribe) throw SttFailedException("boom")
                languages += language
                onProgress(100)
                return SttResult(text, language ?: "en", listOf(SttSegment(0, pcm.size * 1000L / 16_000, text, words)))
            }
            override fun close() {}
        }
    }
}

/** Returns [seconds] of silence split into chunks, whatever the file. */
class FakeDecoder(private val seconds: Int = 2) : AudioDecoder {
    var calls = 0
    override fun decode(file: File, chunkSeconds: Int, onChunk: (FloatArray) -> Unit) {
        calls++
        var left = seconds
        while (left > 0) {
            val s = minOf(left, chunkSeconds)
            onChunk(FloatArray(s * 16_000))
            left -= s
        }
    }
}
