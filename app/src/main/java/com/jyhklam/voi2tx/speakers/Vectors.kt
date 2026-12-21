package com.jyhklam.voi2tx.speakers

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Voice profile vectors: stored as little-endian floats, compared by cosine similarity. */
object Vectors {
    fun pack(v: FloatArray): ByteArray =
        ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putFloat(it) } }.array()

    fun unpack(bytes: ByteArray): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { b.getFloat() }
    }

    /** Cosine similarity in [-1, 1]; 0 when either vector is all zeros or the sizes differ. */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    fun mean(vectors: List<FloatArray>): FloatArray {
        require(vectors.isNotEmpty())
        val out = FloatArray(vectors[0].size)
        vectors.forEach { v -> for (i in out.indices) out[i] += v[i] }
        for (i in out.indices) out[i] /= vectors.size
        return out
    }
}
