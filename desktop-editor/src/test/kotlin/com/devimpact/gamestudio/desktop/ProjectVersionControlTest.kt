package com.devimpact.gamestudio.desktop

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ProjectVersionControlTest {
    @Test fun snapshotsCompareAndRestoreFiles() {
        val root=Files.createTempDirectory("gplatform-vcs").toFile()
        try {
            File(root,"specifications").mkdirs()
            val file=File(root,"specifications/working-copy.txt")
            file.writeText("first")
            val vcs=ProjectVersionControl(root)
            val first=vcs.createSnapshot("first")
            file.writeText("second")
            val second=vcs.createSnapshot("second")
            assertEquals(ProjectFileChangeKind.MODIFIED,vcs.compare(first.id,second.id).single().kind)
            val result=vcs.restore(first.id,ConflictResolution.RESTORE_VERSION)
            assertEquals("first",file.readText())
            assertTrue(result.restoredFiles>0)
            assertTrue(vcs.listVersions().size>=3)
        } finally { root.deleteRecursively() }
    }

    @Test fun restoreFindsAndPreservesConflicts() {
        val root=Files.createTempDirectory("gplatform-conflict").toFile()
        try {
            File(root,"specifications").mkdirs()
            val file=File(root,"specifications/working-copy.txt")
            file.writeText("base")
            val vcs=ProjectVersionControl(root)
            val base=vcs.createSnapshot("base")
            file.writeText("saved")
            vcs.createSnapshot("saved")
            file.writeText("local unsaved")
            assertTrue(vcs.analyzeRestore(base.id).conflicts.contains("specifications/working-copy.txt"))
            val result=vcs.restore(base.id,ConflictResolution.KEEP_BOTH)
            assertEquals("base",file.readText())
            assertTrue(result.preservedConflicts.contains("specifications/working-copy.txt"))
            assertTrue(File(root,".devimpact/conflicts").walkTopDown().filter { it.isFile }.any { it.readText()=="local unsaved" })
        } finally { root.deleteRecursively() }
    }

    @Test fun textDiffShowsChangedLines() {
        val root=Files.createTempDirectory("gplatform-textdiff").toFile()
        try {
            File(root,"specifications").mkdirs()
            val file=File(root,"specifications/working-copy.txt")
            file.writeText("alpha\nbeta\n")
            val vcs=ProjectVersionControl(root)
            val before=vcs.createSnapshot("before")
            file.writeText("alpha\ngamma\n")
            val after=vcs.createSnapshot("after")
            val diff=vcs.textDiff(before.id,after.id,"specifications/working-copy.txt")
            assertTrue(diff.contains("- beta"))
            assertTrue(diff.contains("+ gamma"))
        } finally { root.deleteRecursively() }
    }

    @Test fun identicalSnapshotsAreDeduplicated() {
        val root=Files.createTempDirectory("gplatform-dedupe").toFile()
        try {
            File(root,"specifications").mkdirs()
            File(root,"specifications/original.txt").writeText("stable")
            val vcs=ProjectVersionControl(root)
            val first=vcs.createSnapshot("first")
            assertEquals(first.id,vcs.createSnapshot("same content").id)
            assertEquals(1,vcs.listVersions().size)
        } finally { root.deleteRecursively() }
    }
}
