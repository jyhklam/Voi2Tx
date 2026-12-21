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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.toMutableStateList
import com.jyhklam.voi2tx.ui.knowledge.CaptureContext
import com.jyhklam.voi2tx.ui.knowledge.EntryComposerSheet
import com.jyhklam.voi2tx.ui.knowledge.EntryDetailScreen
import com.jyhklam.voi2tx.ui.knowledge.HistoryScreen
import com.jyhklam.voi2tx.ui.knowledge.InboxScreen
import com.jyhklam.voi2tx.ui.knowledge.KnowledgeOps
import com.jyhklam.voi2tx.ui.knowledge.LocalKnowledgeOps
import com.jyhklam.voi2tx.ui.knowledge.TopicDetailScreen
import com.jyhklam.voi2tx.ui.knowledge.TopicsScreen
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
import com.jyhklam.voi2tx.ui.common.TextCaptureSheet
import com.jyhklam.voi2tx.ui.home.HomeScreen
import com.jyhklam.voi2tx.ui.home.HomeViewModel
import com.jyhklam.voi2tx.ui.recording.RecordingScreen
import com.jyhklam.voi2tx.ui.recording.SavedScreen
import com.jyhklam.voi2tx.ui.assistant.AssistantScreen
import com.jyhklam.voi2tx.ui.search.SearchScreen
import com.jyhklam.voi2tx.ui.search.SearchSettingsScreen
import com.jyhklam.voi2tx.ui.settings.SettingsScreen
import com.jyhklam.voi2tx.ui.stt.ModelsScreen
import com.jyhklam.voi2tx.ui.tasks.TasksScreen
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

private val CaptureContextSaver = listSaver<CaptureContext?, String>(
    save = { c -> if (c == null) emptyList() else listOf(c.topicId.orEmpty(), c.entryId.orEmpty(), c.label.orEmpty()) },
    restore = { l -> if (l.size == 3) CaptureContext(l[0].ifEmpty { null }, l[1].ifEmpty { null }, l[2].ifEmpty { null }) else null },
)

/** A camera photo reserved during a meeting recording, kept across the activity being recreated. */
private val PendingPhotoMarkSaver = listSaver<com.jyhklam.voi2tx.recording.PendingPhotoMark?, String>(
    save = { p -> if (p == null) emptyList() else listOf(p.photo.captureId, p.photo.assetId, p.photo.relativePath, p.photo.ownCapture.toString(), p.atMillis.toString()) },
    restore = { l ->
        if (l.size == 5) com.jyhklam.voi2tx.recording.PendingPhotoMark(PreparedPhoto(l[0], l[1], l[2], l[3].toBoolean()), l[4].toLong()) else null
    },
)

/** A meeting's type and title waiting for a permission or a file to be picked. */
private fun encodeMeeting(type: com.jyhklam.voi2tx.domain.MeetingType, title: String?) = type.name + "\n" + title.orEmpty()

private fun decodeMeeting(s: String): Pair<com.jyhklam.voi2tx.domain.MeetingType, String?> =
    (runCatching { com.jyhklam.voi2tx.domain.MeetingType.valueOf(s.substringBefore('\n')) }.getOrNull() ?: com.jyhklam.voi2tx.domain.MeetingType.MEETING) to
        s.substringAfter('\n', "").ifEmpty { null }

private val PreparedPhotoSaver = listSaver<PreparedPhoto?, String>(
    save = { p -> if (p == null) emptyList() else listOf(p.captureId, p.assetId, p.relativePath, p.ownCapture.toString()) },
    restore = { l -> if (l.size == 4) PreparedPhoto(l[0], l[1], l[2], l[3].toBoolean()) else null },
)

