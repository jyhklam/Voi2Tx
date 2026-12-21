package com.jyhklam.voi2tx.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.data.db.PersonRow
import com.jyhklam.voi2tx.ui.settings.PeopleScreen
import com.jyhklam.voi2tx.ui.settings.SpeakersSection
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PeopleScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val people = listOf(
        PersonRow("p1", "Mr Tan", isMe = false, meetings = 3),
        PersonRow("p2", "Amy", isMe = false, meetings = 1),
    )
    private var deleted: String? = null
    private var merged: Pair<String, String>? = null
    private var forgot = false

    private fun show() = compose.setContent {
        Voi2TxTheme {
            PeopleScreen(
                people = people,
                onRename = { _, _ -> },
                onMerge = { from, into -> merged = from to into },
                onDelete = { deleted = it },
                onForgetAll = { forgot = true },
                onBack = {},
            )
        }
    }

    @Test
    fun peopleListShowsMeetingsCount() {
        show()
        compose.onNodeWithText("Mr Tan").assertExists()
        compose.onNodeWithText("3 meetings").assertExists()
        compose.onNodeWithText("1 meeting").assertExists()
    }

    @Test
    fun deleteAskesFirstThenRemoves() {
        show()
        compose.onNodeWithText("Mr Tan").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertNull(deleted)
        compose.onNodeWithText("voice profile", substring = true).assertExists()
        compose.onNodeWithText("Delete").performClick()
        assertEquals("p1", deleted)
    }

    @Test
    fun forgetAllVoicesAsksFirst() {
        show()
        compose.onNodeWithText("Forget all voices").performClick()
        assertFalse(forgot)
        compose.onNodeWithText("every voice profile", substring = true).assertExists()
        compose.onNodeWithText("Forget").performClick()
        assertEquals(true, forgot)
    }

    @Test
    fun mergeWithPicksAnotherPerson() {
        show()
        compose.onNodeWithText("Mr Tan").performClick()
        compose.onNodeWithText("Merge with…").performClick()
        compose.onNode(hasText("Amy") and hasAnyAncestor(isDialog())).performClick()
        assertEquals("p1" to "p2", merged)
    }

    @Test
    fun tellSpeakersApartIsSaved() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = AppPreferences(context)
        compose.setContent {
            Voi2TxTheme { SpeakersSection(preferences = preferences, onOpenPeople = {}) }
        }
        compose.onNodeWithText("Tell speakers apart").performClick()
        compose.waitForIdle()
        assertFalse(preferences.tellSpeakersApart.value)
        assertFalse(AppPreferences(context).tellSpeakersApart.value)
    }
}
