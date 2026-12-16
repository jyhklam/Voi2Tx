package com.jyhklam.voi2tx.data

import java.io.File

/**
 * Segregated, app-private storage roots (Database and Storage spec §3).
 * Files are referenced in the database as (root, relative path), never as absolute device paths,
 * so they survive restore onto another device and app updates.
 */
enum class StorageRoot(val dirName: String, val subdirs: List<String>) {
    MODELS("models", listOf("stt", "llm", "embeddings")),
    RECORDINGS("recordings", listOf("pending", "processed", "protected")),
    ATTACHMENTS("attachments", listOf("photos/camera", "photos/imported", "documents")),
    INDEXES("indexes", listOf("vectors", "semantic-cache")),
    CONFIGURATION("configuration", listOf("providers", "models", "prompts", "preferences")),
    BACKUPS("backups", listOf("manual")),
    EXPORTS("exports", listOf("markdown", "json", "csv", "media")),
    LOGS("logs", emptyList()),
    DIAGNOSTICS("diagnostics", emptyList()),
    PERFORMANCE("performance", emptyList()),
    BENCHMARKS("benchmarks", emptyList()),
    ANALYTICS("analytics", emptyList()),
    TELEMETRY("telemetry", emptyList()),
    DOWNLOADS("downloads", listOf("pending", "staging")),
}

class StorageRoots(private val filesDir: File) {

    /** Creates the folder layout. Safe to call on every start; never deletes anything. */
    fun ensureCreated() {
        StorageRoot.entries.forEach { root ->
            dir(root).mkdirs()
            root.subdirs.forEach { File(dir(root), it).mkdirs() }
        }
    }

    fun dir(root: StorageRoot): File = File(filesDir, root.dirName)

    /**
     * Resolves a stored relative path inside its root. Rejects absolute paths, ".." segments and
     * anything that would land outside the root, so a bad database row or a crafted backup can
     * never make the app read or delete files elsewhere.
     */
    fun resolve(root: StorageRoot, relativePath: String): File {
        require(isSafeRelativePath(relativePath)) { "Unsafe relative path" }
        val base = dir(root).canonicalFile
        val target = File(base, relativePath).canonicalFile
        require(target.path.startsWith(base.path + File.separator)) { "Path escapes its storage root" }
        return target
    }

    companion object {
        fun isSafeRelativePath(path: String): Boolean {
            if (path.isBlank() || path.length > 512) return false
            if (path.startsWith("/") || path.startsWith("\\") || path.contains('\u0000')) return false
            if (path.contains('\\') || path.contains(':')) return false
            val segments = path.split('/')
            return segments.none { it.isEmpty() || it == "." || it == ".." }
        }
    }
}

/** Bytes used under a folder, counted file by file. Never follows links out of the folder. */
fun File.usedBytes(): Long = if (!exists()) 0L else walkTopDown().filter { it.isFile }.sumOf { it.length() }
