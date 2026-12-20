package com.jyhklam.voi2tx.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.ui.meetings.MeetingScreen
import com.jyhklam.voi2tx.ui.meetings.MeetingTab
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Deleting a bookmark or photo moment asks first. Kept apart from MeetingsLayoutTest: under Robolectric a
 * dialog holding a text field never settles at that class's screen-size qualifiers.
 */
@RunWith(RobolectricTestRunner::class)
class MeetingMarkDeleteTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun deletingAMarkAsksFirst() {
        val deleted = mutableListOf<String>()
        val meeting = Meeting("m1", MeetingType.MEETING, "Weekly sync", 1_700_000_000_000, 48 * 60_000L, CaptureState.READY, JobState.SUCCEEDED, 0)
        compose.setContent {
            Voi2TxTheme {
                MeetingScreen(
                    meeting = meeting, marks = listOf(MeetingMark("k1", "m1", 305_000, "Budget", null)), lines = emptyList(), edited = false,
                    playState = null, progress = null, tab = MeetingTab.AUDIO, onTab = {}, onPlayPause = {}, onSeek = {}, onSkip = {}, onSpeed = {},
                    onLineTap = {}, onEditLine = { _, _ -> }, onRestoreOriginal = {}, onCopy = {}, onShare = {}, onRename = { _, _ -> },
                    onEditMark = { _, _ -> }, onDeleteMark = { deleted += it }, onStop = {}, onTranscribe = {}, onBack = {},
                    speed = 1.0f, photoFile = { File(it) },
                )
            }
        }
        compose.onNodeWithContentDescription("Edit").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertTrue("not deleted before confirming", deleted.isEmpty())
        compose.onNodeWithText("Delete this bookmark?").assertExists()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("k1"), deleted)
    }
}
