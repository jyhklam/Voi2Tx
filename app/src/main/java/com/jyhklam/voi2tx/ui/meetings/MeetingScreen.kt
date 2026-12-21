@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.jyhklam.voi2tx.ui.meetings

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.playback.MeetingPlayState
import com.jyhklam.voi2tx.playback.PlaybackRules
import com.jyhklam.voi2tx.stt.SttProgress
import com.jyhklam.voi2tx.stt.TranscriptLine
import java.io.File

/** A meeting's page: its title and type, then Audio (player and marks), Transcript (by time) and Summary. */
@Composable
fun MeetingScreen(
    meeting: Meeting,
    marks: List<MeetingMark>,
    lines: List<TranscriptLine>,
    /** The transcript has been corrected, so "Restore original" is offered. */
    edited: Boolean,
    /** This meeting's playback, or null when it is not the one loaded in the player. */
    playState: MeetingPlayState?,
    progress: SttProgress?,
    tab: MeetingTab,
    onTab: (MeetingTab) -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    /** Plays from this moment (a transcript line or a mark). */
    onLineTap: (Long) -> Unit,
    onEditLine: (Int, String) -> Unit,
    onRestoreOriginal: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRename: (String, MeetingType) -> Unit,
    onEditMark: (String, String?) -> Unit,
    onDeleteMark: (String) -> Unit,
    onStop: () -> Unit,
    onTranscribe: () -> Unit,
    onBack: () -> Unit,
    /** The remembered playback speed, shown before playing starts. */
    speed: Float,
    photoFile: (String) -> File,
    modifier: Modifier = Modifier,
    waitingPercent: Int? = null,
    summary: SummaryUi = SummaryUi(),
    onSummary: (SummaryAction) -> Unit = {},
    speakers: SpeakersUi = SpeakersUi(),
    onSpeakers: (SpeakerAction) -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var renaming by rememberSaveable { mutableStateOf(false) }
    var editingMark by remember { mutableStateOf<MeetingMark?>(null) }
    var editingLine by remember { mutableStateOf<TranscriptLine?>(null) }
    var confirmDeleteMark by remember { mutableStateOf<MeetingMark?>(null) }
    // A name tapped: (speaker, line or null for all their lines).
    var naming by remember { mutableStateOf<Pair<Int?, Int?>?>(null) }
    var speakerList by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Column(Modifier.weight(1f)) {
                Text(meeting.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(meetingSubtitle(meeting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { renaming = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.rename)) }
        }
        TranscriptionStatus(meeting, progress, waitingPercent, onStop, onTranscribe)
        TabRow(selectedTabIndex = tab.ordinal) {
            MeetingTab.entries.forEach { t ->
                Tab(
                    selected = tab == t,
                    onClick = { onTab(t) },
                    text = {
                        Text(
                            stringResource(
                                when (t) {
                                    MeetingTab.AUDIO -> R.string.tab_audio
                                    MeetingTab.TRANSCRIPT -> R.string.transcript
                                    MeetingTab.SUMMARY -> R.string.tab_summary
                                },
                            ),
                        )
                    },
                )
            }
        }
        when (tab) {
            MeetingTab.AUDIO -> AudioTab(meeting, marks, playState, speed, onPlayPause, onSeek, onSkip, onSpeed, onLineTap, { editingMark = it }, photoFile)
            MeetingTab.TRANSCRIPT -> TranscriptTab(
                lines, marks, edited, playState, onLineTap, { editingLine = it }, onRestoreOriginal, onCopy, onShare,
                speakers, onSpeakers, onName = { line -> naming = line.speaker to line.index }, onSpeakerList = { speakerList = true },
            )
            MeetingTab.SUMMARY -> SummaryTab(meeting, summary, onSummary)
        }
    }

    if (renaming) {
        NewMeetingDialog(
            heading = stringResource(R.string.rename),
            confirmLabel = stringResource(R.string.save),
            initialType = meeting.type,
            initialTitle = meeting.title,
            titleOptional = false,
            onConfirm = { type, title -> renaming = false; onRename(title.orEmpty(), type) },
            onDismiss = { renaming = false },
        )
    }
    editingMark?.let { mark ->
        TextEditDialog(
            heading = formatStamp(mark.atMillis) + " · " + stringResource(if (mark.photoPath != null) R.string.photo_moment else R.string.bookmark),
            label = stringResource(R.string.mark_note),
            initial = mark.note.orEmpty(),
            onSave = { editingMark = null; onEditMark(mark.id, it) },
            onDelete = { editingMark = null; confirmDeleteMark = mark },
            onDismiss = { editingMark = null },
        )
    }
    confirmDeleteMark?.let { mark ->
        AlertDialog(
            onDismissRequest = { confirmDeleteMark = null },
            title = { Text(stringResource(if (mark.photoPath != null) R.string.delete_photo_mark_title else R.string.delete_bookmark_title)) },
            text = if (mark.photoPath != null) ({ Text(stringResource(R.string.delete_photo_mark_body)) }) else null,
            confirmButton = { TextButton(onClick = { confirmDeleteMark = null; onDeleteMark(mark.id) }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { confirmDeleteMark = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    editingLine?.let { line ->
        LineEditDialog(
            heading = stringResource(R.string.edit_line) + " · " + formatStamp(line.startMillis),
            initial = line.text,
            onSave = { editingLine = null; onEditLine(line.index, it) },
            onSplit = { at -> editingLine = null; onSpeakers(SpeakerAction.Split(line.index, at)) },
            onDismiss = { editingLine = null },
        )
    }
    naming?.let { (from, lineIndex) ->
        SpeakerSheet(from, lineIndex, speakers, onSpeakers, onDismiss = { naming = null })
    }
    if (speakerList) {
        SpeakerListDialog(speakers, onSpeakers, onName = { n -> speakerList = false; naming = n to null }, onDismiss = { speakerList = false })
    }
}

/** The line edit dialog; "Split here" splits the line at the cursor (while the text is unchanged). */
@Composable
internal fun LineEditDialog(heading: String, initial: String, onSave: (String) -> Unit, onSplit: (Int) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(initial)) }
    val cursor = value.selection.start
    val canSplit = value.text == initial && value.selection.collapsed &&
        initial.substring(0, cursor).isNotBlank() && initial.substring(cursor).isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(heading) },
        text = { OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text(stringResource(R.string.edit_line_hint)) }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onSave(value.text) }) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            Row {
                if (canSplit) TextButton(onClick = { onSplit(cursor) }) { Text(stringResource(R.string.split_here)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** Running, failed, "Find speakers" and the one-time download offer, above the transcript. */
@Composable
private fun SpeakerStatus(ui: SpeakersUi, hasSpeakers: Boolean, onAction: (SpeakerAction) -> Unit) {
    when {
        ui.job == com.jyhklam.voi2tx.domain.JobState.RUNNING ->
            Text(stringResource(R.string.speakers_running, ui.percent ?: 0), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp))
        ui.job == com.jyhklam.voi2tx.domain.JobState.WAITING || ui.job == com.jyhklam.voi2tx.domain.JobState.READY || ui.job == com.jyhklam.voi2tx.domain.JobState.FAILED_RETRYABLE ->
            Text(stringResource(R.string.speakers_waiting), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
        ui.job == com.jyhklam.voi2tx.domain.JobState.FAILED_PERMANENT -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.speakers_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
            if (ui.available) TextButton(onClick = { onAction(SpeakerAction.Find(null)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.speakers_try_again)) }
        }
        !hasSpeakers && ui.available ->
            TextButton(onClick = { onAction(SpeakerAction.Find(null)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.speakers_find)) }
        !hasSpeakers && ui.offerDownload -> Column(Modifier.padding(vertical = 4.dp)) {
            Text(stringResource(R.string.speakers_download_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row {
                TextButton(onClick = { onAction(SpeakerAction.Download) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.speakers_download)) }
                TextButton(onClick = { onAction(SpeakerAction.DismissDownload) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.not_now)) }
            }
        }
    }
}

@Composable
private fun TranscriptionStatus(meeting: Meeting, progress: SttProgress?, waitingPercent: Int?, onStop: () -> Unit, onTranscribe: () -> Unit) {
    if (meeting.sttState == JobState.SUCCEEDED || meeting.sttState == null) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            meetingStatus(meeting, progress?.takeIf { it.captureId == meeting.captureId }, waitingPercent).orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        when (meeting.sttState) {
            JobState.RUNNING, JobState.READY, JobState.WAITING ->
                TextButton(onClick = onStop, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.stop_transcribing)) }
            JobState.FAILED_RETRYABLE, JobState.FAILED_PERMANENT ->
                TextButton(onClick = onTranscribe, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
            JobState.CANCELED ->
                TextButton(onClick = onTranscribe, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.transcribe)) }
            else -> Unit
        }
    }
}

