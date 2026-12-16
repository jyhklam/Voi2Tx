package com.jyhklam.voi2tx.ui.tasks

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.TaskStatus
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.ui.knowledge.LocalKnowledgeOps
import com.jyhklam.voi2tx.ui.knowledge.NameDialog
import java.time.LocalDate
import java.time.LocalTime

/** Task details on an entry page: status, due date, repeat, reminders and subtasks. */
@Composable
fun TaskPanel(taskId: String, allTopics: List<Topic>, onOpenTask: (String) -> Unit) {
    val ops = LocalKnowledgeOps.current
    val askNotifications = rememberNotificationAsk()
    val task by remember(taskId) { ops.tasks.observeTask(taskId) }.collectAsStateWithLifecycle(null)
    val reminders by remember(taskId) { ops.tasks.observeReminders(taskId) }.collectAsStateWithLifecycle(emptyList())
    val subtasks by remember(taskId) { ops.tasks.observeSubtasks(taskId) }.collectAsStateWithLifecycle(emptyList())
    var editing by rememberSaveable { mutableStateOf(false) }
    var addingSubtask by rememberSaveable { mutableStateOf(false) }
    var reminderMenu by remember { mutableStateOf(false) }
    var pickingReminder by rememberSaveable { mutableStateOf(false) }
    val t = task ?: return
    val today = LocalDate.now()

    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (t.status == TaskStatus.OPEN) {
                Button(onClick = { ops.run(ops.msg(R.string.task_done)) { ops.tasks.completeTask(t.id) } }) { Text(stringResource(R.string.complete)) }
            } else {
                OutlinedButton(onClick = { ops.run(ops.msg(R.string.done_msg)) { ops.tasks.reopenTask(t.id) } }) { Text(stringResource(R.string.reopen)) }
            }
            OutlinedButton(onClick = { editing = true }) { Text(stringResource(R.string.edit_task)) }
        }
        val facts = buildList {
            add(stringResource(R.string.due) + ": " + (t.due?.let { formatDue(it) } ?: stringResource(R.string.no_due_date)))
            if (t.recurrence != null) add(repeatLabel(t.recurrence))
            if (t.priority > 0) add(stringResource(R.string.priority) + ": " + priorityLabel(t.priority))
        }
        Text(
            facts.joinToString(" · "),
            color = if (t.status == TaskStatus.OPEN && isOverdue(t, today)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Heading(stringResource(R.string.reminders))
        reminders.forEach { r -> ReminderRow(r, onCancel = { ops.run(ops.msg(R.string.done_msg)) { ops.tasks.cancelReminder(r.id) } }) }
        if (t.status == TaskStatus.OPEN) {
            Row {
                AssistChip(onClick = { reminderMenu = true }, label = { Text(stringResource(R.string.add_reminder)) })
                DropdownMenu(expanded = reminderMenu, onDismissRequest = { reminderMenu = false }) {
                    val timed = t.due?.time?.let { t.due.date.atTime(it) }
                    fun add(at: java.time.LocalDateTime) {
                        reminderMenu = false
                        askNotifications(); ops.run(ops.msg(R.string.done_msg)) { ops.tasks.addReminder(t.id, "", at, t.recurrence) }
                    }
                    if (timed != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.remind_at_due)) }, onClick = { add(timed) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.remind_hour_before)) }, onClick = { add(timed.minusHours(1)) })
                    }
                    t.due?.let { due ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.remind_day_before)) }, onClick = { add(due.date.minusDays(1).atTime(9, 0)) })
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.remind_custom)) }, onClick = { reminderMenu = false; pickingReminder = true })
                }
            }
        }

        Heading(stringResource(R.string.subtasks))
        subtasks.forEach { s ->
            TaskRow(
                task = s,
                today = today,
                onToggle = {
                    if (s.status == TaskStatus.OPEN) ops.run { ops.tasks.completeTask(s.id) } else ops.run { ops.tasks.reopenTask(s.id) }
                },
                onOpen = { onOpenTask(s.id) },
                onRecord = null,
            )
        }
        AssistChip(onClick = { addingSubtask = true }, label = { Text(stringResource(R.string.add_subtask)) })
    }

    if (editing) {
        TaskEditorSheet(
            heading = stringResource(R.string.edit_task),
            allTopics = allTopics,
            initial = TaskDraft(t.title, t.notes, t.priority, t.due, t.recurrence, emptyList(), t.topicIds),
            editing = true,
            onSave = { d ->
                editing = false
                ops.run(ops.msg(R.string.done_msg)) { ops.tasks.updateTask(t.id, d.title, d.notes, d.priority, d.due, d.repeat) }
            },
            onDismiss = { editing = false },
        )
    }
    if (addingSubtask) {
        NameDialog(
            title = stringResource(R.string.add_subtask), initial = "", hint = stringResource(R.string.task_title_hint), confirm = stringResource(R.string.save),
            onConfirm = { name -> addingSubtask = false; ops.run { ops.tasks.createTask(name, topicIds = t.topicIds, parentTaskId = t.id) } },
            onDismiss = { addingSubtask = false },
        )
    }
    if (pickingReminder) {
        DateTimeDialog(
            initial = t.due?.date?.atTime(t.due.time ?: LocalTime.of(9, 0)),
            onPick = { at -> pickingReminder = false; askNotifications(); ops.run(ops.msg(R.string.done_msg)) { ops.tasks.addReminder(t.id, "", at, null) } },
            onDismiss = { pickingReminder = false },
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}
