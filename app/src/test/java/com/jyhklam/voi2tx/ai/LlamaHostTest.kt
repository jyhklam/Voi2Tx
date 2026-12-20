package com.jyhklam.voi2tx.ai

import com.jyhklam.voi2tx.domain.EntryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Opt-in check against the real llama.cpp bridge, skipped in CI. To run it, build the JNI library
 * for the host (cmake -S llm/src/main/cpp) and set:
 *  - VOI2TX_HOST_LLAMA_LIB: path to the host libvoi2tx_llama.so
 *  - VOI2TX_LLM_MODEL: a catalog GGUF model (e.g. Qwen3-0.6B-Q8_0.gguf)
 * It proves the grammar is accepted by llama.cpp and that a real answer passes the validator.
 */
@RunWith(RobolectricTestRunner::class)
class LlamaHostTest {
    private fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }

    @Test
    fun realModelProducesAValidExtraction() {
        val lib = env("VOI2TX_HOST_LLAMA_LIB")
        val model = env("VOI2TX_LLM_MODEL")
        assumeTrue(lib != null && model != null)
        val engine = LlamaEngine(
            cpuInfo = { "Features : fp asimd fphp asimdhp asimddp" },
            abis = { arrayOf("arm64-v8a") },
            loadLibrary = { System.load(lib!!) },
            threads = 4,
        )
        val req = ExtractionRequest(
            captureText = "Remind me to call the plumber tomorrow at 10am about the kitchen sink leak.",
            candidates = listOf(
                TopicCandidate("t1", "topic-home", "Home", listOf("house", "kitchen")),
                TopicCandidate("t2", "topic-work", "Work", emptyList()),
            ),
            selectedHandle = null,
            now = ZonedDateTime.of(2026, 12, 16, 9, 0, 0, 0, ZoneId.of("Asia/Kuala_Lumpur")),
        )
        val started = System.nanoTime()
        val raw = engine.load(File(model!!)).use { m ->
            m.generate(ExtractionContract.qwenPrompt(req), ExtractionContract.grammar(req.candidates.map { it.handle }), ExtractionContract.LOCAL_MAX_TOKENS)
        }
        println("LLM answer in ${(System.nanoTime() - started) / 1_000_000} ms: $raw")
        val result = ExtractionContract.parse(raw, req)
        assertTrue(result.entries.isNotEmpty())
        val first = result.entries.first()
        assertEquals(EntryType.TASK, first.type)
        assertTrue(first.topicIds.all { it in setOf("topic-home", "topic-work") })
    }

    @Test
    fun activationTestRunPasses() {
        val lib = env("VOI2TX_HOST_LLAMA_LIB")
        val model = env("VOI2TX_LLM_MODEL")
        assumeTrue(lib != null && model != null)
        val engine = LlamaEngine(
            cpuInfo = { "Features : fp asimd fphp asimdhp asimddp" },
            abis = { arrayOf("arm64-v8a") },
            loadLibrary = { System.load(lib!!) },
            threads = 4,
        )
        val out = engine.load(File(model!!), com.jyhklam.voi2tx.models.ModelRepository.SMOKE_CONTEXT).use {
            it.generate(com.jyhklam.voi2tx.models.ModelRepository.SMOKE_PROMPT, com.jyhklam.voi2tx.models.ModelRepository.SMOKE_GRAMMAR, 4)
        }
        assertEquals("ok", out)
    }

    @Test
    fun cancellationStopsGeneration() {
        val lib = env("VOI2TX_HOST_LLAMA_LIB")
        val model = env("VOI2TX_LLM_MODEL")
        assumeTrue(lib != null && model != null)
        val engine = LlamaEngine(
            cpuInfo = { "Features : fp asimd fphp asimdhp asimddp" },
            abis = { arrayOf("arm64-v8a") },
            loadLibrary = { System.load(lib!!) },
            threads = 4,
        )
        engine.load(File(model!!)).use { m ->
            try {
                m.generate("<|im_start|>user\nCount to one thousand.<|im_end|>\n<|im_start|>assistant\n", "", 2000, isCancelled = { true })
                throw AssertionError("Expected cancellation")
            } catch (_: LlmCancelledException) {
            }
        }
    }

    /** The summary grammar is accepted and a real answer parses, for an English meeting and a Chinese lecture. */
    @Test
    fun realModelSummarisesMeetingParts() {
        val lib = env("VOI2TX_HOST_LLAMA_LIB")
        val model = env("VOI2TX_LLM_MODEL")
        assumeTrue(lib != null && model != null)
        val engine = LlamaEngine(
            cpuInfo = { "Features : fp asimd fphp asimdhp asimddp" },
            abis = { arrayOf("arm64-v8a") },
            loadLibrary = { System.load(lib!!) },
            threads = 4,
        )
        val english = listOf(
            "Okay let's start. The Q1 budget is forty thousand ringgit.",
            "We decided to hire one contractor for the website.",
            "Amy will send the budget sheet by Friday.",
            "We still don't know who owns marketing.",
        )
        val chinese = listOf("今天我们讲渗透作用。", "渗透是水分子通过半透膜从低浓度溶液移动到高浓度溶液的过程。", "细胞在高渗溶液中会失水皱缩。")
        engine.load(File(model!!)).use { m ->
            for ((type, said) in listOf(com.jyhklam.voi2tx.domain.MeetingType.MEETING to english, com.jyhklam.voi2tx.domain.MeetingType.LECTURE to chinese)) {
                val lines = said.mapIndexed { i, t -> com.jyhklam.voi2tx.stt.TranscriptLine(i, i * 20_000L, i * 20_000L + 19_000, t) }
                val part = SummaryContract.parts(lines).single()
                val prompt = SummaryContract.partPrompt(type, com.jyhklam.voi2tx.domain.SummaryLanguage.AS_SPOKEN, part, 1)
                val started = System.nanoTime()
                val raw = m.generate(prompt.chatMl(), prompt.grammar, prompt.maxLocalTokens)
                println("Summary ($type) in ${(System.nanoTime() - started) / 1_000_000} ms: $raw")
                val s = SummaryContract.parsePart(raw, type, part)
                assertTrue(s.overview.isNotBlank())
                val ov = SummaryContract.overviewPrompt(type, com.jyhklam.voi2tx.domain.SummaryLanguage.AS_SPOKEN, listOf(s.overview, s.overview))
                val rawOv = m.generate(ov.chatMl(), ov.grammar, ov.maxLocalTokens)
                println("Overview: $rawOv")
                assertTrue(SummaryContract.parseOverview(rawOv).isNotBlank())
            }
        }
    }
}
