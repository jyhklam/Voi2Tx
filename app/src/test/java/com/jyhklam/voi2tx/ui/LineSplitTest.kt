package com.jyhklam.voi2tx.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import com.jyhklam.voi2tx.ui.meetings.LineEditDialog
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * "Split here" in the line edit dialog (v1.2). Kept apart from MeetingSpeakersLayoutTest: under
 * Robolectric a dialog holding a text field never settles at that class's screen-size qualifiers.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class LineSplitTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun splitHereSplitsAtTheCursor() {
        var split: Int? = null
        compose.setContent { Voi2TxTheme { LineEditDialog("Edit line", "I agree with the plan", onSave = {}, onSplit = { split = it }, onDismiss = {}) } }
        compose.onNode(hasSetTextAction()).performTextInputSelection(TextRange(7))
        compose.onNodeWithText("Split here").performClick()
        assertEquals(7, split)
    }
}
