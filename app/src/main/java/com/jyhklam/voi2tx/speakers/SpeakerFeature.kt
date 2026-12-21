package com.jyhklam.voi2tx.speakers

import com.jyhklam.voi2tx.domain.JobState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Everything the meeting screen needs for speakers (v1.2), in one place. */
class SpeakerFeature(
    val names: SpeakerRepository,
    /** Finds speakers; null in tests that do not run it. */
    private val service: () -> SpeakerService,
    val progress: StateFlow<SpeakerRun?>,
    /** The setting is on and both speaker models are installed and can run. */
    val available: Flow<Boolean>,
    /** Offer "Download speaker voices" (setting on, models missing, offer not dismissed). */
    val offerDownload: Flow<Boolean>,
    val download: suspend () -> Unit,
    val dismissOffer: () -> Unit,
) {
    fun observeJob(captureId: String): Flow<JobState?> = service().observeJob(captureId)
    suspend fun find(captureId: String, aboutPeople: Int?) = service().find(captureId, aboutPeople)
}
