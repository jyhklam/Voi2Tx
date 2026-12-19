package com.jyhklam.voi2tx.ui.home

import android.media.MediaPlayer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import android.content.ContentResolver
import android.net.Uri
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.TaskRepository
import com.jyhklam.voi2tx.domain.Reminder
import com.jyhklam.voi2tx.domain.TaskItem
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.Topic
import kotlinx.coroutines.flow.combine
import com.jyhklam.voi2tx.data.PreparedPhoto
import com.jyhklam.voi2tx.domain.Capture
import com.jyhklam.voi2tx.domain.JobKind
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.ui.capture.PlaceInput
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.jyhklam.voi2tx.data.CaptureDeletion
import com.jyhklam.voi2tx.data.Deletion
import com.jyhklam.voi2tx.data.LinkedCounts
import com.jyhklam.voi2tx.stt.SttProgress
import com.jyhklam.voi2tx.stt.TranscriptionProgress
import com.jyhklam.voi2tx.stt.TranscriptionService

/** The recording open in the play-or-read sheet. */
data class PlayerState(val captureId: String, val playing: Boolean, val positionMillis: Int, val durationMillis: Int)

class HomeViewModel(
    private val repository: CaptureRepository,
    knowledge: KnowledgeRepository,
    taskRepository: TaskRepository,
    private val deletion: CaptureDeletion,
    private val transcription: TranscriptionService,
    progressSource: TranscriptionProgress,
) : ViewModel() {

    /** The transcription running now, for "Transcribing · 40% · 12 min so far". */
    val progress: StateFlow<SttProgress?> = progressSource.current

    private val _player = MutableStateFlow<PlayerState?>(null)
    val player: StateFlow<PlayerState?> = _player.asStateFlow()
    private var ticker: Job? = null

    val tasks: StateFlow<List<TaskItem>> = taskRepository.observeTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val standaloneReminders: StateFlow<List<Reminder>> = taskRepository.observeStandaloneReminders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recent: StateFlow<List<Capture>> = repository.observeRecent()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val topics: StateFlow<List<Topic>> = knowledge.observeTopics()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Captures not yet filed into any topic (the Inbox). */
    val unfiled: StateFlow<List<Capture>> = combine(repository.observeRecent(500), knowledge.observeUnfiledCaptureIds()) { all, ids ->
        val wanted = ids.toSet()
        all.filter { it.id in wanted }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val queue: StateFlow<Map<JobKind, Map<JobState, Int>>> = repository.observeQueue()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun photoFile(relativePath: String): File = repository.photoFile(relativePath)

    fun preparePhoto(attachTo: String?, then: (PreparedPhoto) -> Unit) {
        viewModelScope.launch {
            val prepared = repository.preparePhoto(attachTo)
            then(prepared)
        }
    }

    fun completePhoto(prepared: PreparedPhoto, taken: Boolean, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            repository.completePhoto(prepared, taken)
            onDone(taken && repository.photoFile(prepared.relativePath).length() > 0)
        }
    }

    fun importPhoto(attachTo: String?, uri: Uri, resolver: ContentResolver, onDone: (Boolean) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { repository.importPhoto(attachTo, resolver.getType(uri)) { resolver.openInputStream(uri) } }
                .getOrNull() != null
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(ok) }
        }
    }

    fun addPlace(captureId: String, place: PlaceInput) {
        viewModelScope.launch {
            runCatching { repository.addPlace(captureId, place.label, place.latitude, place.longitude, place.accuracyMeters) }
        }
    }

    private val _playingId = MutableStateFlow<String?>(null)
    val playingId: StateFlow<String?> = _playingId.asStateFlow()
    private var mediaPlayer: MediaPlayer? = null

    fun saveText(text: String, topicId: String? = null, entryId: String? = null, fileAs: EntryType? = null) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { repository.saveText(trimmed, topicId, entryId, fileAs) }
    }

    /** Plays a voice note so the user can check what was recorded. Tap again to stop. */
    fun togglePlay(capture: Capture) {
        val wasPlaying = _playingId.value == capture.id
        stopPlayback()
        if (wasPlaying) return
        start(capture)
    }

    /** Play / Pause in the sheet: pauses and resumes the same recording, starts a different one from the beginning. */
    fun playPause(capture: Capture) {
        val current = _player.value
        val mp = mediaPlayer
        if (current != null && mp != null && current.captureId == capture.id) {
            if (current.playing) {
                runCatching { mp.pause() }
                _player.value = current.copy(playing = false)
                _playingId.value = null
            } else {
                runCatching { mp.start() }
                _player.value = current.copy(playing = true)
                _playingId.value = capture.id
                tick()
            }
            return
        }
        stopPlayback()
        start(capture)
    }

    fun seekTo(millis: Int) {
        val mp = mediaPlayer ?: return
        runCatching { mp.seekTo(millis) }
        _player.value = _player.value?.copy(positionMillis = millis)
    }

    private fun start(capture: Capture) {
        val path = capture.audioRelativePath ?: return
        val file = runCatching { repository.resolveRecording(path) }.getOrNull() ?: return
        if (!file.exists()) return
        com.jyhklam.voi2tx.recording.RecordingController.playingCaptureId = capture.id
        val mp = MediaPlayer()
        mediaPlayer = mp
        runCatching {
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener { stopPlayback() }
            mp.prepare()
            mp.start()
        }.onFailure { stopPlayback(); return }
        _playingId.value = capture.id
        _player.value = PlayerState(capture.id, playing = true, positionMillis = 0, durationMillis = runCatching { mp.duration }.getOrDefault(0).coerceAtLeast(0))
        tick()
    }

    /** Keeps the sheet's position bar moving while playing. */
    private fun tick() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                val mp = mediaPlayer ?: break
                val state = _player.value ?: break
                if (!state.playing) break
                _player.value = state.copy(positionMillis = runCatching { mp.currentPosition }.getOrDefault(state.positionMillis))
                delay(250)
            }
        }
    }

    fun stopPlayback() {
        ticker?.cancel()
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        _playingId.value = null
        _player.value = null
        com.jyhklam.voi2tx.recording.RecordingController.playingCaptureId = null
    }

    fun linkedCounts(captureId: String, then: (LinkedCounts) -> Unit) {
        viewModelScope.launch { then(deletion.linkedCounts(captureId)) }
    }

    /** Deletes at once; the files go when the Undo time is over (unless Undo is pressed first). */
    fun delete(captureId: String, alsoLinked: Boolean, then: (Deletion) -> Unit) {
        if (_player.value?.captureId == captureId || _playingId.value == captureId) stopPlayback()
        viewModelScope.launch {
            val d = deletion.delete(captureId, alsoLinked)
            then(d)
            delay(CaptureDeletion.UNDO_WINDOW_MILLIS + 500)
            runCatching { deletion.purgeFiles() }
        }
    }

    fun undo(d: Deletion) {
        viewModelScope.launch { deletion.undo(d) }
    }

    fun stopTranscribing(captureId: String) {
        viewModelScope.launch { transcription.stop(captureId) }
    }

    /** "Transcribe" after a stop, or "Try again" after a failure. */
    fun transcribeAgain(captureId: String) {
        viewModelScope.launch { transcription.transcribeAgain(captureId) }
    }

    override fun onCleared() {
        stopPlayback()
    }

    class Factory(
        private val repository: CaptureRepository,
        private val knowledge: KnowledgeRepository,
        private val tasks: TaskRepository,
        private val deletion: CaptureDeletion,
        private val transcription: TranscriptionService,
        private val progress: TranscriptionProgress,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            HomeViewModel(repository, knowledge, tasks, deletion, transcription, progress) as T
    }
}
