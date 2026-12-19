package com.jyhklam.voi2tx.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class LastExitTest {

    @Test
    fun androidReasonsBecomePlainCauses() {
        assertEquals(ExitCause.LOW_MEMORY, LastExits.cause(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals(ExitCause.CRASH, LastExits.cause(ApplicationExitInfo.REASON_CRASH))
        assertEquals(ExitCause.CRASH, LastExits.cause(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals(ExitCause.NOT_RESPONDING, LastExits.cause(ApplicationExitInfo.REASON_ANR))
        assertEquals(ExitCause.STOPPED_BY_SYSTEM, LastExits.cause(ApplicationExitInfo.REASON_SIGNALED))
        assertEquals(ExitCause.STOPPED_BY_SYSTEM, LastExits.cause(ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE))
        assertEquals(ExitCause.STOPPED_BY_PERSON, LastExits.cause(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertEquals(ExitCause.UPDATED, LastExits.cause(ApplicationExitInfo.REASON_PACKAGE_UPDATED))
        assertEquals(ExitCause.CLOSED_NORMALLY, LastExits.cause(ApplicationExitInfo.REASON_EXIT_SELF))
        assertEquals(ExitCause.OTHER, LastExits.cause(999))
    }

    @Test
    fun anExitIsBuiltFromWhatAndroidRecorded() {
        val e = LastExits.of(ApplicationExitInfo.REASON_LOW_MEMORY, 1_000L, ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE, 600 * 1024L, "low memory: kill")
        assertEquals(ExitCause.LOW_MEMORY, e.cause)
        assertEquals(1_000L, e.at)
        assertEquals(ExitPlace.BACKGROUND_WORK, e.place)
        assertEquals(600, e.memoryMb)
        assertEquals("low memory: kill", e.detail)
        val cached = LastExits.of(ApplicationExitInfo.REASON_SIGNALED, 1L, ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED, 0L, null)
        assertEquals(ExitPlace.BACKGROUND, cached.place)
        assertEquals(ExitPlace.ON_SCREEN, LastExits.of(4, 1L, ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND, 0L, null).place)
        assertNull(cached.memoryMb)
        assertNull(cached.detail)
    }

    @Test
    fun theReportSaysWhyTheAppClosedWithoutPersonalText() {
        val dir = Files.createTempDirectory("diag").toFile()
        val diagnostics = Diagnostics(com.jyhklam.voi2tx.data.StorageRoots(File(dir, "files")).also { it.ensureCreated() }, { DiagSettings() })
        val exits = listOf(LastExit(ExitCause.LOW_MEMORY, 5L, ExitPlace.ON_SCREEN, 700, "stop because Rose Street secret note"))
        val report = DiagnosticsReport(diagnostics, { DiagSettings() }, DeviceFacts(34, listOf("arm64-v8a"), "1.0.3"), clock = { 9L }, exits = { exits })
        val text = ByteArrayOutputStream().also { report.write(it) }.toString()
        val first = JSONObject(text).getJSONArray("lastExits").getJSONObject(0)
        assertEquals("LOW_MEMORY", first.getString("cause"))
        assertEquals(5L, first.getLong("at"))
        assertEquals("ON_SCREEN", first.getString("place"))
        assertEquals(700, first.getInt("memoryMb"))
        assertTrue(first.getString("detail").startsWith("stop because"))
        assertFalse(text.contains("Rose Street"))
        dir.deleteRecursively()
    }

    @Test
    fun theScreenLineSaysWhatHappenedInPlainWords() {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val line = com.jyhklam.voi2tx.ui.security.exitLine(res, LastExit(ExitCause.LOW_MEMORY, 0L, ExitPlace.BACKGROUND_WORK, 812, null))
        assertTrue(line, line.startsWith("Closed by the phone to free memory · "))
        assertTrue(line, line.endsWith(" · in the background, notification showing · using 812 MB"))
    }
}
