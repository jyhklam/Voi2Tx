package com.jyhklam.voi2tx.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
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

/** The record button sits in the middle of the screen with "Tap to record" above it. */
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
}

