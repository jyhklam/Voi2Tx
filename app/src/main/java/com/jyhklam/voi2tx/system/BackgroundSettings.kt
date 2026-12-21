package com.jyhklam.voi2tx.system

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Letting long transcriptions carry on after leaving the app. A pinned notification is not enough on some
 * phones: Honor's and Huawei's power managers stop the whole app in the background unless it is exempt from
 * battery optimisation and set to "Manage manually" in App launch.
 */
object BackgroundSettings {
    private val APP_LAUNCH = listOf(
        ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
    )

    fun hasAppLaunch(manufacturer: String): Boolean = manufacturer.lowercase().let { it == "honor" || it == "huawei" }

    /** The phone maker's App launch pages to try, Honor's first. */
    fun appLaunchPages(manufacturer: String): List<ComponentName> = if (hasAppLaunch(manufacturer)) APP_LAUNCH else emptyList()

    fun ignoringBatteryOptimisation(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) ?: true

    /** Asks Android, in its own dialog, to let Voi2Tx run in the background; falls back to the settings list. */
    // Long meeting transcription runs on the phone for an hour or more; the person chooses in Android's dialog.
    @SuppressLint("BatteryLife")
    fun askBatteryExemption(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        if (!start(context, direct)) start(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    /** Opens App launch where the phone has one, otherwise the app's own settings page. */
    fun openAppLaunch(context: Context, manufacturer: String) {
        if (appLaunchPages(manufacturer).any { start(context, Intent().setComponent(it)) }) return
        start(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
