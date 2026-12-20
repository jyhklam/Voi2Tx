package com.jyhklam.voi2tx.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.search.IndexStatus
import com.jyhklam.voi2tx.search.MatchedBy
import com.jyhklam.voi2tx.search.SearchFilters
import com.jyhklam.voi2tx.search.SearchHit
import com.jyhklam.voi2tx.search.SearchIndex
import com.jyhklam.voi2tx.search.SearchKind
import com.jyhklam.voi2tx.search.SearchResults
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import com.jyhklam.voi2tx.ui.knowledge.CaptureContext
import com.jyhklam.voi2tx.ui.knowledge.TopicPickerDialog
import com.jyhklam.voi2tx.ui.knowledge.typeLabel
import kotlinx.coroutines.delay

private const val DAY = 24L * 60 * 60 * 1000

/** Search (UI spec §2, R10): words and meaning, filters, and capture straight into a result. */
@Composable
fun SearchScreen(
    index: SearchIndex,
    topics: List<Topic>,
    onBack: () -> Unit,
    onOpenEntry: (String) -> Unit,
    onOpenTopic: (String) -> Unit,
    onOpenInbox: () -> Unit,
    onOpenSearchSettings: () -> Unit,
    onRecord: (CaptureContext) -> Unit,
    onType: (CaptureContext) -> Unit,
    modifier: Modifier = Modifier,
    onOpenMeeting: (String) -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var query by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var days by rememberSaveable { mutableStateOf<Int?>(null) }
    var topicId by rememberSaveable { mutableStateOf<String?>(null) }
    var pickTopic by rememberSaveable { mutableStateOf(false) }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var searching by remember { mutableStateOf(false) }
    val indexStatus by remember { index.observeStatus() }.collectAsStateWithLifecycle(null)
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.requestFocus() }

    val filters = SearchFilters(
        type = type,
        topicId = topicId,
        sinceMillis = days?.let { System.currentTimeMillis() - it * DAY },
        taskStatus = status.takeIf { type == EntryType.TASK.name },
    )
    // Searches as the person types, after a short pause.
    LaunchedEffect(query, type, status, days, topicId) {
        if (query.isBlank()) {
            results = null
            return@LaunchedEffect
        }
        delay(250)
        searching = true
        results = runCatching { index.search(query, filters) }.getOrNull()
        searching = false
    }

    Column(modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.search_clear)) }
                    }
                },
                modifier = Modifier.weight(1f).padding(end = 8.dp).focusRequester(focus),
            )
        }
        Filters(
            type = type, onType = { type = it; if (it != EntryType.TASK.name) status = null },
            status = status, onStatus = { status = it },
            days = days, onDays = { days = it },
            topicTitle = topics.firstOrNull { it.id == topicId }?.title, onPickTopic = { pickTopic = true }, onClearTopic = { topicId = null },
        )
        indexStatus?.let { IndexLine(it, onOpenSearchSettings) }

        val r = results
        when {
            query.isBlank() -> Hint(stringResource(R.string.search_start))
            r == null -> if (searching) Hint(stringResource(R.string.search_searching)) else Hint("")
            r.hits.isEmpty() -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.search_none), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.search_none_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (type != null || days != null || topicId != null) {
                    TextButton(onClick = { type = null; status = null; days = null; topicId = null }) { Text(stringResource(R.string.search_clear_filters)) }
                }
            }
            else -> LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (r.broadened) item { Text(stringResource(R.string.search_broadened), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(r.hits, key = { it.docKey }) { hit ->
                    ResultCard(
                        hit = hit,
                        onOpen = {
                            when {
                                hit.kind == SearchKind.TOPIC -> onOpenTopic(hit.sourceId)
                                hit.isMeeting -> onOpenMeeting(hit.sourceId)
                                hit.entryId != null -> onOpenEntry(hit.entryId)
                                else -> onOpenInbox()
                            }
                        },
                        target = when {
                            hit.isMeeting -> null
                            hit.kind == SearchKind.TOPIC -> CaptureContext(topicId = hit.sourceId, label = hit.title)
                            hit.entryId != null -> CaptureContext(entryId = hit.entryId, label = hit.title.ifBlank { hit.snippet.take(40) })
                            else -> null
                        },
                        onRecord = onRecord,
                        onType = onType,
                    )
                }
            }
        }
    }

    if (pickTopic) {
        TopicPickerDialog(
            topics = topics,
            title = stringResource(R.string.search_filter_topic),
            allowCreate = false,
            onPick = { topicId = it?.id; pickTopic = false },
            onDismiss = { pickTopic = false },
        )
    }
}

