package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI

private data class ApiReferenceEntry(
    val category: String,
    val name: String,
    val summary: String,
    val declaration: String,
    val sourcePath: String
)

@Composable
internal fun ApiReferencePanel(onStatus: (String) -> Unit) {
    val entries = listOf(
        ApiReferenceEntry("Gameplay", "EndlessRunnerEngine", "Main endless-runner simulation; exposes input, update, snapshot and reset operations.", "class EndlessRunnerEngine(val settings: EngineSettings = EngineSettings())\nfun moveLeft()\nfun moveRight()\nfun jump()\nfun slide()\nfun update(deltaSeconds: Float): EngineSnapshot\nfun snapshot(): EngineSnapshot\nfun reset()", "Engine3D.kt"),
        ApiReferenceEntry("Gameplay", "PlayerController", "Controls lane movement, jumping, sliding and per-frame player state.", "class PlayerController(...)\nfun moveLeft()\nfun moveRight()\nfun jump()\nfun slide(durationSeconds: Float = 0.65f)\nfun update(deltaSeconds: Float): PlayerSnapshot\nfun snapshot(): PlayerSnapshot\nfun reset()", "Engine3D.kt"),
        ApiReferenceEntry("Gameplay", "EngineSettings", "Configuration for the runner simulation; validate() returns configuration issues.", "data class EngineSettings(...)\nfun validate(): List<String>", "Engine3D.kt"),
        ApiReferenceEntry("Math", "Vec3", "3D vector value type with interpolation and vector arithmetic.", "data class Vec3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)\nfun lerp(target: Vec3, amount: Float): Vec3", "Engine3D.kt"),
        ApiReferenceEntry("Scene", "Scene3D", "In-memory scene graph for mesh assets and hierarchical scene nodes.", "class Scene3D\nfun registerAsset(asset: MeshAsset)\nfun addNode(node: SceneNode)\nfun addChild(parentId: String, child: SceneNode): Boolean\nfun removeNode(id: String): Boolean\nfun asset(id: String): MeshAsset?\nfun nodes(): List<SceneNode>\nfun findNode(id: String): SceneNode?\nfun visibleNodes(): List<Pair<SceneNode, MeshAsset>>\nfun clear()", "Scene3D.kt"),
        ApiReferenceEntry("Scene", "Transform3D", "Position, rotation and scale data used by scene nodes and animation keyframes.", "data class Transform3D(val position: Vec3 = Vec3(), val rotationDegrees: Vec3 = Vec3(), val scale: Vec3 = Vec3(1f, 1f, 1f))", "Scene3D.kt"),
        ApiReferenceEntry("Scene", "Material3D", "Material parameter model used by mesh assets.", "data class Material3D(val name: String, val baseColor: Vec3, val metallic: Float = 0f, val roughness: Float = 0.65f, val emissive: Vec3 = Vec3())", "Scene3D.kt"),
        ApiReferenceEntry("Animation", "AnimationClip", "Keyframed transform animation with a duration and optional looping.", "data class AnimationClip(val id: String, val durationSeconds: Float, val keyframes: List<AnimationKeyframe>, val loop: Boolean = true)\nfun sample(timeSeconds: Float): Transform3D", "Scene3D.kt"),
        ApiReferenceEntry("Animation", "Animator3D", "Evaluates an AnimationClip over time and can reset its playback state.", "class Animator3D(private val clip: AnimationClip)\nfun update(deltaSeconds: Float): Transform3D\nfun reset()", "Scene3D.kt"),
        ApiReferenceEntry("Particles", "ParticleEmitter3D", "CPU-side particle emitter with burst, update, snapshot and clear operations.", "class ParticleEmitter3D(...)\nfun burst(origin: Vec3, count: Int)\nfun update(deltaSeconds: Float): List<Particle3D>\nfun snapshot(): List<Particle3D>\nfun clear()", "Scene3D.kt"),
        ApiReferenceEntry("Assets", "GltfImporter", "Loads glTF 2.x JSON or GLB model data with an optional external-resource resolver.", "object GltfImporter\nfun load(bytes: ByteArray, resourceResolver: (String) -> ByteArray? = { null }): GltfModel", "GltfImporter.kt"),
        ApiReferenceEntry("Assets", "GltfModel", "Parsed glTF model data, including primitives, materials, nodes, skins and animations.", "data class GltfModel(val assetVersion: String, val primitives: List<GltfPrimitive>, val nodes: List<GltfNode>, val sceneRoots: List<Int>, val warnings: List<String>, val animations: List<GltfAnimation> = emptyList(), val skins: List<GltfSkin> = emptyList())", "GltfImporter.kt"),
        ApiReferenceEntry("Animation", "GltfSkinning", "Evaluates glTF node transforms and applies skin palettes to vertices on the CPU.", "object GltfSkinning\nfun skinOnCpu(vertices: List<GltfVertex>, palette: List<FloatArray>): List<GltfVertex>", "GltfSkinning.kt"),
        ApiReferenceEntry("Specification", "PromptParser", "Parses a natural-language game prompt into a GameSpec.", "object PromptParser\nfun parse(prompt: String): GameSpec", "PromptParser.kt"),
        ApiReferenceEntry("Specification", "GameSpec", "Structured game specification with validation and JSON serialization.", "data class GameSpec(...)\nfun validate(): List<String>\nfun toJson(): String", "GameSpec.kt"),
        ApiReferenceEntry("Objects", "GameObjectScene", "Mutable scene document model for creating, parenting, transforming, duplicating and removing game objects.", "class GameObjectScene(...)\nfun all(): List<GameObject>\nfun roots(): List<GameObject>\nfun find(id: String): GameObject?\nfun create(type: GameObjectType, name: String = defaultName(type), parentId: String? = null): GameObject\nfun addComponent(id: String, component: String)\nfun setTransform(id: String, transform: ObjectTransform)\nfun remove(id: String): Boolean\nfun subtree(id: String): List<GameObject>\nfun duplicate(id: String): GameObject", "GameObjectScene.kt"),
        ApiReferenceEntry("Objects", "CharacterController3D", "Basic character motion controller with movement, jump, update and snapshot operations.", "class CharacterController3D(private val settings: CharacterComponent)\nfun move(directionX: Float, directionZ: Float, durationSeconds: Float = 0.25f): Float3\nfun jump(): Boolean\nfun update(deltaSeconds: Float): CharacterMotionSnapshot\nfun snapshot(): CharacterMotionSnapshot\nfun reset()", "GameObjectScene.kt")
    )
    val categories = listOf("All") + entries.map { it.category }.distinct()
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    var selectedName by remember { mutableStateOf("EndlessRunnerEngine") }
    val filtered = entries.filter { entry ->
        (category == "All" || entry.category == category) &&
            (query.isBlank() || entry.name.contains(query, true) || entry.category.contains(query, true) || entry.summary.contains(query, true) || entry.declaration.contains(query, true))
    }
    val selected = filtered.firstOrNull { it.name == selectedName } ?: filtered.firstOrNull()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Browse verified declarations from the shared game-core module. Search or filter the catalog, inspect Kotlin declarations, copy them, or open their source file.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search API") }, placeholder = { Text("Class, method, scene, animation, GLTF…") })
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            categories.forEach { item -> FilterChip(selected = category == item, onClick = { category = item }, label = { Text(item) }) }
        }
        Text("${filtered.size} of ${entries.size} API entries", style = MaterialTheme.typography.labelLarge)
        if (filtered.isEmpty()) Text("No API entries match this search.")
        else {
            filtered.forEach { entry ->
                TextButton(onClick = { selectedName = entry.name }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (selected?.name == entry.name) "●  ${entry.name} — ${entry.category}" else "${entry.name} — ${entry.category}", modifier = Modifier.fillMaxWidth())
                }
            }
            selected?.let { entry ->
                Divider()
                Text(entry.name, style = MaterialTheme.typography.titleMedium)
                Text(entry.category, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(entry.summary, style = MaterialTheme.typography.bodyMedium)
                Text("Kotlin declaration", style = MaterialTheme.typography.labelLarge)
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                    Text(entry.declaration, modifier = Modifier.fillMaxWidth().padding(10.dp), style = MaterialTheme.typography.bodySmall)
                }
                val sourcePath = "game-core/src/main/kotlin/com/devimpact/gamestudio/core/${entry.sourcePath}"
                Text("Source: $sourcePath", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val url = "https://github.com/shelternewlife/3D/blob/main/$sourcePath"
                        runCatching {
                            if (!Desktop.isDesktopSupported()) error("Desktop browser integration is unavailable.")
                            Desktop.getDesktop().browse(URI(url))
                            onStatus("Opened API source: ${entry.name}")
                        }.onFailure { onStatus("Could not open API source: ${it.message}") }
                    }) { Text("Open source file") }
                    OutlinedButton(onClick = {
                        runCatching {
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(entry.declaration), null)
                            onStatus("Copied ${entry.name} Kotlin declaration to the system clipboard.")
                        }.onFailure { onStatus("Could not copy API declaration: ${it.message}") }
                    }) { Text("Copy declaration") }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { query = ""; category = "All"; selectedName = "EndlessRunnerEngine" }) { Text("Reset API Browser") }
            OutlinedButton(onClick = {
                runCatching {
                    if (!Desktop.isDesktopSupported()) error("Desktop browser integration is unavailable.")
                    Desktop.getDesktop().browse(URI("https://github.com/shelternewlife/3D/tree/main/game-core/src/main/kotlin"))
                    onStatus("Opened the game-core source tree.")
                }.onFailure { onStatus("Could not open source tree: ${it.message}") }
            }) { Text("Browse all source") }
        }
    }
}