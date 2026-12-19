package com.jyhklam.voi2tx.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.ui.common.transcribingDetail
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FormatTest {
    @Test
    fun transcribingDetailCoversEachRange() {
        val res = ApplicationProvider.getApplicationContext<Context>().resources
        assertEquals("Starting…", transcribingDetail(res, null, 0))
        assertEquals("40% · just started", transcribingDetail(res, 40, 30_000))
        assertEquals("40% · 12 min so far", transcribingDetail(res, 40, 12 * 60_000L))
        assertEquals("40% · 1 h 5 min so far", transcribingDetail(res, 40, 65 * 60_000L))
    }
}
