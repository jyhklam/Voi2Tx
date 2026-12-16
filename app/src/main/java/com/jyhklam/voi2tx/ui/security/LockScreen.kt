package com.jyhklam.voi2tx.ui.security

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.recording.RecordingController
import com.jyhklam.voi2tx.recording.RecordingService
import com.jyhklam.voi2tx.recording.RecordingState
import com.jyhklam.voi2tx.security.AppLock

/**
 * Covers the app while it is locked. It shows nothing from the person's notes; it only offers
 * unlocking and quick capture (start, or stop and save, a recording), which reveal nothing.
 */
@Composable
fun LockScreen(
    activity: FragmentActivity,
    lock: AppLock,
    preferences: AppPreferences,
    onRecord: () -> Unit,
) {
    val context = LocalContext.current
    val recording by RecordingController.state.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    val title = stringResource(R.string.lock_prompt_title)
    val subtitle = stringResource(R.string.lock_prompt_subtitle)
    val unavailable = stringResource(R.string.lock_unavailable_turned_off)

    fun unlock() {
        // Never lock the person out: if the phone no longer has a screen lock, the app lock cannot work.
        if (!AppLock.available(context)) {
            preferences.setAppLock(false)
            lock.disabled()
            message = unavailable
            return
        }
        AppLock.prompt(activity, title, subtitle) { ok -> if (ok) lock.unlocked() }
    }

    LaunchedEffect(Unit) { if (recording !is RecordingState.Active) unlock() }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            // Swallows touches so nothing underneath can be reached.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .safeDrawingPadding()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.lock_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.lock_body),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = { unlock() }) { Text(stringResource(R.string.lock_unlock)) }
        Spacer(Modifier.height(12.dp))
        if (recording is RecordingState.Active) {
            FilledTonalButton(onClick = { RecordingService.send(context, RecordingService.ACTION_STOP) }) {
                Text(stringResource(R.string.lock_stop_recording))
            }
        } else {
            FilledTonalButton(onClick = onRecord) { Text(stringResource(R.string.lock_record)) }
        }
        message?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}
