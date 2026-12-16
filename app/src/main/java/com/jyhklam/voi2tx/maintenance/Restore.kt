package com.jyhklam.voi2tx.maintenance

import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Why a backup was refused. Nothing on the device has changed when one of these is reported. */
enum class RestoreProblem { NOT_A_BACKUP, CORRUPT, NEWER_FORMAT, NEWER_SCHEMA, UNSAFE_PATH, TOO_LARGE, HASH_MISMATCH, NO_SPACE, DATABASE_INVALID }

class RestoreException(val problem: RestoreProblem, message: String) : Exception(message)

/** What a staged backup would put in place of the current data. */
data class RestorePreview(
    val createdAt: Long,
    val appVersion: String,
    val schemaVersion: Int,
    val counts: Map<String, Int>,
    val photos: Boolean,
    val audio: Boolean,
    /** Photos or recordings that were already missing when the backup was made. */
    val missing: Int,
    val archiveBytes: Long,
)

/** Where restore keeps its files. Everything lives inside the app's own storage. */
class RestorePaths(val base: File, val roots: StorageRoots, val databaseFile: File) {
    val upload get() = File(base, "upload.zip")
    val staged get() = File(base, "staged")
    val stagedDatabase get() = File(staged, "database/voi2tx.db")
    val stagedPreferences get() = File(staged, "preferences.json")
    fun stagedMedia(root: StorageRoot) = File(staged, "media/${root.name}")
    val previous get() = File(base, "previous")
    val previousDatabase get() = File(previous, "database/voi2tx.db")
    fun previousMedia(root: StorageRoot) = File(previous, "media/${root.name}")
    val journal get() = File(base, "journal.json")
}

/** Restore states, written to the journal before each step so an interrupted restore can be undone. */
enum class RestoreState { PREPARED, CONFIRMED, SWAPPING, VERIFYING, DONE, ROLLED_BACK, FAILED }

/**
 * Checks and stages a backup (R14, T15, T16). The archive is copied into app storage, its manifest
 * read and every file checked for a safe name, the declared size and the declared SHA-256. The
 * database is opened (and migrated if it is older) in staging. Only then is the restore marked
 * ready; the current data is replaced on the next start by [RestoreSwap], with the previous data
 * kept until the new data has opened cleanly.
 */
