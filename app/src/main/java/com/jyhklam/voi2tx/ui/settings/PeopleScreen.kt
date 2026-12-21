package com.jyhklam.voi2tx.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.data.db.PersonRow

private sealed interface PeopleDialog {
    data class Actions(val id: String) : PeopleDialog
    data class Rename(val id: String) : PeopleDialog
    data class Merge(val id: String) : PeopleDialog
    data class Delete(val id: String) : PeopleDialog
    data object ForgetAll : PeopleDialog
}

/** Settings › People: everyone the phone knows by voice or name (v1.2). */
@Composable
fun PeopleScreen(
    people: List<PersonRow>,
    onRename: (id: String, name: String) -> Unit,
    onMerge: (from: String, into: String) -> Unit,
    onDelete: (id: String) -> Unit,
    onForgetAll: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    var dialog by rememberSaveable(stateSaver = DialogSaver) { mutableStateOf<PeopleDialog?>(null) }
    val byId = people.associateBy { it.id }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.people), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.people_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (people.isEmpty()) {
                Text(stringResource(R.string.people_none), style = MaterialTheme.typography.bodyMedium)
            }
            people.forEach { person ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().clickable { dialog = PeopleDialog.Actions(person.id) },
                ) {
                    Row(Modifier.padding(16.dp).heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(person.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            if (person.isMe) Text(stringResource(R.string.speaker_this_is_me), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            pluralStringResource(R.plurals.people_meetings, person.meetings, person.meetings),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            OutlinedButton(onClick = { dialog = PeopleDialog.ForgetAll }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.people_forget_all))
            }
            Text(stringResource(R.string.people_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    when (val d = dialog) {
        null -> Unit
        is PeopleDialog.Actions -> byId[d.id]?.let { person ->
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(person.name) },
                text = {
                    Column {
                        TextButton(onClick = { dialog = PeopleDialog.Rename(person.id) }) { Text(stringResource(R.string.rename)) }
                        if (people.size > 1) TextButton(onClick = { dialog = PeopleDialog.Merge(person.id) }) { Text(stringResource(R.string.speaker_merge_with)) }
                        TextButton(onClick = { dialog = PeopleDialog.Delete(person.id) }) { Text(stringResource(R.string.delete)) }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
            )
        } ?: run { dialog = null }
        is PeopleDialog.Rename -> byId[d.id]?.let { person ->
            var name by rememberSaveable(person.id) { mutableStateOf(person.name) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.rename)) },
                text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.speaker_name)) }) },
                confirmButton = {
                    TextButton(onClick = { dialog = null; onRename(person.id, name.trim()) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
            )
        } ?: run { dialog = null }
        is PeopleDialog.Merge -> byId[d.id]?.let { person ->
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.speaker_merge_title, person.name)) },
                text = {
                    Column {
                        people.filter { it.id != person.id }.forEach { other ->
                            TextButton(onClick = { dialog = null; onMerge(person.id, other.id) }) { Text(other.name) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
            )
        } ?: run { dialog = null }
        is PeopleDialog.Delete -> byId[d.id]?.let { person ->
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.people_delete_title, person.name)) },
                text = { Text(stringResource(R.string.people_delete_body, person.name)) },
                confirmButton = { TextButton(onClick = { dialog = null; onDelete(person.id) }) { Text(stringResource(R.string.delete)) } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
            )
        } ?: run { dialog = null }
        PeopleDialog.ForgetAll -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.people_forget_all)) },
            text = { Text(stringResource(R.string.people_forget_all_body)) },
            confirmButton = { TextButton(onClick = { dialog = null; onForgetAll() }) { Text(stringResource(R.string.people_forget)) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private val DialogSaver = androidx.compose.runtime.saveable.Saver<PeopleDialog?, String>(
    save = { d ->
        when (d) {
            null -> ""
            is PeopleDialog.Actions -> "a:${d.id}"
            is PeopleDialog.Rename -> "r:${d.id}"
            is PeopleDialog.Merge -> "m:${d.id}"
            is PeopleDialog.Delete -> "d:${d.id}"
            PeopleDialog.ForgetAll -> "f:"
        }
    },
    restore = { s ->
        val id = s.substringAfter(':')
        when (s.substringBefore(':')) {
            "a" -> PeopleDialog.Actions(id)
            "r" -> PeopleDialog.Rename(id)
            "m" -> PeopleDialog.Merge(id)
            "d" -> PeopleDialog.Delete(id)
            "f" -> PeopleDialog.ForgetAll
            else -> null
        }
    },
)

/** Settings: the "Tell speakers apart" switch and the way into People. */
@Composable
fun SpeakersSection(preferences: AppPreferences, onOpenPeople: () -> Unit) {
    val on by preferences.tellSpeakersApart.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = on, role = Role.Switch, onValueChange = { preferences.setTellSpeakersApart(it) }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_tell_speakers_apart), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.settings_tell_speakers_apart_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = on, onCheckedChange = null)
        }
        OutlinedButton(onClick = onOpenPeople, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.people))
        }
    }
}
