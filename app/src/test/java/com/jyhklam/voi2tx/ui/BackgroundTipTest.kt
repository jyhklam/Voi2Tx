package com.jyhklam.voi2tx.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.ui.meetings.BackgroundTip
import com.jyhklam.voi2tx.ui.meetings.MeetingsScreen
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** v1.2.1: phones that stop background work (Honor's power manager) are told how to let transcription carry on. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class BackgroundTipTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val transcribing = Meeting("m1", MeetingType.MEETING, "Weekly sync", 1_700_000_000_000, 38 * 60_000L, CaptureState.SAVED, JobState.RUNNING, 0)
    private val done = transcribing.copy(sttState = JobState.SUCCEEDED)
    private val taps = mutableListOf<String>()

    private fun show(meetings: List<Meeting>, tip: BackgroundTip?) = compose.setContent {
        Voi2TxTheme {
            MeetingsScreen(
                meetings = meetings, progress = null, waitingPercent = emptyMap(), onNew = {}, onImport = {}, onOpen = {}, onDelete = {},
                backgroundTip = tip,
                onBackgroundAction = { taps += it },
            )
        }
    }

    @Test
    fun whileTranscribingTheTipOffersBothSettings() {
        show(listOf(transcribing), BackgroundTip(askBattery = true, appLaunch = true))
        compose.onNodeWithText("Keep transcribing when you leave the app", substring = true).assertExists()
        compose.onNodeWithText("Allow background use").performScrollTo().performClick()
        compose.onNodeWithText("Open App launch").performScrollTo().performClick()
        compose.onNodeWithText("Got it").performScrollTo().performClick()
        assertEquals(listOf("battery", "appLaunch", "dismiss"), taps)
    }

    @Test
    fun noTipWhenNothingIsTranscribing() {
        show(listOf(done), BackgroundTip(askBattery = true, appLaunch = true))
        compose.onNodeWithText("Keep transcribing when you leave the app", substring = true).assertDoesNotExist()
    }

    @Test
    fun theBatteryButtonGoesOnceAllowed() {
        show(listOf(transcribing), BackgroundTip(askBattery = false, appLaunch = true))
        compose.onNodeWithText("Allow background use").assertDoesNotExist()
        compose.onNodeWithText("Open App launch").assertExists()
    }
}
