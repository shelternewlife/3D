package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GameDataPersistenceRuntimeTest {
    private val compatibility = GameSaveCompatibilityRuntime(2, listOf(
        SaveMigrationStep(0, 1, "legacy-to-v1") { it.replace("\"score\"", "\"points\"") },
        SaveMigrationStep(1, 2, "v1-to-v2") { it.replace("\"points\"", "\"score\"") + " " }
    ))

    @Test fun legacySaveMigratesSequentiallyAndIsRewrittenInCurrentFormat() {
        val result = compatibility.decode("{\"score\":7}")
        assertEquals(0, result.migratedFromSchema)
        assertEquals(listOf("legacy-to-v1", "v1-to-v2"), result.migrationSteps)
        assertEquals(2, result.envelope.schemaVersion)
    }

    @Test fun saveChecksumRejectsCorruptedPayload() {
        val encoded = compatibility.encode("{\"score\":9}", "1.2.0", 10)
        val corrupted = encoded.replace("score", "sc0re")
        try { compatibility.decode(corrupted); fail("Corrupted save must be rejected.") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun overwritingSaveCreatesAutomaticBackupAndCanRestoreArchive() {
        val root = Files.createTempDirectory("gplatform-save").toFile()
        val archive = File(root.parentFile, "gplatform-game-backup-${System.nanoTime()}.zip")
        try {
            val store = GameDataStore(File(root, "live"))
            val encoded = compatibility.encode("{\"score\":1}", "1.0", 1)
            store.writeSave("slot-1", encoded)
            store.writeSave("slot-1", compatibility.encode("{\"score\":2}", "1.1", 2))
            assertEquals(1, store.automaticBackups("slot-1").size)
            val backup = store.createBackup(archive)
            assertEquals(1, backup.fileCount)
            File(File(root, "live/saves"), "slot-1.save").writeText("corrupt")
            val restored = store.restoreBackup(archive)
            assertEquals(1, restored.restoredFiles)
            assertEquals(2, store.readSave("slot-1", compatibility).envelope.schemaVersion)
        } finally { root.deleteRecursively(); archive.delete() }
    }

    @Test fun assetFormatMigrationBacksUpAndRewritesTheOriginalFile() {
        val root = Files.createTempDirectory("gplatform-asset-file").toFile()
        try {
            val asset = File(root, "old.gltf").apply { writeText("legacy") }
            val backups = File(root, "backups")
            val runtime = AssetFormatCompatibilityRuntime(listOf(
                AssetFormatMigration("gltf", 1, 2, "gltf-v1-v2") { bytes -> (bytes.toString(Charsets.UTF_8) + "-upgraded").toByteArray() }
            ))
            val backup = runtime.migrateFile(asset, 1, 2, backups)
            assertEquals("legacy-upgraded", asset.readText())
            assertEquals("legacy", backup.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun assetFormatMigrationsTransformActualBytes() {
        val runtime = AssetFormatCompatibilityRuntime(listOf(
            AssetFormatMigration("gltf", 1, 2, "gltf-v1-v2") { bytes -> (bytes.toString(Charsets.UTF_8) + "-v2").toByteArray() }
        ))
        val result = runtime.migrate("gltf", 1, 2, "asset".toByteArray())
        assertEquals("asset-v2", result.bytes.toString(Charsets.UTF_8))
        assertEquals(listOf("gltf-v1-v2"), result.steps)
    }
}
