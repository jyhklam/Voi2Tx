package com.jyhklam.voi2tx.ui.ai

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.AppContainer
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.ai.AnthropicProvider
import com.jyhklam.voi2tx.ai.ExtractionContract
import com.jyhklam.voi2tx.ai.ExtractionRequest
import com.jyhklam.voi2tx.ai.ProviderException
import com.jyhklam.voi2tx.ai.ProviderKind
import com.jyhklam.voi2tx.ai.RemoteConfig
import com.jyhklam.voi2tx.ai.remoteProvider
import com.jyhklam.voi2tx.data.AiMode
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.data.SecretStore
import com.jyhklam.voi2tx.models.InsufficientStorageException
import com.jyhklam.voi2tx.models.ModelIncompatibleException
import com.jyhklam.voi2tx.models.ModelOrigin
import com.jyhklam.voi2tx.models.ModelRepository
import com.jyhklam.voi2tx.models.ModelTask
import com.jyhklam.voi2tx.models.ModelWorkScheduler
import com.jyhklam.voi2tx.models.SmokeTestFailedException
import com.jyhklam.voi2tx.ui.stt.Card
import com.jyhklam.voi2tx.ui.stt.ModelCard
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/** AI sorting: off, on this phone, or with a provider the person sets up (R10, R15). */
@Composable
fun AiSettingsScreen(
    models: ModelRepository,
    preferences: AppPreferences,
    secrets: SecretStore,
    scheduler: ModelWorkScheduler,
    onRetryFailed: suspend () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mode by preferences.aiMode.collectAsStateWithLifecycle()
    val saved by preferences.provider.collectAsStateWithLifecycle()
    val wifiOnly by preferences.wifiOnly.collectAsStateWithLifecycle()
    val all by remember { models.observeModels() }.collectAsStateWithLifecycle(emptyList())
    val llms = all.filter { it.task == ModelTask.LLM }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmCloud by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by rememberSaveable { mutableStateOf<String?>(null) }
    val localProblem = remember { models.problemFor(ModelTask.LLM) }

    // Provider form, starting from what is saved.
    var kind by rememberSaveable { mutableStateOf(saved?.kind ?: ProviderKind.ANTHROPIC) }
    var baseUrl by rememberSaveable { mutableStateOf(saved?.baseUrl ?: "") }
    var model by rememberSaveable { mutableStateOf(saved?.model ?: "") }
    var selfHosted by rememberSaveable { mutableStateOf(saved?.selfHosted ?: false) }
    var key by remember { mutableStateOf("") }
    val hasKey = remember(saved) { secrets.get(AppContainer.PROVIDER_KEY) != null }

    fun formConfig() = RemoteConfig(kind, baseUrl.trim(), model.trim(), selfHosted && kind == ProviderKind.OPENAI_COMPATIBLE)

    fun act(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = runCatching { block() }.exceptionOrNull()?.let { e ->
                when (e) {
                    is InsufficientStorageException -> context.getString(R.string.model_error_space, Formatter.formatShortFileSize(context, e.neededBytes))
                    is ModelIncompatibleException -> context.getString(R.string.ai_local_unsupported)
                    is SmokeTestFailedException -> context.getString(R.string.model_error_smoke)
                    is com.jyhklam.voi2tx.models.ModelInUseException -> context.getString(R.string.model_error_in_use)
                    is ProviderException -> context.getString(R.string.ai_test_failed, e.category, e.message ?: "")
                    else -> context.getString(R.string.model_error_generic)
                }
            }
            busy = false
        }
    }

    fun setMode(m: AiMode) {
        preferences.setAiMode(m)
        scheduler.processQueue()
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.ai_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.ai_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            message?.let { Card { Text(it, color = MaterialTheme.colorScheme.error) } }

            Card {
                Text(stringResource(R.string.ai_mode), fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == AiMode.OFF, onClick = { setMode(AiMode.OFF) }, label = { Text(stringResource(R.string.ai_mode_off)) })
                    FilterChip(selected = mode == AiMode.LOCAL, onClick = { setMode(AiMode.LOCAL) }, label = { Text(stringResource(R.string.ai_mode_local)) })
                    FilterChip(
                        selected = mode == AiMode.PROVIDER,
                        onClick = { if (saved == null) message = context.getString(R.string.ai_provider_needed) else if (mode != AiMode.PROVIDER) confirmCloud = true },
                        label = { Text(stringResource(R.string.ai_mode_provider)) },
                    )
                }
                Text(
                    stringResource(
                        when (mode) {
                            AiMode.OFF -> R.string.ai_mode_off_hint
                            AiMode.LOCAL -> R.string.ai_mode_local_hint
                            AiMode.PROVIDER -> R.string.ai_mode_provider_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = { act { onRetryFailed() } }, enabled = !busy) { Text(stringResource(R.string.ai_retry_failed)) }
            }

            Text(stringResource(R.string.ai_local_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (localProblem != null) Card { Text(stringResource(R.string.ai_local_unsupported), color = MaterialTheme.colorScheme.error) }
            llms.forEach { item ->
                ModelCard(
                    item = item,
                    busy = busy,
                    onDownload = { act { models.requestDownload(item.modelId, item.version, wifiOnly) } },
                    onCancel = { act { models.cancelDownload(item.modelId, item.version) } },
                    onUse = { if (item.origin == ModelOrigin.TRUSTED) act { models.activate(item.modelId, item.version) } },
                    onRemove = { confirmRemove = item.modelId + "|" + item.version },
                )
            }
            Text(stringResource(R.string.ai_local_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text(stringResource(R.string.ai_provider_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Card {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PROVIDERS.forEach { (k, label) ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(stringResource(label)) })
                    }
                }
                if (kind == ProviderKind.OPENAI_COMPATIBLE) {
                    OutlinedTextField(
                        value = baseUrl, onValueChange = { baseUrl = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.ai_provider_url)) },
                        placeholder = { Text("https://api.openai.com/v1") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                }
                OutlinedTextField(
                    value = model, onValueChange = { model = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.ai_provider_model)) },
                    placeholder = { Text(if (kind == ProviderKind.ANTHROPIC) AnthropicProvider.SUGGESTED_MODEL else stringResource(R.string.ai_provider_model_hint)) },
                )
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(if (hasKey) R.string.ai_provider_key_saved else R.string.ai_provider_key)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (kind == ProviderKind.OPENAI_COMPATIBLE) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.ai_provider_self_hosted), fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.ai_provider_self_hosted_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = selfHosted, onCheckedChange = { selfHosted = it })
                    }
                }
                Text(stringResource(R.string.ai_provider_https), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val valid = model.isNotBlank() && (kind != ProviderKind.OPENAI_COMPATIBLE || baseUrl.trim().startsWith("https://"))
                    Button(
                        enabled = valid && !busy,
                        onClick = {
                            preferences.setProvider(formConfig())
                            if (key.isNotBlank()) secrets.put(AppContainer.PROVIDER_KEY, key.trim())
                            key = ""
                            message = context.getString(R.string.ai_provider_saved)
                        },
                    ) { Text(stringResource(R.string.save)) }
                    OutlinedButton(
                        enabled = valid && !busy,
                        onClick = {
                            act {
                                val apiKey = key.trim().ifBlank { secrets.get(AppContainer.PROVIDER_KEY) }
                                // A made-up sentence, never one of the person's notes.
                                val req = ExtractionRequest("Buy milk tomorrow.", emptyList(), null, ZonedDateTime.now())
                                ExtractionContract.parse(remoteProvider(formConfig(), apiKey).extract(req) { false }, req)
                                message = context.getString(R.string.ai_test_ok)
                            }
                        },
                    ) { Text(stringResource(R.string.ai_test)) }
                    if (saved != null) {
                        TextButton(onClick = {
                            preferences.setProvider(null)
                            secrets.put(AppContainer.PROVIDER_KEY, null)
                            if (mode == AiMode.PROVIDER) setMode(AiMode.OFF)
                        }) { Text(stringResource(R.string.remove)) }
                    }
                }
            }
            Text(stringResource(R.string.ai_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.padding(8.dp))
        }
    }

    if (confirmCloud) {
        AlertDialog(
            onDismissRequest = { confirmCloud = false },
            title = { Text(stringResource(R.string.ai_cloud_title)) },
            text = { Text(stringResource(if (saved?.selfHosted == true) R.string.ai_cloud_body_self else R.string.ai_cloud_body)) },
            confirmButton = { TextButton(onClick = { confirmCloud = false; setMode(AiMode.PROVIDER) }) { Text(stringResource(R.string.ai_cloud_accept)) } },
            dismissButton = { TextButton(onClick = { confirmCloud = false }) { Text(stringResource(R.string.cancel)) } },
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

private val PROVIDERS = listOf(
    ProviderKind.ANTHROPIC to R.string.ai_provider_anthropic,
    ProviderKind.GEMINI to R.string.ai_provider_gemini,
    ProviderKind.OPENAI_COMPATIBLE to R.string.ai_provider_openai,
)
