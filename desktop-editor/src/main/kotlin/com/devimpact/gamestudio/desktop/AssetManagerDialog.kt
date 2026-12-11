package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.GameObject
import com.devimpact.gamestudio.core.GameObjectScene
import com.devimpact.gamestudio.core.GameObjectSceneDocument
import com.devimpact.gamestudio.core.GltfImporter
import com.devimpact.gamestudio.core.MaterialComponent
import com.devimpact.gamestudio.core.ScriptComponent
import com.devimpact.gamestudio.core.AudioSourceComponent
import com.devimpact.gamestudio.core.AnimatorComponent
import com.devimpact.gamestudio.core.AnimationKeyframeComponent
import com.devimpact.gamestudio.core.Float3
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.*
import java.awt.image.BufferedImage
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO
import javax.swing.JFileChooser

@Serializable
private data class AssetManifest(
    val schemaVersion: Int = 1,
    val source: String,
    val sha256: String,
    val sizeBytes: Long,
    val importedAtEpochMs: Long,
    val dependencies: List<String> = emptyList()
)

@Serializable
private data class MaterialAsset(
    val name: String,
    val shader: String = "shaders/standard.glsl",
    val baseColor: List<Float> = listOf(1f, 1f, 1f, 1f),
    val metallic: Float = 0f,
    val roughness: Float = 0.7f,
    val emissive: List<Float> = listOf(0f, 0f, 0f),
    val texture: String? = null
)

@Serializable
private data class ShaderAssetMetadata(
    val name: String,
    val source: String,
    val language: String = "GLSL",
    val version: String = "1.20",
    val stages: List<String> = listOf("vertex", "fragment"),
    val structurallyValidated: Boolean = true
)

@Serializable
private data class TextureAsset(
    val name: String,
    val file: String,
    val width: Int,
    val height: Int,
    val generator: String,
    val primaryColor: String,
    val secondaryColor: String,
    val colorSpace: String = "sRGB"
)
@Serializable
private data class AudioAssetMetadata(val name: String, val file: String, val format: String, val importedAtEpochMs: Long)

@Serializable
private data class AnimationAsset(val name: String, val targetObjectId: String?, val frames: List<AnimationFrameAsset>)
@Serializable
private data class AnimationFrameAsset(val timeSeconds: Float, val position: List<Float>, val rotationDegrees: List<Float>, val scale: List<Float>)

@Serializable
private data class PrefabAsset(
    val schemaVersion: Int = 1,
    val name: String,
    val rootObjectId: String,
    val objects: List<GameObject>
)

internal data class GltfImportResult(
    val directory: File, val modelFile: File, val primitiveCount: Int, val vertexCount: Int,
    val triangleCount: Int, val materialCount: Int, val textureCount: Int,
    val animationCount: Int, val warnings: List<String>
)

@Serializable
private data class GltfImportMetadata(
    val schemaVersion: Int = 1, val format: String, val sourceFile: String, val sha256: String,
    val primitiveCount: Int, val vertexCount: Int, val triangleCount: Int,
    val materialCount: Int, val textureImageCount: Int, val animationCount: Int,
    val warnings: List<String>
)

internal data class ReimportReport(val scanned: Int, val refreshed: Int, val failed: Int, val details: List<String>)

