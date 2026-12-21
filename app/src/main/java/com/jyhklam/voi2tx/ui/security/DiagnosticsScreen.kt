package com.jyhklam.voi2tx.ui.security

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.diagnostics.BenchResult
import com.jyhklam.voi2tx.diagnostics.BenchStatus
import com.jyhklam.voi2tx.diagnostics.Benchmark
import com.jyhklam.voi2tx.diagnostics.DiagCategory
import com.jyhklam.voi2tx.diagnostics.Diagnostics
import com.jyhklam.voi2tx.diagnostics.DiagnosticsReport
import com.jyhklam.voi2tx.diagnostics.CrashRecord
import com.jyhklam.voi2tx.diagnostics.ExitCause
import com.jyhklam.voi2tx.diagnostics.ExitPlace
import com.jyhklam.voi2tx.diagnostics.LastExit
import com.jyhklam.voi2tx.ui.common.formatCapturedAt
import com.jyhklam.voi2tx.diagnostics.LogLevel
import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.ui.stt.Card
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Diagnostics (R16): a master switch and one switch per category, all off at first; what each holds;
 * clearing; a sanitised report to share; and the on-device speed benchmark.
 */
@Composable
fun DiagnosticsScreen(
    preferences: AppPreferences,
    diagnostics: Diagnostics,
    report: DiagnosticsReport,
    benchmark: Benchmark,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by preferences.diagnostics.collectAsStateWithLifecycle()
    var sizes by remember { mutableStateOf<Map<DiagCategory, Long>>(emptyMap()) }
    var refresh by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<BenchResult>?>(null) }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var exits by remember { mutableStateOf<List<LastExit>>(emptyList()) }
    var crashes by remember { mutableStateOf<List<CrashRecord>>(emptyList()) }
    LaunchedEffect(Unit) {
        exits = withContext(Dispatchers.IO) { report.lastExits() }
        crashes = withContext(Dispatchers.IO) { report.crashes() }
    }

    LaunchedEffect(refresh, settings) { sizes = withContext(Dispatchers.IO) { diagnostics.sizes() } }
    BackHandler(onBack = onBack)

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)!!.use { report.write(it, results.orEmpty()) } }.isSuccess
            }
            message = context.getString(if (ok) R.string.diag_report_saved else R.string.diag_report_failed)
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.diag_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                SwitchRow(stringResource(R.string.diag_master), settings.master) { preferences.setDiagnostics(settings.copy(master = it)) }
                Text(stringResource(R.string.diag_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Card {
                Text(stringResource(R.string.diag_last_closed), fontWeight = FontWeight.SemiBold)
                if (exits.isEmpty()) {
                    Text(stringResource(R.string.diag_last_closed_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                exits.take(3).forEach { e -> Text(exitLine(context.resources, e), style = MaterialTheme.typography.bodySmall) }
                crashes.firstOrNull()?.let { c ->
                    HorizontalDivider()
                    Text(stringResource(R.string.diag_crash_details), fontWeight = FontWeight.SemiBold)
                    Text(crashSummary(c), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        onClick = {
                            val text = crashes.joinToString("\n\n") { r -> (listOf(formatCapturedAt(r.at)) + r.lines).joinToString("\n") }
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("Voi2Tx crash", text))
                            message = context.getString(R.string.diag_crash_copied)
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.diag_crash_copy)) }
                }
            }
            Card {
                Text(stringResource(R.string.diag_categories), fontWeight = FontWeight.SemiBold)
                DiagCategory.entries.forEach { c ->
                    val on = c in settings.categories
                    SwitchRow(stringResource(categoryLabel(c)), on, enabled = settings.master) {
                        preferences.setDiagnostics(settings.copy(categories = if (it) settings.categories + c else settings.categories - c))
                    }
                    Text(
                        stringResource(categoryBody(c)) + " · " + Formatter.formatShortFileSize(context, sizes[c] ?: 0L),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (settings.master && DiagCategory.LOGGING in settings.categories) {
                    HorizontalDivider()
                    Text(stringResource(R.string.diag_level), fontWeight = FontWeight.SemiBold)
                    Column(Modifier.selectableGroup()) {
                        listOf(LogLevel.ERROR, LogLevel.WARN, LogLevel.INFO).forEach { level ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .selectable(settings.level == level, role = Role.RadioButton) { preferences.setDiagnostics(settings.copy(level = level)) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = settings.level == level, onClick = null)
                                Text(stringResource(levelLabel(level)), Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            }
            Card {
                Text(stringResource(R.string.diag_collected), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.diag_collected_body), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { exporter.launch("voi2tx-diagnostics.json") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.diag_export))
                }
                OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.diag_clear))
                }
            }
            Card {
                Text(stringResource(R.string.bench_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.bench_explain), style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = {
                        scope.launch {
                            running = true
                            message = null
                            results = withContext(Dispatchers.Default) { benchmark.runAll() }
                            running = false
                        }
                    },
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.bench_run)) }
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                results?.let { list ->
                    list.forEach { r -> Text(benchLine(r)) }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { Benchmark.save(list, diagnostics.benchmarkDir(), System.currentTimeMillis()) }
                                message = context.getString(R.string.bench_saved)
                                refresh++
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.bench_save)) }
                    Text(stringResource(R.string.bench_not_kept), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            message?.let { Card { Text(it) } }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.diag_clear_title)) },
            text = { Text(stringResource(R.string.diag_clear_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch {
                        withContext(Dispatchers.IO) { diagnostics.clear() }
                        message = context.getString(R.string.diag_cleared)
                        refresh++
                    }
                }) { Text(stringResource(R.string.diag_clear)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** When, the error type, and the first place in Voi2Tx's own code it went through. */
internal fun crashSummary(c: CrashRecord): String {
    val ours = c.lines.firstOrNull { it.startsWith("at com.jyhklam.") } ?: c.lines.getOrNull(1).orEmpty()
    return listOf(formatCapturedAt(c.at), c.lines.firstOrNull().orEmpty().substringAfterLast('.'), ours.removePrefix("at com.jyhklam.voi2tx.")).filter { it.isNotBlank() }.joinToString(" · ")
}

internal fun exitLine(res: android.content.res.Resources, e: LastExit): String {
    val cause = res.getString(
        when (e.cause) {
            ExitCause.LOW_MEMORY -> R.string.exit_low_memory
            ExitCause.CRASH -> R.string.exit_crash
            ExitCause.NOT_RESPONDING -> R.string.exit_not_responding
            ExitCause.STOPPED_BY_SYSTEM -> R.string.exit_stopped_by_system
            ExitCause.STOPPED_BY_PERSON -> R.string.exit_stopped_by_person
            ExitCause.UPDATED -> R.string.exit_updated
            ExitCause.CLOSED_NORMALLY -> R.string.exit_closed_normally
            ExitCause.OTHER -> R.string.exit_other
        },
    )
    val parts = mutableListOf(cause, formatCapturedAt(e.at), res.getString(
            when (e.place) {
                ExitPlace.ON_SCREEN -> R.string.exit_on_screen
                ExitPlace.BACKGROUND_WORK -> R.string.exit_background_work
                ExitPlace.BACKGROUND -> R.string.exit_in_background
            },
        ))
    e.memoryMb?.let { parts += res.getString(R.string.exit_memory, it) }
    return parts.joinToString(" · ")
}

private fun categoryLabel(c: DiagCategory) = when (c) {
    DiagCategory.PERFORMANCE -> R.string.diag_cat_performance
    DiagCategory.LOGGING -> R.string.diag_cat_logging
    DiagCategory.USAGE -> R.string.diag_cat_usage
    DiagCategory.TECHNICAL -> R.string.diag_cat_technical
}

private fun categoryBody(c: DiagCategory) = when (c) {
    DiagCategory.PERFORMANCE -> R.string.diag_cat_performance_body
    DiagCategory.LOGGING -> R.string.diag_cat_logging_body
    DiagCategory.USAGE -> R.string.diag_cat_usage_body
    DiagCategory.TECHNICAL -> R.string.diag_cat_technical_body
}

private fun levelLabel(l: LogLevel) = when (l) {
    LogLevel.ERROR -> R.string.diag_level_error
    LogLevel.WARN -> R.string.diag_level_warn
    else -> R.string.diag_level_info
}

@Composable
private fun benchLine(r: BenchResult): String {
    val task = stringResource(
        when (r.task) {
            ModelTask.STT -> R.string.bench_stt
            ModelTask.LLM -> R.string.bench_llm
            ModelTask.EMBEDDING -> R.string.bench_embed
            ModelTask.SPEAKER_SEGMENTATION, ModelTask.SPEAKER_VOICE -> R.string.speaker_voices
        },
    )
    return when (r.status) {
        BenchStatus.NOT_INSTALLED -> stringResource(R.string.bench_not_installed, task)
        BenchStatus.FAILED -> stringResource(R.string.bench_failed, task)
        BenchStatus.OK -> stringResource(
            when (r.task) {
                ModelTask.STT -> R.string.bench_result_stt
                ModelTask.LLM -> R.string.bench_result_llm
                ModelTask.EMBEDDING -> R.string.bench_result_embed
                ModelTask.SPEAKER_SEGMENTATION, ModelTask.SPEAKER_VOICE -> R.string.bench_result_speakers
            },
            task, r.score, r.loadMillis, r.runMillis,
        )
    }
}
