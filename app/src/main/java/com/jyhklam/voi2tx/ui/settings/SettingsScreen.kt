package com.jyhklam.voi2tx.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.data.usedBytes
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class StorageUsage(val recordings: Long, val attachments: Long, val database: Long, val models: Long, val other: Long) {
    val total get() = recordings + attachments + database + models + other
}

/** Real settings only: everything shown here is measured or works today. */
@Composable
fun SettingsScreen(
    storage: StorageRoots,
    queue: Map<JobKind, Map<JobState, Int>>,
    activeSttModel: String?,
    onOpenModels: () -> Unit,
    aiSummary: String,
    onOpenAi: () -> Unit,
    searchSummary: String,
    onOpenSearch: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    preferences: com.jyhklam.voi2tx.data.AppPreferences,
    onOpenPeople: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeTick++
        onPauseOrDispose { }
    }

    var usage by remember { mutableStateOf<StorageUsage?>(null) }
    LaunchedEffect(resumeTick) {
        usage = withContext(Dispatchers.IO) { measure(context, storage) }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Section(stringResource(R.string.settings_recording)) {
                Body(stringResource(R.string.settings_recording_format))
                Body(stringResource(R.string.settings_recording_safety))
            }
            Section(stringResource(R.string.settings_stt)) {
                Body(
                    if (activeSttModel != null) stringResource(R.string.settings_stt_active, activeSttModel)
                    else stringResource(R.string.settings_stt_none),
                )
                OutlinedButton(onClick = onOpenModels, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.settings_stt_manage))
                }
            }
            Section(stringResource(R.string.settings_ai)) {
                Body(aiSummary)
                OutlinedButton(onClick = onOpenAi, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.settings_ai_manage))
                }
            }
            Section(stringResource(R.string.settings_speakers)) {
                SpeakersSection(preferences = preferences, onOpenPeople = onOpenPeople)
            }
            Section(stringResource(R.string.settings_search)) {
                Body(searchSummary)
                OutlinedButton(onClick = onOpenSearch, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.search_settings))
                }
            }
            Section(stringResource(R.string.settings_quick_capture)) {
                Body(stringResource(R.string.settings_quick_capture_body))
            }
            Section(stringResource(R.string.settings_permissions)) {
                key(resumeTick) {
                    PermissionRow(stringResource(R.string.perm_microphone), granted(context, Manifest.permission.RECORD_AUDIO))
                    PermissionRow(
                        stringResource(R.string.perm_notifications),
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) granted(context, Manifest.permission.POST_NOTIFICATIONS) else null,
                    )
                    PermissionRow(stringResource(R.string.perm_location), granted(context, Manifest.permission.ACCESS_COARSE_LOCATION))
                    PermissionRow(
                        stringResource(R.string.perm_exact_alarms),
                        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) null
                        else context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms(),
                    )
                }
                OutlinedButton(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.open_app_settings)) }
            }
            Section(stringResource(R.string.settings_storage)) {
                val u = usage
                UsageRow(stringResource(R.string.storage_recordings), u?.recordings, context)
                UsageRow(stringResource(R.string.storage_photos), u?.attachments, context)
                UsageRow(stringResource(R.string.storage_database), u?.database, context)
                UsageRow(stringResource(R.string.storage_models), u?.models, context)
                UsageRow(stringResource(R.string.storage_other), u?.other, context)
                HorizontalDivider()
                UsageRow(stringResource(R.string.storage_total), u?.total, context, bold = true)
                Body(stringResource(R.string.storage_note))
                OutlinedButton(onClick = onOpenStorage, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.settings_storage_manage))
                }
            }
            Section(stringResource(R.string.settings_backup)) {
                Body(stringResource(R.string.settings_backup_body))
                OutlinedButton(onClick = onOpenBackup, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.settings_backup_open))
                }
            }
            Section(stringResource(R.string.settings_privacy)) {
                OutlinedButton(onClick = onOpenPrivacy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.settings_privacy_open))
                }
                OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.settings_diagnostics_open))
                }
            }
            Section(stringResource(R.string.settings_queue)) {
                Body(stringResource(R.string.queue_transcribe, queue[JobKind.TRANSCRIBE].pending()))
                Body(stringResource(R.string.queue_extract, queue[JobKind.EXTRACT].pending()))
                Body(stringResource(R.string.queue_note))
            }
            Section(stringResource(R.string.settings_about)) {
                Body(stringResource(R.string.about_version, versionName(context)))
                Body(stringResource(R.string.about_privacy))
                Body(stringResource(R.string.about_source))
                OutlinedButton(onClick = onOpenUpdates, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.settings_updates_open))
                }
            }
        }
    }
}

private fun Map<JobState, Int>?.pending(): Int =
    this.orEmpty().filterKeys { it == JobState.WAITING || it == JobState.READY || it == JobState.RUNNING || it == JobState.FAILED_RETRYABLE }.values.sum()

private fun granted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun measure(context: Context, storage: StorageRoots): StorageUsage {
    val db = context.getDatabasePath(Voi2TxDatabase.FILE_NAME)
    val dbBytes = listOf(db, java.io.File(db.path + "-wal"), java.io.File(db.path + "-shm")).sumOf { if (it.exists()) it.length() else 0L }
    val other = StorageRoot.entries
        .filterNot { it == StorageRoot.RECORDINGS || it == StorageRoot.ATTACHMENTS || it == StorageRoot.MODELS }
        .sumOf { storage.dir(it).usedBytes() }
    return StorageUsage(
        recordings = storage.dir(StorageRoot.RECORDINGS).usedBytes(),
        attachments = storage.dir(StorageRoot.ATTACHMENTS).usedBytes(),
        database = dbBytes,
        models = storage.dir(StorageRoot.MODELS).usedBytes(),
        other = other,
    )
}

private fun versionName(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PermissionRow(name: String, granted: Boolean?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, modifier = Modifier.weight(1f))
        Text(
            stringResource(
                when (granted) {
                    null -> R.string.perm_not_needed
                    true -> R.string.perm_granted
                    false -> R.string.perm_not_granted
                },
            ),
            color = if (granted == false) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun UsageRow(name: String, bytes: Long?, context: Context, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, modifier = Modifier.weight(1f), fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        Text(
            if (bytes == null) "…" else Formatter.formatShortFileSize(context, bytes),
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
