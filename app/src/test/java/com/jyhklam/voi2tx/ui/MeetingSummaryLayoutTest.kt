package com.jyhklam.voi2tx.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.jyhklam.voi2tx.ai.SummaryRun
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import com.jyhklam.voi2tx.domain.SummaryLanguage
import com.jyhklam.voi2tx.slides.SavedSlides
import com.jyhklam.voi2tx.ui.meetings.MeetingScreen
import com.jyhklam.voi2tx.ui.meetings.MeetingTab
import com.jyhklam.voi2tx.ui.meetings.SummaryAction
import com.jyhklam.voi2tx.ui.meetings.SummaryUi
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The Summary tab of a meeting page. Default screen config: a dialog there settles (see the v1.1.0 ledger). */
@RunWith(RobolectricTestRunner::class)
class MeetingSummaryLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val weekly = Meeting("m1", MeetingType.MEETING, "Weekly sync", 1_700_000_000_000, 48 * 60_000L, CaptureState.READY, JobState.SUCCEEDED, 0)
    private val actions = mutableListOf<SummaryAction>()

    private val meetingSummary = MeetingSummary(
        overview = "We agreed the budget and the launch date.",
        sections = mapOf(
            SectionKind.KEY_POINTS to listOf(SummaryItem("Budget is RM40k")),
            SectionKind.DECISIONS to listOf(SummaryItem("Launch in March")),
            SectionKind.TODOS to listOf(SummaryItem("Send the sheet", owner = "Amy", due = "Friday"), SummaryItem("Book the venue")),
            SectionKind.OPEN_QUESTIONS to listOf(SummaryItem("Who runs marketing?")),
        ),
        map = emptyList(),
    )

    private fun page(ui: SummaryUi, meeting: Meeting = weekly) {
        compose.setContent {
            Voi2TxTheme {
                MeetingScreen(
                    meeting = meeting, marks = emptyList(), lines = emptyList(), edited = false, playState = null, progress = null,
                    tab = MeetingTab.SUMMARY, onTab = {}, onPlayPause = {}, onSeek = {}, onSkip = {}, onSpeed = {}, onLineTap = {},
                    onEditLine = { _, _ -> }, onRestoreOriginal = {}, onCopy = {}, onShare = {}, onRename = { _, _ -> },
                    onEditMark = { _, _ -> }, onDeleteMark = {}, onStop = {}, onTranscribe = {}, onBack = {},
                    speed = 1.0f, photoFile = { File(it) },
                    summary = ui, onSummary = { actions += it },
                )
            }
        }
    }

    private fun inDialog(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    @Test
    fun needsModelPointsToAiSettings() {
        page(SummaryUi(needsModel = true))
        compose.onNodeWithText("Summaries need the on-phone AI model", substring = true).assertExists()
        compose.onNodeWithText("Open AI settings").performClick()
        assertEquals(listOf<SummaryAction>(SummaryAction.OpenAiSettings), actions)
    }

    @Test
    fun needsModelIsSaidEvenWhileWaiting() {
        page(SummaryUi(job = JobState.WAITING, needsModel = true))
        compose.onNodeWithText("Summaries need the on-phone AI model", substring = true).assertExists()
        compose.onNodeWithText("Open AI settings").assertExists()
    }

    @Test
    fun noWriteButtonBeforeTheTranscript() {
        page(SummaryUi(), weekly.copy(sttState = JobState.RUNNING))
        compose.onNodeWithText("Write summary").assertDoesNotExist()
        compose.onNodeWithText("The summary is written once the transcript is ready", substring = true).assertExists()
    }

    @Test
    fun anEmptySectionCanStillBeAddedTo() {
        page(SummaryUi(summary = meetingSummary.copy(sections = meetingSummary.sections - SectionKind.DECISIONS)))
        compose.onNodeWithText("Decisions").performScrollTo().assertExists()
        compose.onNode(hasContentDescription("Edit Decisions")).performScrollTo().assertExists()
    }

    @Test
    fun newSlidesOfferShareAndOpen() {
        val made = SavedSlides(Uri.parse("content://x/2"), "Weekly sync 2026-12-20.pptx")
        page(SummaryUi(summary = meetingSummary, justMade = made))
        compose.onNodeWithText("Slides saved").assertExists()
        inDialog("Share").performClick()
        assertEquals(listOf(SummaryAction.Share, SummaryAction.SlidesSeen), actions)
    }

    @Test
    fun noSummaryOffersWriteSummary() {
        page(SummaryUi())
        compose.onNodeWithText("Write summary").performClick()
        assertEquals(listOf<SummaryAction>(SummaryAction.Write), actions)
    }

    @Test
    fun writingShowsPartOfTotal() {
        page(SummaryUi(job = JobState.RUNNING, run = SummaryRun("m1", 2, 5)))
        compose.onNodeWithText("Writing summary · part 2 of 5").assertExists()
    }

    @Test
    fun waitingSaysSo() {
        page(SummaryUi(job = JobState.WAITING))
        compose.onNodeWithText("Waiting to write the summary").assertExists()
    }

    @Test
    fun failedOffersTryAgain() {
        page(SummaryUi(job = JobState.FAILED_PERMANENT))
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf<SummaryAction>(SummaryAction.TryAgain), actions)
    }

    @Test
    fun meetingSummaryShowsItsSections() {
        page(SummaryUi(summary = meetingSummary))
        for (t in listOf("Overview", "We agreed the budget and the launch date.", "Key points", "Budget is RM40k", "Decisions", "Launch in March", "To-dos", "Send the sheet", "Open questions", "Who runs marketing?")) {
            compose.onNodeWithText(t).performScrollTo().assertExists()
        }
        compose.onNodeWithText("Amy", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Friday", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Written on the phone · may contain mistakes").performScrollTo().assertExists()
    }

    @Test
    fun lectureSummaryShowsDefinitionsAndQuestions() {
        val s = MeetingSummary(
            "Osmosis.",
            mapOf(
                SectionKind.KEY_IDEAS to listOf(SummaryItem("Water moves")),
                SectionKind.DEFINITIONS to listOf(SummaryItem("Osmosis", detail = "Water across a membrane")),
                SectionKind.REVISION_QUESTIONS to listOf(SummaryItem("What is osmosis?", detail = "Water moving from dilute to concentrated")),
            ),
            emptyList(),
            skippedParts = listOf(2),
        )
        page(SummaryUi(summary = s), weekly.copy(type = MeetingType.LECTURE))
        for (t in listOf("Key ideas", "Definitions", "Osmosis", "Water across a membrane", "Revision questions", "What is osmosis?", "Water moving from dilute to concentrated", "Could not summarise part 2")) {
            compose.onNodeWithText(t).performScrollTo().assertExists()
        }
    }

    @Test
    fun addToTasksBecomesInTasks() {
        page(SummaryUi(summary = meetingSummary, inTasks = setOf(0)))
        compose.onNodeWithText("In Tasks").performScrollTo().assertExists()
        compose.onNodeWithText("Add to Tasks").performScrollTo().performClick()
        compose.onNodeWithText("Add all to Tasks").performScrollTo().performClick()
        assertEquals(listOf(SummaryAction.AddTodo(1), SummaryAction.AddAllTodos), actions)
    }

    @Test
    fun writeAgainAsksFirstWhenEdited() {
        page(SummaryUi(summary = meetingSummary, edited = true))
        compose.onNodeWithText("Write again").performScrollTo().performClick()
        assertTrue(actions.isEmpty())
        inDialog("Replace").performClick()
        assertEquals(listOf<SummaryAction>(SummaryAction.WriteAgain), actions)
    }

    @Test
    fun writeAgainGoesStraightAheadWhenNotEdited() {
        page(SummaryUi(summary = meetingSummary))
        compose.onNodeWithText("Write again").performScrollTo().performClick()
        assertEquals(listOf<SummaryAction>(SummaryAction.WriteAgain), actions)
    }

    @Test
    fun transcriptChangedNoticeShows() {
        page(SummaryUi(summary = meetingSummary, transcriptChanged = true))
        compose.onNodeWithText("The transcript changed after this summary was written").performScrollTo().assertExists()
    }

    @Test
    fun lastSlidesOffersShareAndOpen() {
        page(SummaryUi(summary = meetingSummary, slides = SavedSlides(Uri.parse("content://x/1"), "Weekly sync 2026-12-20.pptx")))
        compose.onNodeWithText("Last slides: Weekly sync 2026-12-20.pptx").performScrollTo().assertExists()
        compose.onNodeWithText("Share").performScrollTo().performClick()
        compose.onNodeWithText("Open").performScrollTo().performClick()
        compose.onNodeWithText("Make slides").performScrollTo().performClick()
        assertEquals(listOf(SummaryAction.Share, SummaryAction.Open, SummaryAction.MakeSlides), actions)
    }

    @Test
    fun languageChoiceOffersWriteAgain() {
        page(SummaryUi(summary = meetingSummary, language = SummaryLanguage.AS_SPOKEN))
        compose.onNodeWithText("中文").performScrollTo().performClick()
        assertEquals(listOf<SummaryAction>(SummaryAction.SetLanguage(SummaryLanguage.CHINESE)), actions)
        inDialog("Write again").performClick()
        assertEquals(SummaryAction.WriteAgain, actions.last())
        assertEquals(1, compose.onAllNodesWithText("中文").fetchSemanticsNodes().size)
    }
}