@Composable
private fun Filters(
    type: String?, onType: (String?) -> Unit,
    status: String?, onStatus: (String?) -> Unit,
    days: Int?, onDays: (Int?) -> Unit,
    topicTitle: String?, onPickTopic: () -> Unit, onClearTopic: () -> Unit,
) {
    val types = listOf<Pair<String?, String>>(
        null to stringResource(R.string.search_type_all),
        EntryType.NOTE.name to typeLabel(EntryType.NOTE),
        EntryType.TASK.name to typeLabel(EntryType.TASK),
        EntryType.IDEA.name to typeLabel(EntryType.IDEA),
        EntryType.DECISION.name to typeLabel(EntryType.DECISION),
        EntryType.QUESTION.name to typeLabel(EntryType.QUESTION),
        EntryType.EVENT.name to typeLabel(EntryType.EVENT),
        "CAPTURE" to stringResource(R.string.search_type_capture),
        "TOPIC" to stringResource(R.string.search_type_topic),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            types.forEach { (value, label) -> FilterChip(selected = type == value, onClick = { onType(value) }, label = { Text(label) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (type == EntryType.TASK.name) {
                FilterChip(selected = status == "OPEN", onClick = { onStatus(if (status == "OPEN") null else "OPEN") }, label = { Text(stringResource(R.string.search_status_open)) })
                FilterChip(selected = status == "DONE", onClick = { onStatus(if (status == "DONE") null else "DONE") }, label = { Text(stringResource(R.string.search_status_done)) })
            }
            listOf(7 to R.string.search_days_7, 30 to R.string.search_days_30, 365 to R.string.search_days_365).forEach { (d, label) ->
                FilterChip(selected = days == d, onClick = { onDays(if (days == d) null else d) }, label = { Text(stringResource(label)) })
            }
            FilterChip(
                selected = topicTitle != null,
                onClick = { if (topicTitle != null) onClearTopic() else onPickTopic() },
                label = { Text(topicTitle?.let { stringResource(R.string.search_in_topic, it) } ?: stringResource(R.string.search_filter_topic)) },
            )
        }
    }
}

@Composable
private fun IndexLine(status: IndexStatus, onOpenSettings: () -> Unit) {
    val text = when {
        status.modelName == null -> stringResource(R.string.search_words_only)
        status.embedded < status.records -> stringResource(R.string.search_meaning_indexing, status.embedded, status.records)
        else -> stringResource(R.string.search_meaning_on)
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenSettings).padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
}

@Composable
private fun ResultCard(
    hit: SearchHit,
    onOpen: () -> Unit,
    target: CaptureContext?,
    onRecord: (CaptureContext) -> Unit,
    onType: (CaptureContext) -> Unit,
) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val kind = when (hit.typeName) {
                    "CAPTURE" -> stringResource(R.string.search_type_capture_one)
                    com.jyhklam.voi2tx.search.MEETING_TYPE -> stringResource(R.string.meeting_type_meeting)
                    "TOPIC" -> stringResource(R.string.search_type_topic_one)
                    else -> runCatching { EntryType.valueOf(hit.typeName) }.getOrNull()?.let { typeLabel(it) } ?: hit.typeName
                }
                val meta = buildList {
                    add(kind)
                    add(formatCapturedAt(hit.date))
                    hit.taskStatus?.let { add(if (it == "DONE") stringResource(R.string.search_status_done) else stringResource(R.string.search_status_open)) }
                    hit.taskDue?.let { add(stringResource(R.string.search_due, it)) }
                    if (hit.matchedBy == MatchedBy.MEANING) add(stringResource(R.string.search_related))
                }.joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (hit.title.isNotBlank()) {
                    Text(hit.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                }
                if (hit.snippet.isNotBlank() && hit.snippet != hit.title) {
                    Text(hit.snippet, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                if (hit.topicTitles.isNotBlank() && hit.kind != SearchKind.TOPIC) {
                    Text(hit.topicTitles, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (target != null) {
                val label = target.label.orEmpty()
                IconButton(onClick = { onType(target) }) {
                    Icon(painterResource(R.drawable.ic_keyboard), contentDescription = stringResource(R.string.type_in, label), modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { onRecord(target) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(painterResource(R.drawable.ic_mic), contentDescription = stringResource(R.string.record_in, label), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
