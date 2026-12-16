package com.jyhklam.voi2tx.ui.knowledge

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.domain.TopicStatus

private enum class TopicFilter(val label: Int, val statuses: Set<TopicStatus>) {
    ACTIVE(R.string.filter_active, setOf(TopicStatus.ACTIVE, TopicStatus.PAUSED)),
    DONE(R.string.filter_done, setOf(TopicStatus.COMPLETED)),
    ARCHIVED(R.string.filter_archived, setOf(TopicStatus.ARCHIVED)),
}

/**
 * Topic hierarchy with expand/collapse and a mic and type button on every row, so capturing into
 * a topic never needs deep navigation (UI/UX §2).
 */
@Composable
fun TopicsScreen(
    topics: List<Topic>,
    onOpenTopic: (String) -> Unit,
    onRecord: (CaptureContext) -> Unit,
    onType: (CaptureContext) -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ops = LocalKnowledgeOps.current
    var filter by rememberSaveable { mutableStateOf(TopicFilter.ACTIVE) }
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var creating by rememberSaveable { mutableStateOf(false) }

    // A topic shows under the current filter if it matches, or if one of its descendants does.
    val children = topics.groupBy { it.parentId }
    fun visible(t: Topic): Boolean = t.status in filter.statuses || children[t.id].orEmpty().any { visible(it) }
    val rows = buildList {
        fun walk(parentId: String?, depth: Int) {
            children[parentId].orEmpty().filter { visible(it) }.forEach { t ->
                add(t to depth)
                if (t.id in expanded) walk(t.id, depth + 1)
            }
        }
        walk(null, 0)
        // Topics whose parent is no longer listed (e.g. parent archived under another filter) still show.
        val ids = topics.map { it.id }.toSet()
        topics.filter { it.parentId != null && it.parentId !in ids && visible(it) }.forEach { add(it to 0) }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.topics), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onOpenHistory) { Icon(painterResource(R.drawable.ic_history), contentDescription = stringResource(R.string.history)) }
            TextButton(onClick = { creating = true }) { Text(stringResource(R.string.new_topic)) }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TopicFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(stringResource(f.label)) }) }
        }
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(if (topics.isEmpty()) R.string.no_topics else R.string.no_topics_here),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                items(rows, key = { it.first.id }) { (topic, depth) ->
                    TopicRow(
                        topic = topic,
                        depth = depth,
                        expanded = topic.id in expanded,
                        onToggle = { expanded = if (topic.id in expanded) expanded - topic.id else expanded + topic.id },
                        onOpen = { onOpenTopic(topic.id) },
                        onRecord = { onRecord(CaptureContext(topicId = topic.id, label = topic.title)) },
                        onType = { onType(CaptureContext(topicId = topic.id, label = topic.title)) },
                    )
                    HorizontalDivider(Modifier.padding(start = (20 + depth * 20).dp), color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }

    if (creating) {
        NameDialog(
            title = stringResource(R.string.new_topic),
            initial = "",
            hint = stringResource(R.string.topic_name_hint),
            confirm = stringResource(R.string.create),
            onConfirm = { name -> ops.run(onSuccess = { creating = false }) { createTopic(name) } },
            onDismiss = { creating = false },
        )
    }
}

@Composable
fun TopicRow(
    topic: Topic,
    depth: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onRecord: () -> Unit,
    onType: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 60.dp).padding(start = (8 + depth * 20).dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (topic.childCount > 0) {
            IconButton(onClick = onToggle) {
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp).rotate(if (expanded) 90f else 0f),
                )
            }
        } else {
            Spacer(Modifier.width(48.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(topic.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = buildList {
                add(pluralStringResource(R.plurals.entries_count, topic.entryCount, topic.entryCount))
                if (topic.status != TopicStatus.ACTIVE) add(statusLabel(topic.status))
            }
            Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onType) {
            Icon(painterResource(R.drawable.ic_keyboard), contentDescription = stringResource(R.string.type_in, topic.title), modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = onRecord) {
            Icon(
                painterResource(R.drawable.ic_mic),
                contentDescription = stringResource(R.string.record_in, topic.title),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
