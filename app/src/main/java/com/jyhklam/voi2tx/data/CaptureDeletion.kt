package com.jyhklam.voi2tx.data

import androidx.room.withTransaction
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.EntryType
import com.jyhklam.voi2tx.domain.JobState
import com.jyhklam.voi2tx.models.ModelWorkScheduler
import java.io.File

/** Notes and tasks made from one capture, for "Also delete 2 notes and 1 task made from it?". */
data class LinkedCounts(val notes: Int, val tasks: Int) {
    val total get() = notes + tasks
}

/** What one delete changed, so Undo can put it back. */
data class Deletion(
    val captureId: String,
    /** Job id to the state it had before the delete. */
    val jobStates: Map<String, String>,
    /** History records of the notes and tasks deleted with it, oldest first. */
    val historyIds: List<String>,
    val at: Long,
)

/**
 * Deleting a capture from Home. The capture is hidden at once and its work cancelled; its files stay for
 * [UNDO_WINDOW_MILLIS] so Undo can bring everything back, then [purgeFiles] removes them (also at the next
 * start, if the app was closed inside the window). Notes and tasks made from it are deleted only when asked,
 * through the same History-recorded deletes as everywhere else.
 */
class CaptureDeletion(
    private val db: Voi2TxDatabase,
    private val storage: StorageRoots,
    private val knowledge: KnowledgeRepository,
    private val tasks: TaskRepository,
    private val scheduler: ModelWorkScheduler,
    /** Stops a transcription of this capture that is running right now. */
    private val requestStop: (String) -> Unit,
    /** Forgets that stop again, on Undo. */
    private val clearStop: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Runs work after a delay, outside any screen, so leaving the app does not cancel it. */
    private val later: (delayMillis: Long, work: suspend () -> Unit) -> Unit = { _, _ -> },
) {
    private val dao = db.captureDao()

    suspend fun linkedCounts(captureId: String): LinkedCounts {
        val entries = db.knowledgeDao().entriesForCapture(captureId)
        val tasks = entries.count { runCatching { EntryType.valueOf(it.type) }.getOrNull() in TASK_TYPES }
        return LinkedCounts(notes = entries.size - tasks, tasks = tasks)
    }

    suspend fun delete(captureId: String, alsoLinked: Boolean): Deletion {
        val now = clock()
        val jobStates = db.withTransaction {
            val unfinished = dao.unfinishedJobs(captureId)
            dao.markDeleted(captureId, now)
            unfinished.forEach { dao.setJobState(it.id, JobState.CANCELED.name, now) }
            unfinished.associate { it.id to it.state }
        }
        requestStop(captureId)
        val history = mutableListOf<String>()
        if (alsoLinked) {
            for (entry in db.knowledgeDao().entriesForCapture(captureId)) {
                if (db.taskDao().task(entry.id) != null) tasks.deleteTask(entry.id) else knowledge.deleteEntry(entry.id)
                knowledge.lastActivityId?.let { history += it }
            }
        }
        // Files and words go once the Undo time is over, even if the person has left the app by then.
        later(UNDO_WINDOW_MILLIS + 500) { purgeFiles() }
        return Deletion(captureId, jobStates, history, now)
    }

    suspend fun undo(deletion: Deletion) {
        val now = clock()
        clearStop(deletion.captureId)
        db.withTransaction {
            dao.restore(deletion.captureId)
            // A job that was running when deleted is queued again; the others go back to where they were.
            deletion.jobStates.forEach { (id, state) ->
                dao.setJobState(id, if (state == JobState.RUNNING.name) JobState.READY.name else state, now)
            }
        }
        deletion.historyIds.asReversed().forEach { knowledge.undo(it) }
        if (deletion.jobStates.isNotEmpty()) scheduler.processQueue()
    }

    /**
     * Removes the files of captures deleted at least [UNDO_WINDOW_MILLIS] before [now], and their words (transcripts,
     * typed text) once no live note or task uses them. Returns how many files went.
     */
    suspend fun purgeFiles(now: Long = clock()): Int {
        for (id in dao.deletedWithWords(now - UNDO_WINDOW_MILLIS)) {
            db.withTransaction {
                dao.deleteTranscripts(id)
                dao.clearSourceText(id)
            }
        }
        // A deleted meeting's summary (and its per-part results) goes with its words.
        db.summaryDao().deleteForDeleted(now - UNDO_WINDOW_MILLIS)
        db.speakerDao().deleteForDeleted(now - UNDO_WINDOW_MILLIS)
        var removed = 0
        for (asset in dao.deletedAssets(now - UNDO_WINDOW_MILLIS)) {
            if (dao.markAssetRemoved(asset.id, now) == 0) continue
            runCatching { storage.resolve(StorageRoot.valueOf(asset.root), asset.path).delete() }
            runCatching { File(storage.dir(StorageRoot.DOWNLOADS), "staging/transcription/${asset.captureId}.json").delete() }
            removed++
        }
        return removed
    }

    companion object {
        const val UNDO_WINDOW_MILLIS = 5_000L
        private val TASK_TYPES = setOf(EntryType.TASK, EntryType.ACTION_ITEM, EntryType.FOLLOW_UP, EntryType.REMINDER)
    }
}
