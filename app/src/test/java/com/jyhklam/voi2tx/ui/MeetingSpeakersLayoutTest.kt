package com.jyhklam.voi2tx.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.jyhklam.voi2tx.data.db.PersonRow
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.speakers.NamedSpeaker
import com.jyhklam.voi2tx.stt.TranscriptLine
import com.jyhklam.voi2tx.ui.meetings.MeetingScreen
import com.jyhklam.voi2tx.ui.meetings.MeetingTab
import com.jyhklam.voi2tx.ui.meetings.SpeakerAction
import com.jyhklam.voi2tx.ui.meetings.SpeakerTarget
import com.jyhklam.voi2tx.ui.meetings.SpeakersUi
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** v1.2: who said what on the meeting's Transcript tab. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class MeetingSpeakersLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val meeting = Meeting("m1", MeetingType.MEETING, "Weekly sync", 1_700_000_000_000, 48 * 60_000L, CaptureState.READY, JobState.SUCCEEDED, 0)
    private val lines = listOf(
        TranscriptLine(0, 0, 2_000, "Good morning everyone", speaker = 1),
        TranscriptLine(1, 2_000, 4_000, "Let us start with the budget", speaker = 1),
        TranscriptLine(2, 4_000, 6_000, "I agree with the plan", speaker = 2),
        TranscriptLine(3, 6_000, 8_000, "Then it is settled", speaker = 1),
    )
    private val speakers = listOf(
        NamedSpeaker(1, "tan", "Mr Tan", isMe = false, recognised = true, talkMillis = 42_000),
        NamedSpeaker(2, null, null, isMe = false, recognised = false, talkMillis = 58_000),
    )
    private val people = listOf(PersonRow("tan", "Mr Tan", false, 3), PersonRow("ali", "Ali", false, 1))
    private val actions = mutableListOf<SpeakerAction>()

    private var ui by androidx.compose.runtime.mutableStateOf(SpeakersUi())

    private fun show(ui: SpeakersUi, lines: List<TranscriptLine> = this.lines) {
        this.ui = ui
        compose.setContent {
            Voi2TxTheme {
                MeetingScreen(
                    meeting = meeting, marks = emptyList(), lines = lines, edited = false, playState = null, progress = null,
                    tab = MeetingTab.TRANSCRIPT, onTab = {}, onPlayPause = {}, onSeek = {}, onSkip = {}, onSpeed = {}, onLineTap = {},
                    onEditLine = { _, _ -> }, onRestoreOriginal = {}, onCopy = {}, onShare = {}, onRename = { _, _ -> },
                    onEditMark = { _, _ -> }, onDeleteMark = {}, onStop = {}, onTranscribe = {}, onBack = {},
                    speed = 1.0f, photoFile = { File(it) },
                    speakers = this.ui, onSpeakers = { actions += it },
                )
            }
        }
    }

    private val found = SpeakersUi(speakers = speakers, people = people, job = JobState.SUCCEEDED, available = true)

    @Test
    fun aNameShowsOnlyWhenTheSpeakerChanges() {
        show(found)
        // Mr Tan heads lines 0 and 3 (not 1), Speaker 2 heads line 2.
        assertEquals(2, compose.onAllNodesWithText("Mr Tan").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("Speaker 2").fetchSemanticsNodes().size)
    }

    @Test
    fun speakersRowShowsTalkShare() {
        show(found)
        compose.onNodeWithText("Mr Tan 42%").assertExists()
        compose.onNodeWithText("Speaker 2 58%").assertExists()
    }

    @Test
    fun tappingANameOffersPeopleAndThisIsMe() {
        show(found)
        compose.onAllNodesWithText("Speaker 2")[0].performClick()
        compose.onNodeWithText("Ali").assertExists()
        compose.onNodeWithText("New person…").assertExists()
        compose.onNodeWithText("This is me").performClick()
        compose.onNodeWithText("Just this line").assertExists()
        compose.onNodeWithText("All of Speaker 2's lines").performClick()
        assertEquals(SpeakerAction.Assign(lineIndex = null, from = 2, target = SpeakerTarget.Me), actions.single())
    }

    @Test
    fun justThisLineMovesOneLine() {
        show(found)
        compose.onAllNodesWithText("Speaker 2")[0].performClick()
        compose.onNodeWithText("Mr Tan · 42%").performClick() // this meeting's speakers, with their share

        compose.onNodeWithText("Just this line").performClick()
        assertEquals(SpeakerAction.Assign(lineIndex = 2, from = 2, target = SpeakerTarget.Speaker(1)), actions.single())
    }

    @Test
    fun findSpeakersShowsForAnOldMeeting() {
        show(SpeakersUi(available = true), lines.map { it.copy(speaker = null) })
        compose.onNodeWithText("Find speakers").performClick()
        assertEquals(SpeakerAction.Find(aboutPeople = null), actions.single())
    }

    @Test
    fun downloadOfferShowsOnceWhenModelsAreMissing() {
        show(SpeakersUi(offerDownload = true), lines.map { it.copy(speaker = null) })
        compose.onNodeWithText("Download speaker voices (35 MB)").performClick()
        compose.onNodeWithText("Not now").performClick()
        assertEquals(listOf(SpeakerAction.Download, SpeakerAction.DismissDownload), actions)
        ui = SpeakersUi(offerDownload = false)
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Download speaker voices (35 MB)").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun failedSpeakersOfferTryAgain() {
        show(SpeakersUi(job = JobState.FAILED_PERMANENT, available = true), lines.map { it.copy(speaker = null) })
        compose.onNodeWithText("Could not tell speakers apart").assertExists()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(SpeakerAction.Find(aboutPeople = null), actions.single())
    }

    @Test
    fun runningShowsProgress() {
        show(SpeakersUi(job = JobState.RUNNING, percent = 40, available = true), lines.map { it.copy(speaker = null) })
        compose.onNodeWithText("Telling speakers apart · 40%").assertExists()
    }

    @Test
    fun anyLineCanBeGivenASpeakerByLongPress() {
        show(found)
        compose.onNodeWithText("Let us start with the budget").performTouchInput { longClick() }
        compose.onNodeWithText("Who is this?").assertExists()
        compose.onNodeWithText("Ali").performClick()
        compose.onNodeWithText("Just this line").performClick()
        assertEquals(SpeakerAction.Assign(1, 1, SpeakerTarget.Person("ali")), actions.last())
    }

    @Test
    fun anUnlabelledLineCanBeGivenASpeaker() {
        show(found, lines.mapIndexed { i, l -> if (i == 1) l.copy(speaker = null) else l })
        compose.onNodeWithText("Let us start with the budget").performTouchInput { longClick() }
        compose.onNodeWithText("Ali").performClick()
        assertEquals(SpeakerAction.Assign(1, null, SpeakerTarget.Person("ali")), actions.last())
    }
}