class RestoreService(
    private val paths: RestorePaths,
    private val openStaged: (File) -> Voi2TxDatabase,
    private val appVersionCode: Long,
    private val freeBytes: (File) -> Long,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = MAX_ENTRIES,
) {
    /** Copies, checks and stages a backup. Throws [RestoreException] and leaves no staged data on any problem. */
    fun prepare(open: () -> InputStream): RestorePreview {
        RestoreJournal.read(paths)?.let { if (it.state in ACTIVE) throw IllegalStateException("A restore is already in progress") }
        cleanStaging()
        paths.base.mkdirs()
        try {
            open().use { input -> paths.upload.outputStream().use { input.copyTo(it) } }
            val preview = stage()
            RestoreJournal.write(paths, JSONObject().put("state", RestoreState.PREPARED.name).put("appVersionCode", appVersionCode).put("preview", preview.toJson()))
            return preview
        } catch (e: Throwable) {
            cleanStaging()
            throw e
        } finally {
            paths.upload.delete()
        }
    }

    /** The staged restore waiting for confirmation, if any. */
    fun pending(): RestorePreview? {
        val j = RestoreJournal.read(paths) ?: return null
        if (j.state != RestoreState.PREPARED) return null
        return j.json.optJSONObject("preview")?.let { previewFrom(it) }
    }

    /** The person confirmed: the swap happens on the next start. */
    fun confirm() {
        val j = RestoreJournal.read(paths) ?: throw IllegalStateException("Nothing to restore")
        check(j.state == RestoreState.PREPARED) { "Nothing to restore" }
        RestoreJournal.write(paths, j.json.put("state", RestoreState.CONFIRMED.name))
    }

    fun discard() {
        val j = RestoreJournal.read(paths)
        if (j != null && j.state != RestoreState.PREPARED) return
        cleanStaging()
    }

    /** The outcome of the last restore, shown once. */
    fun outcome(): RestoreState? = RestoreJournal.read(paths)?.state?.takeIf { it == RestoreState.DONE || it == RestoreState.ROLLED_BACK || it == RestoreState.FAILED }

    fun acknowledge() {
        if (outcome() != null) paths.journal.delete()
    }

    private fun cleanStaging() {
        paths.staged.deleteRecursively()
        paths.upload.delete()
        paths.journal.delete()
    }

    private fun stage(): RestorePreview {
        val archiveBytes = paths.upload.length()
        val zip = try {
            ZipFile(paths.upload)
        } catch (e: IOException) {
            throw RestoreException(RestoreProblem.NOT_A_BACKUP, "This file is not a ZIP archive")
        }
        zip.use { z ->
            if (z.size() > maxEntries) throw RestoreException(RestoreProblem.TOO_LARGE, "Too many files in the archive")
            val manifestEntry = z.getEntry(BackupFormat.MANIFEST) ?: throw RestoreException(RestoreProblem.NOT_A_BACKUP, "No manifest: not a Voi2Tx backup")
            val manifest = try {
                JSONObject(String(z.getInputStream(manifestEntry).use { readLimited(it, MAX_MANIFEST) }))
            } catch (e: RestoreException) {
                throw e
            } catch (e: Exception) {
                throw RestoreException(RestoreProblem.CORRUPT, "The manifest cannot be read")
            }
            if (manifest.optString("format") != BackupFormat.FORMAT) throw RestoreException(RestoreProblem.NOT_A_BACKUP, "Not a Voi2Tx backup")
            val format = manifest.optInt("formatVersion", -1)
            if (format < 1) throw RestoreException(RestoreProblem.CORRUPT, "The manifest has no format version")
            if (format > BackupFormat.FORMAT_VERSION) throw RestoreException(RestoreProblem.NEWER_FORMAT, "Made by a newer version of Voi2Tx")
            val schema = manifest.optInt("schemaVersion", -1)
            if (schema < 1) throw RestoreException(RestoreProblem.CORRUPT, "The manifest has no database version")
            if (schema > Voi2TxDatabase.VERSION) throw RestoreException(RestoreProblem.NEWER_SCHEMA, "Made by a newer version of Voi2Tx")

            val files = manifest.optJSONArray("files") ?: throw RestoreException(RestoreProblem.CORRUPT, "The manifest lists no files")
            if (files.length() > maxEntries) throw RestoreException(RestoreProblem.TOO_LARGE, "Too many files in the archive")
            data class Planned(val name: String, val size: Long, val sha256: String, val target: File)
            val planned = mutableListOf<Planned>()
            val names = HashSet<String>()
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: throw RestoreException(RestoreProblem.CORRUPT, "Bad file record in the manifest")
                val name = f.optString("name")
                val size = f.optLong("size", -1)
                val sha = f.optString("sha256").lowercase()
                if (size < 0 || !sha.matches(Regex("[0-9a-f]{64}"))) throw RestoreException(RestoreProblem.CORRUPT, "Bad file record in the manifest")
                if (!names.add(name)) throw RestoreException(RestoreProblem.CORRUPT, "A file is listed twice")
                planned += Planned(name, size, sha, targetFor(name))
            }
            if (BackupFormat.DATABASE !in names) throw RestoreException(RestoreProblem.CORRUPT, "The backup has no database")
            // Every file in the archive must be one the manifest describes.
            val entries = z.entries().toList()
            if (entries.any { !it.isDirectory && it.name != BackupFormat.MANIFEST && it.name !in names }) {
                throw RestoreException(RestoreProblem.CORRUPT, "The archive holds files the manifest does not list")
            }
            val total = planned.sumOf { it.size }
            if (total > MAX_TOTAL_BYTES) throw RestoreException(RestoreProblem.TOO_LARGE, "The backup is too large")
            if (freeBytes(paths.base) < total + SPACE_MARGIN) throw RestoreException(RestoreProblem.NO_SPACE, "Not enough free space to restore")

            for (p in planned) {
                val entry = z.getEntry(p.name) ?: throw RestoreException(RestoreProblem.CORRUPT, "A listed file is missing from the archive")
                p.target.parentFile?.mkdirs()
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L
                z.getInputStream(entry).use { input ->
                    p.target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            written += n
                            // Never write past the declared size, whatever the archive claims.
                            if (written > p.size) throw RestoreException(RestoreProblem.CORRUPT, "A file is larger than the manifest says")
                            digest.update(buf, 0, n)
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (written != p.size) throw RestoreException(RestoreProblem.CORRUPT, "A file is smaller than the manifest says")
                if (digest.digest().toHex() != p.sha256) throw RestoreException(RestoreProblem.HASH_MISMATCH, "A file does not match its checksum")
            }
            checkDatabase(schema)
            val options = manifest.optJSONObject("options") ?: JSONObject()
            val counts = manifest.optJSONObject("counts")?.let { c -> c.keys().asSequence().associateWith { c.optInt(it) } }.orEmpty()
            return RestorePreview(
                createdAt = manifest.optLong("createdAt"),
                appVersion = manifest.optString("appVersion"),
                schemaVersion = schema,
                counts = counts,
                photos = options.optBoolean("photos"),
                audio = options.optBoolean("audio"),
                missing = manifest.optJSONArray("missing")?.length() ?: 0,
                archiveBytes = archiveBytes,
            )
        }
    }

    /** Maps a manifest name to its place in staging. Anything that is not a known, safe name is refused. */
    private fun targetFor(name: String): File {
        val target = when {
            name == BackupFormat.DATABASE -> paths.stagedDatabase
            name == BackupFormat.PREFERENCES -> paths.stagedPreferences
            name.startsWith(BackupFormat.MEDIA) -> {
                val rest = name.removePrefix(BackupFormat.MEDIA)
                val rootName = rest.substringBefore('/')
                val relative = rest.substringAfter('/', "")
                val root = BackupFormat.MEDIA_ROOTS.firstOrNull { it.name == rootName }
                    ?: throw RestoreException(RestoreProblem.UNSAFE_PATH, "Unexpected folder in the backup")
                if (!StorageRoots.isSafeRelativePath(relative)) throw RestoreException(RestoreProblem.UNSAFE_PATH, "Unsafe file name in the backup")
                File(paths.stagedMedia(root), relative)
            }
            else -> throw RestoreException(RestoreProblem.UNSAFE_PATH, "Unexpected file in the backup")
        }
        val base = paths.staged.canonicalFile
        if (!target.canonicalFile.path.startsWith(base.path + File.separator)) throw RestoreException(RestoreProblem.UNSAFE_PATH, "Unsafe file name in the backup")
        return target
    }

    /**
     * Opens the staged database through Room, which migrates an older backup along the tested path,
     * then checks it and marks photos and recordings that are not in the backup as removed.
     */
    private fun checkDatabase(schema: Int) {
        // Checked without Room first: Android's default handler would delete a damaged file and open an empty
        // database in its place, which would then "restore" as nothing at all.
        val header = ByteArray(16)
        val read = paths.stagedDatabase.inputStream().use { it.read(header) }
        if (read != 16 || !header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII))) {
            throw RestoreException(RestoreProblem.DATABASE_INVALID, "The backup database is not a database")
        }
        try {
            SQLiteDatabase.openDatabase(
                paths.stagedDatabase.path, null, SQLiteDatabase.OPEN_READONLY,
                DatabaseErrorHandler { throw SQLiteException("damaged") },
            ).use { raw ->
                val ok = raw.rawQuery("PRAGMA integrity_check", null).use { c -> c.moveToFirst() && c.getString(0) == "ok" }
                if (!ok) throw RestoreException(RestoreProblem.DATABASE_INVALID, "The backup database is damaged")
                if (raw.version != schema) throw RestoreException(RestoreProblem.CORRUPT, "The database version does not match the manifest")
                val hasRoom = raw.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'room_master_table'", null).use { it.moveToFirst() }
                if (!hasRoom) throw RestoreException(RestoreProblem.DATABASE_INVALID, "Not a Voi2Tx database")
            }
        } catch (e: RestoreException) {
            throw e
        } catch (e: Exception) {
            throw RestoreException(RestoreProblem.DATABASE_INVALID, "The backup database cannot be opened")
        }
        val db = try {
            openStaged(paths.stagedDatabase)
        } catch (e: Exception) {
            throw RestoreException(RestoreProblem.DATABASE_INVALID, "The backup database cannot be opened")
        }
        try {
            val sql = db.openHelper.writableDatabase
            val ok = sql.query("PRAGMA integrity_check").use { c -> c.moveToFirst() && c.getString(0) == "ok" }
            if (!ok) throw RestoreException(RestoreProblem.DATABASE_INVALID, "The backup database is damaged")
            val orphans = sql.query("PRAGMA foreign_key_check").use { it.count }
            if (orphans > 0) throw RestoreException(RestoreProblem.DATABASE_INVALID, "The backup database has broken links")
            val now = clock()
            val absent = mutableListOf<Pair<String, String>>()
            sql.query("SELECT id, root, path, kind, captureId FROM media_asset WHERE removedAt IS NULL AND path != ''").use { c ->
                while (c.moveToNext()) {
                    val root = BackupFormat.MEDIA_ROOTS.firstOrNull { it.name == c.getString(1) }
                    val present = root != null && StorageRoots.isSafeRelativePath(c.getString(2)) && File(paths.stagedMedia(root), c.getString(2)).isFile
                    if (!present) absent += c.getString(0) to (if (c.getString(3) == "AUDIO") c.getString(4) else "")
                }
            }
            sql.beginTransaction()
            try {
                absent.forEach { (assetId, audioCapture) ->
                    sql.execSQL("UPDATE media_asset SET status = 'REMOVED', removedAt = ? WHERE id = ?", arrayOf<Any>(now, assetId))
                    if (audioCapture.isNotEmpty()) {
                        // Without the recording there is nothing left to transcribe.
                        sql.execSQL(
                            "UPDATE job SET state = 'CANCELED', updatedAt = ? WHERE captureId = ? AND kind = 'TRANSCRIBE' " +
                                "AND state IN ('WAITING', 'READY', 'RUNNING', 'FAILED_RETRYABLE')",
                            arrayOf<Any>(now, audioCapture),
                        )
                    }
                }
                sql.setTransactionSuccessful()
            } finally {
                sql.endTransaction()
            }
        } catch (e: RestoreException) {
            throw e
        } catch (e: Exception) {
            throw RestoreException(RestoreProblem.DATABASE_INVALID, "The backup database cannot be used")
        } finally {
            db.close()
        }
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > limit) throw RestoreException(RestoreProblem.CORRUPT, "The manifest is too large")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_ENTRIES = 200_000
        const val MAX_MANIFEST = 32 * 1024 * 1024
        const val MAX_TOTAL_BYTES = 64L * 1024 * 1024 * 1024
        const val SPACE_MARGIN = 64L * 1024 * 1024
        private val ACTIVE = setOf(RestoreState.CONFIRMED, RestoreState.SWAPPING, RestoreState.VERIFYING)
    }
}

