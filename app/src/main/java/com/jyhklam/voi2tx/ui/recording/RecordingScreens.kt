package com.jyhklam.voi2tx.ui.recording

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.recording.RecordingState
import com.jyhklam.voi2tx.ui.common.formatDuration
import com.jyhklam.voi2tx.ui.common.formatTimer
import com.jyhklam.voi2tx.ui.theme.Voi2TxColors
import kotlinx.coroutines.delay

@Composable
fun RecordingScreen(
    state: RecordingState.Active,
    onStop: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(state) {
        while (true) {
            now = android.os.SystemClock.elapsedRealtime()
            delay(250)
        }
    }
    var confirmDiscard by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (state.paused) Voi2TxColors.Muted else Voi2TxColors.RecordRed))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (state.paused) R.string.paused else R.string.recording),
                color = if (state.paused) MaterialTheme.colorScheme.onSurfaceVariant else Voi2TxColors.Warn,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(formatTimer(state.elapsedMillis(now)), fontSize = 72.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Voi2TxColors.Ok, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.saving_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundAction(R.drawable.ic_close, stringResource(R.string.discard), size = 56, onClick = { confirmDiscard = true })
            RoundAction(R.drawable.ic_stop, stringResource(R.string.stop_and_save), size = 96, primary = true, onClick = onStop)
            if (state.paused) {
                RoundAction(R.drawable.ic_mic, stringResource(R.string.resume), size = 56, onClick = onResume)
            } else {
                RoundAction(R.drawable.ic_pause, stringResource(R.string.pause), size = 56, onClick = onPause)
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.discard_title)) },
            text = { Text(stringResource(R.string.discard_body)) },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; onDiscard() }) { Text(stringResource(R.string.discard)) } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.keep_recording)) } },
        )
    }
}

@Composable
private fun RoundAction(icon: Int, label: String, size: Int, primary: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(size.dp),
            colors = if (primary) {
                IconButtonDefaults.filledIconButtonColors()
            } else {
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
            },
        ) {
            Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(if (primary) 36.dp else 22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
fun SavedScreen(
    durationMillis: Long,
    capture: Capture?,
    onAddPhoto: () -> Unit,
    onAddPlace: () -> Unit,
    onRecordAnother: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(88.dp).clip(CircleShape).background(Voi2TxColors.OkSoft), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Voi2TxColors.Ok, modifier = Modifier.size(44.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.saved), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.voice_note) + " · " + formatDuration(durationMillis) + "\n" + stringResource(R.string.saved_hint),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val extras = buildList {
            if (capture != null && capture.photoPaths.isNotEmpty()) add("+" + capture.photoPaths.size + " " + stringResource(R.string.photo).lowercase())
            capture?.placeLabel?.let { add(it) }
        }
        if (extras.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(extras.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        // Optional context for this recording. Nothing here is required to keep it.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onAddPhoto, modifier = Modifier.height(48.dp)) {
                Icon(painterResource(R.drawable.ic_camera), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_photo))
            }
            OutlinedButton(onClick = onAddPlace, modifier = Modifier.height(48.dp)) {
                Icon(painterResource(R.drawable.ic_place), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_place))
            }
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = onRecordAnother, modifier = Modifier.fillMaxWidth().height(64.dp)) {
            Icon(painterResource(R.drawable.ic_mic), contentDescription = null, tint = Color.White)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.record_another), fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = onDone, modifier = Modifier.padding(top = 8.dp).height(48.dp)) {
            Text(stringResource(R.string.done), fontWeight = FontWeight.SemiBold)
        }
    }
}