@Composable
private fun AudioTab(
    meeting: Meeting,
    marks: List<MeetingMark>,
    playState: MeetingPlayState?,
    speed: Float,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    onPlayFrom: (Long) -> Unit,
    onEditMark: (MeetingMark) -> Unit,
    photoFile: (String) -> File,
) {
    val duration = (playState?.durationMillis ?: meeting.durationMillis ?: 0L).coerceAtLeast(0L)
    val position = (playState?.positionMillis ?: meeting.listenedMillis).coerceIn(0L, duration.coerceAtLeast(0L))
    val playing = playState?.playing == true
    // While dragging, the bar follows the finger; the player seeks once, when it is let go.
    var dragging by remember { mutableStateOf<Float?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Slider(
                value = dragging ?: if (duration > 0) position.toFloat() / duration else 0f,
                onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { onSeek((it * duration).toLong()) }; dragging = null },
                enabled = duration > 0,
            )
            Row(Modifier.fillMaxWidth()) {
                Text(formatStamp(dragging?.let { (it * duration).toLong() } ?: position), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(formatStamp(duration), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            // One row: −10 −5 ▶ +5 +10 +20.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SkipButton(-10_000L, R.string.back_10, onSkip)
                SkipButton(-5_000L, R.string.back_5, onSkip)
                FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(56.dp)) {
                    Icon(
                        painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = stringResource(if (playing) R.string.pause else R.string.play),
                    )
                }
                SkipButton(5_000L, R.string.forward_5, onSkip)
                SkipButton(10_000L, R.string.forward_10, onSkip)
                SkipButton(20_000L, R.string.forward_20, onSkip)
            }
            Spacer(Modifier.height(8.dp))
            SpeedButton(playState?.speed ?: speed, onSpeed)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.marks), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (marks.isEmpty()) {
                Text(stringResource(R.string.no_marks), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
            }
        }
        items(marks, key = { it.id }) { mark -> MarkRow(mark, onPlayFrom, onEditMark, photoFile) }
    }
}

