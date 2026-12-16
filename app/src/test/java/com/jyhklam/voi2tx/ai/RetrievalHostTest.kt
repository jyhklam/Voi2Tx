package com.jyhklam.voi2tx.ai

import com.jyhklam.voi2tx.search.SearchIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Opt-in checks with real models, skipped in CI (see LlamaHostTest for the host library):
 *  - VOI2TX_HOST_LLAMA_LIB: host build of libvoi2tx_llama.so
 *  - VOI2TX_EMBED_MODEL: multilingual-e5-small-q8_0.gguf (cross-language retrieval)
 *  - VOI2TX_LLM_MODEL: a Qwen3 GGUF (assistant answer with citations)
 * Synthetic notes only. Results are printed so they can be recorded in the changelog.
 */
@RunWith(RobolectricTestRunner::class)
class RetrievalHostTest {
    private fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }

    private fun engine(lib: String) = LlamaEngine(
        cpuInfo = { "Features : fp asimd fphp asimdhp asimddp" },
        abis = { arrayOf("arm64-v8a") },
        loadLibrary = { System.load(lib) },
        threads = 4,
    )

    private val notes = listOf(
        "plumber" to "Call the plumber tomorrow at 10am about the kitchen sink leak",
        "budget" to "Quarterly budget review with the finance team next Thursday",
        "milk" to "Buy milk, eggs and bread on the way home",
        "dentist" to "Dentist appointment moved to Monday 3pm",
        "car" to "Car service is due in March, book the workshop",
        "flight" to "Flight to Penang on 20 December, check in online the day before",
        "gym" to "Gym sessions on Wednesday and Saturday mornings",
        "mum" to "妈妈的生日是一月五日，要订蛋糕",
        "rent" to "房租每个月一号要转账给房东",
        "printer" to "办公室的打印机坏了，要联系维修",
        "durian" to "Beli durian untuk kenduri hujung minggu ini",
        "school" to "Yuran sekolah anak perlu dibayar sebelum Jumaat",
        "wifi" to "Router WiFi rumah perlu ditukar, internet selalu putus",
        "insurance" to "Renew the car insurance before it expires in January",
        "idea" to "Idea: a small herb garden on the balcony",
        "decision" to "Decided to use the blue paint for the living room",
    )

    /** Query, the note it should find. Several cross languages on purpose. */
    private val queries = listOf(
        "when is the plumber coming" to "plumber",
        "水管工什么时候来" to "plumber",
        "bila tukang paip datang" to "plumber",
        "finance meeting" to "budget",
        "预算会议" to "budget",
        "groceries to buy" to "milk",
        "teeth checkup" to "dentist",
        "mother's birthday cake" to "mum",
        "monthly rent payment to landlord" to "rent",
        "broken printer at the office" to "printer",
        "school fees deadline" to "school",
        "home internet problem" to "wifi",
        "travel plans in December" to "flight",
        "what colour for the living room" to "decision",
        "berapa kali pergi gim" to "gym",
        "保险续期" to "insurance",
    )

    @Test
    fun realEmbeddingsFindNotesAcrossLanguages() {
        val lib = env("VOI2TX_HOST_LLAMA_LIB")
        val model = env("VOI2TX_EMBED_MODEL")
        assumeTrue(lib != null && model != null)
        engine(lib!!).loadEmbedder(java.io.File(model!!)).use { e ->
            assertEquals(384, e.dimension)
            var started = System.nanoTime()
            val vectors = notes.map { (_, text) -> e.embed(SearchIndex.PASSAGE + text) }
            val perNoteMs = (System.nanoTime() - started) / 1e6 / notes.size
            assertTrue(vectors.all { it.isUnitVector() })
            var top1 = 0
            var top3 = 0
            var aboveFloor = 0
            started = System.nanoTime()
            queries.forEach { (q, expected) ->
                val qv = e.embed(SearchIndex.QUERY + q)
                val ranked = notes.indices.map { i -> notes[i].first to vectors[i].indices.sumOf { (vectors[i][it] * qv[it]).toDouble() } }
                    .sortedByDescending { it.second }
                val best = ranked.first().second
                val floor = maxOf(SearchIndex.MIN_SIMILARITY.toDouble(), best - SearchIndex.SIMILARITY_WINDOW)
                val pos = ranked.indexOfFirst { it.first == expected }
                if (pos == 0) top1++
                if (pos in 0..2) top3++
                if (ranked[pos].second >= floor) aboveFloor++
                println("query '$q' -> expected $expected at rank ${pos + 1} (sim %.3f, best %s %.3f)".format(ranked[pos].second, ranked[0].first, best))
            }
            val perQueryMs = (System.nanoTime() - started) / 1e6 / queries.size
            println("E5 host: %.1f ms per note, %.1f ms per query; top-1 %d/%d, top-3 %d/%d, kept by floor %d/%d"
                .format(perNoteMs, perQueryMs, top1, queries.size, top3, queries.size, aboveFloor, queries.size))
            // Provisional bar for a 16-note synthetic set; the device benchmark replaces it.
            assertTrue("top-3 $top3/${queries.size}", top3 >= queries.size * 0.8)
        }
    }

    @Test
    fun realModelAnswersFromSourcesWithCitations() {
        val lib = env("VOI2TX_HOST_LLAMA_LIB")
        val model = env("VOI2TX_LLM_MODEL")
        assumeTrue(lib != null && model != null)
        val now = ZonedDateTime.of(2026, 12, 16, 9, 0, 0, 0, ZoneId.of("Asia/Kuala_Lumpur"))
        val sources = listOf(
            AnswerSource("S1", "entry:a", "Plumber", "note, 2026-12-15\nCall the plumber tomorrow at 10am about the kitchen sink leak"),
            AnswerSource("S2", "entry:b", "Milk", "note, 2026-12-14\nBuy milk, eggs and bread on the way home"),
        )
        engine(lib!!).load(java.io.File(model!!)).use { m ->
            listOf("When is the plumber coming?" to true, "What is my passport number?" to false).forEach { (question, answerable) ->
                val req = AnswerRequest(question, sources, emptyList(), now)
                val p = AnswerContract.structured(req)
                val started = System.nanoTime()
                val raw = m.generate(p.chatMl(), p.grammar, p.maxLocalTokens)
                val ms = (System.nanoTime() - started) / 1e6
                val answer = AnswerContract.parse(raw, req)
                println("assistant host (%.0f ms) '%s' -> found=%s cites=%s text=%s".format(ms, question, answer.found, answer.citedKeys, answer.text))
                if (answerable) assertEquals(listOf("entry:a"), answer.citedKeys)
            }
        }
    }
}
