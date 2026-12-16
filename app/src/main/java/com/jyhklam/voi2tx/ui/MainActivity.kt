package com.jyhklam.voi2tx.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jyhklam.voi2tx.AppContainer
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.Voi2TxApp
import com.jyhklam.voi2tx.capture.CaptureIntents
import com.jyhklam.voi2tx.data.PreparedPhoto
import com.jyhklam.voi2tx.recording.RecordingController
import com.jyhklam.voi2tx.recording.RecordingService
import com.jyhklam.voi2tx.recording.RecordingState
import com.jyhklam.voi2tx.ui.capture.PhotoSourceDialog
import com.jyhklam.voi2tx.ui.capture.PlaceSheet
import com.jyhklam.voi2tx.ui.common.NotBuiltYet
import com.jyhklam.voi2tx.ui.common.TextCaptureSheet
import com.jyhklam.voi2tx.ui.home.HomeScreen
import com.jyhklam.voi2tx.ui.home.HomeViewModel
import com.jyhklam.voi2tx.ui.recording.RecordingScreen
import com.jyhklam.voi2tx.ui.recording.SavedScreen
import com.jyhklam.voi2tx.ui.settings.SettingsScreen
import com.jyhklam.voi2tx.ui.theme.Voi2TxTheme
import kotlinx.coroutines.flow.MutableStateFlow

private enum class Tab(@DrawableRes val icon: Int, val label: Int) {
    HOME(R.drawable.ic_home, R.string.tab_home),
    TOPICS(R.drawable.ic_folder, R.string.tab_topics),
    TASKS(R.drawable.ic_tasks, R.string.tab_tasks),
    ASSISTANT(R.drawable.ic_sparkle, R.string.tab_assistant),
}

/** Photo target: attach to a capture, or (empty id) make a photo-only capture. */
private const val NEW_PHOTO_CAPTURE = ""

private val PreparedPhotoSaver = listSaver<PreparedPhoto?, String>(
    save = { p -> if (p == null) emptyList() else listOf(p.captureId, p.assetId, p.relativePath, p.ownCapture.toString()) },
    restore = { l -> if (l.size == 4) PreparedPhoto(l[0], l[1], l[2], l[3].toBoolean()) else null },
)

class MainActivity : ComponentActivity() {
    /** Action from a widget, tile or shortcut, waiting to be handled by the UI. */
    private val launchAction = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) launchAction.value = intent?.action
        val container = (application as Voi2TxApp).container
        setContent {
            Voi2TxTheme {
                val vm: HomeViewModel = viewModel(factory = HomeViewModel.Factory(container.captures))
                val action by launchAction.collectAsStateWithLifecycle()
                App(vm, container, action, consumeAction = { launchAction.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        launchAction.value = intent.action
    }
}

@Composable
private fun App(vm: HomeViewModel, container: AppContainer, launchAction: String?, consumeAction: () -> Unit) {
    val context = LocalContext.current
    val recording by RecordingController.state.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val playingId by vm.playingId.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var photoTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var placeTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCamera by rememberSaveable(stateSaver = PreparedPhotoSaver) { mutableStateOf(null) }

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

    // Widget, Quick Settings tile and launcher shortcuts.
    LaunchedEffect(launchAction) {
        when (launchAction) {
            CaptureIntents.ACTION_RECORD -> if (RecordingController.state.value !is RecordingState.Active) {
                RecordingController.acknowledge()
                showSettings = false
                startRecording()
            }
            CaptureIntents.ACTION_TYPE -> {
                showSettings = false
                typing = true
            }
        }
        if (launchAction != null) consumeAction()
    }

    // Photos: the camera app writes straight into Voi2Tx's private folder through a FileProvider URI.
    val photoSaved = stringResource(R.string.photo_added)
    val photoFailed = stringResource(R.string.photo_not_saved)
    val noCamera = stringResource(R.string.no_camera_app)
    val photoResult: (Boolean) -> Unit = { ok -> Toast.makeText(context, if (ok) photoSaved else photoFailed, Toast.LENGTH_SHORT).show() }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        pendingCamera?.let { vm.completePhoto(it, taken) { ok -> if (taken) photoResult(ok) } }
        pendingCamera = null
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = photoTarget
        photoTarget = null
        if (uri != null) vm.importPhoto(target?.ifEmpty { null }, uri, context.contentResolver, photoResult)
    }
    fun takePhoto(target: String) {
        vm.preparePhoto(target.ifEmpty { null }) { prepared ->
            pendingCamera = prepared
            val file = vm.photoFile(prepared.relativePath)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            try {
                camera.launch(uri)
            } catch (_: ActivityNotFoundException) {
                vm.completePhoto(prepared, taken = false) { }
                pendingCamera = null
                Toast.makeText(context, noCamera, Toast.LENGTH_LONG).show()
            }
        }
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
                capture = recent.firstOrNull { it.id == state.captureId },
                onAddPhoto = { photoTarget = state.captureId },
                onAddPlace = { placeTarget = state.captureId },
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
            if (showSettings) {
                Scaffold { padding ->
                    SettingsScreen(
                        storage = container.storage,
                        queue = queue,
                        onBack = { showSettings = false },
                        modifier = Modifier.padding(padding),
                    )
                }
            } else {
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
                            onPhoto = { photoTarget = NEW_PHOTO_CAPTURE },
                            onPlay = vm::togglePlay,
                            onOpenSettings = { showSettings = true },
                            photoFile = vm::photoFile,
                            modifier = m,
                        )
                        Tab.TOPICS -> NotBuiltYet(stringResource(R.string.tab_topics), stringResource(R.string.topics_later), m)
                        Tab.TASKS -> NotBuiltYet(stringResource(R.string.tab_tasks), stringResource(R.string.tasks_later), m)
                        Tab.ASSISTANT -> NotBuiltYet(stringResource(R.string.tab_assistant), stringResource(R.string.assistant_later), m)
                    }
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
    photoTarget?.let { target ->
        PhotoSourceDialog(
            onCamera = { photoTarget = null; takePhoto(target) },
            onGallery = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onDismiss = { photoTarget = null },
        )
    }
    placeTarget?.let { target ->
        PlaceSheet(
            onSave = { vm.addPlace(target, it); placeTarget = null },
            onDismiss = { placeTarget = null },
        )
    }
}