@Composable
private fun SkipButton(by: Long, label: Int, onSkip: (Long) -> Unit) {
    require(by in PlaybackRules.SKIPS)
    val description = stringResource(label)
    TextButton(
        onClick = { onSkip(by) },
        modifier = Modifier.size(48.dp).semantics { contentDescription = description },
        contentPadding = PaddingValues(0.dp),
    ) {
        Text((if (by > 0) "+" else "−") + (kotlin.math.abs(by) / 1000), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SpeedButton(speed: Float, onSpeed: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val description = stringResource(R.string.playback_speed)
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = description }) {
            Text(speedLabel(speed))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            PlaybackRules.SPEEDS.forEach { s ->
                DropdownMenuItem(
                    text = { Text(speedLabel(s), fontWeight = if (s == speed) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { open = false; onSpeed(s) },
                )
            }
        }
    }
}

@Composable
private fun MarkRow(mark: MeetingMark, onPlayFrom: (Long) -> Unit, onEdit: (MeetingMark) -> Unit, photoFile: (String) -> File) {
    val editLabel = stringResource(R.string.edit)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) { customActions = listOf(CustomAccessibilityAction(editLabel) { onEdit(mark); true }) }
            .clickable { onPlayFrom(mark.atMillis) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(formatStamp(mark.atMillis), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
        if (mark.photoPath != null) {
            PhotoThumb(photoFile(mark.photoPath))
        } else {
            Icon(painterResource(R.drawable.ic_bookmark), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Text(
            mark.note ?: stringResource(if (mark.photoPath != null) R.string.photo_moment else R.string.bookmark),
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = { onEdit(mark) }) {
            Icon(painterResource(R.drawable.ic_more), contentDescription = editLabel)
        }
    }
}

@Composable
private fun PhotoThumb(file: File) {
    val bitmap = remember(file) {
        runCatching { BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = 8 }) }.getOrNull()
    }
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
    } else {
        Icon(painterResource(R.drawable.ic_image), contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

/** A transcript line or a mark, in time order. */
private sealed interface TimedItem {
    data class Line(val line: TranscriptLine) : TimedItem
    data class Mark(val mark: MeetingMark) : TimedItem
}

/** Marks sit before the first line that starts after them. */
private fun byTime(lines: List<TranscriptLine>, marks: List<MeetingMark>): List<TimedItem> {
    val pending = marks.sortedBy { it.atMillis }.toMutableList()
    return buildList {
        lines.forEach { line ->
            while (pending.isNotEmpty() && pending.first().atMillis < line.startMillis) add(TimedItem.Mark(pending.removeAt(0)))
            add(TimedItem.Line(line))
        }
        pending.forEach { add(TimedItem.Mark(it)) }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TranscriptTab(
    lines: List<TranscriptLine>,
    marks: List<MeetingMark>,
    edited: Boolean,
    playState: MeetingPlayState?,
    onPlayFrom: (Long) -> Unit,
    onEdit: (TranscriptLine) -> Unit,
    onRestoreOriginal: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    speakers: SpeakersUi,
    onSpeakers: (SpeakerAction) -> Unit,
    onName: (TranscriptLine) -> Unit,
    onSpeakerList: () -> Unit,
) {
    if (lines.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.transcript_not_ready), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val position = playState?.positionMillis
    // Rebuilt only when the transcript or marks change, not on every position tick while playing.
    val items = remember(lines, marks) { byTime(lines, marks) }
    // A name heads a line only when the speaker changes.
    val headed = remember(lines) { lines.filterIndexed { i, l -> l.speaker != null && (i == 0 || lines[i - 1].speaker != l.speaker) }.map { it.index }.toSet() }
    val hasSpeakers = lines.any { it.speaker != null }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onCopy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.copy)) }
                TextButton(onClick = onShare, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.share)) }
                if (edited) TextButton(onClick = onRestoreOriginal, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.restore_original)) }
            }
            SpeakerStatus(speakers, hasSpeakers, onSpeakers)
            if (hasSpeakers && speakers.speakers.isNotEmpty()) {
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth().clickable(onClick = onSpeakerList).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    speakers.speakers.sortedByDescending { it.talkMillis }.forEach { s ->
                        Text(
                            stringResource(R.string.speaker_share, speakerLabel(s.number, speakers.speakers), shareOf(s, speakers.speakers)),
                            color = speakerColor(s.number),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.heightIn(min = 32.dp),
                        )
                    }
                }
            }
        }
        items(items, key = { if (it is TimedItem.Line) "l" + it.line.index else "m" + (it as TimedItem.Mark).mark.id }) { item ->
            when (item) {
                is TimedItem.Line -> {
                    val line = item.line
                    val speaker = line.speaker
                    if (speaker != null && line.index in headed) {
                        Text(
                            speakerLabel(speaker, speakers.speakers),
                            color = speakerColor(speaker),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 70.dp, top = 8.dp).heightIn(min = 32.dp).clickable { onName(line) },
                        )
                    }
                    val current = position != null && position >= line.startMillis && position < line.endMillis
                    val editLabel = stringResource(R.string.edit_line)
                    val whoLabel = stringResource(R.string.speaker_who_said)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .semantics(mergeDescendants = true) {
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction(editLabel) { onEdit(line); true },
                                    if (hasSpeakers) CustomAccessibilityAction(whoLabel) { onName(line); true } else null,
                                )
                            }
                            .combinedClickable(
                                onClick = { onPlayFrom(line.startMillis) },
                                // Long-press any line, headed or not, to say who said it.
                                onLongClick = if (hasSpeakers) ({ onName(line) }) else null,
                            )
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            formatStamp(line.startMillis),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(56.dp).padding(top = 2.dp),
                        )
                        Text(line.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onEdit(line) }, modifier = Modifier.size(48.dp)) {
                            Icon(painterResource(R.drawable.ic_more), contentDescription = editLabel, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                is TimedItem.Mark -> {
                    val mark = item.mark
                    Row(
                        Modifier.fillMaxWidth().clickable { onPlayFrom(mark.atMillis) }.padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painterResource(if (mark.photoPath != null) R.drawable.ic_camera else R.drawable.ic_bookmark),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            formatStamp(mark.atMillis) + " · " + (mark.note ?: stringResource(if (mark.photoPath != null) R.string.photo_moment else R.string.bookmark)),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TextEditDialog(
    heading: String,
    label: String,
    initial: String,
    onSave: (String) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(heading) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
