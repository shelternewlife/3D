package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*
import java.io.ByteArrayInputStream
import java.io.File
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

/** PCM WAV editing is performed on decoded samples and exported as a new file; source clips remain untouched. */
internal object AudioClipEditing {
    fun trimAndGain(source: File, destination: File, startSeconds: Float, endSeconds: Float, gain: Float): File {
        require(source.isFile && source.canRead() && source.extension.equals("wav", true)) { "Choose a readable WAV source." }
        require(startSeconds.isFinite() && endSeconds.isFinite() && startSeconds >= 0f && endSeconds > startSeconds)
        require(gain.isFinite() && gain in 0f..2f)
        AudioSystem.getAudioInputStream(source).use { input ->
            val original = input.format
            require(original.sampleRate.isFinite() && original.sampleRate > 0f && original.channels in 1..8) {
                "Unsupported WAV sample rate or channel count."
            }
            val target = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, original.sampleRate, 16,
                original.channels, original.channels * 2, original.sampleRate, false)
            require(AudioSystem.isConversionSupported(target, original)) {
                "This WAV encoding cannot be converted to editable 16-bit PCM on this desktop."
            }
            AudioSystem.getAudioInputStream(target, input).use { pcm ->
                val bytes = pcm.readBytes()
                val frameSize = target.frameSize
                val frameCount = bytes.size / frameSize
                require(frameCount > 0) { "The WAV file contains no complete audio frames." }
                val first = (startSeconds * target.sampleRate).toLong().coerceIn(0L, frameCount.toLong()).toInt()
                val last = (endSeconds * target.sampleRate).toLong().coerceIn(0L, frameCount.toLong()).toInt()
                require(last > first) { "The selected trim range contains no audio frames." }
                val edited = bytes.copyOfRange(first * frameSize, last * frameSize)
                for (offset in edited.indices step 2) {
                    val unsigned = (edited[offset].toInt() and 0xff) or ((edited[offset + 1].toInt() and 0xff) shl 8)
                    val signed = if (unsigned >= 32768) unsigned - 65536 else unsigned
                    val scaled = (signed * gain).toInt().coerceIn(-32768, 32767)
                    edited[offset] = scaled.toByte()
                    edited[offset + 1] = (scaled shr 8).toByte()
                }
                destination.parentFile?.mkdirs()
                AudioInputStream(ByteArrayInputStream(edited), target, edited.size / frameSize.toLong()).use { output ->
                    check(AudioSystem.write(output, AudioFileFormat.Type.WAVE, destination) > 0) {
                        "The desktop WAV encoder did not write the edited clip."
                    }
                }
            }
        }
        return destination
    }
}

