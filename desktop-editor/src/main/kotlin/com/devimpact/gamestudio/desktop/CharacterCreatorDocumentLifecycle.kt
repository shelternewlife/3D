package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.GameObjectSceneDocument
import com.devimpact.gamestudio.core.GameObjectSceneStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
internal data class CharacterCreatorDocumentManifest(
    val format: String = FORMAT,
    val formatVersion: Int = FORMAT_VERSION,
    val schemaVersion: Int = SCHEMA_VERSION,
    val documentId: String,
    val documentName: String,
    val createdAtMillis: Long,
    val modifiedAtMillis: Long,
    val savedAtMillis: Long,
    val sceneSha256: String,
    val kind: String = "DOCUMENT",
    val versionId: String? = null,
    val versionName: String? = null,
    val description: String? = null
) {
    companion object {
        const val FORMAT = "gplatform.character-creator-document"
        const val FORMAT_VERSION = 1
        const val SCHEMA_VERSION = 1
    }
}

internal data class LoadedCharacterCreatorDocument(
    val manifest: CharacterCreatorDocumentManifest,
    val scene: GameObjectSceneDocument
)

internal data class CharacterCreatorRecoveryCandidate(
    val file: File,
    val manifest: CharacterCreatorDocumentManifest
)

internal data class CharacterCreatorVersion(
    val file: File,
    val manifest: CharacterCreatorDocumentManifest
)

internal data class CharacterCreatorVersionComparison(
    val identical: Boolean,
    val firstObjectCount: Int,
    val secondObjectCount: Int,
    val changedObjectIds: List<String>,
    val changedSceneSettings: Boolean,
    val changedOtherSceneData: Boolean
)

/**
 * Durable document lifecycle storage for the complete isolated Character Creator scene.
 *
 * A .gcreator file is a portable ZIP package containing the exact serializable scene graph
 * (including embedded mesh/material bytes) and a checksummed manifest. Autosaves and named
 * versions use the same verified package format in separate application-data directories.
 */
