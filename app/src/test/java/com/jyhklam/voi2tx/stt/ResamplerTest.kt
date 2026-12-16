package com.jyhklam.voi2tx.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin
import kotlin.math.sqrt

class ResamplerTest {
    private fun sine(freq: Double, rate: Int, seconds: Double) =
        FloatArray((rate * seconds).toInt()) { (0.5 * sin(2 * PI * freq * it / rate)).toFloat() }

    private fun resample(input: FloatArray, from: Int, to: Int, chunk: Int): FloatArray {
        val r = Resampler(from, to)
        val out = ArrayList<Float>()
        var i = 0
        while (i < input.size) {
            val end = minOf(input.size, i + chunk)
            out += r.process(input.copyOfRange(i, end)).toList()
            i = end
        }
        out += r.flush().toList()
        return out.toFloatArray()
    }

    private fun rms(x: FloatArray, from: Int, to: Int) = sqrt((from until to).sumOf { (x[it] * x[it]).toDouble() } / (to - from))

    /** Correlation with a reference sine of [freq] at [rate]: near 1 means the tone survived intact. */
    private fun toneMatch(x: FloatArray, freq: Double, rate: Int): Double {
        var best = 0.0
        for (phase in 0 until 16) {
            val ph = 2 * PI * phase / 16
            var dot = 0.0; var ref = 0.0
            for (i in 2000 until x.size - 2000) {
                val r = sin(2 * PI * freq * i / rate + ph)
                dot += x[i] * r; ref += r * r
            }
            best = maxOf(best, dot / sqrt(ref) / sqrt((2000 until x.size - 2000).sumOf { (x[it] * x[it]).toDouble() }))
        }
        return best
    }

    @Test
    fun lengthMatchesRateRatio() {
        val input = sine(440.0, 44_100, 2.0)
        val out = resample(input, 44_100, 16_000, chunk = 1024)
        assertEquals(ceil(input.size * 16_000.0 / 44_100).toInt(), out.size)
    }

    @Test
    fun chunkSizeDoesNotChangeTheResult() {
        val input = sine(1000.0, 44_100, 1.0)
        val a = resample(input, 44_100, 16_000, chunk = 333)
        val b = resample(input, 44_100, 16_000, chunk = 8192)
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals(a[i], b[i], 1e-5f)
    }

    @Test
    fun speechBandToneIsPreserved() {
        val out = resample(sine(1000.0, 44_100, 1.0), 44_100, 16_000, chunk = 1000)
        assertTrue(toneMatch(out, 1000.0, 16_000) > 0.99)
        assertEquals(0.5 / sqrt(2.0), rms(out, 2000, out.size - 2000), 0.02)
    }

    @Test
    fun toneAboveNewNyquistIsRemovedNotAliased() {
        // 12 kHz would alias to 4 kHz at 16 kHz without the low-pass filter.
        val out = resample(sine(12_000.0, 44_100, 1.0), 44_100, 16_000, chunk = 1000)
        assertTrue("residual ${rms(out, 2000, out.size - 2000)}", rms(out, 2000, out.size - 2000) < 0.02)
    }

    @Test
    fun sameRatePassesThrough() {
        val input = sine(300.0, 16_000, 0.1)
        assertTrue(resample(input, 16_000, 16_000, 100).contentEquals(input))
    }

    @Test
    fun chunkBufferSplitsAndKeepsTheRemainder() {
        val chunks = mutableListOf<FloatArray>()
        val b = ChunkBuffer(10) { chunks += it.copyOf() }
        b.add(FloatArray(7) { it.toFloat() })
        b.add(FloatArray(15) { (100 + it).toFloat() })
        b.finish()
        assertEquals(listOf(10, 10, 2), chunks.map { it.size })
        assertEquals(6f, chunks[0][6]); assertEquals(100f, chunks[0][7]); assertEquals(114f, chunks[2][1])
    }

    @Test
    fun cpuCheckNeedsFp16AndDotProductOnEveryCore() {
        val good = "processor : 0\nFeatures : fp asimd fphp asimdhp asimddp\nprocessor : 1\nFeatures : fp asimd fphp asimdhp asimddp\n"
        val mixed = "Features : fp asimd fphp asimdhp asimddp\nFeatures : fp asimd\n"
        assertTrue(WhisperEngine.cpuSupported(good))
        assertFalse(WhisperEngine.cpuSupported(mixed))
        assertFalse(WhisperEngine.cpuSupported(""))
    }

    @Test
    fun segmentsJoinWithoutSpacesBetweenChineseText() {
        assertEquals("你好世界 hello there", joinSegments(listOf("你好", "世界", " hello", "there ")))
        assertEquals(6, WhisperEngine.threadCount(8))
        assertTrue(abs(WhisperEngine.threadCount(2) - 2) == 0)
    }
}
