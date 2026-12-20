package com.jyhklam.voi2tx.maintenance

import android.database.sqlite.SQLiteDatabase
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What a backup holds besides the database (Database spec §5). Photos by default, audio when asked; meeting audio always. */
data class BackupOptions(val photos: Boolean = true, val audio: Boolean = false)

data class BackupSummary(val bytesWritten: Long, val files: Int, val counts: Map<String, Int>, val missing: Int)

/** The layout of a backup ZIP. Changing it means a new [FORMAT_VERSION] and a restore path for the old one. */
object BackupFormat {
    const val FORMAT = "voi2tx-backup"
    const val FORMAT_VERSION = 1
    const val MANIFEST = "manifest.json"
    const val DATABASE = "database/voi2tx.db"
    const val PREFERENCES = "preferences.json"
    const val MEDIA = "media/"

    /** Only these roots are ever written to or read from a backup. */
    val MEDIA_ROOTS = setOf(StorageRoot.RECORDINGS, StorageRoot.ATTACHMENTS)

    /** Tables made from other data; they are left out and rebuilt after a restore. */
    val DERIVED_TABLES = listOf("search_chunk", "search_fts", "search_doc")

    val COUNTED = linkedMapOf(
        "captures" to "SELECT COUNT(*) FROM capture WHERE deletedAt IS NULL",
        "entries" to "SELECT COUNT(*) FROM entry WHERE deletedAt IS NULL",
        "topics" to "SELECT COUNT(*) FROM topic WHERE deletedAt IS NULL",
        "tasks" to "SELECT COUNT(*) FROM task",
        "reminders" to "SELECT COUNT(*) FROM reminder",
        "revisions" to "SELECT COUNT(*) FROM revision",
        "transcripts" to "SELECT COUNT(*) FROM transcript",
    )

    fun mediaName(root: StorageRoot, path: String) = "$MEDIA${root.name}/$path"
}

/**
 * Writes a manual, unencrypted backup ZIP (R14): a consistent database snapshot without derived
 * search data, the person's photos (and recordings if chosen), non-secret settings and a manifest
 * with the size and SHA-256 of every file. Model files, caches, logs and provider keys are never included.
 */
