package com.jyhklam.voi2tx.ui.tasks

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Reminder
import com.jyhklam.voi2tx.domain.ReminderState
import com.jyhklam.voi2tx.domain.TaskItem
import com.jyhklam.voi2tx.domain.TaskStatus
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.reminders.AlarmReminderScheduler
import com.jyhklam.voi2tx.reminders.ReminderNotifications
import com.jyhklam.voi2tx.ui.knowledge.CaptureContext
import com.jyhklam.voi2tx.ui.knowledge.LocalKnowledgeOps
import com.jyhklam.voi2tx.ui.theme.Voi2TxColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private enum class TaskView(val label: Int) { PLANNED(R.string.view_planned), BY_TOPIC(R.string.view_by_topic), COMPLETED(R.string.view_completed) }

/** Today/overdue, upcoming, unscheduled, by topic and completed (UI/UX §2, R09). */
@Composable
fun TasksScreen(
    tasks: List<TaskItem>,
    standalone: List<Reminder>,
    allTopics: List<Topic>,
    scheduler: AlarmReminderScheduler,
    onOpenTask: (String) -> Unit,
    onRecord: (CaptureContext) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ops = LocalKnowledgeOps.current
    val context = LocalContext.current
    val askNotifications = rememberNotificationAsk()
    var view by rememberSaveable { mutableStateOf(TaskView.PLANNED) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var creatingReminder by rememberSaveable { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    val notificationsOn = remember(tick) { ReminderNotifications.canPost(context) }
    val exactOn = remember(tick) { scheduler.canScheduleExact() }

    val today = LocalDate.now()
    val topLevel = tasks.filter { it.parentTaskId == null }
    val open = topLevel.filter { it.status == TaskStatus.OPEN }
    val sections: List<Pair<String, List<TaskItem>>> = when (view) {
        TaskView.PLANNED -> listOf(
            stringResource(R.string.section_overdue) to open.filter { t -> t.due != null && isOverdue(t, today) },
            stringResource(R.string.section_today) to open.filter { t -> t.due?.date == today && !isOverdue(t, today) },
            stringResource(R.string.section_upcoming) to open.filter { t -> t.due != null && t.due.date.isAfter(today) },
            stringResource(R.string.section_unscheduled) to open.filter { it.due == null },
        )
        TaskView.BY_TOPIC -> {
            val noTopic = stringResource(R.string.no_topic)
            open.flatMap { t -> (t.topicTitles.ifEmpty { listOf(noTopic) }).map { it to t } }
                .groupBy({ it.first }, { it.second }).toSortedMap(String.CASE_INSENSITIVE_ORDER).toList()
        }
        TaskView.COMPLETED -> listOf(
            stringResource(R.string.section_completed) to topLevel.filter { it.status == TaskStatus.DONE }.sortedByDescending { it.completedAt },
        )
    }.filter { it.second.isNotEmpty() }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tasks), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { creatingReminder = true }) { Text(stringResource(R.string.new_reminder)) }
            TextButton(onClick = { creating = true }) { Text(stringResource(R.string.new_task)) }
        }
        if (!notificationsOn) {
            Warning(stringResource(R.string.notifications_off)) {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        } else if (!exactOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Warning(stringResource(R.string.exact_alarms_off)) {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TaskView.entries.forEach { v -> FilterChip(selected = view == v, onClick = { view = v }, label = { Text(stringResource(v.label)) }) }
        }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 8.dp, bottom = 16.dp)) {
            if (sections.isEmpty() && (view != TaskView.PLANNED || standalone.isEmpty())) {
                item { Text(stringResource(R.string.no_tasks), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp)) }
            }
            sections.forEach { (title, list) ->
                item(key = "h-$title") { SectionHeader(title) }
                items(list, key = { "$title-${it.id}" }) { task ->
                    TaskRow(
                        task = task,
                        today = today,
                        onToggle = {
                            if (task.status == TaskStatus.OPEN) ops.run(ops.msg(R.string.task_done)) { ops.tasks.completeTask(task.id) }
                            else ops.run(ops.msg(R.string.done_msg)) { ops.tasks.reopenTask(task.id) }
                        },
                        onOpen = { onOpenTask(task.id) },
                        onRecord = { onRecord(CaptureContext(entryId = task.id, label = task.title)) },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
            if (view == TaskView.PLANNED && standalone.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.standalone_reminders)) }
                items(standalone, key = { "r-" + it.id }) { r ->
                    ReminderRow(r, onCancel = { ops.run(ops.msg(R.string.done_msg)) { ops.tasks.cancelReminder(r.id) } })
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }

    if (creating) {
        TaskEditorSheet(
            heading = stringResource(R.string.new_task),
            allTopics = allTopics,
            onSave = { d ->
                if (d.reminders.isNotEmpty()) askNotifications()
                ops.run(ops.msg(R.string.done_msg), onSuccess = { creating = false }) {
                    ops.tasks.createTask(d.title, d.notes, d.topicIds, d.priority, d.due, d.repeat, d.reminders)
                }
            },
            onDismiss = { creating = false },
        )
    }
    if (creatingReminder) {
        ReminderSheet(
            onSave = { label, at, rule ->
                askNotifications()
                ops.run(ops.msg(R.string.done_msg), onSuccess = { creatingReminder = false }) { ops.tasks.addReminder(null, label, at, rule) }
            },
            onDismiss = { creatingReminder = false },
        )
    }
}

