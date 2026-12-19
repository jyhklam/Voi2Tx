package com.jyhklam.voi2tx.diagnostics

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class CrashLogTest {
    private val dir = Files.createTempDirectory("crash").toFile()
    private var now = 1_000L
    private val log = CrashLog(File(dir, "crashes"), clock = { now })

    private fun crash(): Throwable = try {
        try { error("Rose Street secret note") } catch (e: IllegalStateException) { throw RuntimeException("meeting with Alice", e) }
    } catch (e: RuntimeException) { e }

    @Test
    fun aCrashKeepsWhereItHappenedButNotItsMessage() {
        log.record(crash())
        val c = log.recent().single()
        assertEquals(1_000L, c.at)
        assertEquals("java.lang.RuntimeException", c.lines.first())
        assertTrue(c.lines.any { it.startsWith("at com.jyhklam.voi2tx.diagnostics.CrashLogTest.crash") })
        assertTrue(c.lines.contains("caused by java.lang.IllegalStateException"))
        val all = c.lines.joinToString("\n")
        assertFalse(all.contains("Rose Street"))
        assertFalse(all.contains("Alice"))
    }

    @Test
    fun onlyTheNewestThreeAreKeptNewestFirst() {
        repeat(5) { now = 1_000L + it; log.record(crash()) }
        assertEquals(listOf(1_004L, 1_003L, 1_002L), log.recent().map { it.at })
    }

    @Test
    fun theHandlerRecordsThenLetsAndroidCloseTheApp() {
        var passedOn: Throwable? = null
        val handler = log.handler { _, e -> passedOn = e }
        val t = crash()
        handler.uncaughtException(Thread.currentThread(), t)
        assertEquals(t, passedOn)
        assertEquals(1, log.recent().size)
    }

    @Test
    fun theReportCarriesCrashesWithOnlyCodeLocations() {
        log.record(crash())
        val roots = com.jyhklam.voi2tx.data.StorageRoots(File(dir, "files")).also { it.ensureCreated() }
        val report = DiagnosticsReport(Diagnostics(roots, { DiagSettings() }), { DiagSettings() }, DeviceFacts(34, emptyList(), "1.0.4"), clock = { 9L }, crashes = { log.recent() })
        val text = ByteArrayOutputStream().also { report.write(it) }.toString()
        val first = JSONObject(text).getJSONArray("crashes").getJSONObject(0)
        assertEquals(1_000L, first.getLong("at"))
        assertEquals("java.lang.RuntimeException", first.getJSONArray("lines").getString(0))
        assertFalse(text.contains("Rose Street"))
    }

    @Test
    fun aLineThatIsNotACodeLocationIsDroppedFromTheReport() {
        assertEquals(Redaction.REDACTED, CrashLog.clean("my secret Rose Street"))
        assertEquals("at a.B.c(B.kt:12)", CrashLog.clean("at a.B.c(B.kt:12)"))
    }
}
