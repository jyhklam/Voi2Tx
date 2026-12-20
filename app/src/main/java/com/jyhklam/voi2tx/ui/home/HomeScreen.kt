@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.jyhklam.voi2tx.ui.home

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.jyhklam.voi2tx.stt.SttProgress
import com.jyhklam.voi2tx.ui.common.transcribingDetail
import kotlinx.coroutines.delay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.CaptureKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import com.jyhklam.voi2tx.ui.common.formatDuration
import com.jyhklam.voi2tx.ui.theme.Voi2TxColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Capture-first home. The record button sits exactly in the middle of the screen, the
 * "Tap to record" text directly above it, and quick actions plus recent captures below.
 */
@Composable
fun HomeScreen(
    recent: List<Capture>,
    playingId: String?,
    onRecord: () -> Unit,
    onType: () -> Unit,
    onPhoto: () -> Unit,
    /** Tapping a voice recording: opens it to play or read. */
    onOpen: (Capture) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    photoFile: (String) -> File,
    inboxCount: Int,
    onOpenInbox: () -> Unit,
    modifier: Modifier = Modifier,
    /** The transcription running now, if any. */
    progress: SttProgress? = null,
    /** Swiping a row right-to-left (or the row's Delete action). */
    onSwipeDelete: (Capture) -> Unit = {},
    /** Opens the Meetings section (long recordings and lectures). */
    onOpenMeetings: () -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // The button shrinks on short screens (outer display in landscape) so the text still fits above it.
        val haloSize: Dp = min(224.dp, maxHeight * 0.34f)
        val halfHalo = haloSize / 2
        val topRegion = maxHeight / 2 - halfHalo
        val bottomStart = maxHeight / 2 + halfHalo

        // Above the button: app bar at the top, prompt text sitting right on top of the button.
        Column(Modifier.fillMaxWidth().height(topRegion)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                // Inbox badge only when there is something to sort (UI/UX §2).
                if (inboxCount > 0) {
                    BadgedBox(badge = { Badge { Text(inboxCount.toString()) } }) {
                        IconButton(onClick = onOpenInbox) {
                            Icon(painterResource(R.drawable.ic_inbox), contentDescription = stringResource(R.string.open_inbox))
                        }
                    }
                }
                IconButton(onClick = onOpenSearch) {
                    Icon(painterResource(R.drawable.ic_search), contentDescription = stringResource(R.string.open_search))
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings))
                }
            }
            Spacer(Modifier.weight(1f))
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.tap_to_record), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.tap_to_record_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        BigMicButton(onClick = onRecord, haloSize = haloSize, modifier = Modifier.align(Alignment.Center))

        // Below the button: quick actions, then a scrollable list of what was just captured.
        LazyColumn(
            modifier = Modifier.fillMaxWidth().height(maxHeight - bottomStart).offset(y = bottomStart),
            contentPadding = PaddingValues(top = 20.dp, bottom = 16.dp),
        ) {
            item {
                // Wraps onto a second line on narrow screens or with very large text.
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuickAction(R.drawable.ic_keyboard, stringResource(R.string.type_note), onType)
                    QuickAction(R.drawable.ic_camera, stringResource(R.string.photo), onPhoto)
                    QuickAction(R.drawable.ic_meeting, stringResource(R.string.meetings), onOpenMeetings)
                }
            }
            item {
                Text(
                    stringResource(R.string.just_captured),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
                )
            }
            if (recent.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.nothing_captured),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            } else {
                items(recent, key = { it.id }) { capture ->
                    SwipeToDelete(onDelete = { onSwipeDelete(capture) }) {
                        Column(Modifier.padding(horizontal = 16.dp).background(MaterialTheme.colorScheme.surface)) {
                            CaptureRow(
                                capture,
                                playing = playingId == capture.id,
                                progress = progress?.takeIf { it.captureId == capture.id },
                                onOpen = { onOpen(capture) },
                                onDelete = { onSwipeDelete(capture) },
                                photoFile = photoFile,
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.processing_later),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickAction(icon: Int, label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
private fun BigMicButton(onClick: () -> Unit, haloSize: Dp, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.tap_to_record)
    Box(
        modifier = modifier.size(haloSize).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(haloSize * 0.79f)
                .shadow(12.dp, CircleShape)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_mic), contentDescription = null, tint = Color.White, modifier = Modifier.size(haloSize * 0.32f))
        }
    }
}

/** Right-to-left swipe asks to delete; the row springs back and disappears once the delete happens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeToDelete(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) onDelete()
            false
        },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().padding(horizontal = 16.dp).background(MaterialTheme.colorScheme.errorContainer).padding(end = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.SemiBold)
            }
        },
    ) { content() }
}

@Composable
private fun CaptureRow(
    capture: Capture,
    playing: Boolean,
    progress: SttProgress?,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    photoFile: (String) -> File,
) {
    val isVoice = capture.kind == CaptureKind.VOICE
    val deleteLabel = stringResource(R.string.delete)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) {
                customActions = listOf(CustomAccessibilityAction(deleteLabel) { onDelete(); true })
            }
            .then(if (isVoice) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            isVoice -> Box(
                Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play),
                    contentDescription = stringResource(if (playing) R.string.stop else R.string.play),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
            capture.photoPaths.isNotEmpty() -> PhotoThumb(photoFile(capture.photoPaths.first()))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = when (capture.kind) {
                    CaptureKind.VOICE -> capture.transcript?.takeIf { it.isNotBlank() }
                        ?: (stringResource(R.string.voice_note) + " · " + formatDuration(capture.durationMillis ?: 0))
                    CaptureKind.PHOTO -> stringResource(R.string.photo)
                    CaptureKind.TEXT -> capture.text.orEmpty()
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val transcribing = isVoice && capture.transcript == null && capture.sttState == JobState.RUNNING
            val now = if (transcribing) rememberTicker() else 0L
            val res = LocalContext.current.resources
            val meta = buildList {
                if (transcribing) add(transcribingDetail(res, progress?.percent, now - (progress?.startedAt ?: now)))
                add(formatCapturedAt(capture.capturedAtMillis))
                if (isVoice && !capture.transcript.isNullOrBlank()) add(formatDuration(capture.durationMillis ?: 0))
                if (capture.placeLabel != null) add(capture.placeLabel)
                if (capture.kind != CaptureKind.PHOTO && capture.photoPaths.isNotEmpty()) add("+" + capture.photoPaths.size + " " + stringResource(R.string.photo).lowercase())
            }
            Text(
                meta.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StatusChip(capture)
    }
}

/** The current time, refreshed every 30 seconds, for "12 min so far". */
@Composable
internal fun rememberTicker(): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

@Composable
private fun PhotoThumb(file: File) {
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file) {
        bitmap = withContext(Dispatchers.IO) { decodeThumbnail(file, 96) }
    }
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** Decodes a small preview without loading the full-size photo into memory. */
private fun decodeThumbnail(file: File, targetPx: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

@Composable
private fun StatusChip(capture: Capture) {
    val (label, fg, bg) = when {
        capture.interrupted -> Triple(stringResource(R.string.status_interrupted), Voi2TxColors.Warn, Voi2TxColors.WarnSoft)
        capture.kind == CaptureKind.VOICE && capture.transcript == null -> when (capture.sttState) {
            JobState.RUNNING -> Triple(stringResource(R.string.status_transcribing), Voi2TxColors.Ok, Voi2TxColors.OkSoft)
            JobState.CANCELED -> Triple(stringResource(R.string.status_not_transcribed), Voi2TxColors.Warn, Voi2TxColors.WarnSoft)
            JobState.FAILED_RETRYABLE, JobState.FAILED_PERMANENT ->
                Triple(stringResource(R.string.status_stt_failed), Voi2TxColors.Warn, Voi2TxColors.WarnSoft)
            else -> Triple(stringResource(R.string.status_saved), Voi2TxColors.Ok, Voi2TxColors.OkSoft)
        }
        capture.kind == CaptureKind.VOICE && capture.transcript.isNullOrBlank() ->
            Triple(stringResource(R.string.status_no_speech), Voi2TxColors.Warn, Voi2TxColors.WarnSoft)
        capture.kind == CaptureKind.VOICE -> Triple(stringResource(R.string.status_transcribed), Voi2TxColors.Ok, Voi2TxColors.OkSoft)
        else -> Triple(stringResource(R.string.status_saved), Voi2TxColors.Ok, Voi2TxColors.OkSoft)
    }
    val running = capture.kind == CaptureKind.VOICE && capture.transcript == null && capture.sttState == JobState.RUNNING
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // A small spinner shows the work is moving.
        if (running) CircularProgressIndicator(Modifier.size(10.dp), color = fg, strokeWidth = 1.5.dp)
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}
