package com.jyhklam.voi2tx.ui.stt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.stt.TranscriptionService
import com.jyhklam.voi2tx.ui.knowledge.LocalKnowledgeOps

/**
 * A recording's transcript: the latest version, with the untouched original one tap away.
 * Edits are saved as new versions (Database spec: original transcript immutable).
 */
@Composable
fun TranscriptBlock(capture: Capture) {
    val ops = LocalKnowledgeOps.current
    val versions by remember(capture.id) { ops.transcription.observeTranscripts(capture.id) }.collectAsStateWithLifecycle(emptyList())
    var editing by rememberSaveable { mutableStateOf(false) }
    var showOriginal by rememberSaveable { mutableStateOf(false) }
    val latest = versions.lastOrNull()
    val original = versions.firstOrNull()

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (latest == null) {
            Text(
                stringResource(
                    when (capture.sttState) {
                        JobState.RUNNING -> R.string.source_transcribing
                        JobState.FAILED_RETRYABLE -> R.string.source_stt_retrying
                        JobState.FAILED_PERMANENT -> R.string.source_stt_failed
                        else -> R.string.source_waiting_stt
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (capture.sttState == JobState.FAILED_PERMANENT) {
                TextButton(onClick = { ops.run { ops.transcription.retryFailed() } }) { Text(stringResource(R.string.retry)) }
            }
            return@Column
        }
        Text(stringResource(R.string.transcript), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer {
            Text(
                latest.text.ifBlank { stringResource(R.string.no_speech_detected) },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        val meta = buildList {
            latest.language?.let { add(languageName(it)) }
            if (latest.edited) add(stringResource(R.string.transcript_edited))
            original?.modelId?.let { add(it) }
        }
        Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { editing = true }) { Text(stringResource(R.string.edit_transcript)) }
            if (latest.edited) {
                TextButton(onClick = { showOriginal = !showOriginal }) {
                    Text(stringResource(if (showOriginal) R.string.hide_original else R.string.show_original))
                }
            }
        }
        if (showOriginal && original != null && latest.edited) {
            SelectionContainer {
                Text(original.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (editing && latest != null) {
        var text by rememberSaveable { mutableStateOf(latest.text) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.edit_transcript)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= TranscriptionService.MAX_TEXT) text = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editing = false
                    ops.run(ops.msg(R.string.transcript_saved)) { ops.transcription.editTranscript(capture.id, text) }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Language name in the phone's language, from an ISO 639-1 code. */
fun languageName(code: String): String =
    java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.getDefault()).ifBlank { code }
