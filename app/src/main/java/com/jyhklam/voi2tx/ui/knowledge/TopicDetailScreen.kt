package com.jyhklam.voi2tx.ui.knowledge

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.jyhklam.voi2tx.data.MergePreview
import com.jyhklam.voi2tx.domain.Entry
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.PrivacyPolicy
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.domain.TopicStatus
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import com.jyhklam.voi2tx.ui.common.formatDuration

private enum class TopicDialog { RENAME, SUMMARY, ALIAS, MOVE, RELATE, MERGE, SUBTOPIC, PRIVACY, RETENTION }

/** Topic workspace: summary, entries by type, subtopics, related topics, and a pinned capture bar (UI/UX §2). */
@Composable
fun TopicDetailScreen(
    topicId: String,
    allTopics: List<Topic>,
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
    val topic by remember(topicId) { repo.observeTopic(topicId) }.collectAsStateWithLifecycle(null)
    val entries by remember(topicId) { repo.observeEntriesForTopic(topicId) }.collectAsStateWithLifecycle(emptyList())
    val related by remember(topicId) { repo.observeRelated(topicId) }.collectAsStateWithLifecycle(emptyList())
    val aliases by remember(topicId) { repo.observeAliases(topicId) }.collectAsStateWithLifecycle(emptyList())
    val subtopics = allTopics.filter { it.parentId == topicId }
    var menu by remember { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf<TopicDialog?>(null) }
    var typeFilter by rememberSaveable { mutableStateOf<EntryType?>(null) }
    var mergeTarget by remember { mutableStateOf<Topic?>(null) }
    var preview by remember { mutableStateOf<MergePreview?>(null) }

    val t = topic ?: return
    // A merged topic closes and shows the topic it was merged into's parent list instead.
    if (t.status == TopicStatus.MERGED) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val context = CaptureContext(topicId = t.id, label = t.title)
    val shown = entries.filter { typeFilter == null || it.type == typeFilter }
    val presentTypes = entries.map { it.type }.distinct().sortedBy { it.ordinal }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(t.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Row {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    @Composable
                    fun Item(label: String, action: () -> Unit) =
                        DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                    val done = ops.msg(R.string.done_msg)
                    Item(stringResource(R.string.rename)) { dialog = TopicDialog.RENAME }
                    Item(stringResource(R.string.edit_summary)) { dialog = TopicDialog.SUMMARY }
                    Item(stringResource(R.string.new_subtopic)) { dialog = TopicDialog.SUBTOPIC }
                    Item(stringResource(R.string.add_alias)) { dialog = TopicDialog.ALIAS }
                    Item(stringResource(R.string.link_related)) { dialog = TopicDialog.RELATE }
                    Item(stringResource(R.string.move)) { dialog = TopicDialog.MOVE }
                    Item(stringResource(R.string.privacy)) { dialog = TopicDialog.PRIVACY }
                    Item(stringResource(R.string.topic_keep_audio)) { dialog = TopicDialog.RETENTION }
                    if (t.status == TopicStatus.ACTIVE) {
                        Item(stringResource(R.string.pause_topic)) { ops.run(done) { setTopicStatus(t.id, TopicStatus.PAUSED) } }
                        Item(stringResource(R.string.complete_topic)) { ops.run(done) { setTopicStatus(t.id, TopicStatus.COMPLETED) } }
                        Item(stringResource(R.string.archive_topic)) { ops.run(done) { setTopicStatus(t.id, TopicStatus.ARCHIVED) } }
                    } else {
                        Item(stringResource(R.string.reactivate_topic)) { ops.run(done) { setTopicStatus(t.id, TopicStatus.ACTIVE) } }
                    }
                    Item(stringResource(R.string.merge_into)) { dialog = TopicDialog.MERGE }
                }
            }
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AssistChip(onClick = {}, label = { Text(statusLabel(t.status)) })
                    if (t.privacyPolicy != PrivacyPolicy.FLEXIBLE) AssistChip(onClick = { dialog = TopicDialog.PRIVACY }, label = { Text(privacyLabel(t.privacyPolicy)) })
                }
            }
            item {
                Section(stringResource(R.string.summary)) {
                    Text(
                        t.description.ifBlank { stringResource(R.string.add_summary) },
                        color = if (t.description.isBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().clickable { dialog = TopicDialog.SUMMARY }.heightIn(min = 48.dp).padding(vertical = 4.dp),
                    )
                }
            }
            if (aliases.isNotEmpty()) {
                item {
                    Section(stringResource(R.string.also_called)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            aliases.forEach { (id, alias) ->
                                InputChip(
                                    selected = false,
                                    onClick = { ops.run(ops.msg(R.string.done_msg)) { removeAlias(t.id, id, alias) } },
                                    label = { Text(alias) },
                                    trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.delete)) },
                                )
                            }
                        }
                    }
                }
            }
            if (subtopics.isNotEmpty()) {
                item { Section(stringResource(R.string.subtopics)) {} }
                items(subtopics, key = { "sub-" + it.id }) { sub ->
                    TopicRow(
                        topic = sub, depth = 0, expanded = false, onToggle = {}, onOpen = { onOpenTopic(sub.id) },
                        onRecord = { onRecord(CaptureContext(topicId = sub.id, label = sub.title)) },
                        onType = { onType(CaptureContext(topicId = sub.id, label = sub.title)) },
                    )
                }
            }
            if (related.isNotEmpty()) {
                item {
                    Section(stringResource(R.string.related_topics)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            related.forEach { r ->
                                InputChip(
                                    selected = false,
                                    onClick = { onOpenTopic(r.id) },
                                    label = { Text(r.title) },
                                    trailingIcon = {
                                        IconButton(onClick = { ops.run(ops.msg(R.string.done_msg)) { unrelateTopics(t.id, r.id) } }) {
                                            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.delete))
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(selected = typeFilter == null, onClick = { typeFilter = null }, label = { Text(stringResource(R.string.timeline)) })
                    presentTypes.forEach { type ->
                        FilterChip(selected = typeFilter == type, onClick = { typeFilter = type }, label = { Text(typeLabel(type)) })
                    }
                }
            }
            if (shown.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.nothing_in_topic),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            items(shown, key = { it.id }) { entry ->
                EntryRow(entry, onClick = { onOpenEntry(entry.id) })
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
        ContextCaptureBar(t.title, onRecord = { onRecord(context) }, onType = { onType(context) })
    }

    when (dialog) {
        TopicDialog.RENAME -> NameDialog(
            stringResource(R.string.rename), t.title, stringResource(R.string.topic_name_hint), stringResource(R.string.save),
            onConfirm = { name -> ops.run(ops.msg(R.string.done_msg), onSuccess = { dialog = null }) { renameTopic(t.id, name) } },
            onDismiss = { dialog = null },
        )
        TopicDialog.SUBTOPIC -> NameDialog(
            stringResource(R.string.new_subtopic), "", stringResource(R.string.topic_name_hint), stringResource(R.string.create),
            onConfirm = { name -> ops.run(onSuccess = { dialog = null }) { createTopic(name, parentId = t.id) } },
            onDismiss = { dialog = null },
        )
        TopicDialog.ALIAS -> NameDialog(
            stringResource(R.string.add_alias), "", stringResource(R.string.alias_hint), stringResource(R.string.save),
            onConfirm = { name -> ops.run(onSuccess = { dialog = null }) { addAlias(t.id, name) } },
            onDismiss = { dialog = null },
        )
        TopicDialog.SUMMARY -> SummaryDialog(
            initial = t.description,
            onSave = { text -> ops.run(ops.msg(R.string.done_msg), onSuccess = { dialog = null }) { setTopicDescription(t.id, text) } },
            onDismiss = { dialog = null },
        )
        TopicDialog.MOVE -> TopicPickerDialog(
            topics = allTopics, title = stringResource(R.string.move), exclude = setOf(t.id), allowTopLevel = true, allowCreate = false,
            onPick = { parent -> dialog = null; ops.run(ops.msg(R.string.done_msg)) { moveTopic(t.id, parent?.id) } },
            onDismiss = { dialog = null },
        )
        TopicDialog.RELATE -> TopicPickerDialog(
            topics = allTopics, title = stringResource(R.string.link_related), exclude = setOf(t.id) + related.map { it.id },
            onPick = { other -> dialog = null; if (other != null) ops.run(ops.msg(R.string.done_msg)) { relateTopics(t.id, other.id) } },
            onCreate = { name -> dialog = null; ops.run(ops.msg(R.string.done_msg)) { relateTopics(t.id, createTopic(name)) } },
            onDismiss = { dialog = null },
        )
        TopicDialog.MERGE -> TopicPickerDialog(
            topics = allTopics, title = stringResource(R.string.merge_into), exclude = setOf(t.id), allowCreate = false,
            onPick = { target ->
                dialog = null
                if (target != null) ops.run { preview = mergePreview(t.id, target.id); mergeTarget = target }
            },
            onDismiss = { dialog = null },
        )
        TopicDialog.PRIVACY -> PrivacyDialog(
            current = t.privacyPolicy,
            onPick = { p -> dialog = null; ops.run(ops.msg(R.string.done_msg)) { setTopicPrivacy(t.id, p) } },
            onDismiss = { dialog = null },
        )
        TopicDialog.RETENTION -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.topic_keep_audio)) },
            text = {
                Column {
                    (listOf<Int?>(null) + com.jyhklam.voi2tx.maintenance.RetentionChoices.OPTIONS).forEach { option ->
                        val pick = { dialog = null; ops.run(ops.msg(R.string.done_msg)) { setTopicRetention(t.id, option) } }
                        Row(Modifier.fillMaxWidth().selectable(selected = option == t.retainedAudioDays, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = pick).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(selected = option == t.retainedAudioDays, onClick = null)
                            Text(if (option == null) stringResource(R.string.topic_keep_audio_default) else com.jyhklam.voi2tx.ui.maintenance.retentionLabel(option))
                        }
                    }
                    Text(stringResource(R.string.topic_keep_audio_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
        )
        null -> Unit
    }

    val target = mergeTarget
    val p = preview
    if (target != null && p != null) {
        AlertDialog(
            onDismissRequest = { mergeTarget = null; preview = null },
            title = { Text(stringResource(R.string.merge_title, t.title, target.title)) },
            text = { Text(stringResource(R.string.merge_body, p.entriesMoved, p.entriesAlreadyThere, p.subtopicsMoved, p.relatedLinks)) },
            confirmButton = {
                TextButton(onClick = {
                    mergeTarget = null
                    preview = null
                    ops.run(ops.msg(R.string.done_msg), onSuccess = { onOpenTopic(target.id) }) { mergeTopics(t.id, target.id) }
                }) { Text(stringResource(R.string.merge)) }
            },
            dismissButton = { TextButton(onClick = { mergeTarget = null; preview = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SummaryDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_summary)) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp)) },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun privacyLabel(policy: PrivacyPolicy): String = stringResource(
    when (policy) {
        PrivacyPolicy.FLEXIBLE -> R.string.privacy_flexible
        PrivacyPolicy.APPROVED_SERVER -> R.string.privacy_approved_server
        PrivacyPolicy.PRIVATE -> R.string.privacy_private
    },
)

@Composable
private fun PrivacyDialog(current: PrivacyPolicy, onPick: (PrivacyPolicy) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.privacy)) },
        text = {
            Column {
                PrivacyPolicy.entries.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = p == current, role = androidx.compose.ui.semantics.Role.RadioButton) { onPick(p) }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = p == current, onClick = null)
                        Text(privacyLabel(p))
                    }
                }
                Text(stringResource(R.string.privacy_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
fun EntryRow(entry: Entry, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            val headline = when {
                entry.title.isNotBlank() -> entry.title
                entry.body.isNotBlank() -> entry.body
                entry.sourceDurationMillis != null -> stringResource(R.string.source_voice, formatDuration(entry.sourceDurationMillis))
                else -> typeLabel(entry.type)
            }
            Text(headline, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = buildList {
                add(typeLabel(entry.type))
                entry.decisionStatus?.let { add(decisionLabel(it)) }
                add(formatCapturedAt(entry.createdAt))
            }
            Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun decisionLabel(status: com.jyhklam.voi2tx.domain.DecisionStatus): String = stringResource(
    when (status) {
        com.jyhklam.voi2tx.domain.DecisionStatus.CURRENT -> R.string.decision_current
        com.jyhklam.voi2tx.domain.DecisionStatus.SUPERSEDED -> R.string.decision_superseded
        com.jyhklam.voi2tx.domain.DecisionStatus.REJECTED -> R.string.decision_rejected
        com.jyhklam.voi2tx.domain.DecisionStatus.CONFLICT -> R.string.decision_conflict
    },
)
