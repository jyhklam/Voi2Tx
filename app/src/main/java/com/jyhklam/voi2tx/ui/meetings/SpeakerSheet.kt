package com.jyhklam.voi2tx.ui.meetings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.db.PersonRow
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.speakers.NamedSpeaker

/** What the meeting screen shows about speakers (v1.2). */
data class SpeakersUi(
    val speakers: List<NamedSpeaker> = emptyList(),
    val people: List<PersonRow> = emptyList(),
    /** The latest "find speakers" job, if any. */
    val job: JobState? = null,
    /** Percent done while it runs. */
    val percent: Int? = null,
    /** The speaker models are installed and the setting is on, so speakers can be found. */
    val available: Boolean = false,
    /** Offer to download the speaker models (once; dismissing is remembered). */
    val offerDownload: Boolean = false,
)

/** Who a speaker or line really is. */
sealed interface SpeakerTarget {
    /** Another speaker of this meeting. */
    data class Speaker(val number: Int) : SpeakerTarget
    data class Person(val id: String) : SpeakerTarget
    data class NewPerson(val name: String) : SpeakerTarget
    data object Me : SpeakerTarget
}

sealed interface SpeakerAction {
    /** [lineIndex] null: all of speaker [from]'s lines. */
    data class Assign(val lineIndex: Int?, val from: Int?, val target: SpeakerTarget) : SpeakerAction
    data class RenamePerson(val personId: String, val name: String) : SpeakerAction
    data class Merge(val from: Int, val into: Int) : SpeakerAction
    data class Split(val lineIndex: Int, val at: Int) : SpeakerAction
    /** Find speakers (again), for about [aboutPeople] people or automatically. */
    data class Find(val aboutPeople: Int?) : SpeakerAction
    data object Download : SpeakerAction
    data object DismissDownload : SpeakerAction
}

/** A fixed colour per speaker number, so a speaker looks the same everywhere. */
private val palette = listOf(
    Color(0xFF1565C0), Color(0xFF2E7D32), Color(0xFFC62828), Color(0xFF6A1B9A),
    Color(0xFFEF6C00), Color(0xFF00838F), Color(0xFF4E342E), Color(0xFFAD1457),
)

fun speakerColor(number: Int): Color = palette[Math.floorMod(number - 1, palette.size)]

@Composable
fun speakerLabel(number: Int, speakers: List<NamedSpeaker>): String =
    speakers.firstOrNull { it.number == number }?.name ?: stringResource(R.string.speaker_n, number)

/** Each speaker's share of the talking, in percent. */
fun shareOf(s: NamedSpeaker, all: List<NamedSpeaker>): Int {
    val total = all.sumOf { it.talkMillis }
    return if (total <= 0) 0 else Math.round(s.talkMillis * 100.0 / total).toInt()
}

/**
 * Tap a name: choose who it really is (another speaker here, a person, a new person, or me), then
 * for a line, "Just this line" or "All of N's lines".
 */
