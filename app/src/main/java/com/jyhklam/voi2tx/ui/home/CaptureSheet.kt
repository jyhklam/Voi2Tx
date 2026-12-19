package com.jyhklam.voi2tx.ui.home

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.stt.SttProgress
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import com.jyhklam.voi2tx.ui.common.formatDuration
import com.jyhklam.voi2tx.ui.common.transcribingDetail
import kotlinx.coroutines.delay

/** A voice recording opened from Home: play it, read its transcript, or stop / restart its transcription. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(
    capture: Capture,
    player: PlayerState?,
    progress: SttProgress?,
    onPlayPause: () -> Unit,
    onSeek: (Int) -> Unit,
    onStopTranscribing: () -> Unit,
    onTranscribe: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.voice_note) + " · " + formatDuration(capture.durationMillis ?: 0),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(formatCapturedAt(capture.capturedAtMillis), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (capture.audioRelativePath != null) {
                val mine = player?.takeIf { it.captureId == capture.id }
                val total = mine?.durationMillis?.takeIf { it > 0 } ?: (capture.durationMillis ?: 0L).toInt()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val playing = mine?.playing == true
                    FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(48.dp)) {
                        Icon(
                            painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                            contentDescription = stringResource(if (playing) R.string.pause else R.string.play),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Slider(
                            value = (mine?.positionMillis ?: 0).toFloat(),
                            onValueChange = { onSeek(it.toInt()) },
                            valueRange = 0f..total.coerceAtLeast(1).toFloat(),
                            enabled = mine != null,
                        )
                        Text(
                            formatDuration((mine?.positionMillis ?: 0).toLong()) + " / " + formatDuration(total.toLong()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text(stringResource(R.string.transcript), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            val text = capture.transcript
            when {
                text != null -> {
                    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
                    SelectionContainer(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState())) {
                        Text(text.ifBlank { stringResource(R.string.status_no_speech) }, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (text.isNotBlank()) {
                        val copied = stringResource(R.string.copied)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(text))
                                Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.copy)) }
                            OutlinedButton(onClick = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                                context.startActivity(Intent.createChooser(send, null))
                            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.share)) }
                        }
                    }
                }
                capture.sttState == JobState.RUNNING -> {
                    var now by remember { mutableStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
                    val mine = progress?.takeIf { it.captureId == capture.id }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.status_transcribing) + " · " +
                                transcribingDetail(context.resources, mine?.percent, now - (mine?.startedAt ?: now)),
                        )
                    }
                    OutlinedButton(onClick = onStopTranscribing, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.stop_transcribing)) }
                }
                capture.sttState == JobState.CANCELED -> {
                    Text(stringResource(R.string.transcription_stopped), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onTranscribe, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.transcribe)) }
                }
                capture.sttState == JobState.FAILED_RETRYABLE || capture.sttState == JobState.FAILED_PERMANENT -> {
                    Text(stringResource(R.string.transcription_failed), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onTranscribe, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
                }
                else -> {
                    // Queued: waiting for a model or for its turn.
                    Text(stringResource(R.string.transcription_queued), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onStopTranscribing, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.stop_transcribing)) }
                }
            }
        }
    }
}
