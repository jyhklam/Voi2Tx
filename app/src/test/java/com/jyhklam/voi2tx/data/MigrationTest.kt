package com.jyhklam.voi2tx.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Upgrades keep every capture (T14: no destructive migration). Each test builds a real database
 * from an exported historical schema, fills it, then lets the current app open it: Room runs the
 * migrations and checks the result matches the current schema exactly.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun v1DatabaseOpensInCurrentAppWithDataIntact() = runBlocking {
        val name = "migration-v1.db"
        createFromSchema(name, version = 1) { db ->
            db.execSQL(
                "INSERT INTO capture (id, kind, state, capturedAt, zone, locale, selectedTopicId, selectedEntryId, sourceText, " +
                    "durationMillis, interrupted, createdAt, revision, deletedAt) VALUES " +
                    "('c1', 'VOICE', 'SAVED', 1, 'UTC', 'en', NULL, NULL, NULL, 1000, 0, 1, 1, NULL)",
            )
            db.execSQL(
                "INSERT INTO media_asset (id, captureId, kind, root, path, mimeType, bytes, durationMillis, status, isProtected, " +
                    "processedAt, expiresAt, removedAt) VALUES ('a1', 'c1', 'AUDIO', 'RECORDINGS', 'pending/c1.aac', 'audio/aac', 8000, 1000, 'PENDING', 0, NULL, NULL, NULL)",
            )
        }

        val room = Room.databaseBuilder(context, Voi2TxDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            val dao = room.captureDao()
            assertEquals("VOICE", dao.capture("c1")?.kind)
            assertEquals("pending/c1.aac", dao.assetsFor("c1").single().path)
            assertEquals(0, dao.jobsFor("c1").size)
            assertEquals(Voi2TxDatabase.VERSION, room.openHelper.readableDatabase.version)
        } finally {
            room.close()
        }
    }

    /** Recreates the database exactly as the given app version created it, from app/schemas. */
    private fun createFromSchema(name: String, version: Int, fill: (SQLiteDatabase) -> Unit) {
        val schema = File("schemas/${Voi2TxDatabase::class.java.name}/$version.json")
        val database = JSONObject(schema.readText()).getJSONObject("database")
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs(); it.delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = database.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = database.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = version
            fill(db)
        }
    }
}
