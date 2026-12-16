package com.jyhklam.voi2tx.ui.knowledge

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.CaptureKind
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import com.jyhklam.voi2tx.ui.common.formatDuration

/** Captures not yet in any topic. Until AI sorting exists, filing is by hand (UI/UX §2, Inbox). */
@Composable
fun InboxScreen(
    unfiled: List<Capture>,
    allTopics: List<Topic>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val ops = LocalKnowledgeOps.current
    var filing by rememberSaveable { mutableStateOf<String?>(null) }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.inbox), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item {
                Text(
                    stringResource(if (unfiled.isEmpty()) R.string.inbox_empty else R.string.inbox_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            items(unfiled, key = { it.id }) { capture ->
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(captureHeadline(capture), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(formatCapturedAt(capture.capturedAtMillis), capture.placeLabel).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { filing = capture.id }) { Text(stringResource(R.string.file)) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }

    val capture = unfiled.firstOrNull { it.id == filing }
    if (capture != null) {
        FileCaptureSheet(
            capture = capture,
            allTopics = allTopics,
            onFile = { type, topicIds, title, body ->
                filing = null
                ops.run(ops.msg(R.string.filed)) {
                    if (type == EntryType.TASK) {
                        ops.tasks.createTask(title.ifBlank { body.lineSequence().firstOrNull().orEmpty().take(120) }.ifBlank { "Task" }, body, topicIds, captureId = capture.id)
                    } else {
                        fileCapture(capture.id, type, topicIds, title, body)
                    }
                }
            },
            onDismiss = { filing = null },
        )
    }
}

@Composable
fun captureHeadline(capture: Capture): String = when (capture.kind) {
    CaptureKind.VOICE -> stringResource(R.string.voice_note) + " · " + formatDuration(capture.durationMillis ?: 0)
    CaptureKind.PHOTO -> stringResource(R.string.photo)
    CaptureKind.TEXT -> capture.text.orEmpty()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileCaptureSheet(
    capture: Capture,
    allTopics: List<Topic>,
    onFile: (EntryType, List<String>, String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ops = LocalKnowledgeOps.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var type by rememberSaveable { mutableStateOf(EntryType.NOTE) }
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf(capture.text.orEmpty()) }
    var picking by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.file_capture), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(captureHeadline(capture), maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.file_as), style = MaterialTheme.typography.labelLarge)
            TypeChips(type, { type = it }, EntryType.manual + EntryType.TASK)
            Text(stringResource(R.string.choose_topics), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chosen.forEach { id ->
                    val t = allTopics.firstOrNull { it.id == id } ?: return@forEach
                    InputChip(
                        selected = true,
                        onClick = { chosen = chosen - id },
                        label = { Text(t.title) },
                        trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.delete)) },
                    )
                }
                AssistChip(onClick = { picking = true }, label = { Text(stringResource(R.string.add_topic_choice)) })
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = { Text(stringResource(R.string.entry_title_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (capture.kind == CaptureKind.TEXT) {
                OutlinedTextField(value = body, onValueChange = { body = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(onClick = { onFile(type, chosen, title, body) }, enabled = chosen.isNotEmpty()) { Text(stringResource(R.string.file)) }
            }
        }
    }
    if (picking) {
        TopicPickerDialog(
            topics = allTopics,
            title = stringResource(R.string.choose_topic),
            exclude = chosen.toSet(),
            onPick = { t -> picking = false; if (t != null) chosen = chosen + t.id },
            onCreate = { name -> picking = false; ops.run { val id = createTopic(name); chosen = chosen + id } },
            onDismiss = { picking = false },
        )
    }
}
