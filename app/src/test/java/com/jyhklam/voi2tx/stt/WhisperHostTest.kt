package com.jyhklam.voi2tx.stt

import com.jyhklam.voi2tx.models.ModelCatalog
import com.jyhklam.voi2tx.models.ModelDownloader
import com.jyhklam.voi2tx.models.UrlConnectionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

/**
 * Opt-in checks against the real engine and network, skipped in CI. To run them, build the JNI
 * library for the host (cmake -S app/src/main/cpp) and set:
 *  - VOI2TX_HOST_WHISPER_LIB: path to the host libvoi2tx_whisper.so
 *  - VOI2TX_WHISPER_MODEL: a downloaded ggml model (e.g. ggml-base-q5_1.bin)
 *  - VOI2TX_JFK_WAV: whisper.cpp's samples/jfk.wav (16 kHz mono)
 *  - VOI2TX_NETWORK_TEST=1 to download the Tiny model through the app's own downloader.
 */
class WhisperHostTest {
    private fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }

    private fun readWav16(file: File): FloatArray {
        val bytes = file.readBytes()
        // Find the "data" chunk.
        var i = 12
        while (i + 8 <= bytes.size) {
            val id = String(bytes, i, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(bytes, i + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id == "data") {
                val sb = ByteBuffer.wrap(bytes, i + 8, size).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                return FloatArray(sb.remaining()) { sb.get(it) / 32768f }
            }
            i += 8 + size
        }
        error("No data chunk")
    }

    private fun resampleAll(x: FloatArray, from: Int, to: Int): FloatArray {
        val r = Resampler(from, to)
        val out = ArrayList<Float>()
        x.toList().chunked(4096).forEach { out += r.process(it.toFloatArray()).toList() }
        out += r.flush().toList()
        return out.toFloatArray()
    }

    @Test
    fun realModelTranscribesSpeechThroughTheJniBridge() {
        val lib = env("VOI2TX_HOST_WHISPER_LIB")
        val model = env("VOI2TX_WHISPER_MODEL")
        val wav = env("VOI2TX_JFK_WAV")
        assumeTrue(lib != null && model != null && wav != null)
        val engine = WhisperEngine(
            cpuInfo = { "Features : fp asimd fphp asimdhp asimddp" },
            abis = { arrayOf("arm64-v8a") },
            loadLibrary = { System.load(lib!!) },
        )
        assertEquals(null, engine.problem())
        // The phone records at 44.1 kHz: take the 16 kHz sample up to 44.1 kHz and back down
        // through the same resampler the app uses.
        val pcm = resampleAll(resampleAll(readWav16(File(wav!!)), 16_000, 44_100), 44_100, 16_000)
        val progress = mutableListOf<Int>()
        val started = System.nanoTime()
        val result = engine.load(File(model!!)).use { it.transcribe(pcm, null, null, onProgress = { p -> progress += p }) }
        val seconds = (System.nanoTime() - started) / 1e9
        println("Transcript (${"%.1f".format(seconds)} s on the build machine, language ${result.language}): ${result.text}")
        val normalised = result.text.lowercase().replace(Regex("[^a-z ]"), "")
        assertTrue(result.text, normalised.contains("ask not what your country can do for you"))
        assertEquals("en", result.language)
        assertTrue(result.segments.isNotEmpty())
        assertTrue(result.segments.last().endMillis in 9_000..12_000)
        // Word timings (token timestamps) come through for speaker splitting.
        val words = result.segments.flatMap { it.words }
        println("Words: " + words.joinToString { "${it.text}@${it.startMillis}-${it.endMillis}" })
        assertTrue(words.map { it.text.lowercase().trim(',', '.') }.containsAll(listOf("ask", "country")))
        assertTrue(words.zipWithNext().all { (a, b) -> a.startMillis <= b.startMillis })
        assertTrue(words.all { it.endMillis in 0..12_000 })
    }

    @Test
    fun cancellingStopsTheEngine() {
        val lib = env("VOI2TX_HOST_WHISPER_LIB")
        val model = env("VOI2TX_WHISPER_MODEL")
        assumeTrue(lib != null && model != null)
        val engine = WhisperEngine({ "Features : asimdhp asimddp" }, { arrayOf("arm64-v8a") }, { System.load(lib!!) })
        engine.load(File(model!!)).use { m ->
            try {
                m.transcribe(FloatArray(16_000 * 60), "en", null, isCancelled = { true })
                error("expected cancellation")
            } catch (_: SttCancelledException) {
            }
        }
    }

    @Test
    fun appDownloaderFetchesAndVerifiesTheRealTinyModel() {
        assumeTrue(env("VOI2TX_NETWORK_TEST") == "1")
        val tiny = ModelCatalog.all.first { it.modelId == "whisper-tiny-q5_1" }
        val part = File(Files.createTempDirectory("dl").toFile(), "tiny.part")
        ModelDownloader(UrlConnectionSource()).download(tiny.file, part, onProgress = {}, isCancelled = { false })
        assertEquals(tiny.file.bytes, part.length())
    }
}
