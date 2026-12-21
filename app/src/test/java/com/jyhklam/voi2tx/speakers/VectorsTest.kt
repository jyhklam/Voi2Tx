package com.jyhklam.voi2tx.speakers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class VectorsTest {
    @Test
    fun packUnpackAndCosine() {
        val v = floatArrayOf(1f, -2.5f, 3.25f, 0f)
        assertEquals(16, Vectors.pack(v).size)
        assertArrayEquals(v, Vectors.unpack(Vectors.pack(v)), 0f)
        assertEquals(1f, Vectors.cosine(floatArrayOf(1f, 1f), floatArrayOf(2f, 2f)), 1e-6f)
        assertEquals(0f, Vectors.cosine(floatArrayOf(1f, 0f), floatArrayOf(0f, 3f)), 1e-6f)
        assertEquals(-1f, Vectors.cosine(floatArrayOf(1f, 0f), floatArrayOf(-1f, 0f)), 1e-6f)
        assertEquals(0f, Vectors.cosine(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f)), 0f)
        assertArrayEquals(floatArrayOf(2f, 3f), Vectors.mean(listOf(floatArrayOf(1f, 2f), floatArrayOf(3f, 4f))), 1e-6f)
    }
}
