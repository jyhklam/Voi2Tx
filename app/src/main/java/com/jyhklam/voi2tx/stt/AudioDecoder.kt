package com.jyhklam.voi2tx.stt

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Turns a recording into 16 kHz mono float PCM for speech-to-text. */
/** The file holds no audio the phone can read; transcription fails with category DECODE. */
class AudioDecodeException(message: String) : java.io.IOException(message)

fun interface AudioDecoder {
    /** Decodes [file], handing over chunks of at most [chunkSeconds] of 16 kHz mono audio. */
    fun decode(file: File, chunkSeconds: Int, onChunk: (FloatArray) -> Unit)
}

/** Android MediaCodec decoder for the app's AAC recordings (and anything else the phone can decode). */
class MediaCodecAudioDecoder : AudioDecoder {
    override fun decode(file: File, chunkSeconds: Int, onChunk: (FloatArray) -> Unit) {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        try {
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw AudioDecodeException("No audio track in the recording")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var resampler = Resampler(sampleRate, STT_SAMPLE_RATE)
            val out = ChunkBuffer(STT_SAMPLE_RATE * chunkSeconds, onChunk)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            try {
                while (!outputDone) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buffer = codec.getInputBuffer(inIndex)!!
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            resampler = Resampler(sampleRate, STT_SAMPLE_RATE)
                        }
                        outIndex >= 0 -> {
                            val buffer = codec.getOutputBuffer(outIndex)!!
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val shorts = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val frames = shorts.remaining() / channels
                            val mono = FloatArray(frames)
                            for (i in 0 until frames) {
                                var sum = 0f
                                for (c in 0 until channels) sum += shorts.get(i * channels + c)
                                mono[i] = sum / channels / 32768f
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            out.add(resampler.process(mono))
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                out.add(resampler.flush())
                out.finish()
            } finally {
                codec.stop()
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }
}

/** Collects resampled audio and emits it in fixed-size chunks. */
class ChunkBuffer(private val chunkSamples: Int, private val onChunk: (FloatArray) -> Unit) {
    private var buf = FloatArray(chunkSamples)
    private var n = 0

    fun add(samples: FloatArray) {
        var i = 0
        while (i < samples.size) {
            val take = minOf(chunkSamples - n, samples.size - i)
            System.arraycopy(samples, i, buf, n, take)
            n += take
            i += take
            if (n == chunkSamples) {
                onChunk(buf)
                buf = FloatArray(chunkSamples)
                n = 0
            }
        }
    }

    fun finish() {
        if (n > 0) onChunk(buf.copyOf(n))
        n = 0
    }
}

/**
 * Streaming windowed-sinc resampler. Low-pass filters at the lower of the two Nyquist
 * frequencies, so 44.1 kHz recordings do not alias when brought down to 16 kHz.
 * Output length is ceil(input length × outRate / inRate) once [flush] has been called.
 */
class Resampler(private val inRate: Int, private val outRate: Int, private val halfTaps: Int = 16) {
    private val ratio = inRate.toDouble() / outRate
    private val cutoff = minOf(1.0, outRate.toDouble() / inRate) * 0.95

    /** Buffered input; index 0 corresponds to absolute input sample [offset]. */
    private var data = FloatArray(0)
    private var offset = 0L
    private var totalIn = 0L
    private var emitted = 0L

    fun process(input: FloatArray): FloatArray {
        if (inRate == outRate) { totalIn += input.size; emitted += input.size; return input.copyOf() }
        append(input)
        // An output sample can be made once all its right-hand taps have arrived.
        return produce { t -> floor(t).toLong() + halfTaps < offset + data.size }
    }

    fun flush(): FloatArray {
        if (inRate == outRate) return FloatArray(0)
        val wanted = kotlin.math.ceil(totalIn / ratio).toLong()
        val inputSoFar = totalIn
        append(FloatArray(halfTaps + 1))
        totalIn = inputSoFar
        return produce { _ -> emitted < wanted }
    }

    private fun append(input: FloatArray) {
        data += input
        totalIn += input.size
    }

    private inline fun produce(canEmit: (Double) -> Boolean): FloatArray {
        val out = ArrayList<Float>()
        while (true) {
            val t = emitted * ratio
            if (!canEmit(t)) break
            val center = floor(t).toLong()
            var acc = 0.0
            var norm = 0.0
            for (k in center - halfTaps + 1..center + halfTaps) {
                val idx = (k - offset).toInt()
                if (k < 0 || idx < 0 || idx >= data.size) continue
                val w = kernel(t - k)
                acc += data[idx] * w
                norm += w
            }
            out.add(if (norm != 0.0) (acc / norm).toFloat() else 0f)
            emitted++
        }
        // Drop input no future output sample can reach.
        val keepFrom = (floor(emitted * ratio).toLong() - halfTaps + 1).coerceAtLeast(offset)
        val drop = (keepFrom - offset).toInt().coerceAtMost(data.size)
        if (drop > 0) {
            data = data.copyOfRange(drop, data.size)
            offset += drop
        }
        return out.toFloatArray()
    }

    private fun kernel(x: Double): Double {
        val ax = abs(x)
        if (ax >= halfTaps) return 0.0
        val sinc = if (ax < 1e-9) 1.0 else sin(PI * cutoff * x) / (PI * cutoff * x)
        val window = 0.5 * (1 + cos(PI * x / halfTaps))
        return sinc * window
    }
}
