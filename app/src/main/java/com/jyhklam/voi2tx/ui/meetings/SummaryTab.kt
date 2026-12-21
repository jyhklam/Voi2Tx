@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.jyhklam.voi2tx.ui.meetings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.ai.SummaryRun
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import com.jyhklam.voi2tx.domain.SummaryLanguage
import com.jyhklam.voi2tx.domain.sections
import com.jyhklam.voi2tx.slides.SavedSlides

/** Everything the Summary tab shows. */
data class SummaryUi(
    val summary: MeetingSummary? = null,
    /** The latest summary job's state, if any. */
    val job: JobState? = null,
    /** The part being written right now, when it is this meeting's. */
    val run: SummaryRun? = null,
    val language: SummaryLanguage = SummaryLanguage.AS_SPOKEN,
    val edited: Boolean = false,
    /** The transcript was corrected after this summary was written. */
    val transcriptChanged: Boolean = false,
    /** Indexes of to-dos whose task still exists. */
    val inTasks: Set<Int> = emptySet(),
    /** The last slides file, while it can still be opened. */
    val slides: SavedSlides? = null,
    /** No on-phone model can write a summary (AI off, none installed, or it can't run here). */
    val needsModel: Boolean = false,
    val making: Boolean = false,
    /** Slides just made, until the person has seen the "Slides saved" message. */
    val justMade: SavedSlides? = null,
)

/** What the person did on the Summary tab. */
sealed interface SummaryAction {
    data object Write : SummaryAction
    data object WriteAgain : SummaryAction
    data class SetLanguage(val language: SummaryLanguage) : SummaryAction
    data class Edit(val summary: MeetingSummary) : SummaryAction
    data class AddTodo(val index: Int) : SummaryAction
    data object AddAllTodos : SummaryAction
    data object MakeSlides : SummaryAction
    data object Share : SummaryAction
    data object Open : SummaryAction
    data object OpenAiSettings : SummaryAction
    data object TryAgain : SummaryAction
    data object SlidesSeen : SummaryAction
}

@Composable
fun sectionTitle(kind: SectionKind): String = stringResource(
    when (kind) {
        SectionKind.KEY_POINTS -> R.string.summary_key_points
        SectionKind.DECISIONS -> R.string.summary_decisions
        SectionKind.TODOS -> R.string.summary_todos
        SectionKind.OPEN_QUESTIONS -> R.string.summary_open_questions
        SectionKind.KEY_IDEAS -> R.string.summary_key_ideas
        SectionKind.DEFINITIONS -> R.string.summary_definitions
        SectionKind.REVISION_QUESTIONS -> R.string.summary_revision_questions
    },
)

