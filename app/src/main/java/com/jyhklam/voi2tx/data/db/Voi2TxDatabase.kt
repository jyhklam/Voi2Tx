package com.jyhklam.voi2tx.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [CaptureEntity::class, MediaAssetEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class Voi2TxDatabase : RoomDatabase() {
    abstract fun captureDao(): CaptureDao

    companion object {
        const val FILE_NAME = "voi2tx.db"

        fun open(context: Context): Voi2TxDatabase =
            Room.databaseBuilder(context, Voi2TxDatabase::class.java, FILE_NAME)
                // Deliberately no fallbackToDestructiveMigration(): user data must survive upgrades.
                .build()
    }
}