class BackupWriter(
    private val db: Voi2TxDatabase,
    private val roots: StorageRoots,
    private val databaseFile: File,
    private val workDir: File,
    private val appVersion: String,
    private val settings: () -> JSONObject,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun write(out: OutputStream, options: BackupOptions): BackupSummary {
        workDir.mkdirs()
        val snapshot = File(workDir, "backup-${clock()}.db")
        try {
            takeSnapshot(db, databaseFile, snapshot)
            val (schema, counts, media) = prepareSnapshot(snapshot, options)
            val files = JSONArray()
            val missing = JSONArray()
            var written = 0L
            val zip = ZipOutputStream(out.buffered())
            zip.setLevel(Deflater.DEFAULT_COMPRESSION)
            written += zip.add(BackupFormat.DATABASE, snapshot, files)
            written += zip.addBytes(BackupFormat.PREFERENCES, settings().toString(2).toByteArray(), files)
            // Photos and audio are already compressed; storing them saves time and battery.
            zip.setLevel(Deflater.NO_COMPRESSION)
            for (m in media) {
                val root = runCatching { StorageRoot.valueOf(m.root) }.getOrNull()
                val file = root?.let { runCatching { roots.resolve(it, m.path) }.getOrNull() }
                if (root == null || root !in BackupFormat.MEDIA_ROOTS || file == null || !file.isFile) {
                    missing.put(JSONObject().put("id", m.id).put("kind", m.kind).put("captureId", m.captureId))
                    continue
                }
                written += zip.add(BackupFormat.mediaName(root, m.path), file, files)
            }
            zip.setLevel(Deflater.DEFAULT_COMPRESSION)
            val manifest = JSONObject()
                .put("format", BackupFormat.FORMAT)
                .put("formatVersion", BackupFormat.FORMAT_VERSION)
                .put("appVersion", appVersion)
                .put("schemaVersion", schema)
                .put("createdAt", clock())
                .put("encrypted", false)
                .put("options", JSONObject().put("photos", options.photos).put("audio", options.audio))
                .put("counts", JSONObject(counts as Map<*, *>))
                .put("files", files)
                .put("missing", missing)
            zip.putNextEntry(ZipEntry(BackupFormat.MANIFEST))
            zip.write(manifest.toString(2).toByteArray())
            zip.closeEntry()
            zip.finish()
            zip.flush()
            return BackupSummary(written, files.length(), counts, missing.length())
        } finally {
            listOf("", "-wal", "-shm", "-journal").forEach { File(snapshot.path + it).delete() }
        }
    }

    private data class Prepared(val schema: Int, val counts: Map<String, Int>, val media: List<MediaRow>)

    private data class MediaRow(val id: String, val root: String, val path: String, val kind: String, val captureId: String)

    /** Strips derived and transient data from the snapshot, then reads what the manifest needs from it. */
    private fun prepareSnapshot(file: File, options: BackupOptions): Prepared {
        val sql = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            sql.beginTransaction()
            try {
                BackupFormat.DERIVED_TABLES.forEach { sql.execSQL("DELETE FROM $it") }
                // Work that was running when the snapshot was taken is queued again after a restore; leases are device-local.
                sql.execSQL("UPDATE job SET state = 'READY', leaseUntil = NULL WHERE state = 'RUNNING'")
                sql.execSQL("UPDATE job SET leaseUntil = NULL")
                sql.setTransactionSuccessful()
            } finally {
                sql.endTransaction()
            }
            sql.execSQL("VACUUM")
            val schema = sql.version
            val counts = BackupFormat.COUNTED.mapValues { (_, q) -> sql.rawQuery(q, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 } }
            val kinds = buildList { if (options.photos) add("'PHOTO'"); if (options.audio) add("'AUDIO'") }
            // Meeting recordings are always kept: the audio is the record of a meeting or lecture.
            val chosen = if (kinds.isEmpty()) "0" else "kind IN (${kinds.joinToString()})"
            val media = sql.rawQuery(
                "SELECT id, root, path, kind, captureId FROM media_asset WHERE removedAt IS NULL AND path != '' " +
                    "AND status NOT IN ('PREPARING', 'RECORDING') AND ($chosen OR (kind = 'AUDIO' AND captureId IN " +
                    "(SELECT captureId FROM meeting))) ORDER BY id",
                null,
            ).use { c ->
                buildList { while (c.moveToNext()) add(MediaRow(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4))) }
            }
            return Prepared(schema, counts + ("photos" to media.count { it.kind == "PHOTO" }) + ("recordings" to media.count { it.kind == "AUDIO" }), media)
        } finally {
            sql.close()
        }
    }

    companion object {
        /**
         * A consistent copy of the live database. VACUUM INTO (SQLite 3.27+, Android 11+) copies one committed
         * state while the app keeps working. Older SQLite: writers are held off while the file and its
         * write-ahead log are copied together; SQLite replays the log when the copy is opened.
         */
        fun takeSnapshot(db: Voi2TxDatabase, liveFile: File, target: File) {
            listOf("", "-wal", "-shm", "-journal").forEach { File(target.path + it).delete() }
            val sql = db.openHelper.writableDatabase
            val version = sql.query("SELECT sqlite_version()").use { c -> c.moveToFirst(); c.getString(0) }
            if (atLeast(version, 3, 27)) {
                sql.execSQL("VACUUM INTO ?", arrayOf(target.absolutePath))
            } else {
                db.runInTransaction {
                    liveFile.copyTo(target, overwrite = true)
                    val wal = File(liveFile.path + "-wal")
                    if (wal.isFile) wal.copyTo(File(target.path + "-wal"), overwrite = true)
                }
            }
        }

        internal fun atLeast(version: String, major: Int, minor: Int): Boolean {
            val parts = version.split('.').mapNotNull { it.toIntOrNull() }
            val ma = parts.getOrElse(0) { 0 }
            val mi = parts.getOrElse(1) { 0 }
            return ma > major || (ma == major && mi >= minor)
        }
    }
}

private fun ZipOutputStream.add(name: String, file: File, files: JSONArray): Long = file.inputStream().use { addStream(name, it, files) }

private fun ZipOutputStream.addBytes(name: String, bytes: ByteArray, files: JSONArray): Long = addStream(name, bytes.inputStream(), files)

private fun ZipOutputStream.addStream(name: String, input: InputStream, files: JSONArray): Long {
    putNextEntry(ZipEntry(name))
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(64 * 1024)
    var size = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        digest.update(buf, 0, n)
        write(buf, 0, n)
        size += n
    }
    closeEntry()
    files.put(JSONObject().put("name", name).put("size", size).put("sha256", digest.digest().toHex()))
    return size
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