@Composable
fun SpeakerSheet(
    from: Int?,
    lineIndex: Int?,
    ui: SpeakersUi,
    onAction: (SpeakerAction) -> Unit,
    onDismiss: () -> Unit,
) {
    var target by remember { mutableStateOf<SpeakerTarget?>(null) }
    var naming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val fromLabel = from?.let { speakerLabel(it, ui.speakers) }.orEmpty()
    fun pick(t: SpeakerTarget) {
        // An unlabelled line has no other lines to move with it: no "Just this line / All lines" step.
        if (lineIndex == null || from == null) {
            onAction(SpeakerAction.Assign(lineIndex, from, t))
            onDismiss()
        } else {
            target = t
        }
    }
    val chosen = target
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (chosen == null) stringResource(R.string.speaker_who) else fromLabel) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (chosen != null) {
                    Choice(stringResource(R.string.speaker_just_line)) { onAction(SpeakerAction.Assign(lineIndex, from, chosen)); onDismiss() }
                    Choice(stringResource(R.string.speaker_all_lines, fromLabel)) { onAction(SpeakerAction.Assign(null, from, chosen)); onDismiss() }
                } else if (naming) {
                    OutlinedTextField(newName, { newName = it }, label = { Text(stringResource(R.string.speaker_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                } else {
                    val others = ui.speakers.filter { it.number != from }
                    if (others.isNotEmpty()) {
                        Heading(stringResource(R.string.speaker_in_meeting))
                        others.forEach { s ->
                            Choice(stringResource(R.string.speaker_share_sheet, speakerLabel(s.number, ui.speakers), shareOf(s, ui.speakers))) {
                                pick(SpeakerTarget.Speaker(s.number))
                            }
                        }
                    }
                    val here = ui.speakers.mapNotNull { it.personId }.toSet()
                    val people = ui.people.filter { it.id !in here && !it.isMe }
                    if (people.isNotEmpty()) {
                        Heading(stringResource(R.string.people))
                        people.forEach { p -> Choice(p.name) { pick(SpeakerTarget.Person(p.id)) } }
                    }
                    HorizontalDivider()
                    Choice(stringResource(R.string.speaker_new_person)) { naming = true }
                    Choice(stringResource(R.string.speaker_this_is_me)) { pick(SpeakerTarget.Me) }
                }
            }
        },
        confirmButton = {
            if (naming && chosen == null) {
                TextButton(onClick = { if (newName.isNotBlank()) { naming = false; pick(SpeakerTarget.NewPerson(newName.trim())) } }) {
                    Text(stringResource(R.string.save))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The meeting's speakers: rename, merge, and find them again. */
@Composable
fun SpeakerListDialog(ui: SpeakersUi, onAction: (SpeakerAction) -> Unit, onName: (Int) -> Unit, onDismiss: () -> Unit) {
    var renaming by remember { mutableStateOf<NamedSpeaker?>(null) }
    var merging by remember { mutableStateOf<NamedSpeaker?>(null) }
    var findAgain by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.speakers_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ui.speakers.forEach { s ->
                    val label = speakerLabel(s.number, ui.speakers)
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.speaker_share, label, shareOf(s, ui.speakers)), color = speakerColor(s.number))
                            if (s.recognised) Text(stringResource(R.string.speaker_recognised), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { if (s.personId != null) renaming = s else onName(s.number) }) { Text(stringResource(R.string.rename)) }
                        if (ui.speakers.size > 1) TextButton(onClick = { merging = s }) { Text(stringResource(R.string.speaker_merge_with)) }
                    }
                }
                HorizontalDivider()
                TextButton(onClick = { findAgain = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.speakers_find_again)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
    )
    renaming?.let { s ->
        TextEditDialog(
            heading = stringResource(R.string.rename),
            label = stringResource(R.string.speaker_name),
            initial = s.name.orEmpty(),
            onSave = { name -> renaming = null; if (name.isNotBlank()) onAction(SpeakerAction.RenamePerson(s.personId!!, name.trim())) },
            onDelete = null,
            onDismiss = { renaming = null },
        )
    }
    merging?.let { s ->
        AlertDialog(
            onDismissRequest = { merging = null },
            title = { Text(stringResource(R.string.speaker_merge_title, speakerLabel(s.number, ui.speakers))) },
            text = {
                Column {
                    ui.speakers.filter { it.number != s.number }.forEach { o ->
                        Choice(speakerLabel(o.number, ui.speakers)) { merging = null; onAction(SpeakerAction.Merge(s.number, o.number)) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { merging = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (findAgain) FindSpeakersDialog(onFind = { findAgain = false; onDismiss(); onAction(SpeakerAction.Find(it)) }, onDismiss = { findAgain = false })
}

/** "Find speakers again", optionally for about N people (blank: automatic). */
@Composable
fun FindSpeakersDialog(onFind: (Int?) -> Unit, onDismiss: () -> Unit) {
    var count by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.speakers_find_again)) },
        text = {
            OutlinedTextField(
                count, { v -> count = v.filter(Char::isDigit).take(2) },
                label = { Text(stringResource(R.string.speaker_about_people)) },
                supportingText = { Text(stringResource(R.string.speaker_about_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
            )
        },
        confirmButton = { TextButton(onClick = { onFind(count.toIntOrNull()?.takeIf { it in 1..20 }) }) { Text(stringResource(R.string.speakers_find)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
}

@Composable
private fun Choice(text: String, onClick: () -> Unit) {
    Text(text, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(vertical = 12.dp))
}