internal object ProjectAssetPipeline {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = false }
    private val supported = setOf("png", "jpg", "jpeg", "webp", "ktx", "ktx2", "wav", "ogg", "mp3", "glb", "gltf", "obj", "fbx", "dae", "mtl", "blend", "ttf", "otf", "vert", "frag", "glsl", "d3script", "json")

    fun root(project: File): File = File(project, "assets").apply {
        require(project.isDirectory) { "Open a project before managing assets." }
        require(exists() || mkdirs()) { "Could not create the assets directory." }
    }

    fun importFiles(project: File, sources: List<File>): List<File> {
        require(sources.isNotEmpty()) { "Select at least one asset file." }
        val destination = File(root(project), "imported").apply { mkdirs() }
        return sources.map { source ->
            require(source.isFile && source.canRead()) { "Cannot read asset: ${source.absolutePath}" }
            require(source.extension.lowercase() in supported) { "Unsupported asset type: .${source.extension}" }
            var target = File(destination, source.name)
            var suffix = 2
            while (target.exists()) {
                target = File(destination, "${source.nameWithoutExtension}-${suffix++}" +
                    if (source.extension.isBlank()) "" else ".${source.extension}")
            }
            source.copyTo(target)
            writeManifest(project, target)
            target
        }
    }

    /** Copies a complete glTF/GLB package and validates it with the engine importer. */
    fun importGltf(project: File, source: File): GltfImportResult {
        require(source.isFile && source.canRead()) { "Choose a readable .gltf or .glb file." }
        val extension = source.extension.lowercase()
        require(extension == "gltf" || extension == "glb") { "Only glTF 2.0 and GLB 2.0 are supported." }
        val sourceRoot = (source.parentFile ?: File(".")).canonicalFile
        val modelBase = File(root(project), "models").apply { mkdirs() }
        val safeName = source.nameWithoutExtension.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "model" }
        var destination = File(modelBase, safeName)
        var suffix = 2
        while (destination.exists()) destination = File(modelBase, "${safeName}-${suffix++}")
        val staging = File(modelBase, ".${safeName}-${System.nanoTime()}.importing")
        require(staging.mkdirs()) { "Could not create a temporary model import directory." }
        try {
            source.copyTo(File(staging, source.name))
            val model = GltfImporter.load(source.readBytes()) { uri ->
                val parsed = java.net.URI(uri)
                require(parsed.scheme == null && !parsed.isAbsolute && parsed.rawAuthority == null &&
                    parsed.rawQuery == null && parsed.rawFragment == null) {
                    "External glTF resource must be a local relative URI: $uri"
                }
                val relative = parsed.path?.replace('\\', '/')?.takeIf { it.isNotBlank() }
                    ?: error("External glTF resource URI has no path: $uri")
                val original = File(sourceRoot, relative).canonicalFile
                require(original.toPath().startsWith(sourceRoot.toPath()) && original.isFile && original.canRead()) {
                    "External glTF resource is missing or escapes the source folder: $uri"
                }
                val copied = File(staging, relative).canonicalFile
                require(copied.toPath().startsWith(staging.canonicalFile.toPath())) {
                    "External glTF resource path escapes the imported model folder: $uri"
                }
                copied.parentFile.mkdirs()
                original.copyTo(copied, overwrite = true)
                original.readBytes()
            }
            val materialCount = model.primitives.map { it.material.name }.distinct().size
            val textureCount = model.primitives.sumOf { primitive ->
                listOf(primitive.material.baseColorImage, primitive.material.metallicRoughnessImage,
                    primitive.material.normalImage, primitive.material.occlusionImage,
                    primitive.material.emissiveImage).count { it != null }
            }
            val metadata = GltfImportMetadata(
                format = if (extension == "glb") "GLB 2.0" else "glTF 2.0",
                sourceFile = source.name,
                sha256 = MessageDigest.getInstance("SHA-256").digest(source.readBytes())
                    .joinToString("") { "%02x".format(it) },
                primitiveCount = model.primitives.size, vertexCount = model.vertexCount,
                triangleCount = model.triangleCount, materialCount = materialCount,
                textureImageCount = textureCount, animationCount = model.animations.size,
                warnings = model.warnings
            )
            File(staging, "devimpact-gltf-import.json").writeText(json.encodeToString(metadata))
            check(staging.renameTo(destination)) { "Could not finalize imported model directory." }
            return GltfImportResult(destination, File(destination, source.name), model.primitives.size,
                model.vertexCount, model.triangleCount, materialCount, textureCount,
                model.animations.size, model.warnings)
        } catch (failure: Throwable) {
            staging.deleteRecursively()
            throw failure
        }
    }

    /** Edits source glTF material factors consumed by GltfImporter and the desktop PBR renderer. */
    fun updateGltfMaterialSurface(project: File, modelFile: File, materialIndex: Int, baseColor: Float3, opacity: Float, metallic: Float, roughness: Float): File {
        val assetsRoot = root(project).canonicalFile
        val source = modelFile.canonicalFile
        require(source.toPath().startsWith(assetsRoot.toPath()) && source.isFile && source.extension.equals("gltf", true)) {
            "Choose an imported .gltf JSON model inside this project assets folder. GLB editing is not enabled in this tool."
        }
        require(materialIndex >= 0 && opacity.isFinite() && opacity in 0f..1f)
        require(listOf(baseColor.x, baseColor.y, baseColor.z).all { it.isFinite() && it in 0f..1f })
        require(metallic.isFinite() && metallic in 0f..1f && roughness.isFinite() && roughness in 0f..1f)
        val rootObject = Json.parseToJsonElement(source.readText()).jsonObject.toMutableMap()
        val materials = rootObject["materials"]?.jsonArray ?: error("The glTF file contains no materials array.")
        require(materialIndex in materials.indices) { "Material index is outside the model material list." }
        val material = materials[materialIndex].jsonObject.toMutableMap()
        val pbr = material["pbrMetallicRoughness"]?.jsonObject?.toMutableMap() ?: mutableMapOf()
        val oldFactor = pbr["baseColorFactor"]?.jsonArray?.map { it.jsonPrimitive.content.toFloatOrNull() ?: 1f } ?: listOf(1f, 1f, 1f, 1f)
        val factor = (oldFactor + listOf(1f, 1f, 1f, 1f)).take(4).toMutableList()
        factor[0] = baseColor.x; factor[1] = baseColor.y; factor[2] = baseColor.z; factor[3] = opacity
        pbr["baseColorFactor"] = JsonArray(factor.map { JsonPrimitive(it) })
        pbr["metallicFactor"] = JsonPrimitive(metallic)
        pbr["roughnessFactor"] = JsonPrimitive(roughness)
        material["pbrMetallicRoughness"] = JsonObject(pbr)
        material["alphaMode"] = JsonPrimitive(if (opacity < 0.999f) "BLEND" else "OPAQUE")
        rootObject["materials"] = JsonArray(materials.mapIndexed { index, value -> if (index == materialIndex) JsonObject(material) else value })
        val updated = Json { prettyPrint = true; explicitNulls = false }.encodeToString(JsonObject(rootObject))
        val temporary = File(source.parentFile, source.name + ".editing")
        temporary.writeText(updated)
        try {
            java.nio.file.Files.move(temporary.toPath(), source.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (atomicFailure: Exception) {
            try {
                java.nio.file.Files.move(temporary.toPath(), source.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (replaceFailure: Exception) {
                temporary.delete()
                throw IllegalStateException("Could not replace the glTF material file.", replaceFailure)
            }
        }
        return source
    }
    fun createMaterial(project: File, name: String, material: MaterialComponent): File {
        val shader = File(root(project), "shaders/standard.glsl")
        if (!shader.exists()) createShader(project, "standard", """
            #stage vertex
            #version 120
            void main() {
                gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;
            }
            #stage fragment
            #version 120
            void main() {
                gl_FragColor = vec4(1.0);
            }
        """.trimIndent())
        val file = unique(File(root(project), "materials"), safeName(name) + ".material.json")
        file.parentFile.mkdirs()
        val asset = MaterialAsset(
            name = file.nameWithoutExtension.removeSuffix(".material"),
            baseColor = listOf(material.color.x, material.color.y, material.color.z, 1f),
            metallic = material.metallic,
            roughness = material.roughness,
            emissive = listOf(material.emissive.x, material.emissive.y, material.emissive.z)
        )
        file.writeText(json.encodeToString(asset))
        return file
    }

    fun createTexture(
        project: File,
        name: String,
        width: Int,
        height: Int,
        generator: String,
        primaryHex: String,
        secondaryHex: String
    ): File {
        require(width in 16..2048 && height in 16..2048) { "Texture dimensions must be between 16 and 2048 pixels." }
        require(generator in setOf("SOLID", "CHECKER", "GRADIENT", "NOISE")) { "Choose a supported texture generator." }
        fun parseColor(value: String): java.awt.Color {
            val hex = value.trim().removePrefix("#")
            require(hex.matches(Regex("[0-9a-fA-F]{6}"))) { "Texture colors must use #RRGGBB format." }
            return java.awt.Color(hex.substring(0,2).toInt(16), hex.substring(2,4).toInt(16), hex.substring(4,6).toInt(16))
        }
        val primary = parseColor(primaryHex)
        val secondary = parseColor(secondaryHex)
        val file = unique(File(root(project), "textures"), safeName(name) + ".png")
        file.parentFile.mkdirs()
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val random = java.util.Random(0x3D1A6L)
        for (y in 0 until height) for (x in 0 until width) {
            val color = when (generator) {
                "SOLID" -> primary
                "CHECKER" -> if (((x / maxOf(1, width / 8)) + (y / maxOf(1, height / 8))) % 2 == 0) primary else secondary
                "GRADIENT" -> {
                    val t = y.toFloat() / (height - 1).coerceAtLeast(1)
                    java.awt.Color(
                        (primary.red + (secondary.red - primary.red) * t).toInt(),
                        (primary.green + (secondary.green - primary.green) * t).toInt(),
                        (primary.blue + (secondary.blue - primary.blue) * t).toInt()
                    )
                }
                else -> {
                    val value = random.nextInt(256)
                    java.awt.Color(
                        (primary.red * value + secondary.red * (255 - value)) / 255,
                        (primary.green * value + secondary.green * (255 - value)) / 255,
                        (primary.blue * value + secondary.blue * (255 - value)) / 255
                    )
                }
            }
            image.setRGB(x, y, color.rgb or (0xFF shl 24))
        }
        check(ImageIO.write(image, "png", file)) { "PNG encoder is unavailable." }
        val metadata = TextureAsset(file.nameWithoutExtension, "assets/textures/${file.name}", width, height, generator, "#%02X%02X%02X".format(primary.red, primary.green, primary.blue), "#%02X%02X%02X".format(secondary.red, secondary.green, secondary.blue))
        File(file.parentFile, file.name + ".texture.json").writeText(json.encodeToString(metadata))
        return file
    }

    fun importAudio(project: File, source: File): File {
        require(source.isFile && source.canRead()) { "Choose a readable audio file." }
        require(source.extension.equals("wav", ignoreCase = true)) {
            "The current desktop audio runtime supports WAV playback. Choose a .wav file."
        }
        val imported = importFiles(project, listOf(source)).single()
        val metadata = AudioAssetMetadata(imported.nameWithoutExtension,
            imported.relativeTo(project).invariantSeparatorsPath, "wav", imported.lastModified())
        File(imported.parentFile, imported.name + ".audio.json").writeText(json.encodeToString(metadata))
        return imported
    }

    fun defaultShaderSource(): String = """// GPlatform shader • GLSL 1.20 / OpenGL 2.1 compatibility
// Edit the vertex and fragment stages, then use Validate & Save.
#stage vertex
#version 120
void main() {
    gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;
}

#stage fragment
#version 120
uniform vec4 uColor;
void main() {
    gl_FragColor = uColor;
}
"""

    fun validateShader(source: String): String {
        require(source.isNotBlank()) { "Shader source cannot be empty." }
        require(source.length <= 100_000) { "Shader source is limited to 100,000 characters." }
        val vertex = Regex("(?m)^\\s*#stage\\s+vertex\\s*$").findAll(source).count()
        val fragment = Regex("(?m)^\\s*#stage\\s+fragment\\s*$").findAll(source).count()
        require(vertex == 1 && fragment == 1) { "Shader must contain exactly one #stage vertex and one #stage fragment section." }
        val stages = source.split(Regex("(?m)^\\s*#stage\\s+(?:vertex|fragment)\\s*$"))
        require(stages.size == 3) { "Could not separate shader stages." }
        val vertexCode = stages[1]
        val fragmentCode = stages[2]
        listOf("vertex" to vertexCode, "fragment" to fragmentCode).forEach { (label, code) ->
            require(Regex("(?m)^\\s*#version\\s+120\\s*$").containsMatchIn(code)) {
                "$label stage must declare #version 120 for the current OpenGL 2.1 renderer."
            }
            require(Regex("\\bvoid\\s+main\\s*\\(").containsMatchIn(code)) { "$label stage is missing void main()." }
            require(code.count { it == '{' } == code.count { it == '}' }) { "$label stage has unbalanced braces." }
            require(code.count { it == '(' } == code.count { it == ')' }) { "$label stage has unbalanced parentheses." }
        }
        require(!Regex("(?m)^\\s*#version\\s+(?!120\\b)\\d+").containsMatchIn(source)) {
            "Only GLSL 1.20 is supported by the current OpenGL 2.1 renderer."
        }
        return "Shader structure is valid for GLSL 1.20. GPU compilation is not performed by this editor."
    }

    fun createShader(project: File, name: String, source: String): File {
        val validation = validateShader(source)
        require(validation.isNotBlank())
        val file = unique(File(root(project), "shaders"), safeName(name) + ".glsl")
        file.parentFile.mkdirs()
        file.writeText(source.trim() + "\n")
        val metadata = ShaderAssetMetadata(
            name = file.nameWithoutExtension,
            source = "assets/shaders/${file.name}"
        )
        File(file.parentFile, file.name + ".shader.json").writeText(json.encodeToString(metadata))
        return file
    }

    fun defaultScriptSource(): String = """# GPlatform scene script
# Commands run during Play mode; values are per second.
# move x y z
# rotate x y z
# set-position x y z
# set-rotation x y z
# set-scale x y z
# set-active true|false
rotate 0 45 0
"""

    fun validateScript(source: String): String {
        require(source.length <= 8192) { "Script is too long (maximum 8192 characters)." }
        val lines = source.lineSequence().toList()
        require(lines.size <= 128) { "A script may contain at most 128 lines." }
        lines.forEachIndexed { index, raw ->
            val line = raw.substringBefore("#").trim()
            if (line.isEmpty()) return@forEachIndexed
            val parts = line.split(Regex("\\s+"))
            val command = parts.first().lowercase()
            fun fail(reason: String): Nothing = error("Line ${index + 1}: $reason")
            if (command == "set-active") {
                if (parts.size != 2) fail("Use: set-active true|false")
                if (parts[1].toBooleanStrictOrNull() == null) fail("set-active accepts only true or false.")
            } else {
                if (command !in setOf("move", "rotate", "set-position", "set-rotation", "set-scale")) fail("Unknown command '$command'.")
                if (parts.size != 4) fail("Use: $command x y z")
                val values = parts.drop(1).map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: fail("Coordinates must be finite numbers.") }
                if (command == "set-scale" && values.any { it <= 0f }) fail("Scale values must be greater than zero.")
            }
        }
        require(lines.any { it.substringBefore("#").trim().isNotEmpty() }) { "Add at least one executable command." }
        return "Valid • ${lines.count { it.substringBefore("#").trim().isNotEmpty() }} executable command(s)."
    }

    fun createScript(project: File, name: String, source: String): File {
        validateScript(source)
        val file = unique(File(root(project), "scripts"), safeName(name) + ".d3script")
        file.parentFile.mkdirs()
        file.writeText(source.trimEnd() + "\n")
        return file
    }

    fun createAnimation(
        project: File,
        name: String,
        scene: GameObjectSceneDocument,
        targetObjectId: String?
    ): Pair<File, GameObjectSceneDocument> {
        val targetId = targetObjectId?.takeIf { id -> scene.objects.any { it.id == id } }
            ?: error("Select a GameObject in the Hierarchy before creating an animation.")
        val target = scene.objects.first { it.id == targetId }
        val start = target.transform
        val frames = listOf(
            AnimationKeyframeComponent(0f, start.position, start.rotationDegrees, start.scale),
            AnimationKeyframeComponent(
                1f,
                start.position.copy(y = start.position.y + 1f),
                start.rotationDegrees.copy(y = start.rotationDegrees.y + 360f),
                start.scale
            )
        )
        val animator = AnimatorComponent(enabled = true, playing = true, loop = true, speed = 1f, keyframes = frames)
        val updatedScene = scene.copy(objects = scene.objects.map {
            if (it.id == targetId) it.copy(animator = animator) else it
        })
        val assetFrames = frames.map {
            AnimationFrameAsset(
                it.timeSeconds,
                listOf(it.position.x, it.position.y, it.position.z),
                listOf(it.rotationDegrees.x, it.rotationDegrees.y, it.rotationDegrees.z),
                listOf(it.scale.x, it.scale.y, it.scale.z)
            )
        }
        val file = unique(File(root(project), "animations"), safeName(name) + ".animation.json")
        file.parentFile.mkdirs()
        file.writeText(json.encodeToString(AnimationAsset(name, targetId, assetFrames)))
        return file to updatedScene
    }

    fun createPrefab(project: File, name: String, scene: GameObjectSceneDocument, selectedObjectId: String?): File {
        val rootId = selectedObjectId?.takeIf { id -> scene.objects.any { it.id == id } }
            ?: error("Select a GameObject in the Hierarchy before creating a prefab.")
        val includedIds = linkedSetOf(rootId)
        var changed = true
        while (changed) {
            changed = false
            scene.objects.filter { it.parentId != null && it.parentId in includedIds }.forEach { child ->
                if (includedIds.add(child.id)) changed = true
            }
        }
        val objects = scene.objects.filter { it.id in includedIds }.map { obj ->
            if (obj.id == rootId) obj.copy(parentId = null) else obj
        }
        val file = unique(File(root(project), "prefabs"), safeName(name) + ".prefab.json")
        file.parentFile.mkdirs()
        file.writeText(Json { prettyPrint = true }.encodeToString(PrefabAsset(
            name = name,
            rootObjectId = rootId,
            objects = objects
        )))
        return file
    }

    fun instantiatePrefab(project: File, prefabFile: File, scene: GameObjectSceneDocument): Pair<List<GameObject>, GameObjectSceneDocument> {
        val prefabRoot = File(root(project), "prefabs").canonicalFile
        val source = prefabFile.canonicalFile
        require(source.toPath().startsWith(prefabRoot.toPath()) && source.isFile && source.extension.equals("json", true)) {
            "Choose a .prefab.json asset from this project's assets/prefabs folder."
        }
        val prefab = Json { ignoreUnknownKeys = false }.decodeFromString<PrefabAsset>(source.readText())
        require(prefab.schemaVersion == 1 && prefab.objects.isNotEmpty()) { "Prefab file is empty or uses an unsupported version." }
        require(prefab.objects.any { it.id == prefab.rootObjectId }) { "Prefab root object is missing." }
        val idMap = prefab.objects.associate { it.id to java.util.UUID.randomUUID().toString() }
        val existingNames = scene.objects.map { it.name }.toSet()
        val imported = prefab.objects.map { obj ->
            val newName = if (obj.id == prefab.rootObjectId) {
                var candidate = "${obj.name} (Instance)"
                var suffix = 2
                while (candidate in existingNames) candidate = "${obj.name} (Instance $suffix)".also { suffix++ }
                candidate
            } else obj.name
            obj.copy(
                id = idMap.getValue(obj.id),
                name = newName,
                parentId = obj.parentId?.let { idMap[it] },
                transform = if (obj.id == prefab.rootObjectId) obj.transform.copy(
                    position = obj.transform.position.copy(x = obj.transform.position.x + 2f)
                ) else obj.transform
            )
        }
        val existingIds = scene.objects.map { it.id }.toSet()
        require(imported.none { it.id in existingIds }) { "Generated duplicate object IDs." }
        val updated = scene.copy(objects = scene.objects + imported)
        GameObjectScene(updated)
        return imported to updated
    }

    fun reimportAll(project: File): ReimportReport {
        val assetRoot = root(project).canonicalFile
        val candidates = assetRoot.walkTopDown().filter { it.isFile }.filter { file ->
            val name = file.name.lowercase()
            file.extension.lowercase() in supported && !name.endsWith(".asset.json") &&
                !name.endsWith(".texture.json") && !name.endsWith(".audio.json") &&
                !file.invariantSeparatorsPath.contains("/optimized/")
        }.toList()
        var refreshed = 0
        var failed = 0
        val details = mutableListOf<String>()
        candidates.forEach { file ->
            val relative = file.relativeTo(project).invariantSeparatorsPath
            try {
                require(file.canonicalFile.toPath().startsWith(assetRoot.toPath())) { "Asset resolves outside the project assets directory." }
                require(file.canRead() && file.length() > 0L) { "File is empty or unreadable." }
                when (file.extension.lowercase()) {
                    "png", "jpg", "jpeg", "webp" -> {
                        val image = ImageIO.read(file) ?: error("Image decoder could not read this file.")
                        val sidecar = File(file.parentFile, file.name + ".texture.json")
                        if (sidecar.isFile) {
                            val previous = json.decodeFromString<TextureAsset>(sidecar.readText())
                            sidecar.writeText(json.encodeToString(previous.copy(file = relative, width = image.width, height = image.height)))
                        }
                        details += "IMAGE OK: $relative (${image.width}x${image.height})"
                    }
                    "wav" -> {
                        javax.sound.sampled.AudioSystem.getAudioInputStream(file).use { stream ->
                            val format = stream.format
                            require(format.sampleRate > 0f && format.channels > 0) { "Invalid WAV audio format." }
                            val sidecar = File(file.parentFile, file.name + ".audio.json")
                            if (sidecar.isFile) {
                                val previous = json.decodeFromString<AudioAssetMetadata>(sidecar.readText())
                                sidecar.writeText(json.encodeToString(previous.copy(file = relative, format = "wav", importedAtEpochMs = file.lastModified())))
                            }
                            details += "AUDIO OK: $relative (${format.sampleRate.toInt()} Hz, ${format.channels} channel(s))"
                        }
                    }
                    "glsl" -> {
                        val source = file.readText()
                        if (source.contains("#stage vertex") || source.contains("#stage fragment")) validateShader(source)
                        else require(source.isNotBlank()) { "Shader source is empty." }
                        details += "SHADER OK: $relative"
                    }
                    "d3script" -> { validateScript(file.readText()); details += "SCRIPT OK: $relative" }
                    "gltf", "json" -> { json.parseToJsonElement(file.readText()); details += "JSON OK: $relative" }
                    else -> details += "FILE OK: $relative (${file.length()} bytes; format-specific importer not available)"
                }
                writeManifest(project, file)
                refreshed++
            } catch (failure: Exception) {
                failed++
                details += "FAILED: $relative -> ${failure.message ?: failure::class.simpleName}"
            }
        }
        details.add(0, "Reimport All report")
        details.add(1, "Scanned: ${candidates.size} | Refreshed: $refreshed | Failed: $failed")
        details.add(2, "Asset fingerprints and sizes recalculated; supported image/audio metadata refreshed.")
        return ReimportReport(candidates.size, refreshed, failed, details)
    }

    fun dependencies(project: File): List<String> {
        val projectRoot = project.canonicalFile
        val assetRoot = root(project).canonicalFile
        val allFiles = projectRoot.walkTopDown()
            .onEnter { dir -> dir == projectRoot || dir.name !in setOf(".git", ".gradle", "build", ".idea", "node_modules") }
            .filter { it.isFile && it.canRead() }.toList()
        val assetFiles = allFiles.filter { file ->
            runCatching {
                file.canonicalFile.toPath().startsWith(assetRoot.toPath()) &&
                    file.extension.lowercase() in supported &&
                    !file.name.endsWith(".asset.json") && !file.name.endsWith(".texture.json") &&
                    !file.name.endsWith(".audio.json") && !file.invariantSeparatorsPath.contains("/optimized/")
            }.getOrDefault(false)
        }
        val known = assetFiles.associateBy { it.relativeTo(projectRoot).invariantSeparatorsPath }
        val edges = linkedMapOf<String, MutableSet<String>>()
        val missing = mutableListOf<String>()
        val referenceKeys = setOf("texture", "shader", "audio", "model", "mesh", "prefab", "script", "uri", "file", "filepath", "asset", "assetpath", "source")
        val pathExtensions = supported + setOf("material", "prefab", "animation")

        fun resolveReference(owner: File, rawValue: String): String? {
            val ref = rawValue.trim().replace('\\', '/').removePrefix("./")
            if (ref.isBlank() || ref.startsWith("http://") || ref.startsWith("https://") ||
                ref.startsWith("data:") || ref.startsWith("classpath:")) return null
            val normalized = ref.removePrefix("/")
            val candidates = linkedSetOf<File>()
            candidates += File(projectRoot, normalized)
            candidates += File(assetRoot, normalized)
            candidates += File(owner.parentFile, normalized)
            if (!normalized.startsWith("assets/")) candidates += File(projectRoot, "assets/$normalized")
            return candidates.firstOrNull { candidate ->
                candidate.isFile && runCatching {
                    candidate.canonicalFile.toPath().startsWith(assetRoot.toPath()) &&
                        candidate.canonicalFile.relativeTo(projectRoot).invariantSeparatorsPath in known
                }.getOrDefault(false)
            }?.canonicalFile?.relativeTo(projectRoot)?.invariantSeparatorsPath
        }

        fun record(owner: File, raw: String) {
            val value = raw.trim()
            val ext = value.substringAfterLast('.', "").substringBefore('?').substringBefore('#').lowercase()
            if ('/' !in value && '\\' !in value && ext !in pathExtensions) return
            val ownerPath = owner.relativeTo(projectRoot).invariantSeparatorsPath
            val target = resolveReference(owner, value)
            if (target == null) missing += "$ownerPath -> $value"
            else edges.getOrPut(ownerPath) { linkedSetOf() }.add(target)
        }

        allFiles.filter { it.extension.lowercase() in setOf("json", "glsl", "frag", "vert", "d3script", "material", "txt") }
            .forEach { owner ->
                val text = runCatching { owner.readText() }.getOrNull() ?: return@forEach
                if (owner.extension.equals("json", true)) {
                    runCatching { json.parseToJsonElement(text) }.onSuccess { rootElement ->
                        fun visit(element: kotlinx.serialization.json.JsonElement) {
                            when (element) {
                                is kotlinx.serialization.json.JsonObject -> element.forEach { (key, value) ->
                                    if (key.lowercase() in referenceKeys && value is kotlinx.serialization.json.JsonPrimitive && value.isString)
                                        record(owner, value.content)
                                    visit(value)
                                }
                                is kotlinx.serialization.json.JsonArray -> element.forEach(::visit)
                                else -> Unit
                            }
                        }
                        visit(rootElement)
                    }.onFailure { missing += "${owner.relativeTo(projectRoot).invariantSeparatorsPath} -> INVALID JSON (${it.message})" }
                }
                val patterns = listOf(
                    Regex("""(?:texture|shader|audio|model|mesh|prefab|script|uri|filePath|assetPath)\\s*[:=]\\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                    Regex("""#include\\s+["']([^"']+)["']""")
                )
                patterns.flatMap { it.findAll(text).toList() }.forEach { match -> record(owner, match.groupValues[1]) }
            }

        val incoming = mutableMapOf<String, MutableSet<String>>()
        edges.forEach { (owner, targets) -> targets.forEach { target -> incoming.getOrPut(target) { linkedSetOf() }.add(owner) } }
        val orphanAssets = known.keys.filter { it !in incoming }.sorted()
        val output = mutableListOf<String>()
        output += "ASSET DEPENDENCY ANALYSIS"
        output += "Project: ${project.name}"
        output += "Assets discovered: ${known.size}"
        output += "Files with dependencies: ${edges.size}"
        output += "Resolved links: ${edges.values.sumOf { it.size }}"
        output += "Missing references: ${missing.distinct().size}"
        output += "Unreferenced assets: ${orphanAssets.size}"
        output += ""
        output += "DEPENDENCY GRAPH (source -> target)"
        if (edges.isEmpty()) output += "No resolvable asset links were found."
        edges.toSortedMap().forEach { (owner, targets) -> targets.sorted().forEach { target -> output += "$owner -> $target" } }
        output += ""
        output += "ASSET USAGE (asset <- referencing files)"
        known.keys.sorted().forEach { asset ->
            val users = incoming[asset].orEmpty().sorted()
            output += if (users.isEmpty()) "UNREFERENCED: $asset" else "$asset <- ${users.joinToString(", ")}"
        }
        output += ""
        output += "MISSING REFERENCES"
        if (missing.isEmpty()) output += "None." else missing.distinct().sorted().forEach { output += "MISSING: $it" }
        output += ""
        output += "UNREFERENCED ASSETS"
        if (orphanAssets.isEmpty()) output += "None." else orphanAssets.forEach { output += it }
        return output
    }

    fun optimize(project: File): String {
        val assetRoot = root(project).canonicalFile
        require(assetRoot.isDirectory) { "The project assets directory does not exist." }
        val files = assetRoot.walkTopDown()
            .onEnter { dir -> dir == assetRoot || dir.name != "optimized" }
            .filter { it.isFile && it.canRead() }.toList()
        val duplicateGroups = files.groupBy { sha256(it) }.values.filter { it.size > 1 }
        val largeFiles = files.filter { it.length() >= 10L * 1024 * 1024 }
        val outputRoot = File(assetRoot, "optimized").apply { mkdirs() }
        var optimizedCount = 0
        var skippedCount = 0
        var originalBytes = 0L
        var optimizedBytes = 0L
        val details = mutableListOf<String>()

        files.filter { it.extension.lowercase() in setOf("png", "jpg", "jpeg") }.forEach { source ->
            val image = runCatching { ImageIO.read(source) }.getOrNull()
            if (image == null) { skippedCount++; details += "SKIPPED: ${source.relativeTo(project).invariantSeparatorsPath} (unsupported or invalid image)"; return@forEach }
            val isJpeg = source.extension.lowercase() in setOf("jpg", "jpeg")
            val relativeParent = source.parentFile.relativeTo(assetRoot)
            val destinationDirectory = File(outputRoot, relativeParent.path).apply { mkdirs() }
            val target = unique(destinationDirectory, source.nameWithoutExtension + "-optimized." + if (isJpeg) "jpg" else "png")
            val outputImage = if (isJpeg && image.colorModel.hasAlpha()) {
                BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).also { rgb ->
                    val graphics = rgb.createGraphics()
                    try { graphics.color = java.awt.Color.WHITE; graphics.fillRect(0, 0, rgb.width, rgb.height); graphics.drawImage(image, 0, 0, null) }
                    finally { graphics.dispose() }
                }
            } else if (isJpeg && image.type != BufferedImage.TYPE_INT_RGB) {
                BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).also { rgb ->
                    val graphics = rgb.createGraphics()
                    try { graphics.drawImage(image, 0, 0, null) } finally { graphics.dispose() }
                }
            } else image
            val written = if (isJpeg) {
                val writer = ImageIO.getImageWritersByFormatName("jpg").asSequence().firstOrNull()
                if (writer == null) false else {
                    val params = writer.defaultWriteParam
                    if (params.canWriteCompressed()) { params.compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT; params.compressionQuality = 0.82f }
                    ImageIO.createImageOutputStream(target).use { stream ->
                        if (stream == null) false else { writer.output = stream; writer.write(null, javax.imageio.IIOImage(outputImage, null, null), params); stream.flush(); true }
                    }.also { writer.dispose() }
                }
            } else ImageIO.write(outputImage, "png", target)
            if (written && target.isFile && target.length() < source.length()) {
                optimizedCount++; originalBytes += source.length(); optimizedBytes += target.length()
                writeManifest(project, target)
                details += "OPTIMIZED: ${source.relativeTo(project).invariantSeparatorsPath} -> ${target.relativeTo(project).invariantSeparatorsPath} (${source.length()} -> ${target.length()} bytes)"
            } else {
                target.delete(); skippedCount++
                details += "UNCHANGED: ${source.relativeTo(project).invariantSeparatorsPath} (no smaller valid output produced)"
            }
        }
        val savedBytes = originalBytes - optimizedBytes
        val report = buildString {
            appendLine("GPlatform Asset Optimization Report")
            appendLine("Assets directory: ${assetRoot.relativeTo(project.canonicalFile).invariantSeparatorsPath}")
            appendLine("Files scanned: ${files.size}")
            appendLine("Total scanned size: ${files.sumOf { it.length() }} bytes")
            appendLine("Duplicate groups (identical SHA-256): ${duplicateGroups.size}")
            duplicateGroups.forEach { group -> appendLine("DUPLICATE: " + group.joinToString(" | ") { it.relativeTo(project).invariantSeparatorsPath }) }
            appendLine("Large files (10 MiB or more): ${largeFiles.size}")
            largeFiles.forEach { appendLine("LARGE: ${it.relativeTo(project).invariantSeparatorsPath} (${it.length()} bytes)") }
            appendLine("Image copies optimized: $optimizedCount")
            appendLine("Images unchanged/skipped: $skippedCount")
            appendLine("Original image bytes: $originalBytes")
            appendLine("Optimized image bytes: $optimizedBytes")
            appendLine("Bytes saved: $savedBytes")
            appendLine("Savings: ${if (originalBytes > 0) "%.2f".format(java.util.Locale.ROOT, savedBytes * 100.0 / originalBytes) else "0.00"}%")
            appendLine("Output directory: ${outputRoot.relativeTo(project).invariantSeparatorsPath}")
            appendLine("Original files were never modified or deleted.")
            appendLine()
            appendLine("PER-FILE RESULTS")
            details.forEach { appendLine(it) }
        }
        File(assetRoot, "optimization-report.txt").writeText(report)
        return report
    }

    private fun writeManifest(project: File, file: File) {
        val manifest = AssetManifest(
            source = file.relativeTo(project).invariantSeparatorsPath,
            sha256 = sha256(file),
            sizeBytes = file.length(),
            importedAtEpochMs = file.lastModified()
        )
        File(file.parentFile, file.name + ".asset.json").writeText(json.encodeToString(manifest))
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun safeName(value: String): String {
        val clean = value.trim().replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-','_').take(60)
        require(clean.isNotBlank()) { "Enter a valid asset name." }
        return clean
    }

    private fun unique(directory: File, name: String): File {
        directory.mkdirs()
        val ext = name.substringAfterLast('.', "")
        val stem = name.substringBeforeLast('.', name)
        var file = File(directory, name)
        var index = 2
        while (file.exists()) file = File(directory, "$stem-$index" + if (ext.isBlank()) "" else ".$ext").also { index++ }
        return file
    }
}

@Composable
internal fun AssetManagerDialog(
    projectDirectory: File,
    scene: GameObjectSceneDocument,
    startWithImport: Boolean = false,
    startWithCreateMaterial: Boolean = false,
    startWithCreateTexture: Boolean = false,
    startWithCreateShader: Boolean = false,
    startWithCreateScript: Boolean = false,
    startWithCreateAnimation: Boolean = false,
    startWithCreatePrefab: Boolean = false,
    startWithCreateAudio: Boolean = false,
    selectedObjectId: String? = null,
    onSceneChange: (GameObjectSceneDocument) -> Unit = {},
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit
) {
    var refresh by remember { mutableIntStateOf(0) }
    var assetName by remember { mutableStateOf("NewAsset") }
    var message by remember { mutableStateOf("Project assets are stored in the assets/ directory.") }
    var report by remember { mutableStateOf("") }
    var materialColor by remember { mutableStateOf("#6B9EE8") }
    var materialEmission by remember { mutableStateOf("#000000") }
    var materialMetallic by remember { mutableStateOf("0.0") }
    var materialRoughness by remember { mutableStateOf("0.65") }
    var textureWidth by remember { mutableStateOf("256") }
    var textureHeight by remember { mutableStateOf("256") }
    var textureGenerator by remember { mutableStateOf("CHECKER") }
    var texturePrimary by remember { mutableStateOf("#3978C8") }
    var textureSecondary by remember { mutableStateOf("#E8F1FF") }
    var texturePreview by remember { mutableStateOf<BufferedImage?>(null) }
    var shaderSource by remember { mutableStateOf(ProjectAssetPipeline.defaultShaderSource()) }
    var shaderValidation by remember { mutableStateOf("") }
    var scriptSource by remember { mutableStateOf(ProjectAssetPipeline.defaultScriptSource()) }
    var scriptValidation by remember { mutableStateOf("") }
    val files = remember(projectDirectory, refresh) {
        runCatching { ProjectAssetPipeline.root(projectDirectory).walkTopDown().filter { it.isFile }.toList() }.getOrDefault(emptyList())
    }
    val catalog = remember(projectDirectory, scene, refresh) {
        runCatching { ProjectAssetCatalog.scan(projectDirectory, scene) }.getOrNull()
    }
    fun runAction(action: String) {
        try {
            when (action) {
                "Import Assets", "Create Audio Asset" -> {
                    val chooser = JFileChooser().apply {
                        dialogTitle = action
                        isMultiSelectionEnabled = action == "Import Assets"
                        if (action == "Create Audio Asset") {
                            isAcceptAllFileFilterUsed = false
                            fileFilter = javax.swing.filechooser.FileNameExtensionFilter("WAV audio (*.wav)", "wav")
                        } else isAcceptAllFileFilterUsed = true
                    }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        val selected = if (action == "Import Assets") chooser.selectedFiles.toList() else listOf(chooser.selectedFile)
                        if (action == "Create Audio Asset") {
                            val audioFile = ProjectAssetPipeline.importAudio(projectDirectory, selected.single())
                            val target = selectedObjectId?.let { id -> scene.objects.firstOrNull { it.id == id } }
                            if (target != null) {
                                val audio = AudioSourceComponent(filePath = audioFile.absolutePath, enabled = true)
                                onSceneChange(scene.copy(objects = scene.objects.map { obj ->
                                    if (obj.id == target.id) obj.copy(audioSource = audio) else obj
                                }))
                                message = "Created ${audioFile.relativeTo(projectDirectory).invariantSeparatorsPath}, attached an enabled Audio Source to '${target.name}'. Use its Inspector Play/Stop controls or press Play with Play On Start enabled."
                                report = "Audio: ${audioFile.name}\nFormat: WAV\nAttached GameObject: ${target.name}\nPlayback: supported by the desktop WAV runtime"
                            } else {
                                message = "Created ${audioFile.relativeTo(projectDirectory).invariantSeparatorsPath}. Select a GameObject and add an Audio Source component to use it in the scene."
                                report = "Audio: ${audioFile.name}\nFormat: WAV\nImported successfully; not attached because no GameObject was selected."
                            }
                        } else {
                            val imported = ProjectAssetPipeline.importFiles(projectDirectory, selected)
                            message = "Imported ${imported.size} file(s): " + imported.joinToString { it.name }
                        }
                    }
                }
                "Import glTF / GLB" -> {
                    val chooser = JFileChooser().apply {
                        dialogTitle = "Import glTF 2.0 / GLB model"
                        isMultiSelectionEnabled = false
                        isAcceptAllFileFilterUsed = false
                        fileFilter = javax.swing.filechooser.FileNameExtensionFilter(
                            "glTF 2.0 / Binary GLB (*.gltf, *.glb)", "gltf", "glb"
                        )
                    }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        val imported = ProjectAssetPipeline.importGltf(projectDirectory, chooser.selectedFile)
                        message = "Imported and validated ${imported.modelFile.name}: ${imported.primitiveCount} primitive(s), ${imported.materialCount} material(s), ${imported.textureCount} texture image binding(s)."
                        report = buildString {
                            appendLine("Model: ${imported.modelFile.relativeTo(projectDirectory).invariantSeparatorsPath}")
                            appendLine("Geometry: ${imported.vertexCount} vertices • ${imported.triangleCount} triangles • ${imported.primitiveCount} primitives")
                            appendLine("Materials: ${imported.materialCount} • Texture image bindings: ${imported.textureCount}")
                            appendLine("Animations: ${imported.animationCount}")
                            appendLine("External buffers and images were copied with their relative paths.")
                            if (imported.warnings.isNotEmpty()) {
                                appendLine()
                                appendLine("Importer warnings:")
                                imported.warnings.forEach { appendLine("• $it") }
                            }
                        }
                    }
                }
                "Create Material" -> {
                    fun parseColor(value: String): Float3 {
                        val hex = value.trim().removePrefix("#")
                        require(hex.matches(Regex("[0-9a-fA-F]{6}"))) { "Colors must use #RRGGBB format." }
                        return Float3(hex.substring(0, 2).toInt(16) / 255f, hex.substring(2, 4).toInt(16) / 255f, hex.substring(4, 6).toInt(16) / 255f)
                    }
                    val metallic = materialMetallic.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f } ?: error("Metallic must be between 0 and 1.")
                    val roughness = materialRoughness.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f } ?: error("Roughness must be between 0 and 1.")
                    val material = MaterialComponent(color = parseColor(materialColor), metallic = metallic, roughness = roughness, emissive = parseColor(materialEmission))
                    val file = ProjectAssetPipeline.createMaterial(projectDirectory, assetName, material)
                    val selected = selectedObjectId?.let { id -> scene.objects.firstOrNull { it.id == id } }
                    if (selected != null && selected.mesh != null) {
                        onSceneChange(scene.copy(objects = scene.objects.map { obj -> if (obj.id == selected.id) obj.copy(material = material) else obj }))
                        message = "Created " + file.relativeTo(projectDirectory).invariantSeparatorsPath + " and applied it to " + selected.name + "."
                    } else {
                        message = "Created " + file.relativeTo(projectDirectory).invariantSeparatorsPath + ". Select a mesh GameObject to apply this material."
                    }
                }
                "Create Texture" -> {
                    val width = textureWidth.toIntOrNull() ?: error("Texture width must be a whole number.")
                    val height = textureHeight.toIntOrNull() ?: error("Texture height must be a whole number.")
                    val created = ProjectAssetPipeline.createTexture(projectDirectory, assetName, width, height, textureGenerator, texturePrimary, textureSecondary)
                    texturePreview = ImageIO.read(created)
                    message = "Created ${created.relativeTo(projectDirectory).invariantSeparatorsPath} (${width}×${height}, ${textureGenerator.lowercase()})."
                }
                "Create Shader" -> {
                    shaderValidation = ProjectAssetPipeline.validateShader(shaderSource)
                    val created = ProjectAssetPipeline.createShader(projectDirectory, assetName, shaderSource)
                    message = "Created and structurally validated: " + created.relativeTo(projectDirectory).invariantSeparatorsPath
                    report = shaderValidation
                }
                "Validate Shader" -> {
                    shaderValidation = ProjectAssetPipeline.validateShader(shaderSource)
                    report = shaderValidation
                    message = "Shader validation completed."
                }
                "Validate Script" -> {
                    scriptValidation = ProjectAssetPipeline.validateScript(scriptSource)
                    report = scriptValidation
                    message = "Script validation completed."
                }
                "Create Script" -> {
                    scriptValidation = ProjectAssetPipeline.validateScript(scriptSource)
                    val created = ProjectAssetPipeline.createScript(projectDirectory, assetName, scriptSource)
                    val selected = selectedObjectId?.let { id -> scene.objects.firstOrNull { it.id == id } }
                    if (selected != null) {
                        val updated = scene.objects.map { obj ->
                            if (obj.id == selected.id) obj.copy(script = ScriptComponent(enabled = true, source = scriptSource)) else obj
                        }
                        onSceneChange(scene.copy(objects = updated))
                        message = "Created ${created.relativeTo(projectDirectory).invariantSeparatorsPath} and attached the enabled script to '${selected.name}'. Press Play to execute it."
                    } else {
                        message = "Created ${created.relativeTo(projectDirectory).invariantSeparatorsPath}. Select a GameObject and create again to attach it."
                    }
                    report = scriptValidation
                }
                "Create Animation" -> {
                    val (created, updatedScene) = ProjectAssetPipeline.createAnimation(
                        projectDirectory, assetName, scene, selectedObjectId
                    )
                    val target = updatedScene.objects.first { it.id == selectedObjectId }
                    onSceneChange(updatedScene)
                    message = "Created ${created.relativeTo(projectDirectory).invariantSeparatorsPath}, attached an enabled looping Animator to '${target.name}', and added a 1-second animation (rise + 360° rotation). Press Play to preview it; open Animation Timeline to edit its keyframes."
                    report = "Target: ${target.name} (${target.id})\nKeyframes: 0.00s and 1.00s\nPlayback: enabled • looping • speed 1.0x\nAsset: ${created.name}"
                }
                "Create Prefab" -> {
                    val target = scene.objects.firstOrNull { it.id == selectedObjectId }
                        ?: error("Select a GameObject in the Hierarchy before creating a prefab.")
                    val created = ProjectAssetPipeline.createPrefab(projectDirectory, assetName, scene, selectedObjectId)
                    val included = Json.decodeFromString<PrefabAsset>(created.readText()).objects
                    message = "Created reusable prefab: ${created.relativeTo(projectDirectory).invariantSeparatorsPath}. Captured '${target.name}' and ${(included.size - 1).coerceAtLeast(0)} child object(s). The original scene objects remain unchanged."
                    report = "Prefab: ${created.name}\nRoot: ${target.name}\nIncluded objects: ${included.size}\nTo reuse it, choose Instantiate Prefab below."
                }
                "Instantiate Prefab" -> {
                    val directory = File(ProjectAssetPipeline.root(projectDirectory), "prefabs").apply { mkdirs() }
                    val chooser = JFileChooser(directory).apply {
                        dialogTitle = "Choose a prefab to instantiate"
                        isMultiSelectionEnabled = false
                        fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Prefab assets (*.prefab.json)", "json")
                    }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        val (created, updatedScene) = ProjectAssetPipeline.instantiatePrefab(projectDirectory, chooser.selectedFile, scene)
                        onSceneChange(updatedScene)
                        message = "Instantiated prefab as ${created.size} new GameObject(s). The new root is '${created.firstOrNull { it.parentId == null }?.name ?: created.first().name}'."
                        report = "Source: ${chooser.selectedFile.name}\nNew objects: ${created.size}\nThe instance has fresh IDs and can be edited independently."
                    }
                }
                "Reimport All" -> {
                    val result = ProjectAssetPipeline.reimportAll(projectDirectory)
                    message = "Reimport All finished: ${result.refreshed}/${result.scanned} asset(s) refreshed; ${result.failed} failed. See the operation report for per-file results."
                    report = result.details.joinToString("\n")
                }
                "Asset Dependencies" -> report = ProjectAssetPipeline.dependencies(projectDirectory).ifEmpty { listOf("No explicit asset references were found.") }.joinToString("\n")
                "Asset Optimization" -> report = ProjectAssetPipeline.optimize(projectDirectory)
            }
            refresh++
            onStatus(message)
        } catch (e: Exception) { message = "Asset operation failed: ${e.message}"; onStatus(message) }
    }

    LaunchedEffect(startWithImport, startWithCreateMaterial, startWithCreateTexture, startWithCreateShader, startWithCreateScript, startWithCreateAnimation, startWithCreatePrefab, startWithCreateAudio) {
        if (startWithImport) runAction("Import Assets")
        else if (startWithCreateMaterial) runAction("Create Material")
        else if (startWithCreateTexture) runAction("Create Texture")
        else if (startWithCreateShader) {
            shaderSource = ProjectAssetPipeline.defaultShaderSource()
            message = "Edit the GLSL 1.20 vertex and fragment stages, validate, then save your shader."
        }
        else if (startWithCreateScript) {
            scriptSource = ProjectAssetPipeline.defaultScriptSource()
            scriptValidation = ""
            message = "Write a scene script, validate it, then save it. A selected GameObject will receive the script component."
        }
        else if (startWithCreateAnimation) {
            assetName = scene.objects.firstOrNull { it.id == selectedObjectId }?.name
                ?.let { "$it-Animation" } ?: "NewAnimation"
            runAction("Create Animation")
        }
        else if (startWithCreatePrefab) {
            assetName = scene.objects.firstOrNull { it.id == selectedObjectId }?.name
                ?.let { "$it-Prefab" } ?: "NewPrefab"
            runAction("Create Prefab")
        }
        else if (startWithCreateAudio) {
            runAction("Create Audio Asset")
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface {
            Column(Modifier.fillMaxWidth().widthIn(min = 650.dp, max = 900.dp).heightIn(min = 520.dp, max = 760.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Asset Manager", style = MaterialTheme.typography.titleLarge)
                Text("ASSET LIBRARY • ${files.size} file(s)", style = MaterialTheme.typography.titleMedium)
                catalog?.let { snapshot ->
                    Text(
                        "Catalog: ${snapshot.records.size} assets • ${snapshot.categoryCounts.entries.joinToString("  |  ") { "${it.key}: ${it.value}" }}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Used by scene: ${snapshot.usedCount} • Unreferenced: ${snapshot.unusedCount} • Invalid: ${snapshot.invalidCount} • Total: ${snapshot.totalBytes / 1024} KB",
                        color = if (snapshot.invalidCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    snapshot.records.filter { it.validation.startsWith("INVALID") }.take(4).forEach { record ->
                        Text("${record.relativePath}: ${record.validation}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                } ?: Text("Asset catalog scan unavailable; refresh or check project asset permissions.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(assetName, { assetName = it }, label = { Text("New asset name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Script Editor • Safe Scene Command Language", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = scriptSource,
                    onValueChange = { scriptSource = it; scriptValidation = "" },
                    label = { Text("Script source (.d3script)") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 220.dp),
                    minLines = 6,
                    maxLines = 12
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { scriptSource = ProjectAssetPipeline.defaultScriptSource(); scriptValidation = "" }) { Text("Reset Template") }
                    OutlinedButton(onClick = { runAction("Validate Script") }) { Text("Validate Script") }
                    Button(onClick = { runAction("Create Script") }) { Text("Validate & Create Script") }
                }
                if (scriptValidation.isNotBlank()) Text(scriptValidation, style = MaterialTheme.typography.bodySmall)
                Text(
                    if (selectedObjectId != null) "Selected GameObject: script will be attached and run in Play mode."
                    else "No GameObject selected: the script will be saved as an asset only.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Shader Editor • GLSL 1.20 / OpenGL 2.1", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = shaderSource,
                    onValueChange = { shaderSource = it; shaderValidation = "" },
                    label = { Text("Vertex + Fragment GLSL source") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 260.dp),
                    minLines = 8,
                    maxLines = 16
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { shaderSource = ProjectAssetPipeline.defaultShaderSource(); shaderValidation = "" }) { Text("Reset Template") }
                    OutlinedButton(onClick = { runAction("Validate Shader") }) { Text("Validate Shader") }
                    Button(onClick = { runAction("Create Shader") }) { Text("Validate & Save Shader") }
                }
                if (shaderValidation.isNotBlank()) Text(shaderValidation, style = MaterialTheme.typography.bodySmall)
                Text("Texture generator • creates a real PNG image and matching metadata", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(textureWidth, { textureWidth = it }, label = { Text("Width (16–2048)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(textureHeight, { textureHeight = it }, label = { Text("Height (16–2048)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(texturePrimary, { texturePrimary = it }, label = { Text("Primary (#RRGGBB)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(textureSecondary, { textureSecondary = it }, label = { Text("Secondary (#RRGGBB)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("SOLID", "CHECKER", "GRADIENT", "NOISE").forEach { mode ->
                        if (textureGenerator == mode) Button(onClick = { textureGenerator = mode }) { Text(mode) }
                        else OutlinedButton(onClick = { textureGenerator = mode }) { Text(mode) }
                    }
                    Button(onClick = { runAction("Create Texture") }) { Text("Generate Texture") }
                }
                texturePreview?.let { preview ->
                    Image(bitmap = preview.toComposeImageBitmap(), contentDescription = "Generated texture preview",
                        modifier = Modifier.size(112.dp), contentScale = ContentScale.Fit)
                }
                Text("Material properties • applied to the selected mesh when available", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(materialColor, { materialColor = it }, label = { Text("Base color (#RRGGBB)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(materialEmission, { materialEmission = it }, label = { Text("Emission (#RRGGBB)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(materialMetallic, { materialMetallic = it }, label = { Text("Metallic (0–1)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(materialRoughness, { materialRoughness = it }, label = { Text("Roughness (0–1)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { runAction("Create Material") }) { Text("Create & Apply") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { runAction("Import Assets") }) { Text("Import Assets") }
                    OutlinedButton(onClick = { runAction("Import glTF / GLB") }) { Text("Import glTF / GLB") }
                    OutlinedButton(onClick = { runAction("Reimport All") }) { Text("Reimport All") }
                    OutlinedButton(onClick = { runAction("Asset Dependencies") }) { Text("Dependencies") }
                    OutlinedButton(onClick = { runAction("Asset Optimization") }) { Text("Optimize") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Create Material", "Create Texture", "Create Shader", "Create Script").forEach { action ->
                        OutlinedButton(onClick = { runAction(action) }) { Text(action.removePrefix("Create ")) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Create Animation", "Create Prefab", "Create Audio Asset").forEach { action ->
                        OutlinedButton(onClick = { runAction(action) }) { Text(action.removePrefix("Create ")) }
                    }
                    Button(onClick = { runAction("Instantiate Prefab") }) { Text("Instantiate Prefab") }
                }
                Text(
                    "Audio assets: import WAV files. If a GameObject is selected, an enabled Audio Source is attached automatically; use the Inspector Play/Stop controls or enable Play On Start. The current desktop playback runtime supports WAV.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    if (selectedObjectId != null) "Prefab source: selected GameObject and all descendants. Instantiate Prefab adds an independent copy with new IDs."
                    else "Select a GameObject in the Hierarchy to create a prefab. Existing prefab assets can be instantiated with the button above.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(message, style = MaterialTheme.typography.bodySmall)
                if (report.isNotBlank()) OutlinedTextField(report, {}, readOnly = true, label = { Text("Operation report") }, modifier = Modifier.fillMaxWidth().weight(0.55f), minLines = 4)
                Text("Files", style = MaterialTheme.typography.titleSmall)
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(files, key = { it.absolutePath }) { file ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(file.relativeTo(projectDirectory).invariantSeparatorsPath, style = MaterialTheme.typography.bodyMedium)
                            Text("${file.length()} bytes • ${file.extension.ifBlank { "file" }}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}