/** A meeting's summary: written on the phone, editable, its to-dos sent to Tasks, and made into slides. */
@Composable
fun SummaryTab(meeting: Meeting, ui: SummaryUi, onAction: (SummaryAction) -> Unit, modifier: Modifier = Modifier) {
    var confirmWriteAgain by remember { mutableStateOf(false) }
    var offerWriteAgain by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SectionKind?>(null) }
    var editingOverview by remember { mutableStateOf(false) }
    val writeAgain = { if (ui.edited) confirmWriteAgain = true else onAction(SummaryAction.WriteAgain) }
    val summary = ui.summary
    val writing = ui.job == JobState.RUNNING || ui.run != null
    val waiting = ui.job == JobState.WAITING || ui.job == JobState.READY

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            writing -> {
                val run = ui.run
                Text(
                    if (run != null) stringResource(R.string.summary_writing, run.part, run.of) else stringResource(R.string.summary_writing_plain),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (run != null && run.of > 0) {
                    LinearProgressIndicator(progress = { (run.part - 1).coerceAtLeast(0).toFloat() / run.of }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            summary == null && ui.needsModel -> NeedsModel(onAction)
            waiting -> Text(stringResource(R.string.summary_waiting), style = MaterialTheme.typography.bodyLarge)
            summary == null && (ui.job == JobState.FAILED_RETRYABLE || ui.job == JobState.FAILED_PERMANENT) -> {
                Text(stringResource(R.string.summary_failed), style = MaterialTheme.typography.bodyLarge)
                Button(onClick = { onAction(SummaryAction.TryAgain) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
            }
            summary == null && meeting.sttState != JobState.SUCCEEDED ->
                Text(stringResource(R.string.summary_after_transcript), color = MaterialTheme.colorScheme.onSurfaceVariant)
            summary == null -> {
                Text(stringResource(R.string.summary_intro), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LanguageChoice(ui.language) { onAction(SummaryAction.SetLanguage(it)) }
                Button(onClick = { onAction(SummaryAction.Write) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.summary_write)) }
            }
        }

        if (summary != null) {
            if (ui.transcriptChanged) {
                Text(stringResource(R.string.summary_transcript_changed), color = MaterialTheme.colorScheme.error)
                if (!ui.needsModel) OutlinedButton(onClick = writeAgain, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.summary_write_again)) }
            }
            summary.skippedParts.forEach {
                Text(stringResource(R.string.summary_part_skipped, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            SectionHeader(stringResource(R.string.summary_overview)) { editingOverview = true }
            if (summary.overview.isNotBlank()) Text(summary.overview, style = MaterialTheme.typography.bodyLarge)

            val order = meeting.type.sections() + SectionKind.entries.filter { it !in meeting.type.sections() }
            for (kind in order) {
                val items = summary.items(kind)
                // The type's own sections always show, so an empty one can be added to.
                if (items.isEmpty() && kind !in meeting.type.sections()) continue
                HorizontalDivider()
                SectionHeader(sectionTitle(kind)) { editing = kind }
                items.forEachIndexed { i, item -> Item(kind, item, i, i in ui.inTasks, onAction) }
                if (kind == SectionKind.TODOS && items.indices.any { it !in ui.inTasks }) {
                    OutlinedButton(onClick = { onAction(SummaryAction.AddAllTodos) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.summary_add_all))
                    }
                }
            }

            HorizontalDivider()
            Text(stringResource(R.string.slides), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Button(onClick = { onAction(SummaryAction.MakeSlides) }, enabled = !ui.making, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (ui.making) R.string.slides_making else R.string.slides_make))
            }
            if (ui.making) LinearProgressIndicator(Modifier.fillMaxWidth())
            ui.slides?.let { s ->
                Text(stringResource(R.string.slides_last, s.name), style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onAction(SummaryAction.Share) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.share)) }
                    OutlinedButton(onClick = { onAction(SummaryAction.Open) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.slides_open)) }
                }
            }

            HorizontalDivider()
            LanguageChoice(ui.language) {
                if (it != ui.language) {
                    onAction(SummaryAction.SetLanguage(it))
                    if (!ui.needsModel) offerWriteAgain = true
                }
            }
            if (ui.needsModel) NeedsModel(onAction)
            else OutlinedButton(onClick = writeAgain, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.summary_write_again)) }
            Text(stringResource(R.string.summary_footer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (confirmWriteAgain) {
        AlertDialog(
            onDismissRequest = { confirmWriteAgain = false },
            title = { Text(stringResource(R.string.summary_write_again_title)) },
            text = { Text(stringResource(R.string.summary_write_again_body)) },
            confirmButton = { TextButton(onClick = { confirmWriteAgain = false; onAction(SummaryAction.WriteAgain) }) { Text(stringResource(R.string.summary_replace)) } },
            dismissButton = { TextButton(onClick = { confirmWriteAgain = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (offerWriteAgain) {
        AlertDialog(
            onDismissRequest = { offerWriteAgain = false },
            title = { Text(stringResource(R.string.summary_language_again)) },
            text = if (ui.edited) ({ Text(stringResource(R.string.summary_write_again_body)) }) else null,
            confirmButton = { TextButton(onClick = { offerWriteAgain = false; onAction(SummaryAction.WriteAgain) }) { Text(stringResource(R.string.summary_write_again)) } },
            dismissButton = { TextButton(onClick = { offerWriteAgain = false }) { Text(stringResource(R.string.not_now)) } },
        )
    }
    ui.justMade?.let { s ->
        AlertDialog(
            onDismissRequest = { onAction(SummaryAction.SlidesSeen) },
            title = { Text(stringResource(R.string.slides_saved)) },
            text = { Text(stringResource(R.string.slides_saved_body, s.name)) },
            confirmButton = { TextButton(onClick = { onAction(SummaryAction.Share); onAction(SummaryAction.SlidesSeen) }) { Text(stringResource(R.string.share)) } },
            dismissButton = { TextButton(onClick = { onAction(SummaryAction.Open); onAction(SummaryAction.SlidesSeen) }) { Text(stringResource(R.string.slides_open)) } },
        )
    }
    if (summary != null) {
        editing?.let { kind ->
            SectionEditDialog(kind, summary.items(kind), onSave = { list ->
                editing = null
                onAction(SummaryAction.Edit(summary.copy(sections = summary.sections + (kind to list))))
            }, onDismiss = { editing = null })
        }
        if (editingOverview) {
            TextEditDialog(
                heading = stringResource(R.string.summary_overview),
                label = stringResource(R.string.summary_overview),
                initial = summary.overview,
                onSave = { editingOverview = false; onAction(SummaryAction.Edit(summary.copy(overview = it.trim()))) },
                onDelete = null,
                onDismiss = { editingOverview = false },
            )
        }
    }
}

@Composable
private fun NeedsModel(onAction: (SummaryAction) -> Unit) {
    Text(stringResource(R.string.summary_needs_model), style = MaterialTheme.typography.bodyLarge)
    OutlinedButton(onClick = { onAction(SummaryAction.OpenAiSettings) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.open_ai_settings)) }
}

@Composable
private fun LanguageChoice(current: SummaryLanguage, onChoose: (SummaryLanguage) -> Unit) {
    Text(stringResource(R.string.summary_language), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SummaryLanguage.entries.forEach { l ->
            FilterChip(
                selected = l == current,
                onClick = { onChoose(l) },
                label = {
                    Text(
                        stringResource(
                            when (l) {
                                SummaryLanguage.AS_SPOKEN -> R.string.summary_language_as_spoken
                                SummaryLanguage.ENGLISH -> R.string.summary_language_english
                                SummaryLanguage.CHINESE -> R.string.summary_language_chinese
                            },
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, onEdit: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        val label = stringResource(R.string.summary_edit_section, title)
        TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = label }) { Text(stringResource(R.string.edit)) }
    }
}

@Composable
private fun Item(kind: SectionKind, item: SummaryItem, index: Int, inTasks: Boolean, onAction: (SummaryAction) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("•", modifier = Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(item.text, style = MaterialTheme.typography.bodyLarge, fontWeight = if (kind == SectionKind.DEFINITIONS) FontWeight.Bold else null)
            item.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (item.agreedBy.isNotEmpty()) {
                Text(stringResource(R.string.summary_agreed_by, item.agreedBy.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == SectionKind.TODOS) {
                val who = listOfNotNull(
                    item.owner?.let { stringResource(R.string.summary_owner, it) },
                    item.due?.let { stringResource(R.string.summary_due, it) },
                ).joinToString(" · ")
                if (who.isNotEmpty()) Text(who, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (kind == SectionKind.TODOS) {
            Spacer(Modifier.width(8.dp))
            if (inTasks) {
                Text(stringResource(R.string.summary_in_tasks), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            } else {
                TextButton(onClick = { onAction(SummaryAction.AddTodo(index)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.summary_add_to_tasks)) }
            }
        }
    }
}

private class Draft(val source: SummaryItem?, text: String, detail: String, owner: String, due: String, agreedBy: String = "") {
    var agreedBy by mutableStateOf(agreedBy)
    var text by mutableStateOf(text)
    var detail by mutableStateOf(detail)
    var owner by mutableStateOf(owner)
    var due by mutableStateOf(due)
}

/** Changes, adds and removes the points of one section. */
@Composable
private fun SectionEditDialog(kind: SectionKind, items: List<SummaryItem>, onSave: (List<SummaryItem>) -> Unit, onDismiss: () -> Unit) {
    val drafts = remember(kind) {
        mutableStateListOf<Draft>().apply { items.forEach { add(Draft(it, it.text, it.detail.orEmpty(), it.owner.orEmpty(), it.due.orEmpty(), it.agreedBy.joinToString(", "))) } }
    }
    val (textLabel, detailLabel) = when (kind) {
        SectionKind.DEFINITIONS -> R.string.summary_term to R.string.summary_meaning
        SectionKind.REVISION_QUESTIONS -> R.string.summary_question to R.string.summary_answer
        SectionKind.TODOS -> R.string.slides_todo to null
        else -> R.string.summary_point to null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.summary_edit_section, sectionTitle(kind))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                drafts.forEachIndexed { i, d ->
                    OutlinedTextField(d.text, { d.text = it }, label = { Text(stringResource(textLabel)) }, modifier = Modifier.fillMaxWidth())
                    detailLabel?.let { OutlinedTextField(d.detail, { d.detail = it }, label = { Text(stringResource(it)) }, modifier = Modifier.fillMaxWidth()) }
                    if (kind == SectionKind.TODOS) {
                        OutlinedTextField(d.owner, { d.owner = it }, label = { Text(stringResource(R.string.slides_owner)) }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(d.due, { d.due = it }, label = { Text(stringResource(R.string.slides_due)) }, modifier = Modifier.fillMaxWidth())
                    }
                    if (kind == SectionKind.DECISIONS) {
                        OutlinedTextField(d.agreedBy, { d.agreedBy = it }, label = { Text(stringResource(R.string.summary_agreed_by_field)) }, modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = { drafts.removeAt(i) }) { Text(stringResource(R.string.remove)) }
                    HorizontalDivider()
                }
                TextButton(onClick = { drafts.add(Draft(null, "", "", "", "")) }) { Text(stringResource(R.string.summary_add_point)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    drafts.filter { it.text.isNotBlank() }.map { d ->
                        (d.source ?: SummaryItem("")).copy(
                            text = d.text.trim(),
                            detail = d.detail.trim().ifEmpty { null },
                            owner = d.owner.trim().ifEmpty { null },
                            due = d.due.trim().ifEmpty { null },
                            agreedBy = d.agreedBy.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                        )
                    },
                )
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
