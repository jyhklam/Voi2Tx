package com.jyhklam.voi2tx.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.jyhklam.voi2tx.maintenance.ApkVerdict
import com.jyhklam.voi2tx.maintenance.UpdateChecker
import com.jyhklam.voi2tx.models.FakeHttp
import com.jyhklam.voi2tx.ui.maintenance.UpdateScreen
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.security.MessageDigest

/** The app-update page: one tap downloads, checks and hands the update to Android's installer. */
@RunWith(RobolectricTestRunner::class)
class UpdateScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val apk = ByteArray(3000) { it.toByte() }

    private fun checker(): UpdateChecker {
        val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
        val base = "https://github.com/${UpdateChecker.REPO}/releases/download/v9.0.0/"
        fun asset(name: String, size: Int) = JSONObject().put("name", name).put("browser_download_url", base + name).put("size", size)
        val sums = "$sha  Voi2Tx-v9.0.0.apk\n"
        val list = JSONArray().put(
            JSONObject().put("tag_name", "v9.0.0").put("name", "Voi2Tx 9.0.0").put("body", "Notes").put("prerelease", false)
                .put("html_url", "https://github.com/x")
                .put("assets", JSONArray().put(asset("Voi2Tx-v9.0.0.apk", apk.size)).put(asset("SHA256SUMS.txt", sums.length))),
        )
        val http = FakeHttp(
            mapOf(
                "https://api.github.com/repos/${UpdateChecker.REPO}/releases?per_page=10" to list.toString().toByteArray(),
                base + "Voi2Tx-v9.0.0.apk" to apk,
                base + "SHA256SUMS.txt" to sums.toByteArray(),
            ),
        )
        return UpdateChecker(http, "1.1.0", development = false)
    }

    @org.junit.Before
    fun clearFileProviderCache() = com.jyhklam.voi2tx.FileProviderCache.reset()

    private fun screen(canInstall: Boolean) {
        val activity = compose.activity
        shadowOf(activity.packageManager).setCanRequestPackageInstalls(canInstall)
        val dir = File(activity.filesDir, "downloads/pending/update").apply { mkdirs() }
        compose.setContent {
            Voi2TxTheme { UpdateScreen(checker(), "1.1.0", dir, onBack = {}, verify = { _, _ -> ApkVerdict.OK }) }
        }
        compose.onNodeWithText("Check for updates").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Download & Update").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Download & Update").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Install update").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theButtonSaysDownloadAndUpdate() {
        compose.setContent {
            Voi2TxTheme { UpdateScreen(checker(), "1.1.0", compose.activity.cacheDir, onBack = {}) }
        }
        compose.onNodeWithText("Check for updates").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Download & Update").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, compose.onAllNodesWithText("Download and check").fetchSemanticsNodes().size)
    }

    @Test
    fun aVerifiedDownloadGoesStraightToTheInstaller() {
        screen(canInstall = true)
        val started = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("application/vnd.android.package-archive", started.type)
        // The button stays for finishing later.
        compose.onNodeWithText("Install update").performScrollTo().assertExists()
    }

    @Test
    fun withoutInstallPermissionItOpensTheSetting() {
        screen(canInstall = false)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(compose.activity).nextStartedActivity.action)
    }
}
