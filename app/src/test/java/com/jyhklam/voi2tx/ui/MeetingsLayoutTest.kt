package com.jyhklam.voi2tx.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.jyhklam.voi2tx.data.ImportProgress
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.recording.RecordingState
import com.jyhklam.voi2tx.stt.SttProgress
import com.jyhklam.voi2tx.stt.TranscriptLine
import com.jyhklam.voi2tx.ui.home.HomeScreen
import com.jyhklam.voi2tx.ui.meetings.MeetingRecordingScreen
import com.jyhklam.voi2tx.ui.meetings.MeetingScreen
import com.jyhklam.voi2tx.ui.meetings.MeetingTab
import com.jyhklam.voi2tx.ui.meetings.MeetingsScreen
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The Meetings section: list, recording screen and the meeting page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class MeetingsLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val weekly = Meeting("m1", MeetingType.MEETING, "Weekly sync", 1_700_000_000_000, 48 * 60_000L, CaptureState.READY, JobState.SUCCEEDED, 0)
    private val lecture = Meeting("m2", MeetingType.LECTURE, "Biology 3.1", 1_699_000_000_000, 90 * 60_000L, CaptureState.SAVED, JobState.RUNNING, 0)

    private val lines = listOf(
        TranscriptLine(0, 0, 300_000, "Welcome everyone to the weekly sync"),
        TranscriptLine(1, 312_000, 600_000, "Next we look at the numbers"),
    )
    private val budget = MeetingMark("k1", "m1", 305_000, "Budget", null)

    private fun list(
        meetings: List<Meeting>,
        progress: SttProgress? = null,
        waiting: Map<String, Int> = emptyMap(),
        onDelete: (Meeting) -> Unit = {},
        importing: ImportProgress? = null,
    ) {
        compose.setContent {
            Voi2TxTheme {
                MeetingsScreen(meetings, progress, waiting, onNew = {}, onImport = {}, onOpen = {}, onDelete = onDelete, importing = importing)
            }
        }
    }

    private fun page(tab: MeetingTab, meeting: Meeting = weekly) {
        compose.setContent {
            Voi2TxTheme {
                MeetingScreen(
                    meeting = meeting, marks = listOf(budget), lines = lines, edited = false, playState = null, progress = null,
                    tab = tab, onTab = {}, onPlayPause = {}, onSeek = {}, onSkip = {}, onSpeed = {}, onLineTap = {},
                    onEditLine = { _, _ -> }, onRestoreOriginal = {}, onCopy = {}, onShare = {}, onRename = { _, _ -> },
                    onEditMark = { _, _ -> }, onDeleteMark = {}, onStop = {}, onTranscribe = {}, onBack = {},
                    speed = 1.0f, photoFile = { File(it) },
                )
            }
        }
    }

    @Test
    fun homeHasAMeetingsButton() {
        var opened = 0
        compose.setContent {
            Voi2TxTheme {
                HomeScreen(emptyList(), null, {}, {}, {}, {}, {}, {}, { File(it) }, inboxCount = 0, onOpenInbox = {}, onOpenMeetings = { opened++ })
            }
        }
        compose.onNodeWithText("Meetings").assertHasClickAction().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun theListShowsTitleTypeAndStatus() {
        compose.mainClock.autoAdvance = false
        list(listOf(weekly, lecture), progress = SttProgress("m2", 63, System.currentTimeMillis() - 21 * 60_000L))
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Weekly sync").assertExists()
        compose.onNodeWithText("Meeting · 48 min", substring = true).assertExists()
        compose.onNodeWithText("Lecture · 1 h 30 min", substring = true).assertExists()
        compose.onNodeWithText("63% · 21 min so far", substring = true).assertExists()
    }

    @Test
    fun aWaitingMeetingSaysWaiting() {
        list(listOf(lecture.copy(sttState = JobState.READY)), waiting = mapOf("m2" to 63))
        compose.onNodeWithText("Waiting · 63%", substring = true).assertExists()
    }

    @Test
    fun aFileThePhoneCannotReadSaysSo() {
        list(listOf(lecture.copy(sttState = JobState.FAILED_PERMANENT, sttError = "DECODE")))
        compose.onNodeWithText("This audio format can't be read on this phone", substring = true).assertExists()
    }

    @Test
    fun importShowsCopyProgressAndCannotStartTwice() {
        list(listOf(weekly), importing = ImportProgress(copiedBytes = 50, totalBytes = 200))
        compose.onNodeWithText("Copying… 25%", substring = true).assertExists()
        compose.onNodeWithText("Import audio").assertIsNotEnabled()
    }

    @Test
    fun recordingScreenHasBookmarkPhotoPauseStop() {
        val active = RecordingState.Active("m1", paused = false, accumulatedMillis = 0, runningSince = android.os.SystemClock.elapsedRealtime(), meeting = true)
        compose.setContent {
            Voi2TxTheme {
                MeetingRecordingScreen(
                    state = active, title = "Weekly sync", type = MeetingType.MEETING, marks = listOf(budget),
                    onBookmark = {}, onPhoto = {}, onPause = {}, onResume = {}, onStop = {},
                    showMovingPictureTip = true, onTipSeen = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Bookmark").assertHasClickAction()
        compose.onNodeWithContentDescription("Photo").assertHasClickAction()
        compose.onNodeWithContentDescription("Pause").assertHasClickAction()
        compose.onNodeWithContentDescription("Stop & save").assertHasClickAction()
        compose.onNodeWithText("Turn off Moving picture in the camera to keep the sound while taking photos").assertExists()
        compose.onNodeWithText("Weekly sync").assertExists()
    }

    @Test
    fun summaryTabSaysItArrivesNextUpdate() {
        page(MeetingTab.SUMMARY)
        compose.onNodeWithText("Summaries arrive in the next update.").assertExists()
    }

    @Test
    fun transcriptLinesShowTimeAndMarksInPlace() {
        page(MeetingTab.TRANSCRIPT)
        val stamp = compose.onNodeWithText("05:12", useUnmergedTree = true).getBoundsInRoot()
        val second = compose.onNodeWithText("Next we look at the numbers", useUnmergedTree = true).getBoundsInRoot()
        val first = compose.onNodeWithText("Welcome everyone to the weekly sync", useUnmergedTree = true).getBoundsInRoot()
        val mark = compose.onNodeWithText("Budget", substring = true, useUnmergedTree = true).getBoundsInRoot()
        assertTrue("time before the text", stamp.right <= second.left && stamp.top < second.bottom)
        assertTrue("mark after line 1", mark.top >= first.bottom)
        assertTrue("mark before line 2", mark.bottom <= second.top)
    }

    @Test
    fun playerHasTheAgreedSkipButtonsAndSpeeds() {
        page(MeetingTab.AUDIO)
        listOf("Back 10 seconds", "Back 5 seconds", "Forward 5 seconds", "Forward 10 seconds", "Forward 20 seconds").forEach {
            compose.onNodeWithContentDescription(it).assertHasClickAction()
        }
        val back10 = compose.onNodeWithContentDescription("Back 10 seconds").getBoundsInRoot()
        val fwd20 = compose.onNodeWithContentDescription("Forward 20 seconds").getBoundsInRoot()
        assertTrue("one row", back10.top < fwd20.bottom && fwd20.top < back10.bottom && back10.left < fwd20.left)
        compose.onNodeWithContentDescription("Playback speed").performClick()
        listOf("0.8×", "1×", "1.1×", "1.25×", "1.5×", "2×").forEach {
            assertTrue("speed $it", compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test
    fun aMeetingRowCanBeDeletedWithoutSwiping() {
        val deleted = mutableListOf<String>()
        list(listOf(weekly), onDelete = { deleted += it.captureId })
        val node = compose.onNodeWithText("Weekly sync", useUnmergedTree = false)
        val delete = node.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Delete" }
        compose.runOnUiThread { delete.action() }
        assertEquals(listOf("m1"), deleted)
    }
}
