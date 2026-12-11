package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.GameObjectSceneDocument
import com.devimpact.gamestudio.core.GltfImporter
import java.io.File
import java.net.URI
import java.security.MessageDigest
import javax.imageio.ImageIO
import javax.sound.sampled.AudioSystem

/** A real filesystem-backed inventory of the project's asset library. */
internal data class ProjectAssetRecord(
    val file: File,
    val relativePath: String,
    val category: String,
    val sizeBytes: Long,
    val sha256: String,
    val usedBy: List<String>,
    val validation: String
)

internal data class ProjectAssetCatalogSnapshot(
    val records: List<ProjectAssetRecord>,
    val categoryCounts: Map<String, Int>,
    val totalBytes: Long
) {
    val usedCount: Int get() = records.count { it.usedBy.isNotEmpty() }
    val unusedCount: Int get() = records.size - usedCount
    val invalidCount: Int get() = records.count { it.validation.startsWith("INVALID") }
}

/**
 * Rebuilds an asset inventory from disk instead of trusting a UI-only list.
 * Usage is derived from persisted scene components and file-backed scene references.
 */
internal object ProjectAssetCatalog {
    private val ignoredSidecars = listOf(".asset.json", ".texture.json", ".audio.json", ".material.json")

    fun scan(project: File, scene: GameObjectSceneDocument): ProjectAssetCatalogSnapshot {
        require(project.isDirectory) { "Open a project before scanning its assets." }
        val root = File(project, "assets").canonicalFile
        if (!root.exists()) root.mkdirs()
        require(root.isDirectory) { "The project assets path is not a directory." }

        val usersByPath = linkedMapOf<String, MutableSet<String>>()
        scene.objects.forEach { obj ->
            val audioPath = obj.audioSource?.filePath
            if (!audioPath.isNullOrBlank()) {
                val candidate = runCatching { File(audioPath).canonicalFile }.getOrNull()
                if (candidate != null && candidate.toPath().startsWith(root.toPath()) && candidate.isFile) {
                    val relative = candidate.relativeTo(project.canonicalFile).invariantSeparatorsPath
                    usersByPath.getOrPut(relative) { linkedSetOf() }.add("Scene object: ${obj.name}")
                }
            }
        }

        val records = root.walkTopDown()
            .onEnter { directory -> directory == root || (!directory.name.startsWith(".") && directory.name !in setOf("build", "optimized")) }
            .filter { it.isFile && it.canRead() }
            .filterNot { file -> ignoredSidecars.any { file.name.endsWith(it, ignoreCase = true) } }
            .mapNotNull { file ->
                val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@mapNotNull null
                if (!canonical.toPath().startsWith(root.toPath())) return@mapNotNull null
                val relative = canonical.relativeTo(project.canonicalFile).invariantSeparatorsPath
                val category = category(file.extension)
                val validation = validate(file, category)
                val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }
                ProjectAssetRecord(
                    file = canonical,
                    relativePath = relative,
                    category = category,
                    sizeBytes = file.length(),
                    sha256 = digest,
                    usedBy = usersByPath[relative].orEmpty().sorted(),
                    validation = validation
                )
            }
            .sortedWith(compareBy<ProjectAssetRecord> { it.category }.thenBy { it.relativePath.lowercase() })
            .toList()

        return ProjectAssetCatalogSnapshot(
            records = records,
            categoryCounts = records.groupingBy { it.category }.eachCount().toSortedMap(),
            totalBytes = records.sumOf { it.sizeBytes }
        )
    }

    fun category(extension: String): String = when (extension.lowercase()) {
        "glb", "gltf", "obj", "fbx", "dae", "blend" -> "3D Models"
        "png", "jpg", "jpeg", "webp", "bmp", "gif" -> "Images"
        "ktx", "ktx2" -> "GPU Textures"
        "wav", "ogg", "mp3", "flac", "aiff" -> "Audio"
        "material", "mtl" -> "Materials"
        "anim", "animation" -> "Animations"
        "vert", "frag", "glsl" -> "Shaders"
        "d3script", "kt", "java" -> "Scripts"
        "ttf", "otf" -> "Fonts"
        "json", "xml", "yaml", "yml", "csv" -> "Data"
        else -> "Other"
    }

    private fun validate(file: File, category: String): String = try {
        when (category) {
            "Images" -> {
                val image = ImageIO.read(file)
                if (image == null) "UNVERIFIED • no installed ImageIO decoder for this image codec"
                else "VALID • ${image.width}×${image.height} px"
            }
            "GPU Textures" -> "UNVERIFIED • GPU texture container retained; renderer decoder validates it at load time"
            "Audio" -> {
                if (!file.extension.equals("wav", true)) "UNVERIFIED • desktop playback currently supports WAV"
                else AudioSystem.getAudioInputStream(file).use { stream ->
                    require(stream.format.sampleRate > 0f && stream.format.channels > 0)
                    "VALID • ${stream.format.sampleRate.toInt()} Hz • ${stream.format.channels} channel(s)"
                }
            }
            "3D Models" -> when (file.extension.lowercase()) {
                "gltf", "glb" -> {
                    val model = GltfImporter.load(file.readBytes()) { rawUri ->
                        val uri = URI(rawUri)
                        require(uri.scheme == null && !uri.isAbsolute && uri.rawAuthority == null &&
                            uri.rawQuery == null && uri.rawFragment == null) { "External resource must be a local relative URI." }
                        val relative = uri.path?.replace('\\', '/')?.takeIf { it.isNotBlank() }
                            ?: error("External resource URI has no path.")
                        val base = file.parentFile.canonicalFile
                        val resource = File(base, relative).canonicalFile
                        require(resource.toPath().startsWith(base.toPath()) && resource.isFile && resource.canRead()) {
                            "External model resource is missing or escapes its model folder."
                        }
                        resource.readBytes()
                    }
                    "VALID • ${model.primitives.size} primitives • ${model.vertexCount} vertices • ${model.animations.size} animations"
                }
                else -> "UNVERIFIED • no importer for .${file.extension} in this editor build"
            }
            else -> if (file.length() > 0L) "VALID • readable file" else "INVALID • empty file"
        }
    } catch (failure: Exception) {
        "INVALID • ${failure.message ?: failure::class.simpleName}"
    }
}
