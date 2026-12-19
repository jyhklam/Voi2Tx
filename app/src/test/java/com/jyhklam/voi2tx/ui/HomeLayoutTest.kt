package com.jyhklam.voi2tx.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.CustomAccessibilityAction
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.stt.SttProgress
import org.junit.Assert.assertEquals
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.CaptureKind
import com.jyhklam.voi2tx.domain.CaptureState
import com.jyhklam.voi2tx.ui.home.HomeScreen
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** The record button sits in the middle of the screen with "Tap to record" above it; Home stays accessible. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val sample = listOf(
        Capture("1", CaptureKind.VOICE, CaptureState.SAVED, 1_700_000_000_000, "UTC", null, 42_000, "pending/1.aac", false, placeLabel = "Office"),
        Capture("2", CaptureKind.TEXT, CaptureState.SAVED, 1_699_999_000_000, "UTC", "Call the bank about the card", null, null, false),
        Capture("3", CaptureKind.VOICE, CaptureState.SAVED, 1_699_990_000_000, "UTC", null, 7_000, "pending/3.aac", true),
    )

    private fun layoutIsCentred(name: String) {
        compose.setContent {
            Voi2TxTheme {
                HomeScreen(sample, null, {}, {}, {}, {}, {}, {}, { File(it) }, inboxCount = 2, onOpenInbox = {})
            }
        }
        val root = compose.onRoot().getBoundsInRoot()
        val button = compose.onNodeWithContentDescription("Tap to record").getBoundsInRoot()
        val title = compose.onNodeWithText("Tap to record").getBoundsInRoot()
        val rootMid = (root.top + root.bottom) / 2
        val buttonMid = (button.top + button.bottom) / 2
        assertTrue("button centred: $buttonMid vs $rootMid", abs((buttonMid - rootMid).value) < 2f)
        assertTrue("text above button", title.bottom <= button.top)
        save(name)
    }

    private fun save(name: String) {
        val out = System.getenv("VOI2TX_SCREENSHOT_DIR") ?: return
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File(out).mkdirs()
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun outerScreen() = layoutIsCentred("home-outer")

    @Test
    @Config(qualifiers = "w768dp-h832dp-xxhdpi")
    fun unfolded() = layoutIsCentred("home-unfolded")

    /**
     * T23: everything you can tap says what it is to a screen reader and is at least 48 dp, at the
     * largest Android font size and in dark mode, and the record button stays on screen.
     */
    private fun everyActionIsLabelledAndLargeEnough(name: String) {
        compose.setContent {
            Voi2TxTheme {
                // As in the app, where the Scaffold paints the theme's background and text colour.
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    HomeScreen(sample, null, {}, {}, {}, {}, {}, {}, { File(it) }, inboxCount = 2, onOpenInbox = {})
                }
            }
        }
        val density = compose.activity.resources.displayMetrics.density
        val clickable = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = false).fetchSemanticsNodes()
        assertTrue("found actions", clickable.size >= 3)
        clickable.forEach { node ->
            val c = node.config
            val label = (c.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty() +
                c.getOrElseNullable(SemanticsProperties.Text) { null }.orEmpty().map { it.text }).joinToString(" ")
            assertTrue("unlabelled action at ${node.boundsInRoot}", label.isNotBlank())
            val touch = node.touchBoundsInRoot
            assertTrue("'$label' is too small: ${touch.width / density} x ${touch.height / density} dp", touch.width / density >= 47.5f && touch.height / density >= 47.5f)
        }
        val root = compose.onRoot().getBoundsInRoot()
        val button = compose.onNodeWithContentDescription("Tap to record").getBoundsInRoot()
        assertTrue("record button on screen", button.top >= root.top && button.bottom <= root.bottom)
        save(name)
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-xxhdpi", fontScale = 2.0f)
    fun largestTextStaysUsable() = everyActionIsLabelledAndLargeEnough("home-large-text")

    @Test
    @Config(qualifiers = "w384dp-h832dp-night-xxhdpi")
    fun darkModeStaysUsable() = everyActionIsLabelledAndLargeEnough("home-dark")

    /** TalkBack users cannot swipe: the row offers "Delete" as an action. */
    @Test
    @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun aCaptureRowCanBeDeletedWithoutSwiping() {
        val deleted = mutableListOf<String>()
        compose.setContent {
            Voi2TxTheme {
                HomeScreen(sample, null, {}, {}, {}, {}, {}, {}, { File(it) }, inboxCount = 0, onOpenInbox = {}, onSwipeDelete = { deleted += it.id })
            }
        }
        val node = compose.onNodeWithText("Call the bank about the card", useUnmergedTree = false)
        val actions = node.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val delete = actions.single { it.label == "Delete" }
        compose.runOnUiThread { delete.action() }
        assertEquals(listOf("2"), deleted)
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun transcribingRowShowsProgressAndTime() {
        compose.mainClock.autoAdvance = false
        val running = sample[0].copy(sttState = JobState.RUNNING)
        val progress = SttProgress("1", 40, System.currentTimeMillis() - 12 * 60_000L)
        compose.setContent {
            Voi2TxTheme {
                HomeScreen(listOf(running), null, {}, {}, {}, {}, {}, {}, { File(it) }, inboxCount = 0, onOpenInbox = {}, progress = progress)
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("40% · 12 min so far", substring = true).assertExists()
        compose.onNodeWithText("Transcribing").assertExists()
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun tappingAVoiceRowOpensIt() {
        val opened = mutableListOf<String>()
        compose.setContent {
            Voi2TxTheme {
                HomeScreen(sample, null, {}, {}, {}, { opened += it.id }, {}, {}, { File(it) }, inboxCount = 0, onOpenInbox = {})
            }
        }
        compose.onNodeWithText("Voice note · 0:42", substring = true).performClick()
        assertEquals(listOf("1"), opened)
    }
}
