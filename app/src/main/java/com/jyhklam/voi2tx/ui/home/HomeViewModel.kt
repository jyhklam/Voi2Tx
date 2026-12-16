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

class HomeViewModel(
    private val repository: CaptureRepository,
    knowledge: KnowledgeRepository,
    taskRepository: TaskRepository,
) : ViewModel() {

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
    private var player: MediaPlayer? = null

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
        val path = capture.audioRelativePath ?: return
        val file = runCatching { repository.resolveRecording(path) }.getOrNull() ?: return
        if (!file.exists()) return
        com.jyhklam.voi2tx.recording.RecordingController.playingCaptureId = capture.id
        player = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener { stopPlayback() }
            runCatching { prepare(); start() }.onFailure { stopPlayback(); return }
        }
        _playingId.value = capture.id
        com.jyhklam.voi2tx.recording.RecordingController.playingCaptureId = capture.id
    }

    private fun stopPlayback() {
        runCatching { player?.release() }
        player = null
        _playingId.value = null
        com.jyhklam.voi2tx.recording.RecordingController.playingCaptureId = null
    }

    override fun onCleared() {
        stopPlayback()
    }

    class Factory(
        private val repository: CaptureRepository,
        private val knowledge: KnowledgeRepository,
        private val tasks: TaskRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = HomeViewModel(repository, knowledge, tasks) as T
    }
}
