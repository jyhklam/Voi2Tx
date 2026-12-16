package com.jyhklam.voi2tx.ui.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.ai.AssistantMessage
import com.jyhklam.voi2tx.ai.AssistantService
import com.jyhklam.voi2tx.ai.ShownSource
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Assistant (UI spec §2): ask about your own notes; answers cite the records they came from and
 * each source opens the record. It only reads and never changes anything.
 */
@Composable
fun AssistantScreen(
    assistant: AssistantService,
    /** Where answers come from, already worded; null while AI is off. */
    answeredBy: String?,
    onOpenEntry: (String) -> Unit,
    onOpenTopic: (String) -> Unit,
    onOpenInbox: () -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var conversation by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (conversation == null) conversation = assistant.latestConversation() ?: UUID.randomUUID().toString()
    }
    val id = conversation
    val raw by remember(id) { if (id == null) flowOf(emptyList()) else assistant.observeConversation(id) }.collectAsStateWithLifecycle(emptyList())
    val messages = raw.map(AssistantService::toMessage)
    var question by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf<AtomicBoolean?>(null) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(messages.size, busy) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.size - 1 + if (busy) 1 else 0) }

    fun send() {
        val q = question.trim()
        val c = id ?: return
        if (q.isEmpty() || busy) return
        question = ""
        val flag = AtomicBoolean(false)
        cancel = flag
        busy = true
        scope.launch {
            runCatching { assistant.ask(c, q) { flag.get() } }
            busy = false
            cancel = null
        }
    }

    Column(modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tab_assistant), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { showHistory = true }) { Icon(painterResource(R.drawable.ic_history), contentDescription = stringResource(R.string.assistant_history)) }
            IconButton(onClick = { if (!busy) conversation = UUID.randomUUID().toString() }) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.assistant_new))
            }
        }
        Text(
            answeredBy ?: stringResource(R.string.assistant_ai_off),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenAiSettings).padding(horizontal = 20.dp, vertical = 4.dp),
        )
        Box(Modifier.weight(1f)) {
            if (messages.isEmpty() && !busy) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.assistant_empty_title), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.assistant_empty_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LazyColumn(state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(messages, key = { it.id }) { m ->
                    if (m.fromPerson) Question(m) else Reply(m, onOpenEntry, onOpenTopic, onOpenInbox)
                }
                if (busy) {
                    item {
                        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.assistant_thinking), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            TextButton(onClick = { cancel?.set(true) }) { Text(stringResource(R.string.assistant_stop)) }
                        }
                    }
                }
            }
        }
        Surface(tonalElevation = 3.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = question,
                    onValueChange = { if (it.length <= 1000) question = it },
                    placeholder = { Text(stringResource(R.string.assistant_hint)) },
                    maxLines = 4,
                    modifier = Modifier.weight(1f),
                )
                FilledIconButton(onClick = ::send, enabled = question.isNotBlank() && !busy, modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp)) {
                    Icon(painterResource(R.drawable.ic_send), contentDescription = stringResource(R.string.assistant_send))
                }
            }
        }
    }

    if (showHistory) {
        val conversations by remember { assistant.observeConversations() }.collectAsStateWithLifecycle(emptyList())
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text(stringResource(R.string.assistant_history)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (conversations.isEmpty()) item { Text(stringResource(R.string.assistant_history_empty)) }
                    items(conversations, key = { it.conversationId }) { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                Modifier.weight(1f).clickable { conversation = c.conversationId; showHistory = false }.padding(vertical = 10.dp),
                            ) {
                                Text(c.firstQuestion, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = if (c.conversationId == id) FontWeight.SemiBold else FontWeight.Normal)
                                Text(formatCapturedAt(c.startedAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    assistant.deleteConversation(c.conversationId)
                                    if (c.conversationId == id) conversation = UUID.randomUUID().toString()
                                }
                            }) {
                                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.assistant_delete_conversation))
                            }
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHistory = false }) { Text(stringResource(R.string.done)) } },
        )
    }
}

@Composable
private fun Question(m: AssistantMessage) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.widthIn(max = 320.dp)) {
            Text(m.text, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun Reply(m: AssistantMessage, onOpenEntry: (String) -> Unit, onOpenTopic: (String) -> Unit, onOpenInbox: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (m.status) {
                AssistantService.STATUS_ANSWERED -> Text(m.text)
                AssistantService.STATUS_NO_EVIDENCE -> {
                    Text(stringResource(R.string.assistant_no_evidence), fontWeight = FontWeight.SemiBold)
                    if (m.text.isNotBlank()) Text(m.text)
                }
                AssistantService.STATUS_AI_OFF -> Text(
                    stringResource(if (m.sources.isEmpty()) R.string.assistant_off_none else R.string.assistant_off_matches),
                )
                else -> Text(stringResource(R.string.assistant_failed, m.text), color = MaterialTheme.colorScheme.error)
            }
            if (m.withheld > 0) {
                Text(
                    pluralStringResource(R.plurals.assistant_withheld_plural, m.withheld, m.withheld),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val cited = m.sources.filter { it.cited }
            val other = m.sources.filterNot { it.cited }
            if (cited.isNotEmpty()) SourceList(stringResource(R.string.assistant_sources_used), cited, onOpenEntry, onOpenTopic, onOpenInbox)
            if (other.isNotEmpty()) {
                SourceList(
                    stringResource(if (cited.isEmpty() && m.status != AssistantService.STATUS_ANSWERED) R.string.assistant_sources_matching else R.string.assistant_sources_other),
                    other, onOpenEntry, onOpenTopic, onOpenInbox,
                )
            }
            m.providerRef?.let {
                Text(stringResource(R.string.assistant_by, it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SourceList(title: String, sources: List<ShownSource>, onOpenEntry: (String) -> Unit, onOpenTopic: (String) -> Unit, onOpenInbox: () -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    sources.forEach { s ->
        Column(
            Modifier.fillMaxWidth()
                .clickable {
                    when {
                        s.topicId != null -> onOpenTopic(s.topicId)
                        s.entryId != null -> onOpenEntry(s.entryId)
                        else -> onOpenInbox()
                    }
                }
                .heightIn(min = 48.dp)
                .padding(vertical = 4.dp),
        ) {
            Text(listOfNotNull(s.handle?.let { "[$it]" }, s.label).joinToString(" "), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.excerpt, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
