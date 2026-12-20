package com.jyhklam.voi2tx.ui.maintenance

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import com.jyhklam.voi2tx.maintenance.BackupOptions
import com.jyhklam.voi2tx.maintenance.BackupWriter
import com.jyhklam.voi2tx.maintenance.ExportFormat
import com.jyhklam.voi2tx.maintenance.Exporter
import com.jyhklam.voi2tx.maintenance.RestoreException
import com.jyhklam.voi2tx.maintenance.RestorePreview
import com.jyhklam.voi2tx.maintenance.RestoreProblem
import com.jyhklam.voi2tx.maintenance.RestoreService
import com.jyhklam.voi2tx.maintenance.RestoreState
import com.jyhklam.voi2tx.ui.stt.Card
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Backup, restore and export (R14). Files go only where the person picks, through Android's file picker. */
@Composable
fun BackupScreen(
    backup: BackupWriter,
    restore: RestoreService,
    exporter: Exporter,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    meetingAudioBytes: suspend () -> Long = { 0L },
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photos by rememberSaveable { mutableStateOf(true) }
    var audio by rememberSaveable { mutableStateOf(false) }
    val meetingBytes by produceState(0L) { value = meetingAudioBytes() }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val pending = remember(tick) { restore.pending() }
    val outcome = remember(tick) { restore.outcome() }
    var confirmReplace by remember { mutableStateOf(false) }

    fun run(label: String, block: suspend () -> String) {
        scope.launch {
            busy = label
            error = null
            message = null
            try {
                message = withContext(Dispatchers.IO) { block() }
            } catch (e: RestoreException) {
                error = context.getString(problemText(e.problem))
            } catch (e: Exception) {
                error = context.getString(R.string.backup_error_generic)
            } finally {
                busy = null
                tick++
            }
        }
    }

    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) {
            run(context.getString(R.string.backup_working)) {
                val summary = context.contentResolver.openOutputStream(uri)?.use { backup.write(it, BackupOptions(photos = photos, audio = audio)) }
                    ?: throw IllegalStateException("No output")
                context.getString(R.string.backup_done, Formatter.formatShortFileSize(context, summary.bytesWritten)) +
                    if (summary.missing > 0) "\n" + context.getString(R.string.backup_missing_note) else ""
            }
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            run(context.getString(R.string.restore_checking)) {
                restore.prepare { context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("No input") }
                context.getString(R.string.restore_ready)
            }
        }
    }
    var exportFormat by remember { mutableStateOf(ExportFormat.MARKDOWN) }
    val createExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        if (uri != null) {
            val format = exportFormat
            run(context.getString(R.string.export_working)) {
                context.contentResolver.openOutputStream(uri)?.use { exporter.write(format, it) } ?: throw IllegalStateException("No output")
                context.getString(R.string.export_done)
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.backup_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            busy?.let { label ->
                Card {
                    Text(label)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            message?.let { Card { Text(it) } }
            error?.let { Card { Text(it, color = MaterialTheme.colorScheme.error) } }

            outcome?.let { state ->
                Card {
                    Text(
                        stringResource(
                            when (state) {
                                RestoreState.DONE -> R.string.restore_outcome_done
                                RestoreState.ROLLED_BACK -> R.string.restore_outcome_rolled_back
                                else -> R.string.restore_outcome_failed
                            },
                        ),
                    )
                    TextButton(onClick = { restore.acknowledge(); tick++ }) { Text(stringResource(R.string.ok)) }
                }
            }

            pending?.let { p ->
                Card {
                    Text(stringResource(R.string.restore_pending_title), fontWeight = FontWeight.SemiBold)
                    PreviewText(p, context)
                    Button(onClick = { confirmReplace = true }, enabled = busy == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.restore_replace))
                    }
                    OutlinedButton(onClick = { restore.discard(); tick++ }, enabled = busy == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.restore_discard))
                    }
                }
            }

            Card {
                Text(stringResource(R.string.backup_create_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.backup_warning), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                SwitchRow(stringResource(R.string.backup_include_photos), photos) { photos = it }
                SwitchRow(stringResource(R.string.backup_include_audio), audio) { audio = it }
                if (meetingBytes > 0) {
                    Text(
                        stringResource(R.string.backup_meetings_always, Formatter.formatShortFileSize(context, meetingBytes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(R.string.backup_excludes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = { createBackup.launch("Voi2Tx-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + ".zip") },
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.backup_create)) }
            }

            Card {
                Text(stringResource(R.string.restore_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.restore_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(
                    onClick = { openBackup.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                    enabled = busy == null && pending == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.restore_choose)) }
            }

            Card {
                Text(stringResource(R.string.export_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.export_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(
                    ExportFormat.MARKDOWN to R.string.export_markdown,
                    ExportFormat.JSON to R.string.export_json,
                    ExportFormat.CSV to R.string.export_csv,
                ).forEach { (format, label) ->
                    OutlinedButton(
                        onClick = {
                            exportFormat = format
                            createExport.launch("Voi2Tx-export-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + "." + format.extension)
                        },
                        enabled = busy == null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(label)) }
                }
            }
            Spacer(Modifier.padding(8.dp))
        }
    }

    if (confirmReplace) {
        AlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text(stringResource(R.string.restore_confirm_title)) },
            text = { Text(stringResource(R.string.restore_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReplace = false
                    runCatching { restore.confirm() }.onSuccess { restartApp(context) }.onFailure { error = context.getString(R.string.backup_error_generic) }
                }) { Text(stringResource(R.string.restore_replace)) }
            },
            dismissButton = { TextButton(onClick = { confirmReplace = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PreviewText(p: RestorePreview, context: Context) {
    val created = DateUtils.formatDateTime(context, p.createdAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR)
    Text(stringResource(R.string.restore_preview_made, created, p.appVersion))
    listOf(
        R.string.restore_count_entries to (p.counts["entries"] ?: 0),
        R.string.restore_count_topics to (p.counts["topics"] ?: 0),
        R.string.restore_count_tasks to (p.counts["tasks"] ?: 0),
        R.string.restore_count_captures to (p.counts["captures"] ?: 0),
        R.string.restore_count_photos to (p.counts["photos"] ?: 0),
        R.string.restore_count_recordings to (p.counts["recordings"] ?: 0),
    ).forEach { (label, n) ->
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(n.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
    }
    Text(stringResource(R.string.restore_preview_size, Formatter.formatShortFileSize(context, p.archiveBytes)), style = MaterialTheme.typography.bodySmall)
    if (!p.audio) Text(stringResource(R.string.restore_preview_no_audio), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.restore_preview_impact), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun problemText(problem: RestoreProblem): Int = when (problem) {
    RestoreProblem.NOT_A_BACKUP -> R.string.restore_error_not_backup
    RestoreProblem.NEWER_FORMAT, RestoreProblem.NEWER_SCHEMA -> R.string.restore_error_newer
    RestoreProblem.NO_SPACE -> R.string.restore_error_space
    RestoreProblem.TOO_LARGE -> R.string.restore_error_large
    RestoreProblem.CORRUPT, RestoreProblem.HASH_MISMATCH, RestoreProblem.UNSAFE_PATH, RestoreProblem.DATABASE_INVALID -> R.string.restore_error_damaged
}

/** Starts the app again so a confirmed restore is put in place before anything opens the database. */
fun restartApp(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    context.startActivity(Intent.makeRestartActivityTask(intent.component))
    Runtime.getRuntime().exit(0)
}
