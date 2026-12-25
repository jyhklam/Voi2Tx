package com.jyhklam.voi2tx.ui.knowledge

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** v1.2.2: Save sits beside the heading, so a long note never pushes it off the screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class EntryComposerSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun saveIsBesideTheHeadingAndReachableWithALongNote() {
        val long = (1..80).joinToString("\n") { "line $it of a long note" }
        var saved: String? = null
        compose.setContent {
            Voi2TxTheme {
                EntryComposerSheet(heading = "Edit", initialTitle = "Title", initialBody = long, onSave = { _, _, b -> saved = b }, onDismiss = {})
            }
        }
        compose.mainClock.advanceTimeBy(2_000) // the sheet finishes sliding up
        compose.waitForIdle()
        val heading = compose.onNodeWithText("Edit").getBoundsInRoot()
        val save = compose.onNodeWithText("Save")
        save.assertIsDisplayed()
        val bounds = save.getBoundsInRoot()
        assertTrue("Save should be on the heading's row", bounds.top < heading.bottom && bounds.bottom > heading.top)
        assertTrue("Save should be on the right", bounds.left > heading.right)
        // Robolectric's injected taps do not reach the sheet's window; run the button's click action.
        save.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(long, saved)
    }
}