internal class CharacterCreatorDocumentStore(
    private val root: File = defaultRoot(),
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = false; encodeDefaults = true }

    init {
        require(root.exists() || root.mkdirs()) { "Cannot create Character Creator document storage." }
        require(root.isDirectory) { "Character Creator storage path is not a directory." }
    }

    @Synchronized
    fun save(
        target: File,
        scene: GameObjectSceneDocument,
        documentId: String,
        documentName: String,
        createdAtMillis: Long
    ): CharacterCreatorDocumentManifest {
        validateIdentity(documentId, documentName, createdAtMillis)
        val canonical = target.canonicalFile
        require(canonical.name.endsWith(".gcreator", ignoreCase = true)) {
            "Character Creator documents must use the .gcreator extension."
        }
        require(canonical.parentFile.exists() || canonical.parentFile.mkdirs()) {
            "Cannot create the document destination folder."
        }
        if (canonical.exists()) createBackup(canonical, documentId)
        val savedAt = nowMillis()
        val sceneBytes = GameObjectSceneStore.encodeDocument(scene).toByteArray(Charsets.UTF_8)
        val manifest = CharacterCreatorDocumentManifest(
            documentId = documentId,
            documentName = documentName.trim(),
            createdAtMillis = createdAtMillis,
            modifiedAtMillis = savedAt,
            savedAtMillis = savedAt,
            sceneSha256 = sha256(sceneBytes)
        )
        writePackage(canonical, manifest, sceneBytes)
        clearRecoveries(documentId)
        return manifest
    }

    fun load(source: File): LoadedCharacterCreatorDocument = readPackage(source).also {
        require(it.manifest.kind == "DOCUMENT") { "Selected package is not a saved Character Creator document." }
    }

    @Synchronized
    fun autosave(
        documentId: String,
        documentName: String,
        scene: GameObjectSceneDocument,
        createdAtMillis: Long
    ): File {
        validateIdentity(documentId, documentName, createdAtMillis)
        val directory = File(root, "autosave/$documentId")
        require(directory.exists() || directory.mkdirs()) { "Cannot create autosave directory." }
        val savedAt = nowMillis()
        val sceneBytes = GameObjectSceneStore.encodeDocument(scene).toByteArray(Charsets.UTF_8)
        val manifest = CharacterCreatorDocumentManifest(
            documentId = documentId,
            documentName = documentName.trim(),
            createdAtMillis = createdAtMillis,
            modifiedAtMillis = savedAt,
            savedAtMillis = savedAt,
            sceneSha256 = sha256(sceneBytes),
            kind = "AUTOSAVE"
        )
        val target = File(directory, "${savedAt}-${UUID.randomUUID()}.autosave")
        writePackage(target, manifest, sceneBytes)
        directory.listFiles { file -> file.isFile && file.name.endsWith(".autosave") }
            .orEmpty().sortedByDescending { it.lastModified() }.drop(AUTOSAVE_RETENTION).forEach { it.delete() }
        return target
    }

    fun listRecoveries(): List<CharacterCreatorRecoveryCandidate> =
        File(root, "autosave").walkTopDown()
            .filter { it.isFile && it.name.endsWith(".autosave") }
            .mapNotNull { file -> runCatching {
                val manifest = readPackage(file).manifest
                require(manifest.kind == "AUTOSAVE")
                CharacterCreatorRecoveryCandidate(file, manifest)
            }.getOrNull() }
            .sortedByDescending { it.manifest.savedAtMillis }
            .toList()

    fun clearRecoveries(documentId: String): Int {
        require(documentId.matches(UUID_PATTERN)) { "Invalid document ID." }
        val directory = File(root, "autosave/$documentId")
        val files = directory.listFiles { file -> file.isFile && file.name.endsWith(".autosave") }.orEmpty()
        var deleted = 0
        files.forEach { file -> if (file.delete()) deleted++ }
        return deleted
    }

    fun discardRecovery(candidate: CharacterCreatorRecoveryCandidate): Boolean {
        val autosaveRoot = File(root, "autosave").canonicalFile.toPath()
        val file = candidate.file.canonicalFile
        require(file.toPath().startsWith(autosaveRoot)) { "Recovery file is outside the autosave store." }
        return !file.exists() || file.delete()
    }

    @Synchronized
    fun createVersion(
        documentId: String,
        documentName: String,
        scene: GameObjectSceneDocument,
        createdAtMillis: Long,
        versionName: String,
        description: String = ""
    ): CharacterCreatorVersion {
        validateIdentity(documentId, documentName, createdAtMillis)
        require(versionName.isNotBlank() && versionName.length <= 100) { "Version name must contain 1–100 characters." }
        require(description.length <= 2000) { "Version description is too long." }
        val directory = File(root, "versions/$documentId")
        require(directory.exists() || directory.mkdirs()) { "Cannot create version history directory." }
        val savedAt = nowMillis()
        val versionId = UUID.randomUUID().toString()
        val sceneBytes = GameObjectSceneStore.encodeDocument(scene).toByteArray(Charsets.UTF_8)
        val manifest = CharacterCreatorDocumentManifest(
            documentId = documentId,
            documentName = documentName.trim(),
            createdAtMillis = createdAtMillis,
            modifiedAtMillis = savedAt,
            savedAtMillis = savedAt,
            sceneSha256 = sha256(sceneBytes),
            kind = "VERSION",
            versionId = versionId,
            versionName = versionName.trim(),
            description = description.trim()
        )
        val target = File(directory, "$versionId.gcv")
        writePackage(target, manifest, sceneBytes)
        return CharacterCreatorVersion(target, manifest)
    }

    fun listVersions(documentId: String): List<CharacterCreatorVersion> {
        require(documentId.matches(UUID_PATTERN)) { "Invalid document ID." }
        return File(root, "versions/$documentId").listFiles { file -> file.isFile && file.name.endsWith(".gcv") }
            .orEmpty().mapNotNull { file ->
                runCatching {
                    val loaded = readPackage(file)
                    require(loaded.manifest.kind == "VERSION" && loaded.manifest.documentId == documentId)
                    CharacterCreatorVersion(file, loaded.manifest)
                }.getOrNull()
            }.sortedBy { it.manifest.savedAtMillis }
    }

    fun loadVersion(version: CharacterCreatorVersion): LoadedCharacterCreatorDocument {
        val versionsRoot = File(root, "versions").canonicalFile.toPath()
        require(version.file.canonicalFile.toPath().startsWith(versionsRoot)) { "Version is outside the version store." }
        val loaded = readPackage(version.file)
        require(loaded.manifest.kind == "VERSION") { "Selected package is not a named version." }
        return loaded
    }

    fun deleteVersion(version: CharacterCreatorVersion): Boolean {
        val versionsRoot = File(root, "versions").canonicalFile.toPath()
        val file = version.file.canonicalFile
        require(file.toPath().startsWith(versionsRoot)) { "Version is outside the version store." }
        return !file.exists() || file.delete()
    }

    fun compare(first: CharacterCreatorVersion, second: CharacterCreatorVersion): CharacterCreatorVersionComparison {
        val a = loadVersion(first).scene
        val b = loadVersion(second).scene
        val firstObjects = a.objects.associateBy { it.id }
        val secondObjects = b.objects.associateBy { it.id }
        val changed = (firstObjects.keys + secondObjects.keys).distinct().filter { id ->
            val left = firstObjects[id]
            val right = secondObjects[id]
            left == null || right == null ||
                json.encodeToString(left) != json.encodeToString(right)
        }.sorted()
        return CharacterCreatorVersionComparison(
            identical = json.encodeToString(a) == json.encodeToString(b),
            firstObjectCount = a.objects.size,
            secondObjectCount = b.objects.size,
            changedObjectIds = changed,
            changedSceneSettings = json.encodeToString(a.settings) != json.encodeToString(b.settings),
            changedOtherSceneData = json.encodeToString(a.copy(objects = emptyList())) !=
                json.encodeToString(b.copy(objects = emptyList(), settings = a.settings))
        )
    }

    private fun createBackup(source: File, documentId: String) {
        val directory = File(root, "backups/$documentId")
        require(directory.exists() || directory.mkdirs()) { "Cannot create pre-save backup directory." }
        val backup = File(directory, "${nowMillis()}-${UUID.randomUUID()}.gcreator")
        Files.copy(source.toPath(), backup.toPath(), StandardCopyOption.COPY_ATTRIBUTES)
        require(sha256(source) == sha256(backup)) { "Pre-save backup verification failed." }
        directory.listFiles { file -> file.isFile && file.name.endsWith(".gcreator") }
            .orEmpty().sortedByDescending { it.lastModified() }.drop(BACKUP_RETENTION).forEach { it.delete() }
    }

    private fun writePackage(target: File, manifest: CharacterCreatorDocumentManifest, sceneBytes: ByteArray) {
        val temporary = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            ZipOutputStream(FileOutputStream(temporary)).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                zip.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(SCENE_ENTRY))
                zip.write(sceneBytes)
                zip.closeEntry()
            }
            require(temporary.length() in 1..MAX_PACKAGE_BYTES) { "Character Creator document exceeds the 512 MiB package limit." }
            val verified = readPackage(temporary)
            require(verified.manifest.documentId == manifest.documentId && verified.manifest.sceneSha256 == manifest.sceneSha256) {
                "Written document failed read-after-write verification."
            }
            moveAtomically(temporary, target)
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun readPackage(source: File): LoadedCharacterCreatorDocument {
        require(source.isFile && source.canRead()) { "Character Creator document is missing or unreadable." }
        require(source.length() in 1..MAX_PACKAGE_BYTES) { "Character Creator document is empty or exceeds the 512 MiB limit." }
        val entries = linkedMapOf<String, ByteArray>()
        var expandedBytes = 0L
        ZipInputStream(FileInputStream(source)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory && entry.name in setOf(MANIFEST_ENTRY, SCENE_ENTRY)) {
                    "Unexpected or unsafe Character Creator package entry: ${entry.name}"
                }
                require(entry.name !in entries) { "Duplicate package entry: ${entry.name}" }
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    expandedBytes += count
                    require(expandedBytes <= MAX_PACKAGE_BYTES) { "Expanded document exceeds the 512 MiB safety limit." }
                    output.write(buffer, 0, count)
                }
                entries[entry.name] = output.toByteArray()
                zip.closeEntry()
            }
        }
        require(entries.keys == setOf(MANIFEST_ENTRY, SCENE_ENTRY)) { "Document manifest or scene payload is missing." }
        val manifest = json.decodeFromString<CharacterCreatorDocumentManifest>(entries.getValue(MANIFEST_ENTRY).toString(Charsets.UTF_8))
        require(manifest.format == CharacterCreatorDocumentManifest.FORMAT) { "Unsupported Character Creator document format." }
        require(manifest.formatVersion == CharacterCreatorDocumentManifest.FORMAT_VERSION) {
            "Unsupported document format version: ${manifest.formatVersion}."
        }
        require(manifest.kind in setOf("DOCUMENT", "AUTOSAVE", "VERSION")) { "Unknown Character Creator package kind: ${manifest.kind}." }
        require(manifest.schemaVersion == CharacterCreatorDocumentManifest.SCHEMA_VERSION) {
            "Unsupported document schema version: ${manifest.schemaVersion}."
        }
        validateIdentity(manifest.documentId, manifest.documentName, manifest.createdAtMillis)
        val sceneBytes = entries.getValue(SCENE_ENTRY)
        require(sha256(sceneBytes).equals(manifest.sceneSha256, ignoreCase = true)) {
            "Character Creator scene checksum mismatch; refusing to open corrupted data."
        }
        val scene = json.decodeFromString<GameObjectSceneDocument>(sceneBytes.toString(Charsets.UTF_8))
        return LoadedCharacterCreatorDocument(manifest, scene)
    }

    private fun validateIdentity(id: String, name: String, createdAt: Long) {
        require(id.matches(UUID_PATTERN)) { "Invalid Character Creator document ID." }
        require(name.isNotBlank() && name.length <= 160) { "Document name must contain 1–160 characters." }
        require(createdAt >= 0L) { "Invalid document creation timestamp." }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val MANIFEST_ENTRY = "document.json"
        private const val SCENE_ENTRY = "scene.json"
        private const val MAX_PACKAGE_BYTES = 512L * 1024L * 1024L
        private const val AUTOSAVE_RETENTION = 10
        private const val BACKUP_RETENTION = 10
        private val UUID_PATTERN = Regex("[a-fA-F0-9-]{36}")
        fun defaultRoot(): File = File(System.getProperty("user.home"), ".gplatform/character-creator")
    }
}
