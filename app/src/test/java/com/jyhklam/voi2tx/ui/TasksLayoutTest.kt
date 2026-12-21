package com.jyhklam.voi2tx.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.jyhklam.voi2tx.domain.TaskItem
import com.jyhklam.voi2tx.domain.TaskStatus
import com.jyhklam.voi2tx.ui.tasks.TaskRow
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class TasksLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aTaskForSomeoneShowsTheirName() {
        val task = TaskItem(
            "t", "Send the sheet", "", TaskStatus.OPEN, 0, null, "UTC", null, null, null, null,
            emptyList(), emptyList(), 0, 0, null, forName = "Amy",
        )
        compose.setContent { Voi2TxTheme { TaskRow(task, LocalDate.of(2026, 12, 21), onToggle = {}, onOpen = {}, onRecord = null) } }
        compose.onNodeWithText("For Amy", substring = true).assertExists()
    }
}
