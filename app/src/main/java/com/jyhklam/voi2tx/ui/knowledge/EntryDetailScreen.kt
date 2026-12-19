package com.jyhklam.voi2tx.ui.knowledge

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.CaptureKind
import com.jyhklam.voi2tx.domain.DecisionStatus
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.ui.stt.TranscriptBlock
import com.jyhklam.voi2tx.ui.tasks.TaskPanel
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import com.jyhklam.voi2tx.ui.common.formatDuration
import kotlinx.coroutines.flow.flowOf

/** One entry: its text, where it came from, its topics, what was added to it, and its history (UI/UX §2). */
@Composable
fun EntryDetailScreen(
    entryId: String,
    allTopics: List<Topic>,
    captures: CaptureRepository,
    playingId: String?,
    onPlay: (Capture) -> Unit,
    onBack: () -> Unit,
    onOpenTopic: (String) -> Unit,
    onOpenEntry: (String) -> Unit,
    onRecord: (CaptureContext) -> Unit,
    onType: (CaptureContext) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val ops = LocalKnowledgeOps.current
    val repo = ops.repo
    val entry by remember(entryId) { repo.observeEntry(entryId) }.collectAsStateWithLifecycle(null)
    val topics by remember(entryId) { repo.observeTopicsForEntry(entryId) }.collectAsStateWithLifecycle(emptyList())
    val appended by remember(entryId) { repo.observeAppended(entryId) }.collectAsStateWithLifecycle(emptyList())
    val revisions by remember(entryId) { repo.observeRevisions("entry", entryId) }.collectAsStateWithLifecycle(emptyList())
    val captureId = entry?.captureId
    val source by remember(captureId) { captureId?.let { captures.observeCapture(it) } ?: flowOf(null) }.collectAsStateWithLifecycle(null)
    var editing by rememberSaveable { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var linking by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val e = entry ?: return
    val label = e.title.ifBlank { typeLabel(e.type) }
    val context = CaptureContext(entryId = e.id, label = label)

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(typeLabel(e.type), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (!e.deleted) {
                if (e.type != EntryType.TASK) TextButton(onClick = { editing = true }) { Text(stringResource(R.string.edit)) }
                Row {
                    IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.link_topic)) }, onClick = { menu = false; linking = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menu = false; confirmDelete = true })
                    }
                }
            }
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            item {
                if (e.title.isNotBlank()) Text(e.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (e.body.isNotBlank()) Text(e.body, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
                Text(
                    formatCapturedAt(e.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (e.type == EntryType.TASK && !e.deleted) {
                item { TaskPanel(e.id, allTopics, onOpenTask = onOpenEntry) }
            }
            e.decisionStatus?.let { status ->
                item {
                    Block(stringResource(R.string.type_decision)) {
                        AssistChip(onClick = {}, label = { Text(decisionLabel(status)) })
                        if (e.supersedesEntryId != null) {
                            TextButton(onClick = { onOpenEntry(e.supersedesEntryId) }) { Text(stringResource(R.string.replaces)) }
                        }
                        if (!e.deleted) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (status == DecisionStatus.CURRENT || status == DecisionStatus.CONFLICT) {
                                    OutlinedButton(onClick = { replacing = true }) { Text(stringResource(R.string.replace_decision)) }
                                }
                                if (status != DecisionStatus.REJECTED) {
                                    OutlinedButton(onClick = { ops.run(ops.msg(R.string.done_msg)) { setDecisionStatus(e.id, DecisionStatus.REJECTED) } }) {
                                        Text(stringResource(R.string.mark_rejected))
                                    }
                                }
                                if (status == DecisionStatus.CURRENT) {
                                    OutlinedButton(onClick = { ops.run(ops.msg(R.string.done_msg)) { setDecisionStatus(e.id, DecisionStatus.CONFLICT) } }) {
                                        Text(stringResource(R.string.mark_uncertain))
                                    }
                                } else if (status != DecisionStatus.SUPERSEDED) {
                                    OutlinedButton(onClick = { ops.run(ops.msg(R.string.done_msg)) { setDecisionStatus(e.id, DecisionStatus.CURRENT) } }) {
                                        Text(stringResource(R.string.mark_current))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            source?.let { capture ->
                item {
                    Block(stringResource(R.string.source)) {
                        when {
                            // Deleted from Home: its recording and transcript are no longer shown.
                            capture.deleted -> Text(stringResource(R.string.source_deleted), style = MaterialTheme.typography.bodySmall)
                            capture.kind == CaptureKind.VOICE -> {
                                OutlinedButton(onClick = { onPlay(capture) }, enabled = capture.audioRelativePath != null) {
                                    Icon(
                                        painterResource(if (playingId == capture.id) R.drawable.ic_stop else R.drawable.ic_play),
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text("  " + stringResource(R.string.source_voice, formatDuration(capture.durationMillis ?: 0)))
                                }
                                TranscriptBlock(capture)
                                AudioRetention(capture, ops)
                            }
                            capture.kind == CaptureKind.TEXT -> Text(stringResource(R.string.source_typed), style = MaterialTheme.typography.bodySmall)
                            else -> Text(stringResource(R.string.source_photo), style = MaterialTheme.typography.bodySmall)
                        }
                        val extras = buildList {
                            add(formatCapturedAt(capture.capturedAtMillis))
                            capture.placeLabel?.let { add(it) }
                            if (!capture.deleted && capture.photoPaths.isNotEmpty()) add("+" + capture.photoPaths.size + " " + stringResource(R.string.photo).lowercase())
                        }
                        Text(extras.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Block(stringResource(R.string.in_topics)) {
                    if (topics.isEmpty()) Text(stringResource(R.string.not_in_topic), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        topics.forEach { t ->
                            InputChip(
                                selected = false,
                                onClick = { onOpenTopic(t.id) },
                                label = { Text(t.title) },
                                trailingIcon = {
                                    IconButton(onClick = { ops.run(ops.msg(R.string.done_msg)) { unlinkEntry(e.id, t.id) } }) {
                                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.remove_from_topic, t.title))
                                    }
                                },
                            )
                        }
                        if (!e.deleted) AssistChip(onClick = { linking = true }, label = { Text(stringResource(R.string.link_topic)) })
                    }
                }
            }
            if (appended.isNotEmpty()) {
                item { Block(stringResource(R.string.added_to_this)) {} }
                items(appended, key = { it.id }) { child ->
                    EntryRow(child, onClick = { onOpenEntry(child.id) })
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
            if (revisions.isNotEmpty()) {
                item { Block(stringResource(R.string.revisions)) {} }
                items(revisions, key = { it.id }) { r ->
                    Text(
                        stringResource(R.string.revision_line, r.newVersion, r.reason, formatCapturedAt(r.timestamp)),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
        }
        if (!e.deleted) ContextCaptureBar(label, onRecord = { onRecord(context) }, onType = { onType(context) })
    }

    if (editing) {
        EntryComposerSheet(
            heading = stringResource(R.string.edit),
            initialType = e.type,
            initialTitle = e.title,
            initialBody = e.body,
            types = (EntryType.manual + e.type).distinct(),
            onSave = { type, title, body -> editing = false; ops.run(ops.msg(R.string.done_msg)) { editEntry(e.id, type, title, body) } },
            onDismiss = { editing = false },
        )
    }
    if (replacing) {
        EntryComposerSheet(
            heading = stringResource(R.string.replace_decision),
            initialType = EntryType.DECISION,
            showType = false,
            onSave = { _, title, body ->
                replacing = false
                ops.run(ops.msg(R.string.done_msg)) {
                    createEntry(EntryType.DECISION, body, topics.map { it.id }, title = title, supersedesEntryId = e.id)
                }
            },
            onDismiss = { replacing = false },
        )
    }
    if (linking) {
        TopicPickerDialog(
            topics = allTopics,
            title = stringResource(R.string.link_topic),
            exclude = topics.map { it.id }.toSet(),
            onPick = { t -> linking = false; if (t != null) ops.run(ops.msg(R.string.done_msg)) { linkEntry(e.id, t.id) } },
            onCreate = { name -> linking = false; ops.run(ops.msg(R.string.done_msg)) { linkEntry(e.id, createTopic(name)) } },
            onDismiss = { linking = false },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_entry_title)) },
            text = { Text(stringResource(R.string.delete_entry_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    ops.run(ops.msg(R.string.done_msg), onSuccess = onBack) {
                        if (e.type == EntryType.TASK) ops.tasks.deleteTask(e.id) else deleteEntry(e.id)
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Block(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

/** Whether this recording is kept, and when it is removed (R13). The transcript always stays. */
@Composable
private fun AudioRetention(capture: Capture, ops: KnowledgeOps) {
    val removed = capture.audioRemovedAt
    if (removed != null) {
        Text(stringResource(R.string.audio_removed, formatCapturedAt(removed)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val retention = ops.retention ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.audio_keep), style = MaterialTheme.typography.bodyMedium)
            val expires = capture.audioExpiresAt
            Text(
                when {
                    capture.audioProtected -> stringResource(R.string.audio_kept)
                    expires != null -> stringResource(R.string.audio_expires, formatCapturedAt(expires))
                    else -> stringResource(R.string.audio_kept_for_now)
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        androidx.compose.material3.Switch(
            checked = capture.audioProtected,
            onCheckedChange = { keep -> ops.launch { retention.setProtected(capture.id, keep) } },
        )
    }
}
