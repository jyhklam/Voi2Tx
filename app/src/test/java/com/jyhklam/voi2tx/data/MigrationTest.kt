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
            // Recordings made before Meetings existed are not meetings.
            assertEquals(false, room.meetingDao().isMeeting("c1"))
        } finally {
            room.close()
        }
    }

    private fun createFromSchema(name: String, version: Int, fill: (SQLiteDatabase) -> Unit) =
        createFromSchema(context.getDatabasePath(name), version, fill)

    /**
     * T20: a database from every earlier app version, holding a recording, its job and transcript,
     * a topic, a note and a reminder where that version had them, opens in this version with all of it intact.
     */
    @Test
    fun everyEarlierVersionUpgradesWithItsRecordsIntact() = runBlocking {
        for (version in 1 until Voi2TxDatabase.VERSION) {
            val name = "upgrade-v$version.db"
            createFromSchema(name, version) { db ->
                val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c ->
                    buildSet { while (c.moveToNext()) add(c.getString(0)) }
                }
                db.execSQL(
                    "INSERT INTO capture (id, kind, state, capturedAt, zone, locale, selectedTopicId, selectedEntryId, sourceText, " +
                        "durationMillis, interrupted, createdAt, revision, deletedAt) VALUES " +
                        "('c1', 'VOICE', 'SAVED', 1, 'UTC', 'en', NULL, NULL, NULL, 1000, 0, 1, 1, NULL)",
                )
                db.execSQL(
                    "INSERT INTO media_asset (id, captureId, kind, root, path, mimeType, bytes, durationMillis, status, isProtected, " +
                        "processedAt, expiresAt, removedAt) VALUES ('a1', 'c1', 'AUDIO', 'RECORDINGS', 'pending/c1.aac', 'audio/aac', 8000, 1000, 'PENDING', 0, NULL, NULL, NULL)",
                )
                if ("transcript" in tables) {
                    insert(db, "transcript", mapOf("id" to "t1", "captureId" to "c1", "version" to 1, "text" to "buy milk", "language" to "en",
                        "origin" to "ORIGINAL", "engine" to "whisper", "modelId" to "m", "modelVersion" to "1", "createdAt" to 2))
                }
                if ("topic" in tables) {
                    insert(db, "topic", mapOf("id" to "tp", "title" to "Home", "normalisedTitle" to "home", "description" to "", "status" to "ACTIVE",
                        "privacyPolicy" to "FLEXIBLE", "revision" to 1, "createdAt" to 1, "updatedAt" to 1))
                    insert(db, "entry", mapOf("id" to "e1", "captureId" to "c1", "type" to "NOTE", "title" to "Milk", "body" to "buy milk", "state" to "ACTIVE",
                        "revision" to 1, "createdAt" to 1, "updatedAt" to 1))
                    insert(db, "entry_topic", mapOf("entryId" to "e1", "topicId" to "tp", "associationOrigin" to "MANUAL", "createdAt" to 1))
                }
                if ("reminder" in tables) {
                    insert(db, "reminder", mapOf("id" to "r1", "label" to "Call", "occurrenceLocal" to "2030-01-01T09:00", "zone" to "UTC",
                        "scheduledAt" to 1893488400000L, "state" to "SCHEDULED", "version" to 1, "createdAt" to 1, "updatedAt" to 1))
                }
            }
            val room = Room.databaseBuilder(context, Voi2TxDatabase::class.java, name).allowMainThreadQueries().build()
            try {
                assertEquals("v$version", Voi2TxDatabase.VERSION, room.openHelper.readableDatabase.version)
                assertEquals("v$version", "pending/c1.aac", room.captureDao().assetsFor("c1").single().path)
                val tables = setOf("transcript", "topic", "reminder").filter { t ->
                    createdIn(version, t)
                }
                if ("transcript" in tables) assertEquals("v$version", "buy milk", room.modelDao().originalTranscript("c1")?.text)
                if ("topic" in tables) {
                    assertEquals("v$version", "Home", room.knowledgeDao().topic("tp")?.title)
                    assertEquals("v$version", "Milk", room.knowledgeDao().entry("e1")?.title)
                }
                if ("reminder" in tables) assertEquals("v$version", 1, room.maintenanceDao().reminderCount())
                assertEquals("v$version", "ok", room.openHelper.readableDatabase.query("PRAGMA integrity_check").use { it.moveToFirst(); it.getString(0) })
            } finally {
                room.close()
            }
        }
    }

    /** Inserts the given values; columns this version did not have yet are left out, the rest keep their defaults. */
    private fun insert(db: SQLiteDatabase, table: String, values: Map<String, Any?>) {
        val columns = db.rawQuery("PRAGMA table_info($table)", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(1)) } }
        val present = values.filterKeys { it in columns }
        db.execSQL(
            "INSERT INTO $table (${present.keys.joinToString()}) VALUES (${present.keys.joinToString { "?" }})",
            present.values.toTypedArray(),
        )
    }

    private fun createdIn(version: Int, table: String): Boolean {
        val schema = JSONObject(File("schemas/${Voi2TxDatabase::class.java.name}/$version.json").readText()).getJSONObject("database")
        val entities = schema.getJSONArray("entities")
        return (0 until entities.length()).any { entities.getJSONObject(it).getString("tableName") == table }
    }
}