internal fun RestorePreview.toJson(): JSONObject = JSONObject()
    .put("createdAt", createdAt).put("appVersion", appVersion).put("schemaVersion", schemaVersion)
    .put("counts", JSONObject(counts as Map<*, *>)).put("photos", photos).put("audio", audio)
    .put("missing", missing).put("archiveBytes", archiveBytes)

internal fun previewFrom(j: JSONObject): RestorePreview = RestorePreview(
    createdAt = j.optLong("createdAt"),
    appVersion = j.optString("appVersion"),
    schemaVersion = j.optInt("schemaVersion"),
    counts = j.optJSONObject("counts")?.let { c -> c.keys().asSequence().associateWith { c.optInt(it) } }.orEmpty(),
    photos = j.optBoolean("photos"),
    audio = j.optBoolean("audio"),
    missing = j.optInt("missing"),
    archiveBytes = j.optLong("archiveBytes"),
)

internal class RestoreJournal(val state: RestoreState, val json: JSONObject) {
    companion object {
        fun read(paths: RestorePaths): RestoreJournal? {
            if (!paths.journal.isFile) return null
            val json = runCatching { JSONObject(paths.journal.readText()) }.getOrNull() ?: return null
            val state = runCatching { RestoreState.valueOf(json.getString("state")) }.getOrNull() ?: return null
            return RestoreJournal(state, json)
        }

        /** Writes the journal atomically: a crash leaves either the old or the new state, never half of one. */
        fun write(paths: RestorePaths, json: JSONObject) {
            paths.base.mkdirs()
            val tmp = File(paths.base, "journal.tmp")
            tmp.outputStream().use { out ->
                out.write(json.toString().toByteArray())
                out.fd.sync()
            }
            if (!tmp.renameTo(paths.journal)) throw IOException("Could not write the restore journal")
        }
    }
}

