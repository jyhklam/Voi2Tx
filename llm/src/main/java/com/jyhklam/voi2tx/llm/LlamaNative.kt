package com.jyhklam.voi2tx.llm

/**
 * JNI surface of libvoi2tx_llama (llm/src/main/cpp/llama_jni.cpp). Callers must check the CPU
 * before [ensureLoaded]: the library needs ARMv8.2 with fp16 and dot product.
 */
object LlamaNative {
    @Volatile private var loaded = false

    /** Loads the native library once. [loader] is replaced in host tests. */
    @Synchronized
    fun ensureLoaded(loader: () -> Unit = { System.loadLibrary("voi2tx_llama") }) {
        if (!loaded) {
            loader()
            loaded = true
        }
    }

    external fun load(path: String, nCtx: Int, threads: Int): Long
    external fun free(handle: Long)
    external fun cancel(handle: Long)
    external fun generatedTokens(handle: Long): Int
    external fun countTokens(handle: Long, text: String): Int

    /** @throws IllegalStateException with message cancelled, too_long, grammar or decode. */
    external fun generate(handle: Long, prompt: String, grammar: String, maxTokens: Int): String
    external fun systemInfo(): String

    /** Loads an embedding model with mean pooling. Free with [free]. Returns 0 on failure. */
    external fun loadEmbedder(path: String, nCtx: Int, threads: Int): Long
    external fun embeddingSize(handle: Long): Int

    /** L2-normalised embedding. @throws IllegalStateException with message decode. */
    external fun embed(handle: Long, text: String): FloatArray
}
