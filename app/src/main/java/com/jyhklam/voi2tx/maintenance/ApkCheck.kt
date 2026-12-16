package com.jyhklam.voi2tx.maintenance

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

enum class ApkVerdict { OK, NOT_AN_APK, OTHER_APP, NOT_NEWER, OTHER_SIGNER }

/**
 * Checks a downloaded APK before Android's installer sees it: same app, a higher version, and the
 * same signing certificate as the installed app. Android itself refuses an update signed by a
 * different key; this says so up front instead of failing in the installer.
 */
object ApkCheck {

    fun verify(context: Context, apk: File): ApkVerdict {
        val pm = context.packageManager
        val archive = archiveInfo(pm, apk) ?: return ApkVerdict.NOT_AN_APK
        if (archive.packageName != context.packageName) return ApkVerdict.OTHER_APP
        val installed = installedInfo(pm, context.packageName) ?: return ApkVerdict.NOT_AN_APK
        if (versionCode(archive) <= versionCode(installed)) return ApkVerdict.NOT_NEWER
        if (signers(archive).isEmpty() || signers(archive) != signers(installed)) return ApkVerdict.OTHER_SIGNER
        return ApkVerdict.OK
    }

    /** True when Android lets this app hand an APK to the installer; otherwise [openInstallSettings] asks the person. */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Opens Android's installer, which asks the person to approve. Nothing is installed silently. */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun flags(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
    }

    private fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(flags().toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.path, flags())
        }
    }.getOrNull()

    private fun installedInfo(pm: PackageManager, name: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(flags().toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(name, flags())
        }
    }.getOrNull()

    private fun versionCode(p: PackageInfo): Long = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        p.longVersionCode
    } else {
        @Suppress("DEPRECATION")
        p.versionCode.toLong()
    }

    private fun signers(p: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = p.signingInfo ?: return emptySet()
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            p.signatures
        }
        return sigs.orEmpty().map { java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }.toSet()
    }
}