/**
 * Puts a confirmed restore in place on app start, before the database is opened (no connection or
 * writer is running then). Current data is moved aside, the staged data moved in, and the journal
 * records each step; an interrupted or failed swap is rolled back to the previous data.
 */
object RestoreSwap {

    fun applyPending(paths: RestorePaths, appVersionCode: Long, restoreSettings: (JSONObject) -> Unit) {
        val j = RestoreJournal.read(paths) ?: return
        when (j.state) {
            RestoreState.CONFIRMED -> {
                if (j.json.optLong("appVersionCode") != appVersionCode) {
                    // The app changed since the backup was checked; it must be checked again.
                    paths.staged.deleteRecursively()
                    RestoreJournal.write(paths, j.json.put("state", RestoreState.FAILED.name).put("reason", "APP_UPDATED"))
                    return
                }
                try {
                    swap(paths, j.json)
                    restoreSettings(runCatching { JSONObject(paths.stagedPreferences.readText()) }.getOrDefault(JSONObject()))
                    RestoreJournal.write(paths, j.json.put("state", RestoreState.VERIFYING.name).put("starts", 0))
                } catch (e: Exception) {
                    rollBack(paths, j.json)
                }
            }
            RestoreState.SWAPPING -> rollBack(paths, j.json)
            RestoreState.VERIFYING -> {
                // A start that never reached [finish] means the restored data did not open; give it one more try.
                val starts = j.json.optInt("starts") + 1
                if (starts > 1) rollBack(paths, j.json) else RestoreJournal.write(paths, j.json.put("starts", starts))
            }
            else -> Unit
        }
    }

