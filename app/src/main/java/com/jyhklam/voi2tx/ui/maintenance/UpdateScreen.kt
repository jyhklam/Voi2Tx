package com.jyhklam.voi2tx.ui.maintenance

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.maintenance.ApkCheck
import com.jyhklam.voi2tx.maintenance.ApkVerdict
import com.jyhklam.voi2tx.maintenance.ReleaseInfo
import com.jyhklam.voi2tx.maintenance.UpdateChecker
import com.jyhklam.voi2tx.models.ChecksumMismatchException
import com.jyhklam.voi2tx.models.DownloadCancelledException
import com.jyhklam.voi2tx.ui.stt.Card
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * App updates (Build and Release §3): checked only when asked, downloaded over HTTPS, checked against
 * the release's SHA-256 list, the package name, a higher version and the installed signing key,
 * then handed straight to Android's installer for the person to approve ("Download & Update").
 */
@Composable
fun UpdateScreen(
    checker: UpdateChecker,
    currentVersion: String,
    downloadDir: File,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Checks the downloaded APK (app, version, signing key); replaced in tests. */
    verify: (android.content.Context, File) -> ApkVerdict = ApkCheck::verify,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<ReleaseInfo?>(null) }
    var checked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var verdict by remember { mutableStateOf<ApkVerdict?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var cancel by remember { mutableStateOf(false) }

    BackHandler {
        cancel = true
        onBack()
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { cancel = true; onBack() }) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.update_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                Text(stringResource(R.string.update_current, currentVersion))
                Text(stringResource(R.string.update_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            verdict = null
                            apk = null
                            runCatching { withContext(Dispatchers.IO) { checker.latest() } }
                                .onSuccess { release = it; checked = true }
                                .onFailure { error = context.getString(R.string.update_error_check) }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.update_check)) }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Card { Text(it, color = MaterialTheme.colorScheme.error) } }

            val r = release
            if (checked && (r == null || !checker.isNewer(r))) {
                Card { Text(stringResource(R.string.update_none)) }
            }
            if (r != null && checker.isNewer(r)) {
                Card {
                    Text(stringResource(R.string.update_available, r.version), fontWeight = FontWeight.SemiBold)
                    if (r.prerelease) Text(stringResource(R.string.update_prerelease), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    r.apk?.let { Text(stringResource(R.string.update_size, Formatter.formatShortFileSize(context, it.size)), style = MaterialTheme.typography.bodySmall) }
                    if (r.notes.isNotBlank()) Text(r.notes.take(4000), style = MaterialTheme.typography.bodySmall)
                    progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                    if (r.apk == null) {
                        Text(stringResource(R.string.update_no_apk), color = MaterialTheme.colorScheme.error)
                    } else if (apk == null) {
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    error = null
                                    cancel = false
                                    progress = 0f
                                    val total = r.apk.size.toFloat()
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            val file = checker.download(r, downloadDir, onProgress = { progress = it / total }, isCancelled = { cancel })
                                            file to verify(context, file)
                                        }
                                    }.onSuccess { (file, v) ->
                                        verdict = v
                                        if (v == ApkVerdict.OK) {
                                            apk = file
                                            // Straight on to Android's installer (the person still confirms there);
                                            // "Install update" stays for finishing later.
                                            runCatching { if (ApkCheck.canInstall(context)) ApkCheck.install(context, file) else ApkCheck.openInstallSettings(context) }
                                        } else {
                                            file.delete()
                                        }
                                    }.onFailure { e ->
                                        error = context.getString(
                                            when (e) {
                                                is ChecksumMismatchException -> R.string.update_error_checksum
                                                is DownloadCancelledException -> R.string.update_cancelled
                                                else -> R.string.update_error_download
                                            },
                                        )
                                    }
                                    progress = null
                                    busy = false
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.update_download)) }
                    }
                    verdict?.takeIf { it != ApkVerdict.OK }?.let { v ->
                        Text(
                            stringResource(
                                when (v) {
                                    ApkVerdict.OTHER_SIGNER -> R.string.update_verdict_signer
                                    ApkVerdict.NOT_NEWER -> R.string.update_verdict_not_newer
                                    ApkVerdict.OTHER_APP -> R.string.update_verdict_other_app
                                    else -> R.string.update_verdict_not_apk
                                },
                            ),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    apk?.let { file ->
                        Text(stringResource(R.string.update_verified))
                        Button(
                            onClick = { if (ApkCheck.canInstall(context)) ApkCheck.install(context, file) else ApkCheck.openInstallSettings(context) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.update_install)) }
                        if (!ApkCheck.canInstall(context)) {
                            Text(stringResource(R.string.update_install_permission), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    OutlinedButton(
                        onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.update_open_page)) }
                }
            }
            Text(stringResource(R.string.update_models_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.padding(8.dp))
        }
    }
}
