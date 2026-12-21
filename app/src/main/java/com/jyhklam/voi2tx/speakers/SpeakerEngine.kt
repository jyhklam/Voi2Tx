package com.jyhklam.voi2tx.speakers

import java.io.Closeable

/**
 * Speaker separation for one window of 16 kHz mono audio. [diarize] returns turns whose `speaker`
 * is the window's own cluster number (0-based); [embed] gives a voice profile for some speech.
 * Not thread-safe: one call at a time.
 */
interface SpeakerEngine : Closeable {
    /** @param numClusters how many people, or -1 to decide by voice. */
    fun diarize(pcm: FloatArray, numClusters: Int = -1, onProgress: (Int) -> Unit = {}): List<Turn>
    fun embed(pcm: FloatArray): FloatArray
}

/** Opens the engine with the installed speaker models; null when they are not installed. */
fun interface SpeakerEngineFactory {
    suspend fun open(): SpeakerEngine?
}

/** sherpa-onnx speaker separation: pyannote 3.0 finds speaker changes, CAM++ tells voices apart. */
class SherpaSpeakerEngine(segmentationModel: java.io.File, voiceModel: java.io.File, threads: Int) : SpeakerEngine {
    private val config = com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig(
        segmentation = com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig(
            pyannote = com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig(segmentationModel.absolutePath),
            numThreads = threads,
        ),
        embedding = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig(model = voiceModel.absolutePath, numThreads = threads),
        clustering = com.k2fsa.sherpa.onnx.FastClusteringConfig(numClusters = -1, threshold = SpeakerTuning.CLUSTER_THRESHOLD),
        minDurationOn = 0.3f,
        minDurationOff = 0.5f,
    )
    private val diarizer = com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization(config = config)
    private val extractor = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor(
        config = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig(model = voiceModel.absolutePath, numThreads = threads),
    )
    private var clusters = -1

    override fun diarize(pcm: FloatArray, numClusters: Int, onProgress: (Int) -> Unit): List<Turn> {
        if (numClusters != clusters) {
            config.clustering = com.k2fsa.sherpa.onnx.FastClusteringConfig(numClusters = numClusters, threshold = SpeakerTuning.CLUSTER_THRESHOLD)
            diarizer.setConfig(config)
            clusters = numClusters
        }
        val segments = diarizer.processWithCallback(pcm, { done, total, _ ->
            if (total > 0) onProgress(done * 100 / total)
            0
        })
        return segments.map { Turn((it.start * 1000).toLong(), (it.end * 1000).toLong(), it.speaker) }
    }

    override fun embed(pcm: FloatArray): FloatArray {
        if (pcm.isEmpty()) return FloatArray(extractor.dim())
        val stream = extractor.createStream()
        try {
            stream.acceptWaveform(pcm, com.jyhklam.voi2tx.stt.STT_SAMPLE_RATE)
            stream.inputFinished()
            return if (extractor.isReady(stream)) extractor.compute(stream) else FloatArray(extractor.dim())
        } finally {
            stream.release()
        }
    }

    override fun close() {
        diarizer.release()
        extractor.release()
    }
}
