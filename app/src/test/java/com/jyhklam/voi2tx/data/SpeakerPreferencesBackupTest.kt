package com.jyhklam.voi2tx.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpeakerPreferencesBackupTest {
    @Test
    fun tellSpeakersApartIsInTheBackup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = AppPreferences(context)
        preferences.setTellSpeakersApart(false)
        assertEquals(false, preferences.snapshot().opt("meetings.tellSpeakersApart"))
    }
}
