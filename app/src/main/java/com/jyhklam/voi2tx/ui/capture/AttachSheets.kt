package com.jyhklam.voi2tx.ui.capture

import android.Manifest
import android.location.Location
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.jyhklam.voi2tx.capture.OneShotLocation
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Camera or gallery. Neither needs a permission: the camera app and the photo picker do the work. */
@Composable
fun PhotoSourceDialog(onCamera: () -> Unit, onGallery: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_photo)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SourceButton(R.drawable.ic_camera, stringResource(R.string.take_photo), onCamera)
                SourceButton(R.drawable.ic_image, stringResource(R.string.choose_from_gallery), onGallery)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SourceButton(icon: Int, label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, modifier = Modifier.weight(1f))
    }
}

/** A place for a capture: typed, or read once from the phone when the user asks. */
data class PlaceInput(val label: String?, val latitude: Double?, val longitude: Double?, val accuracyMeters: Float?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceSheet(onSave: (PlaceInput) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var label by rememberSaveable { mutableStateOf("") }
    var fix by remember { mutableStateOf<Location?>(null) }
    var locating by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun locate() {
        locating = true
        failed = false
        scope.launch {
            val result = OneShotLocation.get(context)
            locating = false
            fix = result
            failed = result == null
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) locate() else failed = true
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.place_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = label,
                onValueChange = { if (it.length <= 120) label = it },
                placeholder = { Text(stringResource(R.string.place_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { if (OneShotLocation.hasPermission(context)) locate() else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION) },
                enabled = !locating,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                if (locating) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(painterResource(R.drawable.ic_place), contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        locating -> stringResource(R.string.finding_location)
                        fix != null -> stringResource(R.string.location_attached, fix!!.accuracy.roundToInt())
                        else -> stringResource(R.string.use_current_location)
                    },
                )
            }
            Text(
                stringResource(if (failed) R.string.location_unavailable else R.string.location_permission_note),
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(
                    onClick = {
                        val f = fix
                        onSave(PlaceInput(label.trim().ifEmpty { null }, f?.latitude, f?.longitude, f?.accuracy))
                    },
                    enabled = label.isNotBlank() || fix != null,
                ) { Text(stringResource(R.string.save)) }
            }
        }
    }
}
