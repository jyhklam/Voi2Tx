package com.jyhklam.voi2tx.ui.search

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.models.InsufficientStorageException
import com.jyhklam.voi2tx.models.ModelInUseException
import com.jyhklam.voi2tx.models.ModelIncompatibleException
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.models.ModelWorkScheduler
import com.jyhklam.voi2tx.models.SmokeTestFailedException
import com.jyhklam.voi2tx.search.SearchIndex
import com.jyhklam.voi2tx.ui.stt.Card
import com.jyhklam.voi2tx.ui.stt.ModelCard
import kotlinx.coroutines.launch

/** Search model and index (R10/R11): optional meaning search, coverage, and a safe rebuild. */
@Composable
fun SearchSettingsScreen(
    models: ModelRepository,
    index: SearchIndex,
    preferences: AppPreferences,
    scheduler: ModelWorkScheduler,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by remember { models.observeModels() }.collectAsStateWithLifecycle(emptyList())
    val items = all.filter { it.task == ModelTask.EMBEDDING }
    val wifiOnly by preferences.wifiOnly.collectAsStateWithLifecycle()
    val status by remember { index.observeStatus() }.collectAsStateWithLifecycle(null)
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmRemove by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmRebuild by rememberSaveable { mutableStateOf(false) }
    val problem = remember { models.problemFor(ModelTask.EMBEDDING) }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = runCatching { block() }.exceptionOrNull()?.let { e ->
                when (e) {
                    is InsufficientStorageException -> context.getString(R.string.model_error_space, Formatter.formatShortFileSize(context, e.neededBytes))
                    is ModelIncompatibleException -> context.getString(R.string.search_model_unsupported)
                    is SmokeTestFailedException -> context.getString(R.string.model_error_smoke)
                    is ModelInUseException -> context.getString(R.string.model_error_in_use)
                    else -> context.getString(R.string.model_error_generic)
                }
            }
            busy = false
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.search_settings_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.search_settings_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            message?.let { Card { Text(it, color = MaterialTheme.colorScheme.error) } }
            if (problem != null) Card { Text(stringResource(R.string.search_model_unsupported), color = MaterialTheme.colorScheme.error) }

            Card {
                Text(stringResource(R.string.search_index_title), fontWeight = FontWeight.SemiBold)
                status?.let { s ->
                    Text(stringResource(R.string.search_index_records, s.records))
                    Text(
                        if (s.modelName == null) stringResource(R.string.search_words_only)
                        else stringResource(R.string.search_index_meaning, s.embedded, s.records, s.modelName),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = { confirmRebuild = true }, enabled = !busy) { Text(stringResource(R.string.search_rebuild)) }
            }

            Text(stringResource(R.string.search_model_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            items.forEach { item ->
                ModelCard(
                    item = item,
                    busy = busy,
                    onDownload = { act { models.requestDownload(item.modelId, item.version, wifiOnly) } },
                    onCancel = { act { models.cancelDownload(item.modelId, item.version) } },
                    onUse = { act { models.activate(item.modelId, item.version) } },
                    onRemove = { confirmRemove = item.modelId + "|" + item.version },
                )
            }
            Text(stringResource(R.string.search_model_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.padding(8.dp))
        }
    }

    if (confirmRebuild) {
        AlertDialog(
            onDismissRequest = { confirmRebuild = false },
            title = { Text(stringResource(R.string.search_rebuild)) },
            text = { Text(stringResource(R.string.search_rebuild_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRebuild = false
                    act {
                        index.rebuild()
                        scheduler.processQueue()
                    }
                }) { Text(stringResource(R.string.search_rebuild_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmRebuild = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    confirmRemove?.let { k ->
        val (id, version) = k.split('|')
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.models_remove_title)) },
            text = { Text(stringResource(R.string.models_remove_body)) },
            confirmButton = { TextButton(onClick = { confirmRemove = null; act { models.remove(id, version) } }) { Text(stringResource(R.string.remove)) } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
