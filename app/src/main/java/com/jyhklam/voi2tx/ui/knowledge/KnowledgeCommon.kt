package com.jyhklam.voi2tx.ui.knowledge

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.ReminderInPastException
import com.jyhklam.voi2tx.data.TaskRepository
import com.jyhklam.voi2tx.stt.TranscriptionService
import com.jyhklam.voi2tx.data.TopicCycleException
import com.jyhklam.voi2tx.data.TopicNameTakenException
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.domain.TopicStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Runs knowledge changes and reports the result: a short message with Undo, or a readable
 * error. Every change the user makes can be undone straight away (R06).
 */
class KnowledgeOps(
    val repo: KnowledgeRepository,
    val tasks: TaskRepository,
    val transcription: TranscriptionService,
    val extraction: com.jyhklam.voi2tx.ai.ExtractionService,
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
    private val context: Context,
    /** Audio retention, for the keep switch on a recording. */
    val retention: com.jyhklam.voi2tx.maintenance.RetentionService? = null,
) {
    /** Runs background work tied to the screen, reporting failures like [run]. */
    fun launch(block: suspend () -> Unit) {
        scope.launch { runCatching { block() }.onFailure { snackbar.showSnackbar(describe(it), duration = SnackbarDuration.Long) } }
    }

    fun run(message: String? = null, onSuccess: () -> Unit = {}, block: suspend KnowledgeRepository.() -> Unit) {
        scope.launch {
            val before = repo.lastActivityId
            val result = runCatching { repo.block() }
            result.onSuccess {
                onSuccess()
                val activity = repo.lastActivityId
                if (message != null) {
                    val undoable = activity != null && activity != before
                    val choice = snackbar.showSnackbar(
                        message,
                        actionLabel = if (undoable) context.getString(R.string.undo) else null,
                        duration = SnackbarDuration.Short,
                    )
                    if (choice == SnackbarResult.ActionPerformed && activity != null && repo.undo(activity)) {
                        snackbar.showSnackbar(context.getString(R.string.undone), duration = SnackbarDuration.Short)
                    }
                }
            }
            result.onFailure { error -> snackbar.showSnackbar(describe(error), duration = SnackbarDuration.Long) }
        }
    }

    fun msg(res: Int): String = context.getString(res)

    fun describe(error: Throwable): String = when (error) {
        is TopicNameTakenException -> context.getString(R.string.error_topic_taken)
        is TopicCycleException -> context.getString(R.string.error_topic_cycle)
        is ReminderInPastException -> context.getString(R.string.error_past)
        else -> context.getString(R.string.error_generic, error.message ?: error.javaClass.simpleName)
    }
}

val LocalKnowledgeOps = staticCompositionLocalOf<KnowledgeOps> { error("KnowledgeOps not provided") }

/** Where a new capture should go: inside a topic, appended to an entry, or nowhere in particular. */
data class CaptureContext(val topicId: String? = null, val entryId: String? = null, val label: String? = null)

@Composable
fun typeLabel(type: EntryType): String = stringResource(
    when (type) {
        EntryType.NOTE -> R.string.type_note_label
        EntryType.IDEA -> R.string.type_idea
        EntryType.DECISION -> R.string.type_decision
        EntryType.QUESTION -> R.string.type_question
        EntryType.EVENT -> R.string.type_event
        EntryType.PROGRESS -> R.string.type_progress
        EntryType.TASK -> R.string.type_task
        EntryType.ACTION_ITEM -> R.string.type_action_item
        EntryType.FOLLOW_UP -> R.string.type_follow_up
        EntryType.REMINDER -> R.string.type_reminder
    },
)

@Composable
fun statusLabel(status: TopicStatus): String = stringResource(
    when (status) {
        TopicStatus.ACTIVE -> R.string.status_active
        TopicStatus.PAUSED -> R.string.status_paused
        TopicStatus.COMPLETED -> R.string.status_completed
        TopicStatus.ARCHIVED, TopicStatus.MERGED -> R.string.status_archived
    },
)

