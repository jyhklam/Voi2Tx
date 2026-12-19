package com.jyhklam.voi2tx.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/** Why Android last closed the app, in plain terms. */
enum class ExitCause { LOW_MEMORY, CRASH, NOT_RESPONDING, STOPPED_BY_SYSTEM, STOPPED_BY_PERSON, UPDATED, CLOSED_NORMALLY, OTHER }

/** Where the app was: on screen, in the background with a notification (transcribing, recording), or just in the background. */
enum class ExitPlace { ON_SCREEN, BACKGROUND_WORK, BACKGROUND }

/** One time the app closed, as Android recorded it. [detail] holds only lowercase system words. */
data class LastExit(val cause: ExitCause, val at: Long, val place: ExitPlace, val memoryMb: Int?, val detail: String?)

/** Reads the last few closes from Android (Android 11 and later; earlier phones keep no record). */
object LastExits {
    private val WORD = Regex("[a-z0-9_.:()/-]{1,32}")

    fun cause(reason: Int): ExitCause = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> ExitCause.LOW_MEMORY
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> ExitCause.CRASH
        ApplicationExitInfo.REASON_ANR -> ExitCause.NOT_RESPONDING
        ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, 14 /* FREEZER */ -> ExitCause.STOPPED_BY_SYSTEM
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> ExitCause.STOPPED_BY_PERSON
        15 /* PACKAGE_STATE_CHANGE */, 16 /* PACKAGE_UPDATED */ -> ExitCause.UPDATED
        ApplicationExitInfo.REASON_EXIT_SELF -> ExitCause.CLOSED_NORMALLY
        else -> ExitCause.OTHER
    }

    fun of(reason: Int, at: Long, importance: Int, pssKb: Long, description: String?): LastExit = LastExit(
        cause = cause(reason),
        at = at,
        place = when {
            importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> ExitPlace.ON_SCREEN
            importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> ExitPlace.BACKGROUND_WORK
            importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> ExitPlace.ON_SCREEN
            else -> ExitPlace.BACKGROUND
        },
        memoryMb = (pssKb / 1024).toInt().takeIf { it > 0 },
        detail = description?.let(::cleanDetail),
    )

    /** Keeps the system's own lowercase words; anything else (names, places, numbers in odd shapes) is dropped. */
    fun cleanDetail(text: String): String? = text.split(Regex("\\s+"))
        .map { if (WORD.matches(it)) Redaction.token(it) else Redaction.REDACTED }
        .joinToString(" ").take(200).takeIf { it.isNotBlank() }

    fun read(context: Context, max: Int = 5): List<LastExit> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, max)
                .map { of(it.reason, it.timestamp, it.importance, it.pss, it.description) }
        }.getOrDefault(emptyList())
    }
}
