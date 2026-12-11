package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

@Serializable
data class GameSaveEnvelope(
    val schemaVersion: Int,
    val gameVersion: String,
    val savedAtMillis: Long,
    val payload: String,
    val checksumSha256: String
) {
    init { require(schemaVersion >= 0 && gameVersion.isNotBlank() && savedAtMillis >= 0L) }
}

data class SaveMigrationResult(val envelope: GameSaveEnvelope, val migratedFromSchema: Int, val migrationSteps: List<String>)

fun interface SavePayloadMigration {
    fun migrate(payload: String): String
}

data class SaveMigrationStep(val fromSchema: Int, val toSchema: Int, val id: String, val migration: SavePayloadMigration) {
    init { require(fromSchema >= 0 && toSchema == fromSchema + 1 && id.isNotBlank()) }
}

/** Sequential, explicit migrations for actual save payloads. Unknown future schemas are rejected. */
class GameSaveCompatibilityRuntime(
    val currentSchema: Int,
    migrations: List<SaveMigrationStep> = emptyList(),
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val migrations = migrations.associateBy { it.fromSchema }
    init {
        require(currentSchema >= 1)
        require(this.migrations.size == migrations.size) { "Duplicate save migration source schema." }
    }

    fun encode(payload: String, gameVersion: String, nowMillis: Long): String {
        require(payload.isNotBlank() && gameVersion.isNotBlank() && nowMillis >= 0L)
        val checksum = checksum(currentSchema, gameVersion, nowMillis, payload)
        return json.encodeToString(GameSaveEnvelope(currentSchema, gameVersion, nowMillis, payload, checksum))
    }

    fun decode(serialized: String): SaveMigrationResult {
        require(serialized.isNotBlank())
        val envelope = runCatching { json.decodeFromString<GameSaveEnvelope>(serialized) }.getOrElse {
            // Legacy v0 files stored the payload JSON directly, without an envelope.
            GameSaveEnvelope(0, "legacy", 0L, serialized, checksum(0, "legacy", 0L, serialized))
        }
        require(envelope.checksumSha256.equals(checksum(envelope.schemaVersion, envelope.gameVersion, envelope.savedAtMillis, envelope.payload), true)) {
            "Save checksum mismatch; refusing to load corrupted game data."
        }
        require(envelope.schemaVersion <= currentSchema) {
            "Save schema ${envelope.schemaVersion} is newer than supported schema $currentSchema."
        }
        var schema = envelope.schemaVersion
        var payload = envelope.payload
        val steps = mutableListOf<String>()
        while (schema < currentSchema) {
            val step = migrations[schema] ?: error("No save migration registered from schema $schema to ${schema + 1}.")
            payload = step.migration.migrate(payload)
            schema = step.toSchema
            steps += step.id
        }
        val migrated = GameSaveEnvelope(schema, envelope.gameVersion, envelope.savedAtMillis, payload,
            checksum(schema, envelope.gameVersion, envelope.savedAtMillis, payload))
        return SaveMigrationResult(migrated, envelope.schemaVersion, steps)
    }

    private fun checksum(schema: Int, version: String, savedAt: Long, payload: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest("$schema\n$version\n$savedAt\n$payload".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}

data class GameDataBackupResult(val archive: File, val fileCount: Int, val totalBytes: Long, val sha256: String)
data class GameDataRestoreResult(val restoredFiles: Int, val restoredBytes: Long, val backupSha256: String)

/**
 * Atomic local save store with automatic pre-overwrite copies and verified ZIP backup/restore.
 * Only files under the configured save root are touched; archive paths are validated before extraction.
 */
class GameDataStore(private val root: File, private val keepAutomaticBackups: Int = 10) {
    init {
        require(keepAutomaticBackups in 1..100)
        require(root.exists() || root.mkdirs()) { "Cannot create game data directory." }
        require(root.isDirectory) { "Game data root must be a directory." }
    }

    fun writeSave(slot: String, serializedEnvelope: String): File {
        require(serializedEnvelope.isNotBlank())
        val target = saveFile(slot)
        if (target.isFile) {
            val backupDir = File(root, "automatic-backups")
            require(backupDir.exists() || backupDir.mkdirs()) { "Cannot create automatic save backup folder." }
            val backup = File(backupDir, "${slot}-${System.currentTimeMillis()}-${UUID.randomUUID()}.save")
            copyVerified(target, backup)
            backupDir.listFiles()?.filter { it.isFile && it.name.startsWith("$slot-") }
                ?.sortedByDescending { it.lastModified() }?.drop(keepAutomaticBackups)?.forEach { it.delete() }
        }
        atomicWrite(target, serializedEnvelope.toByteArray(Charsets.UTF_8))
        return target
    }

    fun readSave(slot: String, compatibility: GameSaveCompatibilityRuntime): SaveMigrationResult {
        val file = saveFile(slot)
        require(file.isFile) { "Save slot '$slot' does not exist." }
        return compatibility.decode(file.readText(Charsets.UTF_8))
    }

    fun createBackup(destination: File): GameDataBackupResult {
        val output = destination.canonicalFile
        require(output.parentFile.exists() || output.parentFile.mkdirs()) { "Cannot create backup destination folder." }
        val sourceRoot = root.canonicalFile.toPath()
        require(!output.toPath().startsWith(sourceRoot)) { "Backup archive must be outside the live save directory." }
        val files = root.walkTopDown().filter { it.isFile && !it.toPath().startsWith(File(root, "automatic-backups").toPath()) }
            .filter { it.canonicalFile.toPath().startsWith(sourceRoot) }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }.toList()
        val temp = File(output.parentFile, ".${output.name}.${UUID.randomUUID()}.tmp")
        var bytes = 0L
        try {
            ZipOutputStream(FileOutputStream(temp)).use { zip ->
                val manifest = Properties()
                manifest.setProperty("count", files.size.toString())
                files.forEachIndexed { index, file ->
                    val relative = file.relativeTo(root).invariantSeparatorsPath
                    require(isSafeRelativePath(relative)) { "Unsafe save path: $relative" }
                    val data = file.readBytes()
                    bytes += data.size
                    manifest.setProperty("$index.path", relative)
                    manifest.setProperty("$index.sha256", sha256(data))
                    manifest.setProperty("$index.size", data.size.toString())
                    zip.putNextEntry(ZipEntry("data/$relative"))
                    zip.write(data)
                    zip.closeEntry()
                }
                val manifestBytes = java.io.ByteArrayOutputStream().also { manifest.store(it, "Game data backup manifest v1") }.toByteArray()
                zip.putNextEntry(ZipEntry("backup.properties")); zip.write(manifestBytes); zip.closeEntry()
            }
            moveAtomically(temp, output)
        } finally { temp.delete() }
        return GameDataBackupResult(output, files.size, bytes, sha256(output.readBytes()))
    }

    fun restoreBackup(archive: File): GameDataRestoreResult {
        require(archive.isFile) { "Backup archive does not exist." }
        val archiveHash = sha256(archive.readBytes())
        val staging = File(root.parentFile, ".${root.name}-restore-${UUID.randomUUID()}")
        require(staging.mkdirs()) { "Cannot create restore staging directory." }
        try {
            require(archive.length() in 1..(512L * 1024L * 1024L)) { "Backup archive is empty or exceeds the 512 MB safety limit." }
            val manifest = Properties()
            val seenEntries = mutableSetOf<String>()
            var extractedBytes = 0L
            ZipInputStream(FileInputStream(archive)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(seenEntries.add(entry.name)) { "Backup contains a duplicate entry: ${entry.name}" }
                    if (entry.isDirectory) continue
                    require(entry.name == "backup.properties" || (entry.name.startsWith("data/") && isSafeRelativePath(entry.name.removePrefix("data/")))) {
                        "Backup contains an unsafe path: ${entry.name}"
                    }
                    val target = if (entry.name == "backup.properties") File(staging, entry.name) else File(staging, entry.name.removePrefix("data/"))
                    require(target.canonicalFile.toPath().startsWith(staging.canonicalFile.toPath())) { "Backup entry escapes staging directory." }
                    require(target.parentFile.exists() || target.parentFile.mkdirs()) { "Cannot create restore folder." }
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var entryBytes = 0L
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            entryBytes += read
                            extractedBytes += read
                            require(entryBytes <= 256L * 1024L * 1024L && extractedBytes <= 1024L * 1024L * 1024L) {
                                "Backup expands beyond the permitted extraction limits."
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                    zip.closeEntry()
                }
            }
            val manifestFile = File(staging, "backup.properties")
            require(manifestFile.isFile) { "Backup manifest is missing." }
            manifestFile.inputStream().use(manifest::load)
            val count = manifest.getProperty("count")?.toIntOrNull() ?: run {
                // Older v1 manifest writers may omit count; derive the declared entry count.
                manifest.stringPropertyNames().count { it.endsWith(".path") }
            }
            require(count in 0..100000) { "Invalid backup manifest file count." }
            var restored = 0
            var total = 0L
            val validated = (0 until count).map { index ->
                val relative = manifest.getProperty("$index.path") ?: error("Backup manifest entry $index is missing.")
                require(isSafeRelativePath(relative)) { "Unsafe path in backup manifest." }
                val file = File(staging, relative)
                require(file.isFile && sha256(file.readBytes()).equals(manifest.getProperty("$index.sha256"), true)) {
                    "Backup file is missing or failed SHA-256 verification: $relative"
                }
                relative to file
            }
            // Snapshot the live data before applying the restore. A failed restore leaves this archive available.
            val safetyArchive = File(root.parentFile, "${root.name}-before-restore-${System.currentTimeMillis()}.zip")
            createBackup(safetyArchive)
            val expectedPaths = validated.map { it.first }.toSet()
            validated.forEach { (relative, source) ->
                val destination = File(root, relative)
                require(destination.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
                require(destination.parentFile.exists() || destination.parentFile.mkdirs())
                copyVerified(source, destination)
                restored++; total += destination.length()
            }
            root.walkTopDown().filter { it.isFile }.toList().forEach { existing ->
                val relative = existing.relativeTo(root).invariantSeparatorsPath
                if (!relative.startsWith("automatic-backups/") && relative !in expectedPaths) existing.delete()
            }
            return GameDataRestoreResult(restored, total, archiveHash)
        } finally { staging.deleteRecursively() }
    }

    fun automaticBackups(slot: String): List<File> {
        requireValidSlot(slot)
        return File(root, "automatic-backups").listFiles()?.filter { it.isFile && it.name.startsWith("$slot-") }
            ?.sortedByDescending { it.lastModified() }.orEmpty()
    }

    private fun saveFile(slot: String): File {
        requireValidSlot(slot)
        return File(root, "saves/$slot.save").also { target ->
            require(target.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
            require(target.parentFile.exists() || target.parentFile.mkdirs()) { "Cannot create save slot directory." }
        }
    }
    private fun requireValidSlot(slot: String) { require(slot.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid save slot name." } }
    private fun isSafeRelativePath(path: String): Boolean = path.isNotBlank() && !path.startsWith("/") &&
        !path.contains('\\') && path.split('/').none { it.isBlank() || it == "." || it == ".." }
    private fun atomicWrite(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.tmp")
        try { FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }; moveAtomically(temp, target) }
        finally { temp.delete() }
    }
    private fun copyVerified(source: File, target: File) {
        val temp = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            Files.copy(source.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            require(sha256(source.readBytes()) == sha256(temp.readBytes())) { "Backup copy verification failed." }
            moveAtomically(temp, target)
        } finally { temp.delete() }
    }
    private fun moveAtomically(source: File, target: File) {
        try { Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
        catch (_: java.nio.file.AtomicMoveNotSupportedException) { Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
    }
    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
}

@Serializable
data class RunnerProgressData(val bestScore: Int = 0, val highestCoins: Int = 0, val updatedAtMillis: Long = 0L) {
    init { require(bestScore >= 0 && highestCoins >= 0 && updatedAtMillis >= 0L) }
}
object RunnerProgressCodec {
    private val json = Json { ignoreUnknownKeys = true }
    fun encode(progress: RunnerProgressData): String = json.encodeToString(progress)
    fun decode(payload: String): RunnerProgressData = json.decodeFromString(payload)
}