fun isOverdue(task: TaskItem, today: LocalDate, now: Long = System.currentTimeMillis()): Boolean {
    val due = task.due ?: return false
    return if (due.time == null) due.date.isBefore(today) else (task.dueAt ?: Long.MAX_VALUE) < now
}

@Composable
private fun Warning(text: String, onFix: () -> Unit) {
    Surface(color = Voi2TxColors.WarnSoft, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodySmall, color = Voi2TxColors.Warn, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            TextButton(onClick = onFix) { Text(stringResource(R.string.fix)) }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
fun TaskRow(task: TaskItem, today: LocalDate, onToggle: () -> Unit, onOpen: () -> Unit, onRecord: (() -> Unit)?) {
    val done = task.status == TaskStatus.DONE
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = done, onCheckedChange = { onToggle() })
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                task.title.ifBlank { task.notes },
                style = MaterialTheme.typography.bodyLarge,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                task.forName?.let { add(stringResource(R.string.task_for, it)) }
                task.due?.let { add(formatDue(it)) }
                if (task.recurrence != null) add(repeatLabel(task.recurrence))
                if (task.subtaskCount > 0) add(stringResource(R.string.subtasks_progress, task.subtasksDone, task.subtaskCount))
                if (task.priority > 0) add(priorityLabel(task.priority))
                addAll(task.topicTitles)
            }
            if (meta.isNotEmpty()) {
                Text(
                    meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (!done && isOverdue(task, today)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onRecord != null && !done) {
            IconButton(onClick = onRecord) {
                Icon(painterResource(R.drawable.ic_mic), contentDescription = stringResource(R.string.record_in, task.title), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun ReminderRow(r: Reminder, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_history), contentDescription = null, modifier = Modifier.padding(horizontal = 12.dp).size(20.dp))
        Column(Modifier.weight(1f)) {
            if (r.label.isNotBlank()) Text(r.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(r.scheduledAt), ZoneId.systemDefault())
            val meta = buildList {
                add(formatDateTime(at))
                if (r.recurrence != null) add(repeatLabel(r.recurrence))
                when (r.state) {
                    ReminderState.MISSED -> add(stringResource(R.string.reminder_missed))
                    ReminderState.SNOOZED -> add(stringResource(R.string.reminder_snoozed))
                    else -> Unit
                }
            }
            Text(
                meta.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (r.state == ReminderState.MISSED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onCancel) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.delete)) }
    }
}
