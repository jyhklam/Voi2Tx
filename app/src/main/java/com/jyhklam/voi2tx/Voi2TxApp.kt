package com.jyhklam.voi2tx

import android.app.Application
import com.jyhklam.voi2tx.recording.RecordingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class Voi2TxApp : Application() {
    lateinit var container: AppContainer
        private set

    /** Lives as long as the process; used for short background writes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            container.captures.recoverInterruptedRecordings { id -> RecordingController.isRecording(id) }
        }
    }
}
