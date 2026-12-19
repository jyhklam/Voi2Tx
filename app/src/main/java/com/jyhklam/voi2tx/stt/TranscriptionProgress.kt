package com.jyhklam.voi2tx.stt

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How far the recording being transcribed right now has got. [percent] is null until the first piece reports. */
data class SttProgress(val captureId: String, val percent: Int?, val startedAt: Long)

/** The transcription running in this process, for the Home screen. Nothing is stored: after a restart it starts empty. */
open class TranscriptionProgress {
    private val state = MutableStateFlow<SttProgress?>(null)
    val current: StateFlow<SttProgress?> = state.asStateFlow()

    open fun set(p: SttProgress?) {
        state.value = p
    }
}