class MainActivity : androidx.fragment.app.FragmentActivity() {
    /** Action from a widget, tile or shortcut, waiting to be handled by the UI. */
    private val launchAction = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) launchAction.value = actionOf(intent)
        val container = (application as Voi2TxApp).container
        setContent {
            Voi2TxTheme {
                val vm: HomeViewModel = viewModel(factory = HomeViewModel.Factory(container.captures, container.knowledge, container.tasks, container.captureDeletion, container.transcription, container.transcriptionProgress))
                val action by launchAction.collectAsStateWithLifecycle()
                val locked by container.appLock.locked.collectAsStateWithLifecycle()
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    // While locked, the app underneath is hidden from screen readers as well as from view.
                    androidx.compose.foundation.layout.Box(
                        if (locked) androidx.compose.ui.Modifier.clearAndSetSemantics { } else androidx.compose.ui.Modifier,
                    ) {
                        App(vm, container, action, consumeAction = { launchAction.value = null })
                    }
                    if (locked) {
                        com.jyhklam.voi2tx.ui.security.LockScreen(
                            activity = this@MainActivity,
                            lock = container.appLock,
                            preferences = container.preferences,
                            onRecord = { launchAction.value = com.jyhklam.voi2tx.capture.CaptureIntents.ACTION_RECORD },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val container = (application as Voi2TxApp).container
        container.appLock.onForeground()
        // With the lock on, the app's screen is not kept as a preview in the recent apps list (Android 13+).
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!container.preferences.appLock.value)
    }

    override fun onStop() {
        super.onStop()
        // Turning or unfolding the phone recreates the activity; that is not leaving the app.
        if (!isChangingConfigurations) (application as Voi2TxApp).container.appLock.onBackground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        launchAction.value = actionOf(intent)
    }

    private fun actionOf(intent: Intent?): String? {
        val entry = intent?.getStringExtra(EXTRA_OPEN_ENTRY)
        return if (entry != null) OPEN_ENTRY_PREFIX + entry else intent?.action
    }

    companion object {
        /** Extra naming an entry (usually a task) to open, from a reminder notification. */
        const val EXTRA_OPEN_ENTRY = "openEntry"
        const val ACTION_OPEN_TASKS = "com.jyhklam.voi2tx.action.OPEN_TASKS"
        internal const val OPEN_ENTRY_PREFIX = "open-entry:"
    }
}

@Composable
private fun App(vm: HomeViewModel, container: AppContainer, launchAction: String?, consumeAction: () -> Unit) {
    val context = LocalContext.current
    val recording by RecordingController.state.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val playingId by vm.playingId.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    val sttProgress by vm.progress.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    // The recording open in the play-or-read sheet, and the one waiting for "also delete notes?".
    var openCaptureId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<Pair<String, com.jyhklam.voi2tx.data.LinkedCounts>?>(null) }
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var photoTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var placeTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCamera by rememberSaveable(stateSaver = PreparedPhotoSaver) { mutableStateOf(null) }
    // Meetings: their list and page, recording with bookmarks and photos, importing audio.
    val meetingsVm: com.jyhklam.voi2tx.ui.meetings.MeetingsViewModel = viewModel(
        factory = com.jyhklam.voi2tx.ui.meetings.MeetingsViewModel.Factory(
            container.meetings, container.transcription, container.captureDeletion, container.transcriptionProgress,
            container.meetingPlayer, container.meetingMarks, container.workScheduler, container.captures::photoFile,
            container.summaries, container.summaryProgress, container.summaryTasks, container.slidesExporter,
            container.speakerFeature,
        ),
    )
    val meetingList by meetingsVm.all.collectAsStateWithLifecycle()
    val meetingWaiting by meetingsVm.waiting.collectAsStateWithLifecycle()
    val playbackSpeed by container.preferences.playbackSpeed.collectAsStateWithLifecycle()
    val movingPictureTipSeen by container.preferences.movingPictureTipSeen.collectAsStateWithLifecycle()
    val backgroundTipSeen by container.preferences.backgroundTipSeen.collectAsStateWithLifecycle()
    // Re-read when coming back from Android's settings.
    var batteryExempt by remember { mutableStateOf(com.jyhklam.voi2tx.system.BackgroundSettings.ignoringBatteryOptimisation(context)) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                batteryExempt = com.jyhklam.voi2tx.system.BackgroundSettings.ignoringBatteryOptimisation(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val appLaunch = com.jyhklam.voi2tx.system.BackgroundSettings.hasAppLaunch(android.os.Build.MANUFACTURER)
    // Honor/Huawei stop apps even when exempt, so their card stays until dismissed; elsewhere it goes once allowed.
    val backgroundTip = when {
        backgroundTipSeen -> null
        !batteryExempt || appLaunch -> com.jyhklam.voi2tx.ui.meetings.BackgroundTip(askBattery = !batteryExempt, appLaunch = appLaunch)
        else -> null
    }
    var newMeeting by rememberSaveable { mutableStateOf(false) }
    var importMeeting by rememberSaveable { mutableStateOf(false) }
    var pendingImport by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMeeting by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMeetingPhoto by rememberSaveable(stateSaver = PendingPhotoMarkSaver) { mutableStateOf(null) }
    val topics by vm.topics.collectAsStateWithLifecycle()
    val unfiled by vm.unfiled.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val standalone by vm.standaloneReminders.collectAsStateWithLifecycle()
    val activeStt by remember { container.models.observeActiveStt() }.collectAsStateWithLifecycle(null)
    val activeLlm by remember { container.models.observeActive(com.jyhklam.voi2tx.models.ModelTask.LLM) }.collectAsStateWithLifecycle(null)
    val activeEmbedding by remember { container.models.observeActive(com.jyhklam.voi2tx.models.ModelTask.EMBEDDING) }.collectAsStateWithLifecycle(null)
    val aiMode by container.preferences.aiMode.collectAsStateWithLifecycle()
    val aiProvider by container.preferences.provider.collectAsStateWithLifecycle()
    val proposals by remember { container.extraction.observePending() }.collectAsStateWithLifecycle(emptyList())
    // Screens opened on top of the tabs: "topic:<id>", "entry:<id>", "inbox", "history", "settings", "search", ...
    val routes = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) { mutableStateListOf<String>() }
    fun open(route: String) { routes.add(route) }
    fun back() { if (routes.isNotEmpty()) routes.removeAt(routes.lastIndex) }
    // Where the next typed note or recording goes (null: no particular place).
    var typingContext by rememberSaveable(stateSaver = CaptureContextSaver) { mutableStateOf(null) }
    var pendingRecordContext by rememberSaveable(stateSaver = CaptureContextSaver) { mutableStateOf(null) }
    val snackbar = remember { SnackbarHostState() }
    // After a restore, say once how it went (the Backup screen explains more).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val outcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { container.restore.outcome() } ?: return@LaunchedEffect
        val text = context.getString(
            when (outcome) {
                com.jyhklam.voi2tx.maintenance.RestoreState.DONE -> R.string.restore_outcome_done
                com.jyhklam.voi2tx.maintenance.RestoreState.ROLLED_BACK -> R.string.restore_outcome_rolled_back
                else -> R.string.restore_outcome_failed
            },
        )
        container.restore.acknowledge()
        snackbar.showSnackbar(text, duration = androidx.compose.material3.SnackbarDuration.Long)
    }
    val scope = rememberCoroutineScope()
    val ops = remember { KnowledgeOps(container.knowledge, container.tasks, container.transcription, container.extraction, scope, snackbar, context, container.retention) }

    val micDenied = stringResource(R.string.mic_permission_needed)
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) {
            val meeting = pendingMeeting
            pendingMeeting = null
            if (meeting != null) {
                val (type, title) = decodeMeeting(meeting)
                RecordingService.startMeeting(context, type, title)
            } else {
                RecordingService.start(context, pendingRecordContext?.topicId, pendingRecordContext?.entryId)
            }
        } else {
            Toast.makeText(context, micDenied, Toast.LENGTH_LONG).show()
        }
    }
    val startRecordingIn: (CaptureContext?) -> Unit = { captureContext ->
        pendingRecordContext = captureContext
        pendingMeeting = null
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val wanted = buildList {
            if (!hasMic) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (hasMic && wanted.isEmpty()) {
            RecordingService.start(context, captureContext?.topicId, captureContext?.entryId)
        } else {
            permissions.launch(wanted.toTypedArray())
        }
    }
    val startRecording = { startRecordingIn(null) }
    val startMeetingRecording: (com.jyhklam.voi2tx.domain.MeetingType, String?) -> Unit = { type, title ->
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val wanted = buildList {
            if (!hasMic) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (hasMic && wanted.isEmpty()) {
            RecordingService.startMeeting(context, type, title)
        } else {
            pendingMeeting = encodeMeeting(type, title)
            permissions.launch(wanted.toTypedArray())
        }
    }

    // Widget, Quick Settings tile and launcher shortcuts.
    LaunchedEffect(launchAction) {
        when (launchAction) {
            CaptureIntents.ACTION_RECORD -> if (RecordingController.state.value !is RecordingState.Active) {
                RecordingController.acknowledge()
                routes.clear()
                startRecording()
            }
            CaptureIntents.ACTION_TYPE -> {
                routes.clear()
                typingContext = null
                typing = true
            }
            MainActivity.ACTION_OPEN_TASKS -> {
                routes.clear()
                tab = Tab.TASKS
            }
            else -> if (launchAction?.startsWith(MainActivity.OPEN_ENTRY_PREFIX) == true) {
                routes.clear()
                tab = Tab.TASKS
                routes.add("entry:" + launchAction.removePrefix(MainActivity.OPEN_ENTRY_PREFIX))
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

    // Photos during a meeting: the photo's moment is when Photo was tapped; a cancelled camera adds nothing.
    val meetingCamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        pendingMeetingPhoto?.let { meetingsVm.completePhoto(it, taken) }
        pendingMeetingPhoto = null
    }
    fun takeMeetingPhoto(captureId: String) {
        meetingsVm.preparePhoto(captureId) { pending ->
            pendingMeetingPhoto = pending
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", meetingsVm.photoFile(pending.photo.relativePath))
            try {
                meetingCamera.launch(uri)
            } catch (_: ActivityNotFoundException) {
                meetingsVm.completePhoto(pending, taken = false)
                pendingMeetingPhoto = null
                Toast.makeText(context, noCamera, Toast.LENGTH_LONG).show()
            }
        }
    }
    val importStarted = stringResource(R.string.import_started)
    val importEmpty = stringResource(R.string.import_empty)
    val importTooLarge = stringResource(R.string.import_too_large)
    val importUnreadable = stringResource(R.string.import_unreadable)
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pending = pendingImport
        pendingImport = null
        if (uri != null && pending != null) {
            val (type, title) = decodeMeeting(pending)
            meetingsVm.import(type, title, uri, context.contentResolver)
        }
    }
    // The outcome is read from the ViewModel, so it still shows after the phone is folded or unfolded mid-copy.
    val importResult by meetingsVm.importResult.collectAsStateWithLifecycle()
    val importing by meetingsVm.importing.collectAsStateWithLifecycle()
    LaunchedEffect(importResult) {
        val result = importResult ?: return@LaunchedEffect
        meetingsVm.importResultShown()
        val message = when (result) {
            is com.jyhklam.voi2tx.data.ImportResult.Imported -> importStarted.also { open("meeting:" + result.captureId) }
            com.jyhklam.voi2tx.data.ImportResult.Empty -> importEmpty
            com.jyhklam.voi2tx.data.ImportResult.TooLarge -> importTooLarge
            com.jyhklam.voi2tx.data.ImportResult.Unreadable -> importUnreadable
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
    val meetingDeletedText = stringResource(R.string.deleted)
    val meetingUndoText = stringResource(R.string.undo)
    val deleteMeeting: (String) -> Unit = { id ->
        meetingsVm.delete(id) { d ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = kotlinx.coroutines.withTimeoutOrNull(com.jyhklam.voi2tx.data.CaptureDeletion.UNDO_WINDOW_MILLIS) {
                    snackbar.showSnackbar(meetingDeletedText, actionLabel = meetingUndoText, duration = androidx.compose.material3.SnackbarDuration.Indefinite)
                }
                if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) meetingsVm.undo(d)
            }
        }
    }
    val bookmarkAdded = stringResource(R.string.bookmark_added)

    when (val state = recording) {
        is RecordingState.Active -> Scaffold { padding ->
            if (state.meeting) {
                val recordingMeeting by remember(state.captureId) { meetingsVm.meeting(state.captureId) }.collectAsStateWithLifecycle(null)
                val recordingMarks by remember(state.captureId) { meetingsVm.marks(state.captureId) }.collectAsStateWithLifecycle(emptyList())
                com.jyhklam.voi2tx.ui.meetings.MeetingRecordingScreen(
                    state = state,
                    title = recordingMeeting?.title.orEmpty(),
                    type = recordingMeeting?.type ?: com.jyhklam.voi2tx.domain.MeetingType.MEETING,
                    marks = recordingMarks,
                    onBookmark = { meetingsVm.bookmark(state.captureId) { Toast.makeText(context, bookmarkAdded, Toast.LENGTH_SHORT).show() } },
                    onPhoto = { takeMeetingPhoto(state.captureId) },
                    onPause = { RecordingService.send(context, RecordingService.ACTION_PAUSE) },
                    onResume = { RecordingService.send(context, RecordingService.ACTION_RESUME) },
                    onStop = { RecordingService.send(context, RecordingService.ACTION_STOP) },
                    showMovingPictureTip = !movingPictureTipSeen,
                    onTipSeen = container.preferences::setMovingPictureTipSeen,
                    modifier = Modifier.padding(padding),
                )
            } else {
                RecordingScreen(
                    state = state,
                    onStop = { RecordingService.send(context, RecordingService.ACTION_STOP) },
                    onPause = { RecordingService.send(context, RecordingService.ACTION_PAUSE) },
                    onResume = { RecordingService.send(context, RecordingService.ACTION_RESUME) },
                    onDiscard = { RecordingService.send(context, RecordingService.ACTION_DISCARD) },
                    modifier = Modifier.padding(padding),
                )
            }
        }
        // A saved meeting opens its own page in the Meetings section.
        is RecordingState.Saved -> if (state.meeting) {
            LaunchedEffect(state) {
                RecordingController.acknowledge()
                if ("meetings" !in routes) routes.add("meetings")
                routes.add("meeting:" + state.captureId)
            }
        } else Scaffold { padding ->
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
            val route = routes.lastOrNull()
            val openTopic: (String) -> Unit = { open("topic:$it") }
            val openEntry: (String) -> Unit = { open("entry:$it") }
            val typeIn: (CaptureContext) -> Unit = { typingContext = it; typing = true }
            CompositionLocalProvider(LocalKnowledgeOps provides ops) {
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbar) },
                    bottomBar = {
                        if (route == null) {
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
                        }
                    },
                ) { padding ->
                    val m = Modifier.padding(padding)
                    when {
                        route == "settings" -> SettingsScreen(
                            storage = container.storage,
                            queue = queue,
                            activeSttModel = activeStt?.displayName,
                            onOpenModels = { open("models") },
                            aiSummary = when (aiMode) {
                                com.jyhklam.voi2tx.data.AiMode.OFF -> stringResource(R.string.settings_ai_off)
                                com.jyhklam.voi2tx.data.AiMode.LOCAL -> activeLlm?.let { stringResource(R.string.settings_ai_local, it.displayName) }
                                    ?: stringResource(R.string.settings_ai_local_none)
                                com.jyhklam.voi2tx.data.AiMode.PROVIDER -> stringResource(R.string.settings_ai_provider, aiProvider?.model.orEmpty())
                            },
                            onOpenAi = { open("ai") },
                            searchSummary = activeEmbedding?.let { stringResource(R.string.settings_search_meaning, it.displayName) }
                                ?: stringResource(R.string.settings_search_words),
                            onOpenSearch = { open("search-settings") },
                            onOpenStorage = { open("storage") },
                            onOpenBackup = { open("backup") },
                            onOpenUpdates = { open("updates") },
                            onOpenPrivacy = { open("privacy") },
                            onOpenDiagnostics = { open("diagnostics") },
                            preferences = container.preferences,
                            onOpenPeople = { open("people") },
                            onBack = ::back,
                            modifier = m,
                        )
                        route == "people" -> {
                            val names = container.speakerNames
                            val people by remember { names.people() }.collectAsStateWithLifecycle(emptyList())
                            val scope = rememberCoroutineScope()
                            com.jyhklam.voi2tx.ui.settings.PeopleScreen(
                                people = people,
                                onRename = { id, name -> scope.launch { names.rename(id, name) } },
                                onMerge = { from, into -> scope.launch { names.mergePeople(from, into) } },
                                onDelete = { id -> scope.launch { names.deletePerson(id) } },
                                onForgetAll = { scope.launch { names.forgetAllVoices() } },
                                onBack = ::back,
                                modifier = m,
                            )
                        }
                        route == "storage" -> com.jyhklam.voi2tx.ui.maintenance.StorageScreen(
                            inspector = container.storageInspector,
                            retention = container.retention,
                            preferences = container.preferences,
                            onBack = ::back,
                            modifier = m,
                        )
                        route == "backup" -> com.jyhklam.voi2tx.ui.maintenance.BackupScreen(
                            backup = container.backup,
                            restore = container.restore,
                            exporter = container.exporter,
                            onBack = ::back,
                            modifier = m,
                            meetingAudioBytes = { container.database.meetingDao().meetingAudioBytes() },
                        )
                        route == "privacy" -> com.jyhklam.voi2tx.ui.security.PrivacyScreen(
                            activity = context as androidx.fragment.app.FragmentActivity,
                            preferences = container.preferences,
                            lock = container.appLock,
                            onBack = ::back,
                            modifier = m,
                        )
                        route == "diagnostics" -> com.jyhklam.voi2tx.ui.security.DiagnosticsScreen(
                            preferences = container.preferences,
                            diagnostics = container.diagnostics,
                            report = container.diagnosticsReport,
                            benchmark = container.benchmark,
                            onBack = ::back,
                            modifier = m,
                        )
                        route == "updates" -> com.jyhklam.voi2tx.ui.maintenance.UpdateScreen(
                            checker = container.updates,
                            currentVersion = container.versionName,
                            downloadDir = container.updateDir,
                            onBack = ::back,
                            modifier = m,
                        )
                        route == "models" -> ModelsScreen(
                            models = container.models,
                            engine = container.sttEngine,
                            preferences = container.preferences,
                            onBack = ::back,
                            modifier = m,
                        )
                        route == "ai" -> com.jyhklam.voi2tx.ui.ai.AiSettingsScreen(
                            models = container.models,
                            preferences = container.preferences,
                            secrets = container.secrets,
                            scheduler = container.workScheduler,
                            onRetryFailed = { container.extraction.retryFailed() },
                            onBack = ::back,
                            modifier = m,
                        )
                        route == "search" -> SearchScreen(
                            index = container.search,
                            topics = topics,
                            onBack = ::back,
                            onOpenEntry = openEntry,
                            onOpenTopic = openTopic,
                            onOpenInbox = { open("inbox") },
                            onOpenSearchSettings = { open("search-settings") },
                            onRecord = startRecordingIn,
                            onType = typeIn,
                            modifier = m,
                            onOpenMeeting = { open("meeting:$it") },
                        )
                        route == "search-settings" -> SearchSettingsScreen(
                            models = container.models,
                            index = container.search,
                            preferences = container.preferences,
                            scheduler = container.workScheduler,
                            onBack = ::back,
                            modifier = m,
                        )
                        route == "meetings" -> com.jyhklam.voi2tx.ui.meetings.MeetingsScreen(
                            meetings = meetingList,
                            progress = sttProgress,
                            waitingPercent = meetingWaiting,
                            onNew = { newMeeting = true },
                            onImport = { importMeeting = true },
                            onOpen = { open("meeting:$it") },
                            onDelete = { deleteMeeting(it.captureId) },
                            modifier = m,
                            onBack = ::back,
                            importing = importing,
                            backgroundTip = backgroundTip,
                            onBackgroundAction = { action ->
                                when (action) {
                                    "battery" -> com.jyhklam.voi2tx.system.BackgroundSettings.askBatteryExemption(context)
                                    "appLaunch" -> com.jyhklam.voi2tx.system.BackgroundSettings.openAppLaunch(context, android.os.Build.MANUFACTURER)
                                    else -> container.preferences.setBackgroundTipSeen()
                                }
                            },
                        )
                        route?.startsWith("meeting:") == true -> key(route) {
                            val meetingId = route.removePrefix("meeting:")
                            com.jyhklam.voi2tx.ui.meetings.MeetingRoute(
                                meetingId, meetingsVm, playbackSpeed, meetingWaiting[meetingId], onBack = ::back,
                                onOpenAiSettings = { open("ai") }, modifier = m,
                            )
                        }
                        route == "inbox" -> InboxScreen(unfiled = unfiled, allTopics = topics, proposals = proposals, onBack = ::back, modifier = m)
                        route == "history" -> HistoryScreen(onBack = ::back, modifier = m)
                        route?.startsWith("topic:") == true -> key(route) {
                            TopicDetailScreen(
                                topicId = route.removePrefix("topic:"),
                                allTopics = topics,
                                onBack = ::back,
                                onOpenTopic = openTopic,
                                onOpenEntry = openEntry,
                                onRecord = startRecordingIn,
                                onType = typeIn,
                                modifier = m,
                            )
                        }
                        route?.startsWith("entry:") == true -> key(route) {
                            EntryDetailScreen(
                                entryId = route.removePrefix("entry:"),
                                allTopics = topics,
                                captures = container.captures,
                                playingId = playingId,
                                onPlay = vm::togglePlay,
                                onBack = ::back,
                                onOpenTopic = openTopic,
                                onOpenEntry = openEntry,
                                onRecord = startRecordingIn,
                                onType = typeIn,
                                modifier = m,
                            )
                        }
                        else -> when (tab) {
                            Tab.HOME -> {
                                val deletedText = stringResource(R.string.deleted)
                                val undoText = stringResource(R.string.undo)
                                val deleteNow: (String, Boolean) -> Unit = { id, alsoLinked ->
                                    if (openCaptureId == id) openCaptureId = null
                                    vm.delete(id, alsoLinked) { d ->
                                        scope.launch {
                                            // A newer delete takes over the Undo bar; the older one's Undo time ends.
                                            snackbar.currentSnackbarData?.dismiss()
                                            val result = kotlinx.coroutines.withTimeoutOrNull(com.jyhklam.voi2tx.data.CaptureDeletion.UNDO_WINDOW_MILLIS) {
                                                snackbar.showSnackbar(deletedText, actionLabel = undoText, duration = androidx.compose.material3.SnackbarDuration.Indefinite)
                                            }
                                            if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) vm.undo(d)
                                        }
                                    }
                                }
                                HomeScreen(
                                    recent = recent,
                                    playingId = playingId,
                                    onRecord = startRecording,
                                    onType = { typingContext = null; typing = true },
                                    onPhoto = { photoTarget = NEW_PHOTO_CAPTURE },
                                    onOpen = { openCaptureId = it.id },
                                    onOpenSettings = { open("settings") },
                                    onOpenSearch = { open("search") },
                                    photoFile = vm::photoFile,
                                    inboxCount = unfiled.size,
                                    onOpenInbox = { open("inbox") },
                                    modifier = m,
                                    progress = sttProgress,
                                    onOpenMeetings = { open("meetings") },
                                    onSwipeDelete = { c ->
                                        vm.linkedCounts(c.id) { counts ->
                                            if (counts.total == 0) deleteNow(c.id, false) else confirmDelete = c.id to counts
                                        }
                                    },
                                )
                                recent.firstOrNull { it.id == openCaptureId }?.let { c ->
                                    com.jyhklam.voi2tx.ui.home.CaptureSheet(
                                        capture = c,
                                        player = player,
                                        progress = sttProgress,
                                        onPlayPause = { vm.playPause(c) },
                                        onSeek = vm::seekTo,
                                        onStopTranscribing = { vm.stopTranscribing(c.id) },
                                        onTranscribe = { vm.transcribeAgain(c.id) },
                                        onDismiss = { vm.stopPlayback(); openCaptureId = null },
                                    )
                                }
                                confirmDelete?.let { (id, counts) ->
                                    com.jyhklam.voi2tx.ui.home.DeleteLinkedDialog(
                                        counts = counts,
                                        onDelete = { alsoLinked -> confirmDelete = null; deleteNow(id, alsoLinked) },
                                        onCancel = { confirmDelete = null },
                                    )
                                }
                            }
                            Tab.TOPICS -> TopicsScreen(
                                topics = topics,
                                onOpenTopic = openTopic,
                                onRecord = startRecordingIn,
                                onType = typeIn,
                                onOpenHistory = { open("history") },
                                modifier = m,
                            )
                            Tab.TASKS -> TasksScreen(
                                tasks = tasks,
                                standalone = standalone,
                                allTopics = topics,
                                scheduler = container.reminderScheduler,
                                onOpenTask = openEntry,
                                onRecord = { startRecordingIn(it) },
                                modifier = m,
                            )
                            Tab.ASSISTANT -> AssistantScreen(
                                assistant = container.assistant,
                                answeredBy = when (aiMode) {
                                    com.jyhklam.voi2tx.data.AiMode.OFF -> null
                                    com.jyhklam.voi2tx.data.AiMode.LOCAL -> activeLlm?.let { stringResource(R.string.assistant_local, it.displayName) }
                                        ?: stringResource(R.string.assistant_local_none)
                                    com.jyhklam.voi2tx.data.AiMode.PROVIDER -> stringResource(R.string.assistant_provider, aiProvider?.model.orEmpty())
                                },
                                onOpenEntry = openEntry,
                                onOpenTopic = openTopic,
                                onOpenInbox = { open("inbox") },
                                onOpenAiSettings = { open("ai") },
                                modifier = m,
                            )
                        }
                    }
                }
            }
        }
    }

    if (typing) {
        val target = typingContext
        if (target == null) {
            TextCaptureSheet(
                onSave = { vm.saveText(it); typing = false },
                onDismiss = { typing = false },
            )
        } else {
            // Typed straight into a topic or entry: saved as a capture, then filed there as the chosen type.
            EntryComposerSheet(
                heading = stringResource(R.string.in_context, target.label.orEmpty()),
                showTitle = false,
                onSave = { type, _, body ->
                    vm.saveText(body, target.topicId, target.entryId, type)
                    typing = false
                    typingContext = null
                },
                onDismiss = { typing = false; typingContext = null },
            )
        }
    }
    photoTarget?.let { target ->
        PhotoSourceDialog(
            onCamera = { photoTarget = null; takePhoto(target) },
            onGallery = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onDismiss = { photoTarget = null },
        )
    }
    if (newMeeting) {
        com.jyhklam.voi2tx.ui.meetings.NewMeetingDialog(
            heading = stringResource(R.string.new_meeting),
            confirmLabel = stringResource(R.string.start_recording),
            onConfirm = { type, title -> newMeeting = false; startMeetingRecording(type, title) },
            onDismiss = { newMeeting = false },
        )
    }
    if (importMeeting) {
        com.jyhklam.voi2tx.ui.meetings.NewMeetingDialog(
            heading = stringResource(R.string.import_type_title),
            confirmLabel = stringResource(R.string.import_audio),
            onConfirm = { type, title ->
                importMeeting = false
                pendingImport = encodeMeeting(type, title)
                importPicker.launch(arrayOf("audio/*"))
            },
            onDismiss = { importMeeting = false },
        )
    }
    placeTarget?.let { target ->
        PlaceSheet(
            onSave = { vm.addPlace(target, it); placeTarget = null },
            onDismiss = { placeTarget = null },
        )
    }
}