    /** True while a restore waits for [finish] after a swap. */
    fun awaitingFinish(paths: RestorePaths): Boolean = RestoreJournal.read(paths)?.state == RestoreState.VERIFYING

    /** The restored data opened and works: drop the previous data and the staging files. */
    fun finish(paths: RestorePaths) {
        val j = RestoreJournal.read(paths) ?: return
        if (j.state != RestoreState.VERIFYING) return
        RestoreJournal.write(paths, j.json.put("state", RestoreState.DONE.name))
        paths.previous.deleteRecursively()
        paths.staged.deleteRecursively()
    }

    private fun swap(paths: RestorePaths, json: JSONObject) {
        RestoreJournal.write(paths, json.put("state", RestoreState.SWAPPING.name))
        val db = paths.databaseFile
        // 1. Move the current data aside.
        paths.previousDatabase.parentFile?.mkdirs()
        SQLITE_SUFFIXES.forEach { s -> File(db.path + s).takeIf { it.exists() }?.let { move(it, File(paths.previousDatabase.path + s)) } }
        BackupFormat.MEDIA_ROOTS.forEach { root ->
            val live = paths.roots.dir(root)
            if (live.exists()) move(live, paths.previousMedia(root).also { it.parentFile?.mkdirs() })
        }
        // 2. Move the staged data in.
        db.parentFile?.mkdirs()
        SQLITE_SUFFIXES.forEach { s -> File(paths.stagedDatabase.path + s).takeIf { it.exists() }?.let { move(it, File(db.path + s)) } }
        BackupFormat.MEDIA_ROOTS.forEach { root ->
            val staged = paths.stagedMedia(root)
            if (staged.exists()) move(staged, paths.roots.dir(root)) else paths.roots.dir(root).mkdirs()
        }
        // 3. Models are files on this device: keep this device's model list, not the backup's.
        // A damaged file must fail here (and be rolled back), never be replaced by an empty database.
        val sql = SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE, DatabaseErrorHandler { throw SQLiteException("damaged") })
        try {
            if (paths.previousDatabase.isFile) {
                sql.execSQL("ATTACH DATABASE ? AS prev", arrayOf(paths.previousDatabase.path))
                sql.beginTransaction()
                try {
                    sql.execSQL("DELETE FROM main.model_inventory")
                    sql.execSQL("INSERT INTO main.model_inventory SELECT * FROM prev.model_inventory")
                    sql.setTransactionSuccessful()
                } finally {
                    sql.endTransaction()
                }
                sql.execSQL("DETACH DATABASE prev")
            }
            val ok = sql.rawQuery("PRAGMA integrity_check", null).use { c -> c.moveToFirst() && c.getString(0) == "ok" }
            if (!ok) throw IOException("Restored database failed its check")
        } finally {
            sql.close()
        }
    }

    private fun rollBack(paths: RestorePaths, json: JSONObject) {
        val db = paths.databaseFile
        if (paths.previousDatabase.exists()) {
            SQLITE_SUFFIXES.forEach { s -> File(db.path + s).delete() }
            SQLITE_SUFFIXES.forEach { s -> File(paths.previousDatabase.path + s).takeIf { it.exists() }?.let { move(it, File(db.path + s)) } }
        }
        BackupFormat.MEDIA_ROOTS.forEach { root ->
            val prev = paths.previousMedia(root)
            if (prev.exists()) {
                paths.roots.dir(root).deleteRecursively()
                move(prev, paths.roots.dir(root))
            }
        }
        paths.previous.deleteRecursively()
        paths.staged.deleteRecursively()
        RestoreJournal.write(paths, json.put("state", RestoreState.ROLLED_BACK.name))
    }

    private fun move(from: File, to: File) {
        if (to.exists()) to.deleteRecursively()
        if (!from.renameTo(to)) throw IOException("Could not move ${from.name}")
    }

    private val SQLITE_SUFFIXES = listOf("", "-wal", "-shm", "-journal")
}
