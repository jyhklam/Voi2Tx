package com.jyhklam.voi2tx.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The summary being written right now: "part [part] of [of]" (1-based). */
data class SummaryRun(val captureId: String, val part: Int, val of: Int)

/** Shared between the background worker and the screens, like [com.jyhklam.voi2tx.stt.TranscriptionProgress]. */
class SummaryProgress {
    private val state = MutableStateFlow<SummaryRun?>(null)
    val current: StateFlow<SummaryRun?> = state.asStateFlow()
    fun set(r: SummaryRun?) {
        state.value = r
    }
}
