package com.jyhklam.voi2tx.ui.meetings

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.jyhklam.voi2tx.data.CaptureDeletion
import com.jyhklam.voi2tx.data.Deletion
import com.jyhklam.voi2tx.data.ImportResult
import com.jyhklam.voi2tx.data.MeetingRepository
import com.jyhklam.voi2tx.data.mediaDurationMillis
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.domain.Meeting
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.models.ModelWorkScheduler
import com.jyhklam.voi2tx.playback.MeetingPlayer
import com.jyhklam.voi2tx.recording.MeetingMarks
import com.jyhklam.voi2tx.recording.PendingPhotoMark
import com.jyhklam.voi2tx.stt.SttProgress
import com.jyhklam.voi2tx.stt.TranscriptLine
import com.jyhklam.voi2tx.stt.TranscriptionProgress
import com.jyhklam.voi2tx.stt.TranscriptionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Meetings section's state and actions. */
class MeetingsViewModel(
    private val meetings: MeetingRepository,
    private val transcription: TranscriptionService,
    private val deletion: CaptureDeletion,
    progressSource: TranscriptionProgress,
    val player: MeetingPlayer,
    private val marks: MeetingMarks,
    private val scheduler: ModelWorkScheduler,
    val photoFile: (String) -> java.io.File,
) : ViewModel() {
    val all: StateFlow<List<Meeting>> = meetings.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val progress: StateFlow<SttProgress?> = progressSource.current

    /** Meetings waiting for their turn, with how much was already transcribed before they yielded. */
    val waiting: StateFlow<Map<String, Int>> = meetings.observeAll()
        .map { list ->
            list.filter { it.sttState == JobState.READY || it.sttState == JobState.WAITING }
                .mapNotNull { m -> transcription.savedPercent(m.captureId, m.durationMillis)?.let { m.captureId to it } }
                .toMap()
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun meeting(id: String): Flow<Meeting?> = meetings.observe(id)

    fun marks(id: String): Flow<List<MeetingMark>> = meetings.observeMarks(id)

    fun lines(id: String): Flow<List<TranscriptLine>> = transcription.observeLines(id)

    /** True when the latest version differs from what speech-to-text wrote. */
    fun edited(id: String): Flow<Boolean> = transcription.observeTranscripts(id).map { versions ->
        val latest = versions.maxByOrNull { it.version }
        val original = versions.minByOrNull { it.version }
        latest != null && original != null && latest.version != original.version && latest.text != original.text
    }

    /** Plain text with times, for Copy and Share. */
    suspend fun transcriptText(id: String, title: String): String {
        val lines = withContext(Dispatchers.IO) { transcription.observeLines(id).first() }
        return title + "\n\n" + lines.joinToString("\n") { formatStamp(it.startMillis) + "  " + it.text }
    }

    fun play(meeting: Meeting) {
        viewModelScope.launch {
            val file = meetings.audioFile(meeting.captureId)?.takeIf { it.exists() } ?: return@launch
            player.play(meeting.captureId, file, meeting.title)
        }
    }

    /** Plays from a tapped transcript line or mark. */
    fun playFrom(meeting: Meeting, atMillis: Long) {
        viewModelScope.launch {
            val file = meetings.audioFile(meeting.captureId)?.takeIf { it.exists() } ?: return@launch
            player.play(meeting.captureId, file, meeting.title, startAt = atMillis)
        }
    }

    fun delete(id: String, then: (Deletion) -> Unit) {
        player.stopIf(id)
        viewModelScope.launch { then(deletion.delete(id, alsoLinked = false)) }
    }

    fun undo(d: Deletion) {
        viewModelScope.launch { deletion.undo(d) }
    }

    fun rename(id: String, title: String, type: MeetingType) {
        viewModelScope.launch { meetings.rename(id, title, type) }
    }

    fun setNote(markId: String, note: String?) {
        viewModelScope.launch { meetings.setNote(markId, note) }
    }

    fun deleteMark(markId: String) {
        viewModelScope.launch { meetings.deleteMark(markId) }
    }

    fun editLine(id: String, index: Int, text: String) {
        viewModelScope.launch { transcription.editLine(id, index, text) }
    }

    fun restoreOriginal(id: String) {
        viewModelScope.launch { transcription.restoreOriginal(id) }
    }

    fun stopTranscribing(id: String) {
        viewModelScope.launch { transcription.stop(id) }
    }

    fun transcribeAgain(id: String) {
        viewModelScope.launch { transcription.transcribeAgain(id) }
    }

    fun bookmark(id: String, then: () -> Unit) {
        viewModelScope.launch { marks.bookmark(id); then() }
    }

    fun preparePhoto(id: String, then: (PendingPhotoMark) -> Unit) {
        viewModelScope.launch { then(marks.preparePhoto(id)) }
    }

    fun completePhoto(pending: PendingPhotoMark, taken: Boolean) {
        viewModelScope.launch { marks.completePhoto(pending, taken) }
    }

    private val _importing = kotlinx.coroutines.flow.MutableStateFlow<com.jyhklam.voi2tx.data.ImportProgress?>(null)

    /** The import being copied in, if any. Lives here so folding the phone mid-copy keeps it. */
    val importing: StateFlow<com.jyhklam.voi2tx.data.ImportProgress?> = _importing

    private val _importResult = kotlinx.coroutines.flow.MutableStateFlow<ImportResult?>(null)

    /** The last import's outcome until the screen has shown it. */
    val importResult: StateFlow<ImportResult?> = _importResult

    fun importResultShown() {
        _importResult.value = null
    }

    /** Copies a picked audio file in as a meeting and starts transcribing it in the background. One at a time. */
    fun import(type: MeetingType, title: String?, uri: Uri, resolver: ContentResolver) {
        if (_importing.value != null) return
        _importing.value = com.jyhklam.voi2tx.data.ImportProgress(0, null)
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    var name: String? = null
                    var size: Long? = null
                    runCatching {
                        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                name = c.getString(0)
                                size = if (c.isNull(1)) null else c.getLong(1)
                            }
                        }
                    }
                    val total = size?.takeIf { it > 0 }
                    _importing.value = com.jyhklam.voi2tx.data.ImportProgress(0, total)
                    var lastShown = 0L
                    meetings.importAudio(
                        type, title, name ?: uri.lastPathSegment.orEmpty(), resolver.getType(uri), { resolver.openInputStream(uri) }, ::mediaDurationMillis,
                        onCopied = { copied ->
                            // About every 4 MB, so the bar moves without flooding the screen with updates.
                            if (copied - lastShown >= 4L shl 20) {
                                lastShown = copied
                                _importing.value = com.jyhklam.voi2tx.data.ImportProgress(copied, total)
                            }
                        },
                    )
                }
            } catch (e: Exception) {
                ImportResult.Unreadable
            } finally {
                _importing.value = null
            }
            if (result is ImportResult.Imported) scheduler.processQueue()
            _importResult.value = result
        }
    }

    class Factory(
        private val meetings: MeetingRepository,
        private val transcription: TranscriptionService,
        private val deletion: CaptureDeletion,
        private val progress: TranscriptionProgress,
        private val player: MeetingPlayer,
        private val marks: MeetingMarks,
        private val scheduler: ModelWorkScheduler,
        private val photoFile: (String) -> java.io.File,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            MeetingsViewModel(meetings, transcription, deletion, progress, player, marks, scheduler, photoFile) as T
    }
}
