package com.jyhklam.voi2tx.ui.common

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun formatDuration(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

fun formatTimer(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

fun formatCapturedAt(epochMillis: Long): String =
    DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.getDefault()).format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))

/** "40% · 12 min so far" for a transcription in progress; "Starting…" before the first progress report. */
fun transcribingDetail(res: android.content.res.Resources, percent: Int?, elapsedMillis: Long): String {
    if (percent == null) return res.getString(com.jyhklam.voi2tx.R.string.stt_starting)
    val minutes = (elapsedMillis / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> res.getString(com.jyhklam.voi2tx.R.string.stt_just_started, percent)
        minutes < 60 -> res.getString(com.jyhklam.voi2tx.R.string.stt_so_far_min, percent, minutes.toInt())
        else -> res.getString(com.jyhklam.voi2tx.R.string.stt_so_far_hours, percent, (minutes / 60).toInt(), (minutes % 60).toInt())
    }
}
