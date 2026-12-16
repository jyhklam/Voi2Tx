package com.jyhklam.voi2tx.diagnostics

import com.jyhklam.voi2tx.ai.Embedder
import com.jyhklam.voi2tx.ai.LlmModel
import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.stt.STT_SAMPLE_RATE
import com.jyhklam.voi2tx.stt.SpeechModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** A model loaded for a benchmark, with the ID it is reported under. */
class Loaded<T : Closeable>(val modelId: String, val model: T)

enum class BenchStatus { OK, NOT_INSTALLED, FAILED }

/**
 * One measurement. [score] is speed only: for speech, seconds of audio per second of work (above 1 is
 * faster than real time); for the language model, characters written per second; for embeddings,
 * sentences per second. Nothing here judges accuracy.
 */
data class BenchResult(
    val task: ModelTask,
    val status: BenchStatus,
    val modelId: String? = null,
    val loadMillis: Long = 0,
    val runMillis: Long = 0,
    val score: Double = 0.0,
    val error: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("task", task.name).put("status", status.name)
        .put("modelId", modelId?.let(Redaction::token) ?: JSONObject.NULL)
        .put("loadMillis", loadMillis).put("runMillis", runMillis).put("score", score)
        .put("error", error?.let(Redaction::token) ?: JSONObject.NULL)
}

/**
 * The on-device benchmark (Product spec, diagnostics). Runs each installed model on fixed, made-up
 * input: synthetic audio (tones and noise, no speech), one fixed prompt and fixed sentences, so it
 * never reads the person's notes. Results stay in memory unless the person saves or exports them.
 */
class Benchmark(
    private val stt: suspend () -> Loaded<SpeechModel>?,
    private val llm: suspend () -> Loaded<LlmModel>?,
    private val embedder: suspend () -> Loaded<Embedder>?,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    suspend fun runAll(): List<BenchResult> = listOf(runStt(), runLlm(), runEmbeddings())

    suspend fun runStt(): BenchResult = measure(ModelTask.STT, stt) { model ->
        val pcm = syntheticAudio(AUDIO_SECONDS)
        model.transcribe(pcm, "en", null)
        AUDIO_SECONDS.toDouble()
    }

    suspend fun runLlm(): BenchResult = measure(ModelTask.LLM, llm) { model ->
        model.generate(PROMPT, GRAMMAR, maxTokens = 48).length.toDouble()
    }

    suspend fun runEmbeddings(): BenchResult = measure(ModelTask.EMBEDDING, embedder) { model ->
        SENTENCES.forEach { model.embed("passage: $it") }
        SENTENCES.size.toDouble()
    }

    /** [work] returns the amount done; the score is that amount per second of run time. */
    private suspend fun <T : Closeable> measure(task: ModelTask, load: suspend () -> Loaded<T>?, work: (T) -> Double): BenchResult {
        val t0 = nanoTime()
        val loaded = try {
            load() ?: return BenchResult(task, BenchStatus.NOT_INSTALLED)
        } catch (e: Exception) {
            return BenchResult(task, BenchStatus.FAILED, error = e.javaClass.simpleName)
        }
        val t1 = nanoTime()
        return loaded.model.use { model ->
            try {
                val amount = work(model)
                val t2 = nanoTime()
                val runMs = (t2 - t1) / 1_000_000
                BenchResult(task, BenchStatus.OK, loaded.modelId, (t1 - t0) / 1_000_000, runMs, amount / ((t2 - t1).coerceAtLeast(1) / 1e9))
            } catch (e: Exception) {
                BenchResult(task, BenchStatus.FAILED, loaded.modelId, (t1 - t0) / 1_000_000, error = e.javaClass.simpleName)
            }
        }
    }

    companion object {
        const val AUDIO_SECONDS = 10
        const val PROMPT = "Write one short sentence about the weather."
        const val GRAMMAR = "root ::= [A-Za-z ,.]+"
        val SENTENCES = listOf(
            "Buy milk and eggs on the way home.",
            "The meeting moved to Thursday afternoon.",
            "Ideas for the garden: tomatoes, basil and a small bench.",
            "Call the plumber about the kitchen tap.",
            "Read chapter four before the next class.",
            "The train was twenty minutes late again.",
            "Remember to back up the photos this weekend.",
            "A quiet walk by the river cleared my head.",
        )

        /** Tones with a little noise; deterministic so runs compare fairly. Contains no speech. */
        fun syntheticAudio(seconds: Int): FloatArray {
            val n = seconds * STT_SAMPLE_RATE
            val rnd = java.util.Random(42)
            return FloatArray(n) { i ->
                val t = i.toDouble() / STT_SAMPLE_RATE
                val tone = 0.2 * sin(2 * PI * 220 * t) + 0.1 * sin(2 * PI * 440 * t * (1 + 0.1 * sin(2 * PI * 0.5 * t)))
                (tone + 0.02 * rnd.nextGaussian()).toFloat()
            }
        }

        /** Writes results to a JSON file the person chose to keep. */
        fun save(results: List<BenchResult>, dir: File, now: Long): File {
            dir.mkdirs()
            val f = File(dir, "benchmark-$now.json")
            f.writeText(JSONObject().put("createdAt", now).put("results", JSONArray(results.map { it.toJson() })).toString(2))
            return f
        }
    }
}