@Composable
internal fun TerrainAudioWorkshopDialog(
    projectDirectory: File,
    scene: GameObjectSceneDocument,
    selectedObjectId: String?,
    onSelectObject: (String) -> Unit,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val selected = scene.objects.firstOrNull { it.id == selectedObjectId }
    var brushMode by remember { mutableStateOf(TerrainBrushMode3D.RAISE) }
    var brushX by remember { mutableStateOf("0") }
    var brushZ by remember { mutableStateOf("0") }
    var brushRadius by remember { mutableStateOf("4") }
    var brushStrength by remember { mutableStateOf("0.5") }
    var flattenHeight by remember { mutableStateOf("0") }
    var roadName by remember { mutableStateOf("Road") }
    var roadWidth by remember { mutableStateOf("6") }
    var roadPath by remember { mutableStateOf("0,0; 0,20; 20,20") }
    var materialColor by remember(selected?.id) { mutableStateOf("#777777") }
    var metallic by remember(selected?.id) { mutableStateOf((selected?.material?.metallic ?: 0f).toString()) }
    var roughness by remember(selected?.id) { mutableStateOf((selected?.material?.roughness ?: 0.7f).toString()) }
    var textureFiles by remember { mutableStateOf(emptyList<File>()) }
    var selectedTexture by remember { mutableStateOf<File?>(null) }
    var textureTint by remember { mutableStateOf("#FFFFFF") }
    var textureBrightness by remember { mutableStateOf("1") }
    var gltfFiles by remember { mutableStateOf(emptyList<File>()) }
    var selectedGltf by remember { mutableStateOf<File?>(null) }
    var gltfMaterialIndex by remember { mutableStateOf("0") }
    var gltfOpacity by remember { mutableStateOf("1") }
    var gltfMetallic by remember { mutableStateOf("0") }
    var gltfRoughness by remember { mutableStateOf("0.7") }
    var gltfColor by remember { mutableStateOf("#FFFFFF") }
    var audioFiles by remember { mutableStateOf(emptyList<File>()) }
    var selectedAudio by remember { mutableStateOf<File?>(null) }
    var trimStart by remember { mutableStateOf("0") }
    var trimEnd by remember { mutableStateOf("5") }
    var audioGain by remember { mutableStateOf("1") }
    var result by remember { mutableStateOf("Terrain changes are applied to the selected editable mesh. Road geometry and edited WAV clips are saved as project assets.") }
    var terrainMenuOpen by remember { mutableStateOf(false) }
    var audioMenuOpen by remember { mutableStateOf(false) }

    fun refreshAudio() {
        val root = ProjectAssetPipeline.root(projectDirectory)
        audioFiles = root.walkTopDown().filter { it.isFile && it.extension.equals("wav", true) }.sortedBy { it.name.lowercase() }.toList()
        if (selectedAudio == null || audioFiles.none { it.canonicalFile == selectedAudio?.canonicalFile }) selectedAudio = audioFiles.firstOrNull()
        gltfFiles = root.walkTopDown().filter { it.isFile && it.extension.equals("gltf", true) }.sortedBy { it.name.lowercase() }.toList()
        textureFiles = root.walkTopDown().filter { it.isFile && it.extension.lowercase() in setOf("png", "jpg", "jpeg", "bmp", "gif") }.sortedBy { it.name.lowercase() }.toList()
        if (selectedTexture == null || textureFiles.none { it.canonicalFile == selectedTexture?.canonicalFile }) selectedTexture = textureFiles.firstOrNull()
        if (selectedGltf == null || gltfFiles.none { it.canonicalFile == selectedGltf?.canonicalFile }) selectedGltf = gltfFiles.firstOrNull()
    }
    LaunchedEffect(projectDirectory) { refreshAudio() }

    fun initializeTerrainMesh() {
        val obj = selected ?: error("Select a Terrain object first.")
        require(obj.type == GameObjectType.TERRAIN) { "Only Terrain objects can initialize a height-field mesh." }
        val settings = obj.terrain ?: error("The selected object has no Terrain component.")
        val mesh = TerrainAuthoring3D.createHeightField(settings.width, settings.depth, settings.resolution)
        onSceneChange(scene.copy(objects = scene.objects.map { if (it.id == obj.id) it.copy(editableMesh = mesh) else it }))
        result = "Generated editable terrain heightfield for ${obj.name}: ${mesh.vertices.size} vertices • ${mesh.triangleCount} triangles."
        onStatus(result)
    }

    fun applyBrush() {
        val obj = selected ?: error("Select a terrain GameObject first.")
        val mesh = obj.editableMesh ?: error("The selected object has no editable mesh. Create a Terrain object and generate its editable geometry first.")
        val x = brushX.toFloatOrNull()?.takeIf { it.isFinite() } ?: error("Brush X must be a finite number.")
        val z = brushZ.toFloatOrNull()?.takeIf { it.isFinite() } ?: error("Brush Z must be a finite number.")
        val radius = brushRadius.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: error("Brush radius must be positive.")
        val strength = brushStrength.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f } ?: error("Brush strength must be non-negative.")
        val height = flattenHeight.toFloatOrNull()?.takeIf { it.isFinite() } ?: error("Flatten height must be finite.")
        val edited = TerrainAuthoring3D.sculpt(mesh, Float3(x, 0f, z), radius, strength, brushMode, height)
        onSceneChange(scene.copy(objects = scene.objects.map { if (it.id == obj.id) it.copy(editableMesh = edited) else it }))
        result = "Applied ${brushMode.name.lowercase()} brush to '${obj.name}' • ${edited.vertices.size} vertices • topology preserved."
        onStatus(result)
    }

    fun createRoad() {
        val localPoints = roadPath.split(';').map { token ->
            val pair = token.trim().split(',')
            require(pair.size == 2) { "Every road point must use an x,z pair." }
            val x = pair[0].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: error("Road X must be finite.")
            val z = pair[1].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: error("Road Z must be finite.")
            Float3(x, 0f, z)
        }
        val terrain = selected?.takeIf { it.type == GameObjectType.TERRAIN && it.editableMesh != null }
        val points = if (terrain != null) {
            val mesh = terrain.editableMesh!!
            localPoints.map { point ->
                val ground = mesh.vertices.minByOrNull { vertex ->
                    val dx = vertex.x - point.x; val dz = vertex.z - point.z
                    dx * dx + dz * dz
                } ?: error("Terrain has no vertices to sample.")
                Float3(
                    terrain.transform.position.x + point.x * terrain.transform.scale.x,
                    terrain.transform.position.y + ground.y * terrain.transform.scale.y,
                    terrain.transform.position.z + point.z * terrain.transform.scale.z
                )
            }
        } else localPoints
        val width = roadWidth.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.5f..100f } ?: error("Road width must be between 0.5 and 100.")
        val mesh = TerrainAuthoring3D.buildRoad(points, width)
        val color = Float3(0.18f, 0.19f, 0.20f)
        val road = GameObject(
            name = roadName.trim().ifBlank { "Road" },
            type = GameObjectType.PLANE,
            mesh = MeshComponent(GameObjectType.PLANE, color),
            meshRenderer = MeshRendererComponent(),
            meshFilter = MeshFilterComponent(GameObjectType.PLANE),
            editableMesh = mesh,
            material = MaterialComponent(color = color, metallic = 0.05f, roughness = 0.92f)
        )
        val graph = GameObjectScene(scene)
        graph.add(road)
        onSceneChange(graph.document())
        onSelectObject(road.id)
        result = "Created ${road.name}: ${points.size} spline points • ${mesh.triangleCount} triangles • ${width} world units wide."
        onStatus(result)
    }

    fun applyMaterial() {
        val obj = selected ?: error("Select a mesh GameObject before applying a material.")
        require(obj.mesh != null) { "The selected GameObject has no mesh renderer source." }
        val hex = materialColor.trim().removePrefix("#")
        require(hex.matches(Regex("[0-9a-fA-F]{6}"))) { "Base color must use #RRGGBB." }
        val color = Float3(hex.substring(0,2).toInt(16) / 255f, hex.substring(2,4).toInt(16) / 255f, hex.substring(4,6).toInt(16) / 255f)
        val metal = metallic.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f } ?: error("Metallic must be in 0..1.")
        val rough = roughness.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f } ?: error("Roughness must be in 0..1.")
        val material = MaterialComponent(color = color, metallic = metal, roughness = rough)
        val file = ProjectAssetPipeline.createMaterial(projectDirectory, obj.name + "-Surface", material)
        onSceneChange(scene.copy(objects = scene.objects.map { if (it.id == obj.id) it.copy(material = material) else it }))
        result = "Saved and applied ${file.relativeTo(projectDirectory).invariantSeparatorsPath}. Metallic controls reflective response; roughness controls reflection spread."
        onStatus(result)
    }

    fun recolorTexture() {
        val source = selectedTexture ?: error("Import or select an image texture first.")
        val hex = textureTint.trim().removePrefix("#")
        require(hex.matches(Regex("[0-9a-fA-F]{6}"))) { "Tint must use #RRGGBB." }
        val tint = intArrayOf(hex.substring(0,2).toInt(16), hex.substring(2,4).toInt(16), hex.substring(4,6).toInt(16))
        val brightness = textureBrightness.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..2f } ?: error("Brightness must be between 0 and 2.")
        val original = ImageIO.read(source) ?: error("No installed image decoder can read this texture.")
        val edited = BufferedImage(original.width, original.height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until original.height) for (x in 0 until original.width) {
            val pixel = original.getRGB(x, y)
            val alpha = (pixel ushr 24) and 0xff
            val channels = intArrayOf((pixel ushr 16) and 0xff, (pixel ushr 8) and 0xff, pixel and 0xff)
            val r = (channels[0] * tint[0] / 255f * brightness).toInt().coerceIn(0,255)
            val g = (channels[1] * tint[1] / 255f * brightness).toInt().coerceIn(0,255)
            val b = (channels[2] * tint[2] / 255f * brightness).toInt().coerceIn(0,255)
            edited.setRGB(x, y, (alpha shl 24) or (r shl 16) or (g shl 8) or b)
        }
        val outputDir = File(ProjectAssetPipeline.root(projectDirectory), "textures/edited").apply { mkdirs() }
        var output = File(outputDir, source.nameWithoutExtension + "-edited.png")
        var suffix = 2
        while (output.exists()) output = File(outputDir, source.nameWithoutExtension + "-edited-${suffix++}.png")
        check(ImageIO.write(edited, "png", output)) { "PNG encoder is unavailable." }
        refreshAudio()
        selectedTexture = output
        result = "Recolored texture exported to ${output.relativeTo(projectDirectory).invariantSeparatorsPath}. Source image and per-pixel alpha were preserved."
        onStatus(result)
    }

    fun applyGltfSurface() {
        val file = selectedGltf ?: error("Import or select a .gltf model first.")
        val index = gltfMaterialIndex.toIntOrNull()?.takeIf { it >= 0 } ?: error("Material index must be zero or greater.")
        val opacity = gltfOpacity.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f } ?: error("Opacity must be between 0 and 1.")
        val metal = gltfMetallic.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f } ?: error("Metallic must be between 0 and 1.")
        val rough = gltfRoughness.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f } ?: error("Roughness must be between 0 and 1.")
        val hex = gltfColor.trim().removePrefix("#")
        require(hex.matches(Regex("[0-9a-fA-F]{6}"))) { "glTF base color must use #RRGGBB." }
        val color = Float3(hex.substring(0,2).toInt(16) / 255f, hex.substring(2,4).toInt(16) / 255f, hex.substring(4,6).toInt(16) / 255f)
        val updated = ProjectAssetPipeline.updateGltfMaterialSurface(projectDirectory, file, index, color, opacity, metal, rough)
        result = "Updated glTF material #$index in ${updated.relativeTo(projectDirectory).invariantSeparatorsPath}: base color, opacity/alphaMode, metallic and roughness. Reload the model to refresh its GPU material."
        onStatus(result)
    }

    fun editAudio() {
        val source = selectedAudio ?: error("Import or select a WAV file first.")
        val start = trimStart.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f } ?: error("Trim start must be non-negative.")
        val end = trimEnd.toFloatOrNull()?.takeIf { it.isFinite() && it > start } ?: error("Trim end must be greater than trim start.")
        val gain = audioGain.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..2f } ?: error("Gain must be between 0 and 2.")
        val outputDir = File(ProjectAssetPipeline.root(projectDirectory), "audio/edited").apply { mkdirs() }
        var destination = File(outputDir, source.nameWithoutExtension + "-edited.wav")
        var suffix = 2
        while (destination.exists()) destination = File(outputDir, source.nameWithoutExtension + "-edited-${suffix++}.wav")
        AudioClipEditing.trimAndGain(source, destination, start, end, gain)
        refreshAudio()
        selectedAudio = destination
        result = "Exported edited PCM WAV: ${destination.relativeTo(projectDirectory).invariantSeparatorsPath} • trim ${start}s–${end}s • gain ${gain}x. Original source preserved."
        onStatus(result)
    }

    Dialog(onDismissRequest = onDismiss, title = "Terrain, Surface & Audio Workshop") {
        Surface {
            Column(Modifier.widthIn(min = 760.dp, max = 1100.dp).heightIn(min = 560.dp, max = 820.dp).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("TERRAIN • MATERIAL • AUDIO", style = MaterialTheme.typography.titleLarge)
                        Text("Directly edits scene geometry, material values and PCM audio files.", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                HorizontalDivider()
                Text("Terrain sculpting", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box {
                        OutlinedButton(onClick = { terrainMenuOpen = true }) { Text(selected?.name ?: "Select terrain object") }
                        DropdownMenu(expanded = terrainMenuOpen, onDismissRequest = { terrainMenuOpen = false }) {
                            scene.objects.filter { it.type == GameObjectType.TERRAIN || it.editableMesh != null }.forEach { obj ->
                                DropdownMenuItem(text = { Text(obj.name) }, onClick = { onSelectObject(obj.id); terrainMenuOpen = false })
                            }
                        }
                    }
                    Text("Editable meshes: ${scene.objects.count { it.editableMesh != null }}", style = MaterialTheme.typography.bodySmall)
                    Text("Selected vertices: ${selected?.editableMesh?.vertices?.size ?: 0}", style = MaterialTheme.typography.bodySmall)
                    if (selected != null && selected.type == GameObjectType.TERRAIN && selected.editableMesh == null) {
                        Button(onClick = { runCatching { initializeTerrainMesh() }.onFailure { result = it.message ?: "Terrain mesh generation failed." } }) { Text("Generate Editable Heightfield") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    TerrainBrushMode3D.entries.forEach { mode ->
                        if (brushMode == mode) Button(onClick = { brushMode = mode }) { Text(mode.name) }
                        else OutlinedButton(onClick = { brushMode = mode }) { Text(mode.name) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedTextField(brushX, { brushX = it }, label = { Text("Center X") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(brushZ, { brushZ = it }, label = { Text("Center Z") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(brushRadius, { brushRadius = it }, label = { Text("Radius") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(brushStrength, { brushStrength = it }, label = { Text("Strength") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(flattenHeight, { flattenHeight = it }, label = { Text("Target Y") }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(onClick = { runCatching { applyBrush() }.onFailure { result = it.message ?: "Terrain brush failed." } }) { Text("Apply Brush") }
                }
                HorizontalDivider()
                Text("Road drawing", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(roadName, { roadName = it }, label = { Text("Road name") }, modifier = Modifier.weight(0.8f), singleLine = true)
                    OutlinedTextField(roadWidth, { roadWidth = it }, label = { Text("Width") }, modifier = Modifier.weight(0.5f), singleLine = true)
                    OutlinedTextField(roadPath, { roadPath = it }, label = { Text("Path points: x,z; x,z; ...") }, modifier = Modifier.weight(2f), singleLine = true)
                    Button(onClick = { runCatching { createRoad() }.onFailure { result = it.message ?: "Road creation failed." } }) { Text("Create Road Mesh") }
                }
                HorizontalDivider()
                Text("Surface material", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(materialColor, { materialColor = it }, label = { Text("Base color #RRGGBB") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(metallic, { metallic = it }, label = { Text("Metallic / reflection (0–1)") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(roughness, { roughness = it }, label = { Text("Roughness (0–1)") }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(onClick = { runCatching { applyMaterial() }.onFailure { result = it.message ?: "Material update failed." } }) { Text("Save & Apply") }
                }
                Text("Primitive MaterialComponent still has no opacity channel. The imported glTF editor below writes baseColor alpha and BLEND mode into .gltf source material data.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Text("Texture editing • pixel-level tint and brightness; source preserved", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    var textureMenuOpen by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { textureMenuOpen = true }) { Text(selectedTexture?.name ?: "Select image texture") }
                        DropdownMenu(expanded = textureMenuOpen, onDismissRequest = { textureMenuOpen = false }) {
                            textureFiles.forEach { file -> DropdownMenuItem(text = { Text(file.relativeTo(projectDirectory).invariantSeparatorsPath) }, onClick = { selectedTexture = file; textureMenuOpen = false }) }
                        }
                    }
                    OutlinedTextField(textureTint, { textureTint = it }, label = { Text("Tint #RRGGBB") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(textureBrightness, { textureBrightness = it }, label = { Text("Brightness (0–2)") }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(enabled = selectedTexture != null, onClick = { runCatching { recolorTexture() }.onFailure { result = it.message ?: "Texture edit failed." } }) { Text("Recolor & Export PNG") }
                }
                HorizontalDivider()
                Text("Imported glTF material editor • source JSON factors consumed by the PBR renderer", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    var gltfMenuOpen by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { gltfMenuOpen = true }) { Text(selectedGltf?.name ?: "Select .gltf model") }
                        DropdownMenu(expanded = gltfMenuOpen, onDismissRequest = { gltfMenuOpen = false }) {
                            gltfFiles.forEach { file -> DropdownMenuItem(text = { Text(file.relativeTo(projectDirectory).invariantSeparatorsPath) }, onClick = { selectedGltf = file; gltfMenuOpen = false }) }
                        }
                    }
                    OutlinedTextField(gltfMaterialIndex, { gltfMaterialIndex = it }, label = { Text("Material index") }, modifier = Modifier.width(120.dp), singleLine = true)
                    OutlinedTextField(gltfOpacity, { gltfOpacity = it }, label = { Text("Opacity (0–1)") }, modifier = Modifier.width(120.dp), singleLine = true)
                    OutlinedTextField(gltfColor, { gltfColor = it }, label = { Text("Base color") }, modifier = Modifier.width(130.dp), singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    OutlinedTextField(gltfMetallic, { gltfMetallic = it }, label = { Text("Metallic / reflection") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(gltfRoughness, { gltfRoughness = it }, label = { Text("Roughness") }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(enabled = selectedGltf != null, onClick = { runCatching { applyGltfSurface() }.onFailure { result = it.message ?: "glTF material edit failed." } }) { Text("Update glTF Material") }
                }
                Text("Opacity below 1 writes alphaMode=BLEND and baseColorFactor alpha. This editor currently edits .gltf JSON; binary .glb material editing is not enabled here.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("WAV clip editor", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box {
                        OutlinedButton(onClick = { audioMenuOpen = true }) { Text(selectedAudio?.name ?: "Select WAV clip") }
                        DropdownMenu(expanded = audioMenuOpen, onDismissRequest = { audioMenuOpen = false }) {
                            audioFiles.forEach { file -> DropdownMenuItem(text = { Text(file.relativeTo(projectDirectory).invariantSeparatorsPath) }, onClick = { selectedAudio = file; audioMenuOpen = false }) }
                        }
                    }
                    OutlinedButton(onClick = { refreshAudio() }) { Text("Refresh") }
                    Text("${audioFiles.size} WAV files", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(trimStart, { trimStart = it }, label = { Text("Start (seconds)") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(trimEnd, { trimEnd = it }, label = { Text("End (seconds)") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(audioGain, { audioGain = it }, label = { Text("Gain (0–2)") }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(enabled = selectedAudio != null, onClick = { runCatching { editAudio() }.onFailure { result = it.message ?: "Audio edit failed." } }) { Text("Trim + Apply Gain") }
                }
                Text(result, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
