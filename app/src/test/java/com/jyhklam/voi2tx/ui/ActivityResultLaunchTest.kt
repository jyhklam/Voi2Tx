package com.jyhklam.voi2tx.ui

import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The app's screen is a FragmentActivity (needed for fingerprint unlock). Opening a file chooser,
 * the camera or a permission prompt from it must not crash (1.0.4 crashed on "Save a diagnostics report").
 */
@RunWith(RobolectricTestRunner::class)
class ActivityResultLaunchTest {
    private val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()

    @Test
    fun savingAFileOpensTheChooserWithoutCrashing() {
        activity.activityResultRegistry.register("save", ActivityResultContracts.CreateDocument("application/json")) {}.launch("voi2tx-diagnostics.json")
    }

    @Test
    fun openingAFileOpensTheChooserWithoutCrashing() {
        activity.activityResultRegistry.register("open", ActivityResultContracts.OpenDocument()) {}.launch(arrayOf("*/*"))
    }

    @Test
    fun askingForAPermissionDoesNotCrash() {
        activity.activityResultRegistry.register("perm", ActivityResultContracts.RequestPermission()) {}.launch(android.Manifest.permission.RECORD_AUDIO)
    }
}
