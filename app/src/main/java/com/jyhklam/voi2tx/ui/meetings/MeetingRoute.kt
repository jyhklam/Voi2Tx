package com.jyhklam.voi2tx.ui.meetings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.Meeting
import kotlinx.coroutines.launch

/** The meeting page, connected to its data, the player and the transcript actions. */
@Composable
fun MeetingRoute(
    id: String,
    vm: MeetingsViewModel,
    speed: Float,
    waitingPercent: Int?,
    onBack: () -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Wrapped so "not loaded yet" and "deleted" can be told apart.
    val loaded by remember(id) { vm.meeting(id).let { flow -> kotlinx.coroutines.flow.flow { flow.collect { emit(Loaded(it)) } } } }
        .collectAsStateWithLifecycle(null)
    val marks by remember(id) { vm.marks(id) }.collectAsStateWithLifecycle(emptyList())
    val lines by remember(id) { vm.lines(id) }.collectAsStateWithLifecycle(emptyList())
    val edited by remember(id) { vm.edited(id) }.collectAsStateWithLifecycle(false)
    val summary by remember(id) { vm.summaryUi(id) }.collectAsStateWithLifecycle(SummaryUi())
    val speakers by remember(id) { vm.speakersUi(id) }.collectAsStateWithLifecycle(SpeakersUi())
    val play by vm.player.state.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(MeetingTab.AUDIO) }

    val current = loaded ?: return
    val meeting = current.meeting
    if (meeting == null) {
        // Deleted (here or elsewhere): leave the page.
        LaunchedEffect(id) { onBack() }
        return
    }
    val playState = play?.takeIf { it.captureId == id }
    MeetingScreen(
        meeting = meeting,
        marks = marks,
        lines = lines,
        edited = edited,
        playState = playState,
        progress = progress,
        tab = tab,
        onTab = { tab = it },
        onPlayPause = { if (playState?.playing == true) vm.player.pause() else vm.play(meeting) },
        onSeek = { if (playState != null) vm.player.seekTo(it) else vm.playFrom(meeting, it) },
        onSkip = { if (playState != null) vm.player.skip(it) },
        onSpeed = vm.player::setSpeed,
        onLineTap = { vm.playFrom(meeting, it) },
        onEditLine = { index, text -> vm.editLine(id, index, text) },
        onRestoreOriginal = { vm.restoreOriginal(id) },
        onCopy = { scope.launch { copy(context, vm.transcriptText(id, meeting.title) { context.getString(R.string.speaker_n, it) }) } },
        onShare = { scope.launch { share(context, meeting, vm.transcriptText(id, meeting.title) { context.getString(R.string.speaker_n, it) }) } },
        onRename = { title, type -> vm.rename(id, title, type) },
        onEditMark = vm::setNote,
        onDeleteMark = vm::deleteMark,
        onStop = { vm.stopTranscribing(id) },
        onTranscribe = { vm.transcribeAgain(id) },
        onBack = onBack,
        speed = speed,
        photoFile = vm.photoFile,
        modifier = modifier,
        waitingPercent = waitingPercent,
        speakers = speakers,
        onSpeakers = { vm.speakerAction(id, it, context.getString(R.string.me)) },
        summary = summary,
        onSummary = { action ->
            when (action) {
                SummaryAction.Share -> (summary.justMade ?: summary.slides)?.let { s ->
                    runCatching { context.startActivity(Intent.createChooser(vm.slides.shareIntent(s), s.name)) }
                }
                SummaryAction.Open -> (summary.justMade ?: summary.slides)?.let { s ->
                    try {
                        context.startActivity(vm.slides.openIntent(s))
                    } catch (e: ActivityNotFoundException) {
                        Toast.makeText(context, R.string.slides_no_app, Toast.LENGTH_LONG).show()
                    }
                }
                SummaryAction.OpenAiSettings -> onOpenAiSettings()
                else -> vm.summaryAction(id, action) { Toast.makeText(context, R.string.slides_failed, Toast.LENGTH_LONG).show() }
            }
        },
    )
}

private class Loaded(val meeting: Meeting?)

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.transcript), text))
    Toast.makeText(context, R.string.transcript_copied, Toast.LENGTH_SHORT).show()
}

private fun share(context: Context, meeting: Meeting, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, meeting.title).putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, meeting.title)) }
}
