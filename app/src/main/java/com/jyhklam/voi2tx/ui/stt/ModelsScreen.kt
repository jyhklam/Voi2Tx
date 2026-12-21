package com.jyhklam.voi2tx.ui.stt

import android.net.Uri
import android.provider.OpenableColumns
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.jyhklam.voi2tx.models.ModelItem
import com.jyhklam.voi2tx.models.ModelOrigin
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.ModelStatus
import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.models.SmokeTestFailedException
import com.jyhklam.voi2tx.models.UnverifiedModelException
import com.jyhklam.voi2tx.stt.EngineProblem
import com.jyhklam.voi2tx.stt.SpeechEngine
import kotlinx.coroutines.launch

/** Speech-to-text models: download, use, switch back, remove, or import a file (R11). */
@Composable
fun ModelsScreen(
    models: ModelRepository,
    engine: SpeechEngine,
    preferences: AppPreferences,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by remember { models.observeModels() }.collectAsStateWithLifecycle(emptyList())
    val items = all.filter { it.task == ModelTask.STT }
    val speakerItems = all.filter { it.task == ModelTask.SPEAKER_SEGMENTATION || it.task == ModelTask.SPEAKER_VOICE }
    val wifiOnly by preferences.wifiOnly.collectAsStateWithLifecycle()
    val language by preferences.sttLanguage.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    var confirmImported by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmRemove by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val problem = remember { engine.problem() }

    fun describe(e: Throwable): String = when (e) {
        is InsufficientStorageException -> context.getString(R.string.model_error_space, Formatter.formatShortFileSize(context, e.neededBytes))
        is ModelIncompatibleException -> if (e.problem != null) context.getString(R.string.model_error_phone) else context.getString(R.string.model_error_format)
        is ModelInUseException -> context.getString(R.string.model_error_in_use)
        is UnverifiedModelException -> context.getString(R.string.model_error_unverified)
        is SmokeTestFailedException -> context.getString(R.string.model_error_smoke)
        else -> context.getString(R.string.model_error_generic)
    }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = runCatching { block() }.exceptionOrNull()?.let(::describe)
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "model.bin"
            act {
                val stream = context.contentResolver.openInputStream(uri) ?: error("Cannot open file")
                val item = models.importModel(stream, name.substringBeforeLast('.'))
                if (item.origin == ModelOrigin.IMPORTED && !item.acknowledged) confirmImported = item.modelId + "|" + item.version
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.models_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.models_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (problem != null) {
                Card {
                    Text(
                        stringResource(if (problem == EngineProblem.UNSUPPORTED_CPU) R.string.models_cpu_unsupported else R.string.models_abi_unsupported),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            message?.let { Card { Text(it, color = MaterialTheme.colorScheme.error) } }

            Card {
                Text(stringResource(R.string.models_language), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.models_language_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LANGUAGES.forEach { (code, label) ->
                        FilterChip(selected = language == code, onClick = { preferences.setSttLanguage(code) }, label = { Text(stringResource(label)) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.models_wifi_only), fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.models_wifi_only_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = wifiOnly, onCheckedChange = { preferences.setWifiOnly(it) })
                }
            }

            items.forEach { item ->
                ModelCard(
                    item = item,
                    busy = busy,
                    onDownload = { act { models.requestDownload(item.modelId, item.version, wifiOnly) } },
                    onCancel = { act { models.cancelDownload(item.modelId, item.version) } },
                    onUse = {
                        if (item.origin == ModelOrigin.IMPORTED && !item.acknowledged) confirmImported = item.modelId + "|" + item.version
                        else act { models.activate(item.modelId, item.version) }
                    },
                    onRemove = { confirmRemove = item.modelId + "|" + item.version },
                )
            }

            if (speakerItems.isNotEmpty()) {
                SpeakerVoicesCard(
                    items = speakerItems,
                    busy = busy,
                    onDownload = { act { models.requestSpeakerVoices(wifiOnly) } },
                    onCancel = { act { speakerItems.forEach { models.cancelDownload(it.modelId, it.version) } } },
                )
            }

            OutlinedButton(onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) }, enabled = problem == null && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.models_import))
            }
            Text(stringResource(R.string.models_import_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.models_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.padding(8.dp))
        }
    }

    confirmImported?.let { key ->
        val (id, version) = key.split('|')
        AlertDialog(
            onDismissRequest = { confirmImported = null },
            title = { Text(stringResource(R.string.models_unverified_title)) },
            text = { Text(stringResource(R.string.models_unverified_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmImported = null
                    act {
                        models.acknowledge(id, version)
                        models.activate(id, version)
                    }
                }) { Text(stringResource(R.string.models_unverified_accept)) }
            },
            dismissButton = { TextButton(onClick = { confirmImported = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    confirmRemove?.let { key ->
        val (id, version) = key.split('|')
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.models_remove_title)) },
            text = { Text(stringResource(R.string.models_remove_body)) },
            confirmButton = {
                TextButton(onClick = { confirmRemove = null; act { models.remove(id, version) } }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private val LANGUAGES = listOf(
    null to R.string.lang_auto,
    "en" to R.string.lang_english,
    "zh" to R.string.lang_chinese,
    "ms" to R.string.lang_malay,
)

@Composable
internal fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
internal fun ModelCard(
    item: ModelItem,
    busy: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onUse: () -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (item.catalog?.recommended == true) Text(stringResource(R.string.models_recommended), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        }
        val facts = buildList {
            add(Formatter.formatShortFileSize(context, item.bytes))
            item.catalog?.let { add(stringResource(R.string.models_licence, it.licenseId)) }
            if (item.origin == ModelOrigin.IMPORTED) add(stringResource(R.string.models_unverified))
        }
        Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        item.catalog?.let { Text(stringResource(modelDescription(it.modelId)), style = MaterialTheme.typography.bodySmall) }
        Text(statusText(item), style = MaterialTheme.typography.bodyMedium, fontWeight = if (item.active) FontWeight.SemiBold else FontWeight.Normal)
        if (item.status == ModelStatus.DOWNLOADING || item.status == ModelStatus.PAUSED) {
            LinearProgressIndicator(
                progress = { if (item.bytes > 0) item.downloadedBytes.toFloat() / item.bytes else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (item.status) {
                ModelStatus.AVAILABLE, ModelStatus.FAILED ->
                    if (item.catalog != null) Button(onClick = onDownload, enabled = !busy) { Text(stringResource(R.string.models_download)) }
                ModelStatus.DOWNLOADING, ModelStatus.PAUSED, ModelStatus.VERIFYING ->
                    OutlinedButton(onClick = onCancel, enabled = !busy) { Text(stringResource(R.string.cancel)) }
                ModelStatus.READY -> {
                    Button(onClick = onUse, enabled = !busy) { Text(stringResource(R.string.models_use)) }
                    Spacer(Modifier.width(4.dp))
                    OutlinedButton(onClick = onRemove, enabled = !busy) { Text(stringResource(R.string.remove)) }
                }
                ModelStatus.ACTIVE, ModelStatus.INCOMPATIBLE, ModelStatus.REMOVING -> Unit
            }
            if (item.status == ModelStatus.FAILED && item.catalog == null) {
                OutlinedButton(onClick = onRemove, enabled = !busy) { Text(stringResource(R.string.remove)) }
            }
        }
    }
}

/** Both speaker models shown and downloaded as one: "Speaker voices" (v1.2). */
@Composable
private fun SpeakerVoicesCard(items: List<ModelItem>, busy: Boolean, onDownload: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val total = items.sumOf { it.bytes }
    val done = items.sumOf { if (it.status == ModelStatus.DOWNLOADING || it.status == ModelStatus.PAUSED) it.downloadedBytes else if (it.status in INSTALLED) it.bytes else 0L }
    val installed = items.all { it.status in INSTALLED }
    val downloading = items.any { it.status == ModelStatus.DOWNLOADING || it.status == ModelStatus.PAUSED || it.status == ModelStatus.VERIFYING }
    Card {
        Text(stringResource(R.string.speaker_voices), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val licences = items.mapNotNull { it.catalog?.licenseId }.distinct().joinToString(", ")
        Text(
            listOf(Formatter.formatShortFileSize(context, total), stringResource(R.string.models_licence, licences)).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.speakers_download_body), style = MaterialTheme.typography.bodySmall)
        when {
            installed -> Text(stringResource(R.string.models_status_ready), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            downloading -> {
                Text(
                    stringResource(R.string.models_status_downloading, Formatter.formatShortFileSize(context, done), Formatter.formatShortFileSize(context, total)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(progress = { if (total > 0) done.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = onCancel, enabled = !busy) { Text(stringResource(R.string.cancel)) }
            }
            else -> {
                if (items.any { it.status == ModelStatus.FAILED }) Text(stringResource(R.string.models_status_failed), color = MaterialTheme.colorScheme.error)
                Button(onClick = onDownload, enabled = !busy) { Text(stringResource(R.string.speakers_download)) }
            }
        }
    }
}

private val INSTALLED = setOf(ModelStatus.READY, ModelStatus.ACTIVE)

@Composable
private fun statusText(item: ModelItem): String {
    val context = LocalContext.current
    return when (item.status) {
        ModelStatus.AVAILABLE -> stringResource(R.string.models_status_available)
        ModelStatus.DOWNLOADING -> stringResource(
            R.string.models_status_downloading,
            Formatter.formatShortFileSize(context, item.downloadedBytes),
            Formatter.formatShortFileSize(context, item.bytes),
        )
        ModelStatus.PAUSED -> stringResource(
            if (item.error == ModelRepository.ERROR_NETWORK) R.string.models_status_waiting_network else R.string.models_status_paused,
        )
        ModelStatus.VERIFYING -> stringResource(R.string.models_status_verifying)
        ModelStatus.READY -> if (item.error == ModelRepository.ERROR_SMOKE) stringResource(R.string.model_error_smoke) else stringResource(R.string.models_status_ready)
        ModelStatus.ACTIVE -> stringResource(R.string.models_status_active)
        ModelStatus.FAILED -> stringResource(
            when (item.error) {
                ModelRepository.ERROR_CHECKSUM -> R.string.models_status_failed_checksum
                ModelRepository.ERROR_MISSING -> R.string.models_status_failed_missing
                else -> R.string.models_status_failed
            },
        )
        ModelStatus.INCOMPATIBLE -> stringResource(R.string.models_status_incompatible)
        ModelStatus.REMOVING -> stringResource(R.string.models_status_removing)
    }
}

private fun modelDescription(modelId: String): Int = when (modelId) {
    "whisper-tiny-q5_1" -> R.string.model_desc_tiny
    "whisper-base-q5_1" -> R.string.model_desc_base
    "qwen3-0.6b-q8_0" -> R.string.model_desc_qwen_lite
    "qwen3-1.7b-q4_k_m" -> R.string.model_desc_qwen_balanced
    "qwen3-4b-q4_k_m" -> R.string.model_desc_qwen_advanced
    "multilingual-e5-small-q8_0" -> R.string.model_desc_e5
    else -> R.string.model_desc_small
}
