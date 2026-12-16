package com.jyhklam.voi2tx.ui.tasks

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Due
import com.jyhklam.voi2tx.domain.RecurrenceRule
import com.jyhklam.voi2tx.domain.Topic
import com.jyhklam.voi2tx.ui.knowledge.TopicPickerDialog
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Repeat choices offered by the UI. Each maps to a [RecurrenceRule]. */
enum class RepeatChoice(val label: Int, val rule: RecurrenceRule?) {
    NONE(R.string.repeat_none, null),
    DAILY(R.string.repeat_daily, RecurrenceRule(RecurrenceRule.Frequency.DAILY)),
    WEEKDAYS(R.string.repeat_weekdays, RecurrenceRule(RecurrenceRule.Frequency.WEEKLY, byDays = RecurrenceRule.WEEKDAYS)),
    WEEKLY(R.string.repeat_weekly, RecurrenceRule(RecurrenceRule.Frequency.WEEKLY)),
    MONTHLY(R.string.repeat_monthly, RecurrenceRule(RecurrenceRule.Frequency.MONTHLY)),
    YEARLY(R.string.repeat_yearly, RecurrenceRule(RecurrenceRule.Frequency.YEARLY)),
    ;

    companion object {
        fun of(rule: RecurrenceRule?): RepeatChoice = entries.firstOrNull { it.rule == rule } ?: if (rule == null) NONE else WEEKLY
    }
}

@Composable
fun repeatLabel(rule: RecurrenceRule?): String {
    val choice = RepeatChoice.entries.firstOrNull { it.rule == rule }
    return if (choice != null) stringResource(choice.label) else stringResource(R.string.repeat_custom)
}

fun formatTime(time: LocalTime): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()).format(time)

@Composable
fun formatDate(date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
    today -> stringResource(R.string.today)
    today.plusDays(1) -> stringResource(R.string.tomorrow)
    else -> DateTimeFormatter.ofPattern(if (date.year == today.year) "EEE d MMM" else "d MMM yyyy", Locale.getDefault()).format(date)
}

@Composable
fun formatDue(due: Due): String = formatDate(due.date) + (due.time?.let { " " + formatTime(it) } ?: "")

@Composable
fun formatDateTime(at: LocalDateTime): String = formatDate(at.toLocalDate()) + " " + formatTime(at.toLocalTime())

@Composable
fun priorityLabel(p: Int): String = stringResource(
    when (p) {
        1 -> R.string.priority_low
        2 -> R.string.priority_medium
        3 -> R.string.priority_high
        else -> R.string.priority_none
    },
)

/** Material date picker. Returns a local date (the picker works in UTC midnight millis). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(initial: LocalDate?, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = (initial ?: LocalDate.now()).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) { DatePicker(state = state) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(initial: LocalTime?, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val start = initial ?: LocalTime.of(9, 0)
    val state = rememberTimePickerState(start.hour, start.minute, android.text.format.DateFormat.is24HourFormat(context))
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Picks a date then a time, for a reminder. */
@Composable
fun DateTimeDialog(initial: LocalDateTime?, onPick: (LocalDateTime) -> Unit, onDismiss: () -> Unit) {
    var date by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val d = date
    if (d == null) {
        DateDialog(initial?.toLocalDate(), onPick = { date = it }, onDismiss = onDismiss)
    } else {
        TimeDialog(initial?.toLocalTime(), onPick = { onPick(d.atTime(it)) }, onDismiss = onDismiss)
    }
}

data class TaskDraft(
    val title: String,
    val notes: String,
    val priority: Int,
    val due: Due?,
    val repeat: RecurrenceRule?,
    val reminders: List<LocalDateTime>,
    val topicIds: List<String>,
)

