package com.jyhklam.voi2tx.ui.maintenance

import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.maintenance.AudioDecision
import com.jyhklam.voi2tx.maintenance.AudioItem
import com.jyhklam.voi2tx.maintenance.RetentionChoices
import com.jyhklam.voi2tx.maintenance.RetentionService
import com.jyhklam.voi2tx.maintenance.StorageCategory
import com.jyhklam.voi2tx.maintenance.StorageInspector
import com.jyhklam.voi2tx.maintenance.StorageNode
import com.jyhklam.voi2tx.maintenance.StorageReport
import com.jyhklam.voi2tx.ui.stt.Card
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Storage Explorer (UI spec): space by folder with drill-down, audio retention, manual purge with preview, cache clear. */
@Composable
fun StorageScreen(
    inspector: StorageInspector,
    retention: RetentionService,
    preferences: AppPreferences,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val days by preferences.retentionDays.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<StorageReport?>(null) }
    var audio by remember { mutableStateOf<List<AudioItem>?>(null) }
    val path = remember { mutableStateListOf<Pair<String, File>>() }
    var children by remember { mutableStateOf<List<StorageNode>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var purgePreview by remember { mutableStateOf<List<AudioItem>?>(null) }
    var busy by remember { mutableStateOf(false) }

    BackHandler { if (path.isNotEmpty()) path.removeAt(path.lastIndex) else onBack() }

    LaunchedEffect(tick, days) {
        report = withContext(Dispatchers.IO) { inspector.report() }
        audio = withContext(Dispatchers.IO) { retention.review() }
    }
    val dir = path.lastOrNull()?.second
    LaunchedEffect(dir, tick) {
        children = dir?.let { d -> withContext(Dispatchers.IO) { runCatching { inspector.children(d) }.getOrDefault(emptyList()) } }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (path.isNotEmpty()) path.removeAt(path.lastIndex) else onBack() }) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
            }
            Text(
                path.lastOrNull()?.first ?: stringResource(R.string.storage_title),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            )
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            message?.let { Card { Text(it) } }
            if (dir != null) {
                Card {
                    val list = children
                    when {
                        list == null -> Text("…")
                        list.isEmpty() -> Text(stringResource(R.string.storage_empty_folder), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> list.forEach { node ->
                            SizeRow(
                                name = if (node.dir != null) node.name + "/" else node.name,
                                bytes = node.bytes, context = context,
                                detail = if (node.dir != null) pluralStringResource(R.plurals.storage_files_plural, node.files, node.files) else null,
                                onClick = node.dir?.let { d -> { path.add(node.name to d) } },
                            )
                        }
                    }
                }
            } else {

            Card {
                Text(stringResource(R.string.retention_title), fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().clickable { choosing = true }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.retention_keep_for), modifier = Modifier.weight(1f))
                    Text(retentionLabel(days), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                Text(stringResource(R.string.retention_rules), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Card {
                Text(stringResource(R.string.storage_recordings_title), fontWeight = FontWeight.SemiBold)
                val items = audio
                if (items == null) {
                    Text("…")
                } else {
                    val live = items.filter { it.decision !is AudioDecision.Removed }
                    fun count(pred: (AudioDecision) -> Boolean) = live.count { pred(it.decision) }
                    val eligible = live.filter { it.decision is AudioDecision.Expires }
                    StatusLine(stringResource(R.string.retention_status_scheduled), eligible.size)
                    StatusLine(stringResource(R.string.retention_status_processing), count { it == AudioDecision.Processing || it == AudioDecision.InUse })
                    StatusLine(stringResource(R.string.retention_status_attention), count { it == AudioDecision.NeedsAttention })
                    StatusLine(stringResource(R.string.retention_status_kept), count { it == AudioDecision.Protected })
                    StatusLine(stringResource(R.string.retention_status_removed), items.count { it.decision is AudioDecision.Removed })
                    OutlinedButton(
                        onClick = { scope.launch { purgePreview = withContext(Dispatchers.IO) { retention.purgeable() } } },
                        enabled = !busy && eligible.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.retention_purge)) }
                }
            }

            Card {
                Text(stringResource(R.string.storage_space_title), fontWeight = FontWeight.SemiBold)
                val r = report
                if (r == null) {
                    Text("…")
                } else {
                    r.categories.filter { it.bytes > 0 || it.category != StorageCategory.ROOT }.sortedByDescending { it.bytes }.forEach { node ->
                        SizeRow(
                            name = categoryName(node),
                            bytes = node.bytes, context = context,
                            detail = node.dir?.let { pluralStringResource(R.plurals.storage_files_plural, node.files, node.files) },
                            onClick = node.dir?.let { d -> { path.add(categoryName(context, node) to d) } },
                        )
                    }
                    HorizontalDivider()
                    SizeRow(stringResource(R.string.storage_total), r.dataBytes, context, bold = true)
                    SizeRow(stringResource(R.string.storage_app), r.appBytes, context)
                    Text(stringResource(R.string.storage_explorer_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            val freed = withContext(Dispatchers.IO) { inspector.clearCache() }
                            message = context.getString(R.string.storage_cache_cleared, Formatter.formatShortFileSize(context, freed))
                            busy = false
                            tick++
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.storage_clear_cache)) }
            }
            }
            Spacer(Modifier.padding(8.dp))
        }
    }

    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.retention_keep_for)) },
            text = {
                Column {
                    RetentionChoices.OPTIONS.forEach { option ->
                        Row(
                            // One target per option, announced as a radio button with its selected state.
                            Modifier.fillMaxWidth()
                                .selectable(selected = option == days, role = androidx.compose.ui.semantics.Role.RadioButton) { preferences.setRetentionDays(option); choosing = false }
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = option == days, onClick = null)
                            Text(retentionLabel(option))
                        }
                    }
                    Text(stringResource(R.string.retention_choice_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    purgePreview?.let { preview ->
        val bytes = preview.sumOf { it.row.bytes }
        AlertDialog(
            onDismissRequest = { purgePreview = null },
            title = { Text(stringResource(R.string.retention_purge)) },
            text = {
                Text(
                    if (preview.isEmpty()) stringResource(R.string.retention_purge_none)
                    else pluralStringResource(R.plurals.retention_purge_body_plural, preview.size, preview.size, Formatter.formatShortFileSize(context, bytes)),
                )
            },
            confirmButton = {
                if (preview.isNotEmpty()) {
                    TextButton(onClick = {
                        purgePreview = null
                        scope.launch {
                            busy = true
                            val result = withContext(Dispatchers.IO) { retention.purge(preview.map { it.row.assetId }) }
                            message = context.resources.getQuantityString(
                                R.plurals.retention_purged_plural, result.removed, result.removed, Formatter.formatShortFileSize(context, result.bytes),
                            )
                            busy = false
                            tick++
                        }
                    }) { Text(stringResource(R.string.remove)) }
                }
            },
            dismissButton = { TextButton(onClick = { purgePreview = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
fun retentionLabel(days: Int): String = when (days) {
    RetentionChoices.FOREVER -> stringResource(R.string.retention_forever)
    0 -> stringResource(R.string.retention_immediately)
    else -> pluralStringResource(R.plurals.retention_days_plural, days, days)
}

@Composable
private fun categoryName(node: StorageNode): String = categoryName(LocalContext.current, node)

private fun categoryName(context: Context, node: StorageNode): String = context.getString(
    when (node.category) {
        StorageCategory.DATABASE -> R.string.storage_database
        StorageCategory.CACHE -> R.string.storage_cache
        StorageCategory.OTHER -> R.string.storage_other_app
        StorageCategory.APP -> R.string.storage_app
        StorageCategory.ROOT -> when (node.root) {
            StorageRoot.MODELS -> R.string.storage_models
            StorageRoot.RECORDINGS -> R.string.storage_recordings
            StorageRoot.ATTACHMENTS -> R.string.storage_photos
            StorageRoot.INDEXES -> R.string.storage_indexes
            StorageRoot.CONFIGURATION -> R.string.storage_configuration
            StorageRoot.BACKUPS -> R.string.storage_backups
            StorageRoot.EXPORTS -> R.string.storage_exports
            StorageRoot.DOWNLOADS -> R.string.storage_downloads
            else -> R.string.storage_diagnostics
        }
    },
)

@Composable
private fun StatusLine(label: String, count: Int) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(count.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SizeRow(name: String, bytes: Long, context: Context, bold: Boolean = false, detail: String? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(Formatter.formatShortFileSize(context, bytes), fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
    }
}
