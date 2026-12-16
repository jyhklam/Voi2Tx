package com.jyhklam.voi2tx

import android.content.Context
import com.jyhklam.voi2tx.data.CaptureRepository
import com.jyhklam.voi2tx.data.KnowledgeRepository
import com.jyhklam.voi2tx.data.TaskRepository
import com.jyhklam.voi2tx.reminders.AlarmReminderScheduler
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import com.jyhklam.voi2tx.domain.EntryType

/** Hand-written dependency wiring (a DI framework is optional per the architecture). */
class AppContainer(context: Context) {
    val storage = StorageRoots(context.filesDir).also { it.ensureCreated() }
    val database = Voi2TxDatabase.open(context)
    val knowledge = KnowledgeRepository(database)
    val reminderScheduler = AlarmReminderScheduler(context)
    val tasks = TaskRepository(database, knowledge, reminderScheduler)
    val captures = CaptureRepository(database.captureDao(), storage, onSaved = { id, type ->
        if (type == EntryType.TASK) tasks.fileCaptureAsTask(id) else knowledge.fileContextCapture(id, type ?: EntryType.NOTE)
    })
}
