package com.jyhklam.voi2tx.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Schema history (exported to app/schemas, checked by tests):
 * 1 - capture, media_asset (v0.1.0)
 * 2 - adds location and job; nothing existing changes (v0.2.0)
 * 3 - adds topics, entries, links, decisions, revisions and activity (v0.3.0)
 */
@Database(
    entities = [
        CaptureEntity::class, MediaAssetEntity::class, LocationEntity::class, JobEntity::class,
        TopicEntity::class, TopicRelationEntity::class, TopicAliasEntity::class, EntryEntity::class, EntryTopicEntity::class,
        DecisionEntity::class, RevisionEntity::class, ActivityEntity::class,
    ],
    version = Voi2TxDatabase.VERSION,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class Voi2TxDatabase : RoomDatabase() {
    abstract fun captureDao(): CaptureDao
    abstract fun knowledgeDao(): KnowledgeDao

    companion object {
        const val FILE_NAME = "voi2tx.db"
        const val VERSION = 3

        fun open(context: Context): Voi2TxDatabase =
            Room.databaseBuilder(context, Voi2TxDatabase::class.java, FILE_NAME)
                // Deliberately no fallbackToDestructiveMigration(): user data must survive upgrades.
                .build()
    }
}
