package com.jyhklam.voi2tx.data.db

import android.content.Context
import java.io.File
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Schema history (exported to app/schemas, checked by tests):
 * 1 - capture, media_asset (v0.1.0)
 * 2 - adds location and job; nothing existing changes (v0.2.0)
 * 3 - adds topics, entries, links, decisions, revisions and activity (v0.3.0)
 * 4 - adds tasks, reminders and recurrence (v0.4.0)
 * 5 - adds model inventory and transcripts (v0.5.0)
 * 6 - adds AI proposals (v0.6.0)
 * 7 - adds the search index (documents, full-text, vectors) and assistant history (v0.7.0)
 * 8 - adds meetings and their bookmarks and photo moments (v1.1.0)
 * 9 - adds meeting summaries (v1.1.1)
 * 10 - adds people, voice profiles and meeting speakers; task.forName (v1.2.0)
 */
@Database(
    entities = [
        CaptureEntity::class, MediaAssetEntity::class, LocationEntity::class, JobEntity::class,
        TopicEntity::class, TopicRelationEntity::class, TopicAliasEntity::class, EntryEntity::class, EntryTopicEntity::class,
        DecisionEntity::class, RevisionEntity::class, ActivityEntity::class,
        RecurrenceEntity::class, TaskEntity::class, ReminderEntity::class,
        ModelInventoryEntity::class, TranscriptEntity::class, AiProposalEntity::class,
        SearchDocEntity::class, SearchFtsEntity::class, SearchChunkEntity::class, AssistantMessageEntity::class,
        MeetingEntity::class, MeetingMarkEntity::class, MeetingSummaryEntity::class,
        PersonEntity::class, VoiceProfileEntity::class, MeetingSpeakerEntity::class,
    ],
    version = Voi2TxDatabase.VERSION,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10)],
)
abstract class Voi2TxDatabase : RoomDatabase() {
    abstract fun captureDao(): CaptureDao
    abstract fun knowledgeDao(): KnowledgeDao
    abstract fun taskDao(): TaskDao
    abstract fun modelDao(): ModelDao
    abstract fun processingDao(): ProcessingDao
    abstract fun aiDao(): AiDao
    abstract fun searchDao(): SearchDao
    abstract fun maintenanceDao(): MaintenanceDao
    abstract fun meetingDao(): MeetingDao
    abstract fun summaryDao(): SummaryDao
    abstract fun speakerDao(): SpeakerDao

    companion object {
        const val FILE_NAME = "voi2tx.db"
        const val VERSION = 10

        fun open(context: Context): Voi2TxDatabase =
            Room.databaseBuilder(context, Voi2TxDatabase::class.java, FILE_NAME)
                // Deliberately no fallbackToDestructiveMigration(): user data must survive upgrades.
                .build()

        /** Opens a database file outside the app's database folder, such as a restore being checked in staging. */
        fun openFile(context: Context, file: File): Voi2TxDatabase =
            Room.databaseBuilder(context, Voi2TxDatabase::class.java, file.absolutePath).build()
    }
}
