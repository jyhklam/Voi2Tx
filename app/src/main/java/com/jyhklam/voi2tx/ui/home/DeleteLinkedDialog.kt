package com.jyhklam.voi2tx.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.LinkedCounts

/** Asked before deleting a capture that notes or tasks were made from. They are kept unless the box is ticked. */
@Composable
fun DeleteLinkedDialog(counts: LinkedCounts, onDelete: (alsoLinked: Boolean) -> Unit, onCancel: () -> Unit) {
    var alsoLinked by remember { mutableStateOf(false) }
    val parts = buildList {
        if (counts.notes > 0) add(pluralStringResource(R.plurals.linked_notes, counts.notes, counts.notes))
        if (counts.tasks > 0) add(pluralStringResource(R.plurals.linked_tasks, counts.tasks, counts.tasks))
    }
    val what = if (parts.size == 2) stringResource(R.string.linked_and, parts[0], parts[1]) else parts.firstOrNull().orEmpty()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.delete_capture_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.delete_capture_body))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = alsoLinked, role = Role.Checkbox, onValueChange = { alsoLinked = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = alsoLinked, onCheckedChange = null)
                    Text(stringResource(R.string.delete_also_linked, what))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDelete(alsoLinked) }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}