/**
 * New or edited task. Reminders and topics are chosen here for new tasks; for an existing task
 * they are managed on its page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditorSheet(
    heading: String,
    allTopics: List<Topic>,
    initial: TaskDraft? = null,
    presetTopicIds: List<String> = emptyList(),
    editing: Boolean = false,
    onSave: (TaskDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by rememberSaveable { mutableStateOf(initial?.title.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(initial?.notes.orEmpty()) }
    var priority by rememberSaveable { mutableStateOf(initial?.priority ?: 0) }
    var dueDate by rememberSaveable { mutableStateOf(initial?.due?.date?.toString()) }
    var dueTime by rememberSaveable { mutableStateOf(initial?.due?.time?.toString()) }
    var repeat by rememberSaveable { mutableStateOf(RepeatChoice.of(initial?.repeat)) }
    var reminders by rememberSaveable { mutableStateOf(initial?.reminders.orEmpty().map { it.toString() }) }
    var topics by rememberSaveable { mutableStateOf(initial?.topicIds ?: presetTopicIds) }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var reminderMenu by remember { mutableStateOf(false) }
    var repeatMenu by remember { mutableStateOf(false) }

    val due = dueDate?.let { Due(LocalDate.parse(it), dueTime?.let(LocalTime::parse)) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = title, onValueChange = { if (it.length <= 120) title = it },
                placeholder = { Text(stringResource(R.string.task_title_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = notes, onValueChange = { notes = it },
                placeholder = { Text(stringResource(R.string.notes_hint)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
            )
            Label(stringResource(R.string.priority))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (0..3).forEach { p -> FilterChip(selected = priority == p, onClick = { priority = p }, label = { Text(priorityLabel(p)) }) }
            }
            Label(stringResource(R.string.due))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { picker = "date" }, label = { Text(dueDate?.let { formatDate(LocalDate.parse(it)) } ?: stringResource(R.string.no_due_date)) })
                if (dueDate != null) {
                    AssistChip(onClick = { picker = "time" }, label = { Text(dueTime?.let { formatTime(LocalTime.parse(it)) } ?: stringResource(R.string.add_time)) })
                    if (dueTime != null) AssistChip(onClick = { dueTime = null }, label = { Text(stringResource(R.string.all_day)) })
                    AssistChip(onClick = { dueDate = null; dueTime = null; repeat = RepeatChoice.NONE }, label = { Text(stringResource(R.string.no_due_date)) })
                }
            }
            if (dueDate != null) {
                Label(stringResource(R.string.repeat))
                Row {
                    AssistChip(onClick = { repeatMenu = true }, label = { Text(stringResource(repeat.label)) })
                    DropdownMenu(expanded = repeatMenu, onDismissRequest = { repeatMenu = false }) {
                        RepeatChoice.entries.forEach { c ->
                            DropdownMenuItem(text = { Text(stringResource(c.label)) }, onClick = { repeat = c; repeatMenu = false })
                        }
                    }
                }
            }
            if (!editing) {
                Label(stringResource(R.string.reminders))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    reminders.forEach { r ->
                        InputChip(
                            selected = false, onClick = { reminders = reminders - r }, label = { Text(formatDateTime(LocalDateTime.parse(r))) },
                            trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.delete)) },
                        )
                    }
                    Row {
                        AssistChip(onClick = { reminderMenu = true }, label = { Text(stringResource(R.string.add_reminder)) })
                        DropdownMenu(expanded = reminderMenu, onDismissRequest = { reminderMenu = false }) {
                            val timed = due?.time?.let { due.date.atTime(it) }
                            if (timed != null) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.remind_at_due)) }, onClick = { reminders = (reminders + timed.toString()).distinct(); reminderMenu = false })
                                DropdownMenuItem(text = { Text(stringResource(R.string.remind_hour_before)) }, onClick = { reminders = (reminders + timed.minusHours(1).toString()).distinct(); reminderMenu = false })
                            }
                            if (due != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.remind_day_before)) },
                                    onClick = { reminders = (reminders + due.date.minusDays(1).atTime(9, 0).toString()).distinct(); reminderMenu = false },
                                )
                            }
                            DropdownMenuItem(text = { Text(stringResource(R.string.remind_custom)) }, onClick = { reminderMenu = false; picker = "reminder" })
                        }
                    }
                }
                Label(stringResource(R.string.choose_topics))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    topics.forEach { id ->
                        val t = allTopics.firstOrNull { it.id == id } ?: return@forEach
                        InputChip(
                            selected = true, onClick = { topics = topics - id }, label = { Text(t.title) },
                            trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.delete)) },
                        )
                    }
                    AssistChip(onClick = { picker = "topic" }, label = { Text(stringResource(R.string.add_topic_choice)) })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(
                    onClick = {
                        onSave(TaskDraft(title, notes, priority, due, if (due != null) repeat.rule else null, reminders.map(LocalDateTime::parse), topics))
                    },
                    enabled = title.isNotBlank(),
                ) { Text(stringResource(R.string.save)) }
            }
        }
    }

    when (picker) {
        "date" -> DateDialog(dueDate?.let(LocalDate::parse), onPick = { dueDate = it.toString(); picker = null }, onDismiss = { picker = null })
        "time" -> TimeDialog(dueTime?.let(LocalTime::parse), onPick = { dueTime = it.toString(); picker = null }, onDismiss = { picker = null })
        "reminder" -> DateTimeDialog(due?.date?.atTime(due.time ?: LocalTime.of(9, 0)), onPick = { reminders = (reminders + it.toString()).distinct(); picker = null }, onDismiss = { picker = null })
        "topic" -> TopicPickerDialog(
            topics = allTopics, title = stringResource(R.string.choose_topic), exclude = topics.toSet(), allowCreate = false,
            onPick = { t -> picker = null; if (t != null) topics = topics + t.id }, onDismiss = { picker = null },
        )
    }
}

/** Standalone reminder: text, date and time, optional repeat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderSheet(onSave: (String, LocalDateTime, RecurrenceRule?) -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var label by rememberSaveable { mutableStateOf("") }
    var at by rememberSaveable { mutableStateOf<String?>(null) }
    var repeat by rememberSaveable { mutableStateOf(RepeatChoice.NONE) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var repeatMenu by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.new_reminder), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = label, onValueChange = { if (it.length <= 120) label = it },
                placeholder = { Text(stringResource(R.string.reminder_label_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { picking = true }, label = { Text(at?.let { formatDateTime(LocalDateTime.parse(it)) } ?: stringResource(R.string.remind_custom)) })
                Row {
                    AssistChip(onClick = { repeatMenu = true }, label = { Text(stringResource(repeat.label)) })
                    DropdownMenu(expanded = repeatMenu, onDismissRequest = { repeatMenu = false }) {
                        RepeatChoice.entries.forEach { c -> DropdownMenuItem(text = { Text(stringResource(c.label)) }, onClick = { repeat = c; repeatMenu = false }) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(onClick = { onSave(label, LocalDateTime.parse(at!!), repeat.rule) }, enabled = label.isNotBlank() && at != null) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }
    if (picking) DateTimeDialog(null, onPick = { at = it.toString(); picking = false }, onDismiss = { picking = false })
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Returns an action that asks for the notification permission (Android 13+) if it is missing.
 * Called when a reminder is saved, which is the moment the permission is needed.
 */
@androidx.compose.runtime.Composable
fun rememberNotificationAsk(): () -> Unit {
    val context = androidx.compose.ui.platform.LocalContext.current
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    return {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
