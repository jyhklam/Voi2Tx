package com.jyhklam.voi2tx.maintenance

import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** What a storage category is, so the explorer can say what clearing it would mean. */
enum class StorageCategory { ROOT, DATABASE, CACHE, OTHER, APP }

/** A folder or file and the bytes it holds (subfolders included). */
data class StorageNode(
    val name: String,
    val category: StorageCategory,
    val bytes: Long,
    val files: Int,
    /** The folder to drill into, or null for a single file or a summary row. */
    val dir: File?,
    val root: StorageRoot? = null,
)

data class StorageReport(val categories: List<StorageNode>, val appBytes: Long) {
    /** Data the app keeps on the device. The installed app itself is reported separately. */
    val dataBytes: Long get() = categories.sumOf { it.bytes }
}

/**
 * Measures where the app's space goes (R13/R16, Storage Explorer). Each byte is counted once:
 * the storage roots, the database and the caches are separate folders, and "other" is whatever
 * remains of the app's data folder. Links are never followed.
 */
class StorageInspector(
    private val roots: StorageRoots,
    private val dataDir: File,
    private val cacheDir: File,
    private val databaseFile: File,
    private val appFiles: List<File> = emptyList(),
) {
    fun report(): StorageReport {
        val nodes = mutableListOf<StorageNode>()
        StorageRoot.entries.forEach { root ->
            val dir = roots.dir(root)
            val (bytes, files) = measure(dir)
            nodes += StorageNode(root.dirName, StorageCategory.ROOT, bytes, files, dir, root)
        }
        val dbFiles = databaseFiles()
        nodes += StorageNode(databaseFile.name, StorageCategory.DATABASE, dbFiles.sumOf { it.length() }, dbFiles.size, null)
        val (cacheBytes, cacheCount) = measure(cacheDir)
        nodes += StorageNode(cacheDir.name, StorageCategory.CACHE, cacheBytes, cacheCount, cacheDir)
        val (allBytes, allFiles) = measure(dataDir)
        val counted = nodes.filter { it.dir == null || it.dir.isUnder(dataDir) }
        val other = (allBytes - counted.sumOf { it.bytes }).coerceAtLeast(0)
        val otherFiles = (allFiles - counted.sumOf { it.files }).coerceAtLeast(0)
        nodes += StorageNode("other", StorageCategory.OTHER, other, otherFiles, null)
        return StorageReport(nodes, appFiles.filter { it.isFile }.sumOf { it.length() })
    }

    /** The folders and files directly inside [dir], largest first. Only folders inside the app's data are listed. */
    fun children(dir: File): List<StorageNode> {
        require(dir.isUnder(dataDir) || dir.canonicalFile == dataDir.canonicalFile) { "Outside the app's data" }
        val entries = dir.listFiles().orEmpty().filterNot { isLink(it) }
        return entries.map { f ->
            val (bytes, files) = measure(f)
            StorageNode(f.name, StorageCategory.ROOT, bytes, files, if (f.isDirectory) f else null)
        }.sortedByDescending { it.bytes }
    }

    /**
     * Deletes cached files the app can rebuild. Files changed in the last [keepRecentMillis] are left,
     * because a running transcription may still be using them. Returns the bytes freed.
     */
    fun clearCache(now: Long = System.currentTimeMillis(), keepRecentMillis: Long = RECENT_MILLIS): Long {
        var freed = 0L
        cacheDir.listFiles().orEmpty().forEach { top -> freed += deleteOld(top, now - keepRecentMillis) }
        return freed
    }

    private fun deleteOld(f: File, olderThan: Long): Long {
        if (isLink(f)) return 0
        if (f.isDirectory) {
            var freed = 0L
            f.listFiles().orEmpty().forEach { freed += deleteOld(it, olderThan) }
            if (f.listFiles().isNullOrEmpty()) f.delete()
            return freed
        }
        if (f.lastModified() >= olderThan) return 0
        val size = f.length()
        return if (f.delete()) size else 0
    }

    private fun databaseFiles(): List<File> =
        listOf("", "-wal", "-shm", "-journal").map { File(databaseFile.path + it) }.filter { it.isFile }

    private fun measure(f: File): Pair<Long, Int> {
        if (!f.exists() || isLink(f)) return 0L to 0
        if (f.isFile) return f.length() to 1
        var bytes = 0L
        var files = 0
        f.listFiles().orEmpty().forEach { child ->
            val (b, n) = measure(child)
            bytes += b
            files += n
        }
        return bytes to files
    }

    private fun isLink(f: File): Boolean = Files.isSymbolicLink(f.toPath()) || !Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun File.isUnder(parent: File): Boolean = canonicalFile.path.startsWith(parent.canonicalFile.path + File.separator)

    companion object {
        const val RECENT_MILLIS = 10L * 60 * 1000
    }
}
