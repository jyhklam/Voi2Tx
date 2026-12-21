@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.jyhklam.voi2tx.ui.meetings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.stt.SttProgress
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import com.jyhklam.voi2tx.ui.common.transcribingDetail
import com.jyhklam.voi2tx.ui.home.SwipeToDelete
import com.jyhklam.voi2tx.ui.home.rememberTicker

/** The tabs of a meeting's page. */
enum class MeetingTab { AUDIO, TRANSCRIPT, SUMMARY }

/** The Meetings section: every meeting and lecture, newest first, with New meeting and Import audio. */
@Composable
fun MeetingsScreen(
    meetings: List<Meeting>,
    /** The transcription running now, if any. */
    progress: SttProgress?,
    /** Saved progress of meetings waiting for their turn, by capture id. */
    waitingPercent: Map<String, Int>,
    onNew: () -> Unit,
    onImport: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (Meeting) -> Unit,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    /** An import being copied in, if any; Import is off until it finishes. */
    importing: com.jyhklam.voi2tx.data.ImportProgress? = null,
    /** How to let transcription carry on in the background, or null when there is nothing to suggest. */
    backgroundTip: BackgroundTip? = null,
    /** "battery", "appLaunch" or "dismiss". */
    onBackgroundAction: (String) -> Unit = {},
) {
    BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.meetings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = onNew, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(painterResource(R.drawable.ic_mic), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.new_meeting))
                    }
                    OutlinedButton(onClick = onImport, enabled = importing == null, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(painterResource(R.drawable.ic_folder), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.import_audio))
                    }
                }
                Text(
                    stringResource(R.string.online_call_tip),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            val transcribing = meetings.any { it.sttState == JobState.RUNNING || it.sttState == JobState.READY || it.sttState == JobState.WAITING }
            if (backgroundTip != null && transcribing) {
                item { BackgroundTipCard(backgroundTip, onBackgroundAction) }
            }
            if (importing != null) {
                item {
                    val total = importing.totalBytes?.takeIf { it > 0 }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                        Text(
                            if (total != null) {
                                stringResource(R.string.import_copying, (importing.copiedBytes * 100 / total).toInt().coerceIn(0, 100))
                            } else {
                                stringResource(R.string.import_copying_plain)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (total != null) {
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { (importing.copiedBytes.toFloat() / total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                        } else {
                            androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                        }
                    }
                }
            }
            if (meetings.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.meetings_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    )
                }
            }
            items(meetings, key = { it.captureId }) { meeting ->
                SwipeToDelete(onDelete = { onDelete(meeting) }) {
                    Column(Modifier.padding(horizontal = 16.dp).background(MaterialTheme.colorScheme.surface)) {
                        MeetingRow(
                            meeting,
                            progress = progress?.takeIf { it.captureId == meeting.captureId },
                            waitingPercent = waitingPercent[meeting.captureId],
                            onOpen = { onOpen(meeting.captureId) },
                            onDelete = { onDelete(meeting) },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun MeetingRow(meeting: Meeting, progress: SttProgress?, waitingPercent: Int?, onOpen: () -> Unit, onDelete: () -> Unit) {
    val deleteLabel = stringResource(R.string.delete)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .semantics(mergeDescendants = true) {
                customActions = listOf(CustomAccessibilityAction(deleteLabel) { onDelete(); true })
            }
            .clickable(onClick = onOpen)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_meeting), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(meeting.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                meetingSubtitle(meeting),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            meetingStatus(meeting, progress, waitingPercent)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** "Meeting · 48 min · 20 Dec, 2:15 pm". */
@Composable
internal fun meetingSubtitle(meeting: Meeting): String = buildList {
    add(typeLabel(meeting.type))
    meeting.durationMillis?.let { add(lengthText(it)) }
    add(formatCapturedAt(meeting.capturedAt))
}.joinToString(" · ")

@Composable
internal fun typeLabel(type: MeetingType): String = stringResource(
    when (type) {
        MeetingType.MEETING -> R.string.meeting_type_meeting
        MeetingType.LECTURE -> R.string.meeting_type_lecture
        MeetingType.OTHER -> R.string.meeting_type_other
    },
)

/** "48 min", "1 h 30 min". */
@Composable
internal fun lengthText(millis: Long): String {
    val minutes = (millis / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> stringResource(R.string.length_under_min)
        minutes < 60 -> stringResource(R.string.length_min, minutes.toInt())
        else -> stringResource(R.string.length_hours, (minutes / 60).toInt(), (minutes % 60).toInt())
    }
}

/** Where a meeting's transcription stands, or null when there is nothing to say. */
@Composable
internal fun meetingStatus(meeting: Meeting, progress: SttProgress?, waitingPercent: Int?): String? = when (meeting.sttState) {
    JobState.RUNNING -> {
        val now = rememberTicker()
        val res = LocalContext.current.resources
        transcribingDetail(res, progress?.percent, now - (progress?.startedAt ?: now))
    }
    JobState.READY, JobState.WAITING ->
        if (waitingPercent != null) stringResource(R.string.stt_waiting, waitingPercent) else stringResource(R.string.stt_waiting_plain)
    JobState.SUCCEEDED -> stringResource(R.string.status_transcribed)
    JobState.FAILED_RETRYABLE, JobState.FAILED_PERMANENT ->
        if (meeting.sttError == "DECODE") stringResource(R.string.stt_cannot_decode) else stringResource(R.string.status_stt_failed)
    JobState.CANCELED -> stringResource(R.string.status_not_transcribed)
    null -> null
}

/** "05:12" under an hour, "1:05:12" after. */
internal fun formatStamp(millis: Long): String {
    val s = (millis / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

/** "0.8×", "1×", "1.25×". */
internal fun speedLabel(speed: Float): String =
    (if (speed % 1f == 0f) speed.toInt().toString() else speed.toBigDecimal().stripTrailingZeros().toPlainString()) + "×"

/** What the background tip offers: the battery exemption (until allowed) and the phone maker's App launch page. */
data class BackgroundTip(val askBattery: Boolean, val appLaunch: Boolean)

@Composable
private fun BackgroundTipCard(tip: BackgroundTip, onAction: (String) -> Unit) {
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.background_tip_title), fontWeight = FontWeight.SemiBold)
            Text(stringResource(if (tip.appLaunch) R.string.background_tip_body_honor else R.string.background_tip_body), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tip.askBattery) Button(onClick = { onAction("battery") }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.background_allow)) }
                if (tip.appLaunch) OutlinedButton(onClick = { onAction("appLaunch") }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.background_app_launch)) }
                androidx.compose.material3.TextButton(onClick = { onAction("dismiss") }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.got_it)) }
            }
        }
    }
}
