package com.jyhklam.voi2tx.maintenance

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class ExportFormat(val mime: String, val extension: String) {
    MARKDOWN("text/markdown", "md"),
    JSON("application/json", "json"),
    CSV("text/csv", "csv"),
}

/**
 * Readable exports (Database spec §5): Markdown for topics, notes and history; JSON with every
 * record and its links; CSV for tasks and reminders. Each carries timestamps and source IDs.
 * Provider keys are never in the database, so they cannot appear here.
 */
class Exporter(
    private val db: Voi2TxDatabase,
    private val appVersion: String,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun write(format: ExportFormat, out: OutputStream) {
        val sql = db.openHelper.readableDatabase
        // One read transaction, so every part of the export comes from the same moment.
        sql.beginTransactionNonExclusive()
        try {
            val writer = out.bufferedWriter()
            when (format) {
                ExportFormat.MARKDOWN -> markdown(sql, writer)
                ExportFormat.JSON -> json(sql, writer)
                ExportFormat.CSV -> csv(sql, writer)
            }
            writer.flush()
        } finally {
            sql.endTransaction()
        }
    }

    private fun json(sql: SupportSQLiteDatabase, w: Writer) {
        val root = JSONObject()
            .put("format", "voi2tx-export").put("formatVersion", 1).put("appVersion", appVersion)
            .put("schemaVersion", Voi2TxDatabase.VERSION).put("exportedAt", clock())
        EXPORT_TABLES.forEach { table ->
            val rows = JSONArray()
            sql.query("SELECT * FROM $table").use { c -> while (c.moveToNext()) rows.put(c.toJson()) }
            root.put(table, rows)
        }
        w.write(root.toString(2))
    }

    private fun markdown(sql: SupportSQLiteDatabase, w: Writer) {
        w.appendLine("# Voi2Tx export")
        w.appendLine()
        w.appendLine("Exported ${time(clock())} · app ${appVersion}")
        w.appendLine()
        data class T(val id: String, val parent: String?, val title: String, val description: String, val status: String)
        val topics = sql.query("SELECT id, parentId, title, description, status FROM topic WHERE deletedAt IS NULL AND status != 'MERGED' ORDER BY title COLLATE NOCASE")
            .use { c -> buildList { while (c.moveToNext()) add(T(c.getString(0), c.getStringOrNull(1), c.getString(2), c.getString(3), c.getString(4))) } }
        val byParent = topics.groupBy { it.parent }
        val ids = topics.map { it.id }.toSet()
        fun write(t: T, depth: Int) {
            w.appendLine("${"#".repeat((depth + 2).coerceAtMost(6))} ${t.title}")
            w.appendLine()
            w.appendLine("_Topic ${t.id} · ${t.status.lowercase()}_")
            w.appendLine()
            if (t.description.isNotBlank()) {
                w.appendLine(t.description.trim())
                w.appendLine()
            }
            entries(sql, w, "SELECT e.* FROM entry e JOIN entry_topic et ON et.entryId = e.id WHERE et.topicId = ? AND e.deletedAt IS NULL ORDER BY e.createdAt", arrayOf(t.id))
            byParent[t.id].orEmpty().forEach { write(it, depth + 1) }
        }
        // Topics whose parent is gone are listed at the top level so nothing is left out.
        topics.filter { it.parent == null || it.parent !in ids }.forEach { write(it, 0) }
        w.appendLine("## Not in a topic")
        w.appendLine()
        entries(sql, w, "SELECT e.* FROM entry e WHERE e.deletedAt IS NULL AND NOT EXISTS (SELECT 1 FROM entry_topic et WHERE et.entryId = e.id) ORDER BY e.createdAt", emptyArray())
        w.appendLine("## History")
        w.appendLine()
        sql.query("SELECT timestamp, action, state FROM activity ORDER BY timestamp").use { c ->
            while (c.moveToNext()) {
                val undone = if (c.getString(2) == "UNDONE") " (undone)" else ""
                w.appendLine("- ${time(c.getLong(0))} — ${c.getString(1)}$undone")
            }
        }
    }

    private fun entries(sql: SupportSQLiteDatabase, w: Writer, query: String, args: Array<Any>) {
        sql.query(query, args).use { c ->
            while (c.moveToNext()) {
                val title = c.getString(c.getColumnIndexOrThrow("title")).ifBlank { "(untitled)" }
                val type = c.getString(c.getColumnIndexOrThrow("type")).lowercase()
                val body = c.getString(c.getColumnIndexOrThrow("body"))
                val created = c.getLong(c.getColumnIndexOrThrow("createdAt"))
                val id = c.getString(c.getColumnIndexOrThrow("id"))
                val capture = c.getStringOrNull(c.getColumnIndexOrThrow("captureId"))
                w.appendLine("- **$title** ($type, ${time(created)})")
                body.trim().lines().filter { it.isNotBlank() }.forEach { w.appendLine("  $it") }
                w.appendLine("  <sub>entry $id${capture?.let { " · capture $it" } ?: ""}</sub>")
            }
        }
        w.appendLine()
    }

    private fun csv(sql: SupportSQLiteDatabase, w: Writer) {
        w.appendLine(listOf("kind", "id", "title", "status", "priority", "due_date", "due_time", "zone", "completed_at", "parent_task_id", "topics", "created_at").joinToString(","))
        sql.query(
            """
            SELECT 'task', e.id, e.title, t.status, t.priority, t.dueLocalDate, t.dueLocalTime, t.zone, t.completedAt, t.parentTaskId,
                   (SELECT group_concat(tp.title, '; ') FROM entry_topic et JOIN topic tp ON tp.id = et.topicId WHERE et.entryId = e.id AND tp.deletedAt IS NULL),
                   e.createdAt
            FROM task t JOIN entry e ON e.id = t.entryId WHERE e.deletedAt IS NULL ORDER BY e.createdAt
            """,
        ).use { c ->
            while (c.moveToNext()) {
                w.appendLine(
                    listOf(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4).toString(),
                        c.getStringOrNull(5).orEmpty(), c.getStringOrNull(6).orEmpty(), c.getString(7),
                        c.getLongOrNull(8)?.let { time(it) }.orEmpty(), c.getStringOrNull(9).orEmpty(), c.getStringOrNull(10).orEmpty(), time(c.getLong(11)),
                    ).joinToString(",") { csvCell(it) },
                )
            }
        }
        sql.query(
            """
            SELECT 'reminder', r.id, COALESCE(e.title, r.label), r.state, '', r.occurrenceLocal, '', r.zone, '', r.entryId, '', r.createdAt
            FROM reminder r LEFT JOIN entry e ON e.id = r.entryId ORDER BY r.scheduledAt
            """,
        ).use { c ->
            while (c.moveToNext()) {
                w.appendLine(
                    listOf(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3), "", c.getString(5), "", c.getString(7), "",
                        c.getStringOrNull(9).orEmpty(), "", time(c.getLong(11)),
                    ).joinToString(",") { csvCell(it) },
                )
            }
        }
    }

    private fun time(millis: Long): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(zone()))

    companion object {
        /**
         * Everything the person made. Derived search data and device-local model and job records are
         * left out, and so is voice data (voice_profile, meeting_speaker): it never leaves the phone.
         */
        val EXPORT_TABLES = listOf(
            "capture", "transcript", "media_asset", "location", "topic", "topic_alias", "topic_relation", "entry", "entry_topic",
            "decision", "task", "recurrence", "reminder", "revision", "activity", "ai_proposal", "assistant_message",
            "meeting", "meeting_mark", "meeting_summary", "person",
        )

        /** Quotes a CSV cell when needed, and defuses cells a spreadsheet would run as a formula. */
        fun csvCell(value: String): String {
            val safe = if (value.isNotEmpty() && value[0] in "=+-@\t\r") "'$value" else value
            return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
        }
    }
}

private fun Cursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)

private fun Cursor.getLongOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)

private fun Cursor.toJson(): JSONObject {
    val o = JSONObject()
    for (i in 0 until columnCount) {
        val name = getColumnName(i)
        when (getType(i)) {
            Cursor.FIELD_TYPE_NULL -> o.put(name, JSONObject.NULL)
            Cursor.FIELD_TYPE_INTEGER -> o.put(name, getLong(i))
            Cursor.FIELD_TYPE_FLOAT -> o.put(name, getDouble(i))
            Cursor.FIELD_TYPE_BLOB -> o.put(name, android.util.Base64.encodeToString(getBlob(i), android.util.Base64.NO_WRAP))
            else -> o.put(name, getString(i))
        }
    }
    return o
}
