package com.jyhklam.voi2tx.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.Voi2TxApp
import com.jyhklam.voi2tx.recording.RecordingController
import com.jyhklam.voi2tx.recording.RecordingService
import com.jyhklam.voi2tx.recording.RecordingState
import com.jyhklam.voi2tx.ui.common.NotBuiltYet
import com.jyhklam.voi2tx.ui.common.TextCaptureSheet
import com.jyhklam.voi2tx.ui.home.HomeScreen
import com.jyhklam.voi2tx.ui.home.HomeViewModel
import com.jyhklam.voi2tx.ui.recording.RecordingScreen
import com.jyhklam.voi2tx.ui.recording.SavedScreen
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme

private enum class Tab(@DrawableRes val icon: Int, val label: Int) {
    HOME(R.drawable.ic_home, R.string.tab_home),
    TOPICS(R.drawable.ic_folder, R.string.tab_topics),
    TASKS(R.drawable.ic_tasks, R.string.tab_tasks),
    ASSISTANT(R.drawable.ic_sparkle, R.string.tab_assistant),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as Voi2TxApp).container
        setContent {
            Voi2TxTheme {
                val vm: HomeViewModel = viewModel(factory = HomeViewModel.Factory(container.captures))
                App(vm)
            }
        }
    }
}

@Composable
private fun App(vm: HomeViewModel) {
    val context = LocalContext.current
    val recording by RecordingController.state.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val playingId by vm.playingId.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var typing by rememberSaveable { mutableStateOf(false) }

    val micDenied = stringResource(R.string.mic_permission_needed)
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) {
            RecordingService.start(context)
        } else {
            Toast.makeText(context, micDenied, Toast.LENGTH_LONG).show()
        }
    }
    val startRecording = {
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val wanted = buildList {
            if (!hasMic) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (hasMic && wanted.isEmpty()) RecordingService.start(context) else permissions.launch(wanted.toTypedArray())
    }

    when (val state = recording) {
        is RecordingState.Active -> Scaffold { padding ->
            RecordingScreen(
                state = state,
                onStop = { RecordingService.send(context, RecordingService.ACTION_STOP) },
                onPause = { RecordingService.send(context, RecordingService.ACTION_PAUSE) },
                onResume = { RecordingService.send(context, RecordingService.ACTION_RESUME) },
                onDiscard = { RecordingService.send(context, RecordingService.ACTION_DISCARD) },
                modifier = Modifier.padding(padding),
            )
        }
        is RecordingState.Saved -> Scaffold { padding ->
            SavedScreen(
                durationMillis = state.durationMillis,
                onRecordAnother = { RecordingController.acknowledge(); startRecording() },
                onDone = { RecordingController.acknowledge(); tab = Tab.HOME },
                modifier = Modifier.padding(padding),
            )
        }
        else -> {
            if (state is RecordingState.Failed) {
                Toast.makeText(context, state.message, Toast.LENGTH_LONG).show()
                RecordingController.acknowledge()
            }
            Scaffold(
                bottomBar = {
                    NavigationBar {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(
                                selected = tab == t,
                                onClick = { tab = t },
                                icon = { Icon(painterResource(t.icon), contentDescription = null, modifier = Modifier.size(22.dp)) },
                                label = { Text(stringResource(t.label)) },
                            )
                        }
                    }
                },
            ) { padding ->
                val m = Modifier.padding(padding)
                when (tab) {
                    Tab.HOME -> HomeScreen(
                        recent = recent,
                        playingId = playingId,
                        onRecord = startRecording,
                        onType = { typing = true },
                        onPlay = vm::togglePlay,
                        modifier = m,
                    )
                    Tab.TOPICS -> NotBuiltYet(stringResource(R.string.tab_topics), stringResource(R.string.topics_later), m)
                    Tab.TASKS -> NotBuiltYet(stringResource(R.string.tab_tasks), stringResource(R.string.tasks_later), m)
                    Tab.ASSISTANT -> NotBuiltYet(stringResource(R.string.tab_assistant), stringResource(R.string.assistant_later), m)
                }
            }
        }
    }

    if (typing) {
        TextCaptureSheet(
            onSave = { vm.saveText(it); typing = false },
            onDismiss = { typing = false },
        )
    }
}
