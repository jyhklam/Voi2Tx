package com.jyhklam.voi2tx.ui.home

import android.media.MediaPlayer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.domain.Capture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(private val repository: CaptureRepository) : ViewModel() {

    val recent: StateFlow<List<Capture>> = repository.observeRecent()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _playingId = MutableStateFlow<String?>(null)
    val playingId: StateFlow<String?> = _playingId.asStateFlow()
    private var player: MediaPlayer? = null

    fun saveText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { repository.saveText(trimmed) }
    }

    /** Plays a voice note so the user can check what was recorded. Tap again to stop. */
    fun togglePlay(capture: Capture) {
        val wasPlaying = _playingId.value == capture.id
        stopPlayback()
        if (wasPlaying) return
        val path = capture.audioRelativePath ?: return
        val file = runCatching { repository.resolveRecording(path) }.getOrNull() ?: return
        if (!file.exists()) return
        player = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener { stopPlayback() }
            runCatching { prepare(); start() }.onFailure { stopPlayback(); return }
        }
        _playingId.value = capture.id
    }

    private fun stopPlayback() {
        runCatching { player?.release() }
        player = null
        _playingId.value = null
    }

    override fun onCleared() {
        stopPlayback()
    }

    class Factory(private val repository: CaptureRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = HomeViewModel(repository) as T
    }
}