@Composable
fun TypeChips(selected: EntryType, onSelect: (EntryType) -> Unit, types: List<EntryType> = EntryType.manual) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        types.forEach { t -> FilterChip(selected = selected == t, onClick = { onSelect(t) }, label = { Text(typeLabel(t)) }) }
    }
}

/** A single line of text, e.g. a topic name or alias. */
@Composable
fun NameDialog(title: String, initial: String, hint: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= KnowledgeRepository.MAX_TITLE) text = it },
                placeholder = { Text(hint) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Pick a topic by searching. Shows the full path (Parent › Child) so similar names are clear,
 * and offers to create the topic when nothing matches.
 */
@Composable
fun TopicPickerDialog(
    topics: List<Topic>,
    title: String,
    exclude: Set<String> = emptySet(),
    allowTopLevel: Boolean = false,
    allowCreate: Boolean = true,
    onPick: (Topic?) -> Unit,
    onCreate: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val byId = remember(topics) { topics.associateBy { it.id } }
    fun path(t: Topic): String {
        val parts = mutableListOf(t.title)
        var cursor = t.parentId
        var guard = 0
        while (cursor != null && guard++ < 20) {
            val p = byId[cursor] ?: break
            parts.add(0, p.title)
            cursor = p.parentId
        }
        return parts.joinToString(" › ")
    }
    val candidates = topics
        .filter { it.id !in exclude && it.status != TopicStatus.MERGED }
        .map { it to path(it) }
        .filter { query.isBlank() || it.second.contains(query.trim(), ignoreCase = true) }
        .sortedBy { it.second.lowercase() }
    val exact = topics.any { it.title.equals(query.trim(), ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_topics)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    if (allowTopLevel) {
                        item { PickRow(stringResource(R.string.top_level)) { onPick(null) } }
                    }
                    if (allowCreate && query.isNotBlank() && !exact) {
                        item { PickRow(stringResource(R.string.create_topic_named, query.trim()), bold = true) { onCreate(query.trim()) } }
                    }
                    items(candidates, key = { it.first.id }) { (topic, label) -> PickRow(label) { onPick(topic) } }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PickRow(label: String, bold: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        color = if (bold) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(vertical = 12.dp),
    )
}

/** Typed entry composer with an entry type, used for new entries and for edits. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryComposerSheet(
    heading: String,
    initialType: EntryType = EntryType.NOTE,
    initialTitle: String = "",
    initialBody: String = "",
    types: List<EntryType> = EntryType.manual,
    showType: Boolean = true,
    showTitle: Boolean = true,
    onSave: (EntryType, String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var type by rememberSaveable { mutableStateOf(initialType) }
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var body by rememberSaveable { mutableStateOf(initialBody) }
    val focus = remember { FocusRequester() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        // Inside the sheet, so the text box exists before it is focused.
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Column(Modifier.fillMaxWidth().padding(16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Cancel and Save sit beside the heading: a long note never pushes them off the screen.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
                Button(onClick = { onSave(type, title, body) }, enabled = body.isNotBlank() || title.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.save))
                }
            }
            if (showType) TypeChips(type, { type = it }, types)
            if (showTitle) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= KnowledgeRepository.MAX_TITLE) title = it },
                    placeholder = { Text(stringResource(R.string.entry_title_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // A long note scrolls inside its box instead of growing past the screen.
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                placeholder = { Text(stringResource(R.string.type_hint)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp).focusRequester(focus),
            )
        }
    }
}

/** Mic and type buttons pinned to the bottom of a topic or entry: capture always stays in reach. */
@Composable
fun ContextCaptureBar(label: String, onRecord: () -> Unit, onType: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.material3.Surface(tonalElevation = 3.dp, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.in_context, label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.OutlinedButton(onClick = onType, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(painterResource(R.drawable.ic_keyboard), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.type_note))
            }
            Spacer(Modifier.width(8.dp))
            androidx.compose.material3.FilledIconButton(onClick = onRecord, modifier = Modifier.size(52.dp)) {
                Icon(painterResource(R.drawable.ic_mic), contentDescription = stringResource(R.string.record_in, label))
            }
        }
    }
}
