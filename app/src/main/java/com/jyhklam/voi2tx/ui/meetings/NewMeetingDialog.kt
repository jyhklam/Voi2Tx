@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.jyhklam.voi2tx.ui.meetings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.MeetingType

/**
 * Type and optional title, before recording, importing or renaming. An empty title gets the default
 * "Meeting · 20 Dec, 2:15 pm" when saved.
 */
@Composable
fun NewMeetingDialog(
    heading: String,
    confirmLabel: String,
    onConfirm: (MeetingType, String?) -> Unit,
    onDismiss: () -> Unit,
    initialType: MeetingType = MeetingType.MEETING,
    initialTitle: String = "",
    titleOptional: Boolean = true,
) {
    var type by rememberSaveable { mutableStateOf(initialType) }
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(heading) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.meeting_type), style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MeetingType.entries.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(typeLabel(t)) })
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(120) },
                    label = { Text(stringResource(if (titleOptional) R.string.meeting_title_optional else R.string.meeting_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (titleOptional) {
                    Text(stringResource(R.string.online_call_tip), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(type, title.trim().ifEmpty { null }) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
