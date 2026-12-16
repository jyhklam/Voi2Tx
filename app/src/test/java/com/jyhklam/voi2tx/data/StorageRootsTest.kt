package com.jyhklam.voi2tx.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageRootsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun createsEverySegregatedRootWithoutDeletingAnything() {
        val keep = tmp.newFile("existing.txt")
        val roots = StorageRoots(tmp.root)
        roots.ensureCreated()
        roots.ensureCreated() // idempotent
        StorageRoot.entries.forEach { assertTrue(it.name, roots.dir(it).isDirectory) }
        assertTrue(java.io.File(roots.dir(StorageRoot.RECORDINGS), "pending").isDirectory)
        assertTrue(keep.exists())
    }

    @Test fun resolvesSafePathsInsideTheirRoot() {
        val roots = StorageRoots(tmp.root)
        val file = roots.resolve(StorageRoot.RECORDINGS, "pending/abc.aac")
        assertEquals(java.io.File(tmp.root, "recordings/pending/abc.aac").canonicalPath, file.path)
    }

    @Test fun rejectsTraversalAndAbsolutePaths() {
        listOf("../voi2tx.db", "pending/../../x", "/etc/passwd", "", "a//b", "./a", "a\\b", "C:/x").forEach {
            assertFalse(it, StorageRoots.isSafeRelativePath(it))
        }
        val roots = StorageRoots(tmp.root)
        val result = runCatching { roots.resolve(StorageRoot.RECORDINGS, "../databases/voi2tx.db") }
        assertTrue(result.isFailure)
    }
}
