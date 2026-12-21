package com.jyhklam.voi2tx.ui.meetings

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.jyhklam.voi2tx.ai.SummaryCodec
import com.jyhklam.voi2tx.ai.SummaryProgress
import com.jyhklam.voi2tx.ai.SummaryService
import com.jyhklam.voi2tx.data.CaptureDeletion
import com.jyhklam.voi2tx.data.SummaryTasks
import com.jyhklam.voi2tx.domain.SummaryLanguage
import com.jyhklam.voi2tx.slides.SavedSlides
import com.jyhklam.voi2tx.slides.SlidesExporter
import kotlinx.coroutines.flow.combine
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
    private val summaries: SummaryService,
    private val summaryProgress: SummaryProgress,
    private val summaryTasks: SummaryTasks,
    val slides: SlidesExporter,
    val speakers: com.jyhklam.voi2tx.speakers.SpeakerFeature,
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

    /** Plain text with times (and speaker names, when found), for Copy and Share. */
    suspend fun transcriptText(id: String, title: String, unnamed: (Int) -> String): String {
        val lines = withContext(Dispatchers.IO) { transcription.observeLines(id).first() }
        val names = speakers.names.observe(id).first().associate { it.number to (it.name ?: unnamed(it.number)) }
        return com.jyhklam.voi2tx.speakers.SpeakerNames.transcriptText(title, lines, names, ::formatStamp)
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

    private val making = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    /** Slides just made, per meeting, until the person has seen the "Slides saved" message. */
    private val made = kotlinx.coroutines.flow.MutableStateFlow<Map<String, SavedSlides>>(emptyMap())
    private val slidesState = combine(making, made) { mk, md -> mk to md }

    /** The Summary tab's state: the summary, its job and progress, to-dos in Tasks and the last slides file. */
    fun summaryUi(id: String): Flow<SummaryUi> =
        combine(
            summaries.observe(id), summaries.observeJob(id), summaryProgress.current,
            combine(transcription.observeTranscripts(id), speakers.names.observe(id), ::Pair), slidesState,
        ) { row, job, run, (versions, named), (mk, md) ->
            val summary = row?.summaryJson?.let { runCatching { SummaryCodec.decode(it) }.getOrNull() }
            val latest = versions.maxOfOrNull { it.version }
            val written = row?.transcriptVersion
            SummaryUi(
                summary = summary,
                job = job,
                run = run?.takeIf { it.captureId == id },
                language = row?.language?.let { runCatching { SummaryLanguage.valueOf(it) }.getOrNull() } ?: SummaryLanguage.AS_SPOKEN,
                edited = row?.edited == true,
                transcriptChanged = summary != null && (
                    (written != null && latest != null && written < latest) ||
                        com.jyhklam.voi2tx.speakers.SpeakerNames.namesChanged(row.speakerNames, named)
                    ),
                inTasks = summary?.let { summaryTasks.inTasks(id, it) } ?: emptySet(),
                slides = row?.slidesUri?.let(Uri::parse)?.let { uri -> row.slidesName?.takeIf { slides.isAvailable(uri, it) }?.let { SavedSlides(uri, it) } },
                needsModel = !summaries.canWrite(),
                making = id in mk,
                justMade = md[id],
            )
        }.flowOn(Dispatchers.IO)

    /** Runs a Summary tab action that needs no screen; [onSlidesFailed] is called when the slides could not be saved. */
    /** Speakers for the meeting screen (v1.2). */
    fun speakersUi(id: String): Flow<SpeakersUi> = combine(
        combine(speakers.names.observe(id), speakers.names.people(), ::Pair),
        speakers.observeJob(id), speakers.progress, speakers.available, speakers.offerDownload,
    ) { (named, people), job, run, available, offer ->
        SpeakersUi(named, people, job, run?.takeIf { it.captureId == id }?.percent, available, offer)
    }

    /** [meName] names the person the first time they say "This is me". */
    fun speakerAction(id: String, action: SpeakerAction, meName: String) {
        viewModelScope.launch {
            val repo = speakers.names
            when (action) {
                is SpeakerAction.Assign -> {
                    val target = when (val t = action.target) {
                        is SpeakerTarget.Speaker -> com.jyhklam.voi2tx.speakers.AssignTarget.Speaker(t.number)
                        is SpeakerTarget.Person -> com.jyhklam.voi2tx.speakers.AssignTarget.Person(t.id)
                        is SpeakerTarget.NewPerson -> com.jyhklam.voi2tx.speakers.AssignTarget.NewPerson(t.name)
                        SpeakerTarget.Me -> com.jyhklam.voi2tx.speakers.AssignTarget.Me(meName)
                    }
                    repo.assign(id, action.lineIndex, action.from, target)
                }
                is SpeakerAction.RenamePerson -> repo.rename(action.personId, action.name)
                is SpeakerAction.Merge -> repo.merge(id, action.from, action.into)
                is SpeakerAction.Split -> repo.splitLine(id, action.lineIndex, action.at)
                is SpeakerAction.Find -> speakers.find(id, action.aboutPeople)
                SpeakerAction.Download -> speakers.download()
                SpeakerAction.DismissDownload -> speakers.dismissOffer()
            }
        }
    }

    fun summaryAction(id: String, action: SummaryAction, onSlidesFailed: () -> Unit) {
        viewModelScope.launch {
            when (action) {
                SummaryAction.Write, SummaryAction.WriteAgain -> summaries.write(id)
                is SummaryAction.SetLanguage -> summaries.setLanguage(id, action.language)
                is SummaryAction.Edit -> summaries.saveEdited(id, action.summary)
                is SummaryAction.AddTodo -> runCatching { summaryTasks.add(id, action.index) }
                SummaryAction.AddAllTodos -> runCatching { summaryTasks.addAll(id) }
                SummaryAction.TryAgain -> summaries.retryFailed()
                SummaryAction.MakeSlides -> {
                    if (id in making.value) return@launch
                    making.value += id
                    try {
                        val saved = slides.make(id)
                        made.value += id to saved
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onSlidesFailed()
                    } finally {
                        making.value -= id
                    }
                }
                SummaryAction.Share, SummaryAction.Open, SummaryAction.OpenAiSettings -> Unit
                SummaryAction.SlidesSeen -> made.value -= id
            }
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
        private val summaries: SummaryService,
        private val summaryProgress: SummaryProgress,
        private val summaryTasks: SummaryTasks,
        private val slides: SlidesExporter,
        private val speakers: com.jyhklam.voi2tx.speakers.SpeakerFeature,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            MeetingsViewModel(meetings, transcription, deletion, progress, player, marks, scheduler, photoFile, summaries, summaryProgress, summaryTasks, slides, speakers) as T
    }
}
