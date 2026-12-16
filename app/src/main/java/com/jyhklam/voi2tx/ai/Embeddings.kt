package com.jyhklam.voi2tx.ai

import com.jyhklam.voi2tx.stt.EngineProblem
import java.io.Closeable
import java.io.File

/** A loaded embedding model. Not thread-safe: one call at a time. */
interface Embedder : Closeable {
    val dimension: Int

    /** L2-normalised vector. E5 expects "query: " or "passage: " in front of the text. */
    fun embed(text: String): FloatArray
}

/** A local embedding runtime (AI spec §3: encode text chunks into one vector namespace). */
interface EmbeddingEngine {
    fun problem(): EngineProblem?
    fun loadEmbedder(modelFile: File, contextTokens: Int = EMBED_CONTEXT): Embedder

    companion object {
        /** E5 Small reads at most 512 tokens. */
        const val EMBED_CONTEXT = 512
    }
}

/** Unit-length check shared by the activation test and the index. */
fun FloatArray.isUnitVector(): Boolean {
    var sum = 0.0
    for (v in this) {
        if (v.isNaN() || v.isInfinite()) return false
        sum += v.toDouble() * v
    }
    return kotlin.math.abs(sum - 1.0) < 1e-3
}
