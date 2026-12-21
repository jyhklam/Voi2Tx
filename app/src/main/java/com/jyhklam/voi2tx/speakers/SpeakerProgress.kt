package com.jyhklam.voi2tx.speakers

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The meeting whose speakers are being found right now, and how far along (percent). */
data class SpeakerRun(val captureId: String, val percent: Int)

/** Shared between the background worker and the screens. */
class SpeakerProgress {
    private val state = MutableStateFlow<SpeakerRun?>(null)
    val current: StateFlow<SpeakerRun?> = state.asStateFlow()
    fun set(r: SpeakerRun?) {
        state.value = r
    }
}
