package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.GameObjectSceneDocument
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
    val texture: String? = null
)

@Serializable
private data class TextureAsset(val name: String, val file: String, val colorSpace: String = "sRGB")
@Serializable
private data class AudioAssetMetadata(val name: String, val file: String, val format: String, val importedAtEpochMs: Long)

@Serializable
private data class AnimationAsset(val name: String, val targetObjectId: String?, val frames: List<AnimationFrameAsset>)
@Serializable
private data class AnimationFrameAsset(val timeSeconds: Float, val position: List<Float>, val rotationDegrees: List<Float>, val scale: List<Float>)

private object ProjectAssetPipeline {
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

    fun createMaterial(project: File, name: String): File {
        val shader = File(root(project), "shaders/standard.glsl")
        if (!shader.exists()) createShader(project, "standard")
        val file = unique(File(root(project), "materials"), safeName(name) + ".material.json")
        file.parentFile.mkdirs()
        file.writeText(json.encodeToString(MaterialAsset(name = file.nameWithoutExtension.removeSuffix(".material"))))
        return file
    }

    fun createTexture(project: File, name: String): File {
        val file = unique(File(root(project), "textures"), safeName(name) + ".png")
        file.parentFile.mkdirs()
        val image = BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB)
        val pixels = image.createGraphics()
        try {
            pixels.color = java.awt.Color(255, 255, 255, 255)
            pixels.fillRect(0, 0, 256, 256)
        } finally { pixels.dispose() }
        check(ImageIO.write(image, "png", file)) { "PNG encoder is unavailable." }
        File(file.parentFile, file.name + ".texture.json").writeText(
            json.encodeToString(TextureAsset(file.nameWithoutExtension, "textures/${file.name}")))
        return file
    }

    fun importAudio(project: File, source: File): File {
        require(source.extension.lowercase() in setOf("wav", "ogg", "mp3")) {
            "Audio assets must be WAV, OGG, or MP3 files."
        }
        val imported = importFiles(project, listOf(source)).single()
        val metadata = AudioAssetMetadata(imported.nameWithoutExtension,
            imported.relativeTo(project).invariantSeparatorsPath, imported.extension.lowercase(), imported.lastModified())
        File(imported.parentFile, imported.name + ".audio.json").writeText(json.encodeToString(metadata))
        return imported
    }

    fun createShader(project: File, name: String): File {
        val file = unique(File(root(project), "shaders"), safeName(name) + ".glsl")
        file.parentFile.mkdirs()
        file.writeText("""// DevImpact 3D GLSL shader asset
// Vertex and fragment stages are separated by the markers below.
// The current desktop preview does not compile custom shaders yet.
#stage vertex
#version 330 core
layout(location = 0) in vec3 aPosition;
uniform mat4 uMvp;
void main() { gl_Position = uMvp * vec4(aPosition, 1.0); }

#stage fragment
#version 330 core
out vec4 FragColor;
uniform vec4 uColor;
void main() { FragColor = uColor; }
""")
        return file
    }

    fun createScript(project: File, name: String): File {
        val file = unique(File(root(project), "scripts"), safeName(name) + ".d3script")
        file.parentFile.mkdirs()
        file.writeText("""# DevImpact 3D per-frame script
# Supported runtime commands:
# move x y z
# rotate x y z
# set-active true|false
# Values are applied per second.
move 0 0 0
""")
        return file
    }

    fun createAnimation(project: File, name: String, scene: GameObjectSceneDocument): File {
        val target = scene.objects.firstOrNull()
        val frames = target?.animator?.keyframes?.map {
            AnimationFrameAsset(it.timeSeconds,
                listOf(it.position.x, it.position.y, it.position.z),
                listOf(it.rotationDegrees.x, it.rotationDegrees.y, it.rotationDegrees.z),
                listOf(it.scale.x, it.scale.y, it.scale.z))
        } ?: listOf(
            AnimationFrameAsset(0f, listOf(0f,0f,0f), listOf(0f,0f,0f), listOf(1f,1f,1f)),
            AnimationFrameAsset(1f, listOf(0f,1f,0f), listOf(0f,0f,0f), listOf(1f,1f,1f))
        )
        val file = unique(File(root(project), "animations"), safeName(name) + ".animation.json")
        file.parentFile.mkdirs()
        file.writeText(json.encodeToString(AnimationAsset(name, target?.id, frames)))
        return file
    }

    fun createPrefab(project: File, name: String, scene: GameObjectSceneDocument): File {
        require(scene.objects.isNotEmpty()) { "Create at least one GameObject before creating a prefab." }
        val file = unique(File(root(project), "prefabs"), safeName(name) + ".prefab.json")
        file.parentFile.mkdirs()
        file.writeText(Json { prettyPrint = true }.encodeToString(scene))
        return file
    }

    fun reimportAll(project: File): Pair<Int, List<String>> {
        val assets = root(project).walkTopDown().filter { it.isFile && !it.name.endsWith(".asset.json") && !it.name.endsWith(".texture.json") && !it.name.endsWith(".audio.json") }.toList()
        var updated = 0
        val warnings = mutableListOf<String>()
        assets.forEach { file ->
            runCatching { writeManifest(project, file); updated++ }
                .onFailure { warnings += "${file.relativeTo(project).invariantSeparatorsPath}: ${it.message}" }
        }
        return updated to warnings
    }

    fun dependencies(project: File): List<String> {
        val files = root(project).walkTopDown().filter { it.isFile }.toList()
        val known = files.map { it.relativeTo(project).invariantSeparatorsPath }.toSet()
        val refs = mutableListOf<String>()
        val patterns = listOf(
            Regex("""(?:texture|shader|audio|model|prefab|script|uri)\s*[:=]\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""#include\s+["']([^"']+)["']""")
        )
        files.filter { it.extension.lowercase() in setOf("json","glsl","frag","vert","d3script","material","txt") }.forEach { file ->
            val text = runCatching { file.readText() }.getOrNull() ?: return@forEach
            patterns.flatMap { it.findAll(text).toList() }.forEach { match ->
                val ref = match.groupValues[1].replace('\\', '/').removePrefix("./")
                val candidates = listOf(ref, "assets/$ref", File(file.parentFile, ref).relativeTo(project).invariantSeparatorsPath)
                val found = candidates.firstOrNull { it in known }
                refs += if (found == null) "MISSING: ${file.relativeTo(project).invariantSeparatorsPath} -> $ref"
                    else "${file.relativeTo(project).invariantSeparatorsPath} -> $found"
            }
        }
        return refs.distinct().sorted()
    }

    fun optimize(project: File): String {
        val files = root(project).walkTopDown().filter { it.isFile && !it.invariantSeparatorsPath.contains("/optimized/") }.toList()
        val byHash = files.groupBy { sha256(it) }
        val duplicates = byHash.values.filter { it.size > 1 }
        val large = files.filter { it.length() > 10L * 1024 * 1024 }
        val imageFiles = files.filter { it.extension.lowercase() in setOf("png","jpg","jpeg") }
        val optimized = File(root(project), "optimized").apply { mkdirs() }
        var converted = 0
        var savedBytes = 0L
        imageFiles.forEach { source ->
            val image = runCatching { ImageIO.read(source) }.getOrNull() ?: return@forEach
            val jpeg = source.extension.equals("jpg", true) || source.extension.equals("jpeg", true)
            val format = if (jpeg) "jpg" else "png"
            val target = unique(optimized, source.nameWithoutExtension + "-optimized." + format)
            val output = if (jpeg && image.colorModel.hasAlpha()) {
                BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).also { rgb ->
                    val graphics = rgb.createGraphics()
                    try { graphics.color = java.awt.Color.WHITE; graphics.fillRect(0, 0, rgb.width, rgb.height); graphics.drawImage(image, 0, 0, null) }
                    finally { graphics.dispose() }
                }
            } else image
            if (ImageIO.write(output, format, target)) {
                if (target.length() < source.length()) {
                    converted++
                    savedBytes += source.length() - target.length()
                } else target.delete()
            }
        }
        val report = buildString {
            appendLine("DevImpact 3D Asset Optimization Report")
            appendLine("Files scanned: ${files.size}")
            appendLine("Total source size: ${files.sumOf { it.length() }} bytes")
            appendLine("Duplicate groups: ${duplicates.size}")
            duplicates.forEach { group -> appendLine("DUPLICATE: " + group.joinToString(" | ") { it.relativeTo(project).invariantSeparatorsPath }) }
            appendLine("Files over 10 MiB: ${large.size}")
            large.forEach { appendLine("LARGE: ${it.relativeTo(project).invariantSeparatorsPath} (${it.length()} bytes)") }
            appendLine("Images with smaller re-encoded copies: $converted")
            appendLine("Estimated image bytes saved in optimized copies: $savedBytes")
            appendLine("Only smaller copies are retained; originals were not modified or deleted.")
        }
        File(root(project), "optimization-report.txt").writeText(report)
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
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit
) {
    var refresh by remember { mutableIntStateOf(0) }
    var assetName by remember { mutableStateOf("NewAsset") }
    var message by remember { mutableStateOf("Project assets are stored in the assets/ directory.") }
    var report by remember { mutableStateOf("") }
    val files = remember(projectDirectory, refresh) {
        runCatching { ProjectAssetPipeline.root(projectDirectory).walkTopDown().filter { it.isFile }.toList() }.getOrDefault(emptyList())
    }
    fun runAction(action: String) {
        try {
            when (action) {
                "Import Assets", "Create Audio Asset" -> {
                    val chooser = JFileChooser().apply {
                        dialogTitle = action
                        isMultiSelectionEnabled = action == "Import Assets"
                        isAcceptAllFileFilterUsed = true
                    }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        val selected = if (action == "Import Assets") chooser.selectedFiles.toList() else listOf(chooser.selectedFile)
                        val imported = if (action == "Create Audio Asset") {
                            listOf(ProjectAssetPipeline.importAudio(projectDirectory, selected.single()))
                        } else ProjectAssetPipeline.importFiles(projectDirectory, selected)
                        message = "Imported ${imported.size} file(s): " + imported.joinToString { it.name }
                    }
                }
                "Create Material" -> message = "Created: " + ProjectAssetPipeline.createMaterial(projectDirectory, assetName).relativeTo(projectDirectory).invariantSeparatorsPath
                "Create Texture" -> message = "Created: " + ProjectAssetPipeline.createTexture(projectDirectory, assetName).relativeTo(projectDirectory).invariantSeparatorsPath
                "Create Shader" -> message = "Created: " + ProjectAssetPipeline.createShader(projectDirectory, assetName).relativeTo(projectDirectory).invariantSeparatorsPath
                "Create Script" -> message = "Created: " + ProjectAssetPipeline.createScript(projectDirectory, assetName).relativeTo(projectDirectory).invariantSeparatorsPath
                "Create Animation" -> message = "Created: " + ProjectAssetPipeline.createAnimation(projectDirectory, assetName, scene).relativeTo(projectDirectory).invariantSeparatorsPath
                "Create Prefab" -> message = "Created: " + ProjectAssetPipeline.createPrefab(projectDirectory, assetName, scene).relativeTo(projectDirectory).invariantSeparatorsPath
                "Reimport All" -> {
                    val result = ProjectAssetPipeline.reimportAll(projectDirectory)
                    message = "Reimported/indexed ${result.first} asset(s); ${result.second.size} error(s)."
                    report = result.second.joinToString("\n")
                }
                "Asset Dependencies" -> report = ProjectAssetPipeline.dependencies(projectDirectory).ifEmpty { listOf("No explicit asset references were found.") }.joinToString("\n")
                "Asset Optimization" -> report = ProjectAssetPipeline.optimize(projectDirectory)
            }
            refresh++
            onStatus(message)
        } catch (e: Exception) { message = "Asset operation failed: ${e.message}"; onStatus(message) }
    }

    LaunchedEffect(startWithImport) {
        if (startWithImport) runAction("Import Assets")
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface {
            Column(Modifier.fillMaxWidth().widthIn(min = 650.dp, max = 900.dp).heightIn(min = 520.dp, max = 760.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Asset Manager", style = MaterialTheme.typography.titleLarge)
                Text("ASSET LIBRARY • ${files.size} file(s)", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(assetName, { assetName = it }, label = { Text("New asset name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { runAction("Import Assets") }) { Text("Import Assets") }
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
                }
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
