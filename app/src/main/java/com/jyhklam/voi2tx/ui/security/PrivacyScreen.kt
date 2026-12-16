package com.jyhklam.voi2tx.ui.security

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.data.AppPreferences
import com.jyhklam.voi2tx.security.AppLock
import com.jyhklam.voi2tx.ui.stt.Card

/** Privacy settings (R15): the optional app lock and how soon it locks again. */
@Composable
fun PrivacyScreen(
    activity: FragmentActivity,
    preferences: AppPreferences,
    lock: AppLock,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val enabled by preferences.appLock.collectAsStateWithLifecycle()
    val after by preferences.lockAfterSeconds.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    val available = remember { AppLock.available(context) }
    val title = stringResource(R.string.lock_prompt_title)
    val subtitle = stringResource(R.string.lock_turn_on_subtitle)
    val noLock = stringResource(R.string.lock_no_screen_lock)

    BackHandler(onBack = onBack)

    fun setEnabled(on: Boolean) {
        message = null
        if (!on) {
            preferences.setAppLock(false)
            lock.disabled()
        } else if (!AppLock.available(context)) {
            message = noLock
        } else {
            // Proves the check works before relying on it, so the person cannot lock themselves out.
            AppLock.prompt(activity, title, subtitle) { ok -> if (ok) preferences.setAppLock(true) }
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
            Text(stringResource(R.string.privacy_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = enabled, role = Role.Switch, onValueChange = ::setEnabled),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.lock_switch), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Switch(checked = enabled, onCheckedChange = null)
                }
                Text(stringResource(R.string.lock_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!available) Text(noLock, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            if (enabled) {
                Card {
                    Text(stringResource(R.string.lock_after_title), fontWeight = FontWeight.SemiBold)
                    Column(Modifier.selectableGroup()) {
                        LOCK_AFTER_OPTIONS.forEach { seconds ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .selectable(selected = after == seconds, role = Role.RadioButton) { preferences.setLockAfterSeconds(seconds) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = after == seconds, onClick = null)
                                Text(lockAfterLabel(seconds), Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            }
            Card {
                Text(stringResource(R.string.privacy_what_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.privacy_what_body), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

val LOCK_AFTER_OPTIONS = listOf(30, 60, 300, 900)

@Composable
private fun lockAfterLabel(seconds: Int): String =
    if (seconds < 60) pluralStringResource(R.plurals.lock_after_seconds, seconds, seconds)
    else pluralStringResource(R.plurals.lock_after_minutes, seconds / 60, seconds / 60)
