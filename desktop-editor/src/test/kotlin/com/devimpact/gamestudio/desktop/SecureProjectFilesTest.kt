package com.devimpact.gamestudio.desktop

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class SecureProjectFilesTest {
    @Test fun writesReadsAndDeletesWithinProjectRoot() {
        val root = Files.createTempDirectory("secure-project").toFile()
        try {
            val files = SecureProjectFiles(root)
            files.write("private/settings.bin", byteArrayOf(1, 2, 3))
            assertArrayEquals(byteArrayOf(1, 2, 3), files.read("private/settings.bin"))
            assertTrue(files.delete("private/settings.bin"))
            assertFalse(files.delete("private/settings.bin"))
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsTraversalAndAbsolutePaths() {
        val root = Files.createTempDirectory("secure-project").toFile()
        try {
            val files = SecureProjectFiles(root)
            assertThrows(IllegalArgumentException::class.java) { files.read("../outside.txt") }
            assertThrows(IllegalArgumentException::class.java) { files.read(root.absolutePath) }
        } finally { root.deleteRecursively() }
    }
}
