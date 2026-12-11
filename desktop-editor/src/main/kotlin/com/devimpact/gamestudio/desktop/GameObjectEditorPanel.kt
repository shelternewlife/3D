package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
internal fun GameObjectEditorPanel(
    scene: GameObjectSceneDocument,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    canUndoScene: Boolean,
    canRedoScene: Boolean,
    onUndoScene: () -> Unit,
    onRedoScene: () -> Unit,
    onCharacterCommand: (String, String) -> Unit,
    onAudioCommand: (String, String) -> Unit,
    onClose: () -> Unit,
    embedded: Boolean = false
) {
    val graph = remember(scene) { GameObjectScene(scene) }
    var componentError by remember { mutableStateOf<String?>(null) }
    var componentNotice by remember { mutableStateOf<String?>(null) }
    var transformExpanded by remember { mutableStateOf(true) }
    var sceneClipboard by remember { mutableStateOf<List<GameObject>?>(null) }
    var replaceMenuExpanded by remember { mutableStateOf(false) }
    var createMenuExpanded by remember { mutableStateOf(false) }
    var expandedIds by remember(scene) { mutableStateOf(scene.objects.map { it.id }.toSet()) }
    val selected = selectedId?.let(graph::find)
    val hierarchyRows = remember(scene, expandedIds) {
        buildList {
            fun appendChildren(parentId: String?, depth: Int) {
                val children = if (parentId == null) graph.roots() else graph.children(parentId)
                children.forEach { item ->
                    add(item to depth)
                    if (item.id in expandedIds) appendChildren(item.id, depth + 1)
                }
            }
            appendChildren(null, 0)
        }
    }
    fun mutate(action: (GameObjectScene) -> Unit) {
        val next = GameObjectScene(scene)
        action(next)
        onSceneChange(next.document())
    }
    val inspectorContent: @Composable () -> Unit = {
        Surface {
            Row(Modifier.fillMaxWidth().heightIn(min = 480.dp, max = 760.dp).widthIn(min = 760.dp).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(0.42f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("SCENE HIERARCHY", style = MaterialTheme.typography.titleMedium)
                            Text("${scene.objects.size} GameObject(s) • ${graph.roots().size} root(s)", style = MaterialTheme.typography.bodySmall)
                        }
                        Box {
                            Button(onClick = { createMenuExpanded = true }) { Text("Add GameObject") }
                            DropdownMenu(expanded = createMenuExpanded, onDismissRequest = { createMenuExpanded = false }) {
                                GameObjectType.values().forEach { type ->
                                    DropdownMenuItem(
                                        text = { Text(type.name.replace('_', ' ') + if (selected != null) " (child)" else " (root)") },
                                        onClick = {
                                            var createdId: String? = null
                                            runCatching {
                                                mutate { target ->
                                                    createdId = if (type == GameObjectType.EMPTY_PARENT && selected != null) {
                                                        target.createEmptyParentFor(selected.id).id
                                                    } else {
                                                        target.create(type, parentId = selected?.id).id
                                                    }
                                                }
                                                createdId?.let {
                                                    expandedIds = expandedIds + (selected?.id ?: "") + it
                                                    onSelect(it)
                                                }
                                                componentError = null
                                            }.onFailure { componentError = it.message }
                                            createMenuExpanded = false
                                        }
                                    )
                                    if (selected != null) {
                                        DropdownMenuItem(
                                            text = { Text("Root " + type.name.replace('_', ' ')) },
                                            onClick = {
                                                var createdId: String? = null
                                                runCatching {
                                                    mutate { target -> createdId = target.create(type).id }
                                                    createdId?.let { onSelect(it) }
                                                }.onFailure { componentError = it.message }
                                                createMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(hierarchyRows, key = { it.first.id }) { (item, depth) ->
                            val hasChildren = graph.children(item.id).isNotEmpty()
                            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                if (hasChildren) {
                                    TextButton(
                                        onClick = {
                                            expandedIds = if (item.id in expandedIds) expandedIds - item.id else expandedIds + item.id
                                        },
                                        modifier = Modifier.width(34.dp)
                                    ) { Text(if (item.id in expandedIds) "▾" else "▸") }
                                } else {
                                    Spacer(Modifier.width(34.dp))
                                }
                                TextButton(
                                    onClick = { onSelect(item.id) },
                                    modifier = Modifier.weight(1f).padding(start = (depth * 12).dp)
                                ) {
                                    Text(
                                        (if (selectedId == item.id) "● " else "") + item.name +
                                            if (!item.active) " (inactive)" else "",
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        OutlinedButton(enabled = selected != null, onClick = {
                            val target = selected ?: return@OutlinedButton
                            sceneClipboard = graph.subtree(target.id)
                            mutate { it.remove(target.id) }
                            onSelect("")
                        }) { Text("Cut") }
                        OutlinedButton(enabled = selected != null, onClick = { sceneClipboard = selected?.let { graph.subtree(it.id) } }) { Text("Copy") }
                        OutlinedButton(enabled = sceneClipboard != null, onClick = {
                            val source = sceneClipboard ?: return@OutlinedButton
                            val newIds = source.associate { it.id to java.util.UUID.randomUUID().toString() }
                            val rootId = source.first().id
                            val externalParent = source.first().parentId?.takeIf { graph.find(it) != null }
                            val pastedObjects = source.map { item ->
                                item.copy(
                                    id = newIds.getValue(item.id),
                                    name = if (item.id == rootId) item.name + " Copy" else item.name,
                                    parentId = if (item.id == rootId) externalParent else item.parentId?.let { newIds[it] }
                                )
                            }
                            mutate { target -> pastedObjects.forEach(target::add) }
                            onSelect(newIds.getValue(rootId))
                        }) { Text("Paste") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        OutlinedButton(enabled = selected != null, onClick = {
                            val target = selected ?: return@OutlinedButton
                            mutate { it.duplicate(target.id).also { copy -> onSelect(copy.id) } }
                        }) { Text("Duplicate") }
                        OutlinedButton(enabled = selected != null, onClick = {
                            selected?.let { target -> mutate { it.remove(target.id) } }
                            onSelect("")
                        }) { Text("Delete") }
                        Box {
                            OutlinedButton(enabled = selected != null, onClick = { replaceMenuExpanded = true }) { Text("Replace") }
                            DropdownMenu(expanded = replaceMenuExpanded, onDismissRequest = { replaceMenuExpanded = false }) {
                                GameObjectType.values().forEach { type ->
                                    DropdownMenuItem(text = { Text(type.name.replace('_', ' ')) }, onClick = {
                                        selected?.let { target ->
                                            runCatching {
                                                mutate { it.replace(target.id, type) }
                                                onSelect(target.id)
                                                componentError = null
                                            }.onFailure { componentError = it.message }
                                        }
                                        replaceMenuExpanded = false
                                    })
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        OutlinedButton(enabled = canUndoScene, onClick = onUndoScene) { Text("Undo") }
                        OutlinedButton(enabled = canRedoScene, onClick = onRedoScene) { Text("Redo") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(enabled = selected != null, onClick = { mutate { it.setParent(selected!!.id, null) } }) { Text("Unparent") }
                        OutlinedButton(enabled = selected?.parentId != null, onClick = { selected?.parentId?.let(onSelect) }) { Text("Select Parent") }
                    }
                }
                Divider(Modifier.fillMaxHeight().width(1.dp))
                Column(Modifier.weight(0.58f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("INSPECTOR", style = MaterialTheme.typography.titleMedium)
                    if (selected == null) {
                        Text("Select a GameObject to inspect and edit its components.")
                    } else {
                        // Split component editors into separate composable methods to keep JVM methods below the 64 KB bytecode limit.
                        @Composable fun MeshRendererSection() {
                        selected.meshRenderer?.let { renderer ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Mesh Renderer", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        if (renderer.enabled) "Enabled • mesh is drawn in the 3D viewport" else "Disabled • mesh is hidden in the 3D viewport",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (renderer.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = renderer.enabled,
                                        onCheckedChange = { enabled ->
                                            runCatching { mutate { it.setMeshRendererEnabled(selected.id, enabled) } }
                                                .onSuccess {
                                                    componentError = null
                                                    componentNotice = if (enabled) "Mesh Renderer enabled: the mesh is visible in the 3D viewport." else "Mesh Renderer disabled: the mesh is hidden in the 3D viewport."
                                                }
                                                .onFailure { componentError = it.message }
                                        }
                                    )
                                    TextButton(onClick = {
                                        runCatching { mutate { it.removeComponent(selected.id, "MESH_RENDERER") } }
                                            .onSuccess { componentError = null; componentNotice = "Mesh Renderer removed. This object's mesh is no longer rendered." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Remove") }
                                }
                            }
                        }
                        }

                        @Composable fun MeshFilterSection() {
                        selected.meshFilter?.let { filter ->
                            var meshFilterMenuExpanded by remember(selected.id, filter.primitive) { mutableStateOf(false) }
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Mesh Filter", style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            if (filter.visible) "Geometry: ${filter.primitive.name} • supplied to Mesh Renderer" else "Geometry hidden • Mesh Renderer receives no visible surface",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (filter.visible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = filter.visible,
                                            onCheckedChange = { visible ->
                                                runCatching { mutate { it.setMeshFilterVisible(selected.id, visible) } }
                                                    .onSuccess {
                                                        componentError = null
                                                        componentNotice = if (visible) "Mesh Filter enabled: its geometry is supplied to the renderer." else "Mesh Filter hidden: its geometry is no longer drawn."
                                                    }
                                                    .onFailure { componentError = it.message }
                                            }
                                        )
                                        TextButton(onClick = {
                                            runCatching { mutate { it.removeComponent(selected.id, "MESH_FILTER") } }
                                                .onSuccess { componentError = null; componentNotice = "Mesh Filter removed. The renderer falls back to the source mesh primitive." }
                                                .onFailure { componentError = it.message }
                                        }) { Text("Remove") }
                                    }
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Text("Mesh geometry", style = MaterialTheme.typography.labelMedium)
                                    Box {
                                        TextButton(onClick = { meshFilterMenuExpanded = true }) {
                                            Text(filter.primitive.name.replace('_', ' ') + "  ▾")
                                        }
                                        DropdownMenu(
                                            expanded = meshFilterMenuExpanded,
                                            onDismissRequest = { meshFilterMenuExpanded = false }
                                        ) {
                                            listOf(
                                                GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE,
                                                GameObjectType.CYLINDER, GameObjectType.CAPSULE
                                            ).forEach { primitive ->
                                                DropdownMenuItem(
                                                    text = { Text(primitive.name.replace('_', ' ')) },
                                                    onClick = {
                                                        runCatching { mutate { it.setMeshFilterPrimitive(selected.id, primitive) } }
                                                            .onSuccess {
                                                                componentError = null
                                                                componentNotice = "Mesh Filter geometry changed to ${primitive.name}. The 3D viewport has been updated."
                                                            }
                                                            .onFailure { componentError = it.message }
                                                        meshFilterMenuExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    "Mesh Filter selects the actual primitive geometry passed to Mesh Renderer. Visibility controls whether that geometry is drawn. Terrain and Character use their dedicated generated geometry.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        }

                        @Composable fun MaterialSection() {
                        selected.material?.let { material ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Material", style = MaterialTheme.typography.bodyLarge)
                                        Text("Live surface properties • applied to the selected mesh", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                    TextButton(onClick = {
                                        runCatching { mutate { it.removeComponent(selected.id, "MATERIAL") } }
                                            .onSuccess { componentError = null; componentNotice = "Material removed. The viewport now uses the source mesh color and default surface response." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Remove") }
                                }
                                VectorEditor("Base color (RGB 0–1)", material.color.x, material.color.y, material.color.z) { x, y, z ->
                                    if (listOf(x, y, z).all { it in 0f..1f }) {
                                        runCatching { mutate { it.setMaterial(selected.id, material.copy(color = Float3(x, y, z))) } }
                                            .onFailure { componentError = it.message }
                                    }
                                }
                                var metallic by remember(selected.id, material.metallic) { mutableStateOf(material.metallic.toString()) }
                                OutlinedTextField(
                                    metallic,
                                    { value -> metallic = value; value.toFloatOrNull()?.takeIf { it in 0f..1f }?.let { v ->
                                        runCatching { mutate { it.setMaterial(selected.id, material.copy(metallic = v)) } }.onFailure { componentError = it.message }
                                    } },
                                    label = { Text("Metallic (0 = dielectric, 1 = metal)") },
                                    supportingText = { Text("Controls the strength of the specular metallic response.") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                var roughness by remember(selected.id, material.roughness) { mutableStateOf(material.roughness.toString()) }
                                OutlinedTextField(
                                    roughness,
                                    { value -> roughness = value; value.toFloatOrNull()?.takeIf { it in 0f..1f }?.let { v ->
                                        runCatching { mutate { it.setMaterial(selected.id, material.copy(roughness = v)) } }.onFailure { componentError = it.message }
                                    } },
                                    label = { Text("Roughness (0 = smooth, 1 = rough)") },
                                    supportingText = { Text("Controls highlight sharpness in the current renderer.") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                VectorEditor("Emission color (RGB 0–1)", material.emissive.x, material.emissive.y, material.emissive.z) { x, y, z ->
                                    if (listOf(x, y, z).all { it in 0f..1f }) {
                                        runCatching { mutate { it.setMaterial(selected.id, material.copy(emissive = Float3(x, y, z))) } }
                                            .onFailure { componentError = it.message }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = {
                                        runCatching { mutate { it.resetMaterial(selected.id) } }
                                            .onSuccess { componentError = null; componentNotice = "Material restored to source mesh color with default metallic, roughness and emission." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Reset Material") }
                                }
                                Text("Changes are stored in the scene document and consumed by the 3D viewport renderer. Emission adds self-lit color; metallic and roughness tune the current OpenGL material response.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        }

                        @Composable fun CameraSection() {
                        selected.camera?.let { camera ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Camera Component • Scene View Camera", style = MaterialTheme.typography.titleSmall)
                                Text(if (camera.primary) "ACTIVE PRIMARY CAMERA • drives the scene viewport projection" else "Secondary camera • select it as primary to drive the scene viewport", style = MaterialTheme.typography.bodySmall)
                                var fov by remember(selected.id, camera.fieldOfViewDegrees) { mutableStateOf(camera.fieldOfViewDegrees.toString()) }
                                OutlinedTextField(fov, { value ->
                                    fov = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it in 25f..110f }?.let { v ->
                                        runCatching { mutate { it.setCamera(selected.id, camera.copy(fieldOfViewDegrees = v)) } }.onFailure { componentError = it.message }
                                    }
                                }, label = { Text("Field of View (25°–110°)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                var near by remember(selected.id, camera.nearPlane) { mutableStateOf(camera.nearPlane.toString()) }
                                OutlinedTextField(near, { value ->
                                    near = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f && it < camera.farPlane }?.let { v ->
                                        runCatching { mutate { it.setCamera(selected.id, camera.copy(nearPlane = v)) } }.onFailure { componentError = it.message }
                                    }
                                }, label = { Text("Near Clipping Plane") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                var far by remember(selected.id, camera.farPlane) { mutableStateOf(camera.farPlane.toString()) }
                                OutlinedTextField(far, { value ->
                                    far = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it > camera.nearPlane }?.let { v ->
                                        runCatching { mutate { it.setCamera(selected.id, camera.copy(farPlane = v)) } }.onFailure { componentError = it.message }
                                    }
                                }, label = { Text("Far Clipping Plane") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        runCatching { mutate { it.setPrimaryCamera(selected.id) } }
                                            .onSuccess { componentError = null; componentNotice = "${selected.name} is now the primary scene camera. Its FOV and clipping planes control the viewport." }
                                            .onFailure { componentError = it.message }
                                    }, enabled = selected.active && !camera.primary) { Text(if (camera.primary) "Primary Camera" else "Set Active Camera") }
                                    OutlinedButton(onClick = {
                                        runCatching { mutate { it.setCamera(selected.id, CameraComponent()) } }
                                            .onSuccess { componentError = null; componentNotice = "Camera optics reset to 60° FOV and 0.1–1000 clipping range." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Reset Camera") }
                                }
                                Text("The primary camera controls the scene viewport perspective. FOV changes the visible angle; near/far planes clip geometry outside the camera depth range. Rotate and move this GameObject with Transform to aim the camera.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        }

                        @Composable fun LightSection() {
                        selected.light?.let { light ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Light Component • Real-time Scene Lighting", style = MaterialTheme.typography.titleSmall)
                                        Text(if (light.enabled && selected.active) "ON • contributes to rendered scene surfaces" else "OFF • excluded from scene lighting", style = MaterialTheme.typography.bodySmall)
                                    }
                                    TextButton(onClick = {
                                        runCatching { mutate { it.removeComponent(selected.id, "LIGHT") } }
                                            .onSuccess { componentError = null; componentNotice = "Light Component removed." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Remove") }
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(light.enabled, { value ->
                                        runCatching { mutate { it.setLightEnabled(selected.id, value) } }
                                            .onSuccess { componentError = null; componentNotice = if (value) "Light enabled in the scene renderer." else "Light disabled; its contribution is removed from scene lighting." }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Enable Light")
                                }
                                Text("Light Type", style = MaterialTheme.typography.bodyMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    listOf("DIRECTIONAL", "POINT", "SPOT").forEach { kind ->
                                        if (light.kind == kind) Button(onClick = {}, enabled = false) { Text(kind) }
                                        else OutlinedButton(onClick = {
                                            runCatching { mutate { it.setLight(selected.id, light.copy(kind = kind)) } }
                                                .onSuccess { componentError = null; componentNotice = "$kind light selected. Its position and rotation now control its lighting." }
                                                .onFailure { componentError = it.message }
                                        }) { Text(kind) }
                                    }
                                }
                                VectorEditor("Light Color (RGB 0–1)", light.color.x, light.color.y, light.color.z) { r, g, b ->
                                    if (listOf(r, g, b).all { it.isFinite() && it in 0f..1f }) {
                                        runCatching { mutate { it.setLight(selected.id, light.copy(color = Float3(r, g, b))) } }
                                            .onFailure { componentError = it.message }
                                    }
                                }
                                var intensity by remember(selected.id, light.intensity) { mutableStateOf(light.intensity.toString()) }
                                OutlinedTextField(intensity, { value ->
                                    intensity = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..16f }?.let { v ->
                                        runCatching { mutate { it.setLight(selected.id, light.copy(intensity = v)) } }.onFailure { componentError = it.message }
                                    }
                                }, label = { Text("Intensity (0–16)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                var range by remember(selected.id, light.range) { mutableStateOf(light.range.toString()) }
                                OutlinedTextField(range, { value ->
                                    range = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.1f..1000f }?.let { v ->
                                        runCatching { mutate { it.setLight(selected.id, light.copy(range = v)) } }.onFailure { componentError = it.message }
                                    }
                                }, label = { Text("Range (0.1–1000 units)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                if (light.kind == "SPOT") {
                                    var angle by remember(selected.id, light.spotAngleDegrees) { mutableStateOf(light.spotAngleDegrees.toString()) }
                                    OutlinedTextField(angle, { value ->
                                        angle = value
                                        value.toFloatOrNull()?.takeIf { it.isFinite() && it in 1f..90f }?.let { v ->
                                            runCatching { mutate { it.setLight(selected.id, light.copy(spotAngleDegrees = v)) } }.onFailure { componentError = it.message }
                                        }
                                    }, label = { Text("Spot Cone Angle (1°–90°)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = {
                                        runCatching { mutate { it.setLight(selected.id, LightComponent()) } }
                                            .onSuccess { componentError = null; componentNotice = "Light reset to a warm directional light with default intensity and range." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Reset Light") }
                                }
                                Text(
                                    when (light.kind) {
                                        "DIRECTIONAL" -> "Directional light illuminates the scene from its Transform rotation; position does not affect its direction."
                                        "POINT" -> "Point light emits in all directions from its Transform position. Range controls attenuation; rotate it to no effect."
                                        else -> "Spot light emits a cone from its Transform position along its forward (-Z) direction. Rotation aims the cone; angle and range control its spread and falloff."
                                    },
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text("The renderer uses the available OpenGL hardware light slots. Additional lights beyond the device limit cannot contribute until a slot becomes available.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        }

                        @Composable fun ColliderSection() {
                        selected.collider?.let { collider ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Collider", style = MaterialTheme.typography.bodyLarge)
                                        Text(if (collider.enabled) "Active • participates in scene collision solving" else "Disabled • ignored by physics", style = MaterialTheme.typography.bodySmall, color = if (collider.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    TextButton(onClick = {
                                        runCatching { mutate { it.removeComponent(selected.id, "COLLIDER") } }
                                            .onSuccess { componentError = null; componentNotice = "Collider removed. Rigidbody was also removed because it requires a Collider." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Remove") }
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(collider.enabled, { value ->
                                        runCatching { mutate { it.setColliderEnabled(selected.id, value) } }
                                            .onSuccess { componentError = null; componentNotice = if (value) "Collider enabled: it now participates in physics." else "Collider disabled: collision response is suspended." }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Enable collision")
                                }
                                var shapeMenu by remember(selected.id, collider.shape) { mutableStateOf(false) }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Text("Collision shape", style = MaterialTheme.typography.labelMedium)
                                    Box {
                                        TextButton(onClick = { shapeMenu = true }) { Text(collider.shape.name + "  ▾") }
                                        DropdownMenu(expanded = shapeMenu, onDismissRequest = { shapeMenu = false }) {
                                            ColliderShape.values().forEach { shape ->
                                                DropdownMenuItem(text = { Text(shape.name) }, onClick = {
                                                    runCatching { mutate { it.setCollider(selected.id, collider.copy(shape = shape)) } }
                                                        .onSuccess { componentError = null; componentNotice = "Collider shape changed to $shape." }
                                                        .onFailure { componentError = it.message }
                                                    shapeMenu = false
                                                })
                                            }
                                        }
                                    }
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(collider.isTrigger, { value ->
                                        runCatching { mutate { it.setCollider(selected.id, collider.copy(isTrigger = value)) } }
                                            .onSuccess { componentError = null; componentNotice = if (value) "Trigger enabled: overlaps do not push rigid bodies." else "Trigger disabled: solid collision response is enabled." }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Is Trigger")
                                }
                                var radius by remember(selected.id, collider.radius) { mutableStateOf(collider.radius.toString()) }
                                OutlinedTextField(radius, { value -> radius = value; value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.01f..1000f }?.let { v -> runCatching { mutate { it.setCollider(selected.id, collider.copy(radius = v)) } }.onFailure { componentError = it.message } } }, label = { Text("Radius (Sphere / Capsule)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                var height by remember(selected.id, collider.height) { mutableStateOf(collider.height.toString()) }
                                OutlinedTextField(height, { value -> height = value; value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.01f..1000f }?.let { v -> runCatching { mutate { it.setCollider(selected.id, collider.copy(height = v)) } }.onFailure { componentError = it.message } } }, label = { Text("Height (Capsule / floor contact)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(collider.showGizmo, { value -> runCatching { mutate { it.setCollider(selected.id, collider.copy(showGizmo = value)) } }.onFailure { componentError = it.message } })
                                    Text("Show collider gizmo in 3D viewport")
                                }
                                Text("BOX uses scaled axis-aligned bounds; SPHERE uses radius; CAPSULE uses radius and height. Trigger overlaps do not physically push bodies. Rotated collider SAT and trigger event callbacks are not implemented yet.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        }

                        @Composable fun RigidBodySection() {
                        selected.rigidBody?.let { body ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("RigidBody • Dynamic Physics", style = MaterialTheme.typography.bodyLarge)
                                        Text(if (body.isKinematic) "Kinematic • moved by transforms, not forces" else "Dynamic • gravity, impulses and collider response enabled", style = MaterialTheme.typography.bodySmall)
                                    }
                                    TextButton(onClick = {
                                        runCatching { mutate { it.removeComponent(selected.id, "RIGIDBODY") } }
                                            .onSuccess { componentError = null; componentNotice = "RigidBody removed; Collider remains attached." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Remove") }
                                }
                                var mass by remember(selected.id, body.mass) { mutableStateOf(body.mass.toString()) }
                                OutlinedTextField(mass, { value ->
                                    mass = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.001f..100000f }?.let { v ->
                                        runCatching { mutate { it.setRigidBody(selected.id, body.copy(mass = v)) } }.onFailure { componentError = it.message }
                                    }
                                }, label = { Text("Mass (kg)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(body.useGravity, { value ->
                                        runCatching { mutate { it.setRigidBody(selected.id, body.copy(useGravity = value)) } }.onFailure { componentError = it.message }
                                    })
                                    Text("Use scene gravity")
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(body.isKinematic, { value ->
                                        runCatching { mutate { it.setRigidBody(selected.id, body.copy(isKinematic = value)) } }
                                            .onSuccess { componentError = null; componentNotice = if (value) "Kinematic mode enabled: forces and gravity are ignored." else "Dynamic mode enabled: forces and gravity affect this body." }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Is Kinematic")
                                }
                                var damping by remember(selected.id, body.linearDamping) { mutableStateOf(body.linearDamping.toString()) }
                                OutlinedTextField(damping, { value ->
                                    damping = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..100f }?.let { v ->
                                        runCatching { mutate { it.setRigidBody(selected.id, body.copy(linearDamping = v)) } }.onFailure { componentError = it.message }
                                    }
                                }, label = { Text("Linear damping (0–100)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                var bounce by remember(selected.id, body.restitution) { mutableStateOf(body.restitution.toString()) }
                                OutlinedTextField(bounce, { value ->
                                    bounce = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f }?.let { v ->
                                        runCatching { mutate { it.setRigidBody(selected.id, body.copy(restitution = v)) } }.onFailure { componentError = it.message }
                                    }
                                }, label = { Text("Restitution (0–1)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Text("Configured launch velocity (m/s): X ${body.linearVelocity.x} • Y ${body.linearVelocity.y} • Z ${body.linearVelocity.z}", style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = {
                                        runCatching { mutate { it.applyRigidBodyImpulse(selected.id, Float3(0f, 5f, 0f)) } }
                                            .onSuccess { componentError = null; componentNotice = "Upward impulse applied. The resulting velocity depends on Rigidbody mass." }
                                            .onFailure { componentError = it.message }
                                    }, enabled = !body.isKinematic) { Text("Impulse Up") }
                                    OutlinedButton(onClick = {
                                        runCatching { mutate { it.applyRigidBodyImpulse(selected.id, Float3(5f, 0f, 0f)) } }
                                            .onSuccess { componentError = null; componentNotice = "Horizontal impulse applied using impulse ÷ mass." }
                                            .onFailure { componentError = it.message }
                                    }, enabled = !body.isKinematic) { Text("Impulse +X") }
                                    OutlinedButton(onClick = {
                                        runCatching { mutate { it.resetRigidBodyVelocity(selected.id) } }
                                            .onSuccess { componentError = null; componentNotice = "Configured launch velocity reset to zero." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Reset Velocity") }
                                }
                                Text("Impulse changes velocity by Δv = impulse / mass. Dynamic bodies are integrated by the scene's fixed-step physics runtime and collide through their enabled Collider. Kinematic bodies ignore gravity and impulses.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        }

                        @Composable fun AudioSourceSection() {
                        selected.audioSource?.let { audio ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Audio Source • WAV Playback", style = MaterialTheme.typography.titleSmall)
                                        Text(if (audio.enabled) "Enabled • audio output is available to this source" else "Disabled • this source will not play", style = MaterialTheme.typography.bodySmall)
                                    }
                                    TextButton(onClick = {
                                        runCatching { mutate { it.removeComponent(selected.id, "AUDIO_SOURCE") } }
                                            .onSuccess { componentError = null; componentNotice = "Audio Source removed." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Remove") }
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(audio.enabled, { value ->
                                        runCatching { mutate { it.setAudioSourceEnabled(selected.id, value) } }
                                            .onSuccess {
                                                componentError = null
                                                componentNotice = if (value) "Audio Source enabled." else {
                                                    onAudioCommand(selected.id, "STOP")
                                                    "Audio Source disabled and playback stopped."
                                                }
                                            }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Enable Audio Source")
                                }
                                var file by remember(selected.id, audio.filePath) { mutableStateOf(audio.filePath) }
                                OutlinedTextField(
                                    file,
                                    { value ->
                                        file = value
                                        runCatching { mutate { it.setAudioSource(selected.id, audio.copy(filePath = value)) } }
                                            .onFailure { componentError = it.message }
                                    },
                                    label = { Text("Audio file path (.wav)") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                OutlinedButton(onClick = {
                                    val chooser = JFileChooser().apply {
                                        dialogTitle = "Choose a WAV audio file"
                                        fileFilter = FileNameExtensionFilter("WAV audio (*.wav)", "wav")
                                        isAcceptAllFileFilterUsed = false
                                        if (file.isNotBlank()) selectedFile = File(file)
                                    }
                                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        val chosen = chooser.selectedFile
                                        if (chosen.isFile && chosen.extension.equals("wav", ignoreCase = true)) {
                                            file = chosen.absolutePath
                                            runCatching { mutate { it.setAudioSource(selected.id, audio.copy(filePath = chosen.absolutePath)) } }
                                                .onSuccess { componentError = null; componentNotice = "WAV source selected: " + chosen.name }
                                                .onFailure { componentError = it.message }
                                        } else componentError = "Choose an existing WAV audio file."
                                    }
                                }) { Text("Browse WAV…") }
                                var volume by remember(selected.id, audio.volume) { mutableStateOf(audio.volume.toString()) }
                                OutlinedTextField(
                                    volume,
                                    { value ->
                                        volume = value
                                        value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f }?.let { v ->
                                            runCatching { mutate { it.setAudioSource(selected.id, audio.copy(volume = v)) } }
                                                .onFailure { componentError = it.message }
                                        }
                                    },
                                    label = { Text("Source Volume (0–1)") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(audio.loop, { value ->
                                        runCatching { mutate { it.setAudioSource(selected.id, audio.copy(loop = value)) } }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Loop continuously")
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(audio.playOnStart, { value ->
                                        runCatching { mutate { it.setAudioSource(selected.id, audio.copy(playOnStart = value)) } }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Play automatically when simulation starts")
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        enabled = audio.enabled && audio.filePath.isNotBlank(),
                                        onClick = {
                                            onAudioCommand(selected.id, "PLAY")
                                            componentNotice = "Play command sent to the scene preview."
                                            componentError = null
                                        }
                                    ) { Text("▶ Play in Preview") }
                                    OutlinedButton(onClick = {
                                        onAudioCommand(selected.id, "STOP")
                                        componentNotice = "Stop command sent to the scene preview."
                                        componentError = null
                                    }) { Text("Stop") }
                                    OutlinedButton(onClick = {
                                        runCatching { mutate { it.setAudioSource(selected.id, AudioSourceComponent()) } }
                                            .onSuccess { componentError = null; componentNotice = "Audio Source reset." }
                                            .onFailure { componentError = it.message }
                                    }) { Text("Reset") }
                                }
                                Text("Supported format: WAV (PCM supported by the desktop audio device). Playback uses the Audio Settings master volume and this source's volume. Play in Preview sends playback to the scene preview; Play on start starts it when simulation begins.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        }

                        @Composable fun AnimatorSection() {
                        selected.animator?.let { animator ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Animator • Transform Animation", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (!animator.enabled) "Disabled • the animation does not affect this GameObject"
                                    else if (animator.playing) "Ready • advances while the scene preview is playing"
                                    else "Paused • the current animation time is preserved",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(animator.enabled, { value ->
                                        runCatching { mutate { it.setAnimator(selected.id, animator.copy(enabled = value)) } }
                                            .onSuccess { componentError = null }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Enable Animator")
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(animator.loop, { value ->
                                        runCatching { mutate { it.setAnimator(selected.id, animator.copy(loop = value)) } }
                                            .onSuccess { componentError = null }
                                            .onFailure { componentError = it.message }
                                    })
                                    Text("Loop animation")
                                }
                                var speed by remember(selected.id, animator.speed) { mutableStateOf(animator.speed.toString()) }
                                OutlinedTextField(
                                    speed,
                                    { value ->
                                        speed = value
                                        value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..20f }?.let { v ->
                                            runCatching { mutate { it.setAnimator(selected.id, animator.copy(speed = v)) } }
                                                .onSuccess { componentError = null }
                                                .onFailure { componentError = it.message }
                                        }
                                    },
                                    label = { Text("Playback Speed (0–20×)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        enabled = animator.enabled,
                                        onClick = {
                                            runCatching { mutate { it.setAnimator(selected.id, animator.copy(playing = !animator.playing)) } }
                                                .onSuccess {
                                                    componentError = null
                                                    componentNotice = if (animator.playing) "Animator paused; its timeline position is preserved." else "Animator resumed; it advances when the scene preview is playing."
                                                }
                                                .onFailure { componentError = it.message }
                                        }
                                    ) { Text(if (animator.playing) "Pause Animation" else "Play Animation") }
                                    OutlinedButton(
                                        enabled = animator.keyframes.size < 256,
                                        onClick = {
                                            val last = animator.keyframes.last()
                                            val frame = AnimationKeyframeComponent(
                                                last.timeSeconds + 1f,
                                                selected.transform.position,
                                                selected.transform.rotationDegrees,
                                                selected.transform.scale
                                            )
                                            runCatching { mutate { it.addAnimatorKeyframe(selected.id, frame) } }
                                                .onSuccess { componentError = null; componentNotice = "Keyframe " + (animator.keyframes.size + 1) + " added at " + frame.timeSeconds + "s." }
                                                .onFailure { componentError = it.message }
                                        }
                                    ) { Text("Add Keyframe") }
                                    OutlinedButton(
                                        enabled = animator.keyframes.size > 1,
                                        onClick = {
                                            runCatching { mutate { it.removeLastAnimatorKeyframe(selected.id) } }
                                                .onSuccess { componentError = null; componentNotice = "Last animation keyframe removed." }
                                                .onFailure { componentError = it.message }
                                        }
                                    ) { Text("Remove Last") }
                                }
                                Text("Timeline: " + animator.keyframes.size + " keyframes • " + animator.keyframes.last().timeSeconds + "s total • maximum 256", style = MaterialTheme.typography.bodySmall)
                                animator.keyframes.forEachIndexed { index, frame ->
                                    Column(
                                        Modifier.fillMaxWidth().padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text("KEYFRAME " + (index + 1) + if (index == 0) " • START" else "", style = MaterialTheme.typography.labelLarge)
                                        var time by remember(selected.id, index, frame.timeSeconds) { mutableStateOf(frame.timeSeconds.toString()) }
                                        OutlinedTextField(
                                            time,
                                            { value ->
                                                time = value
                                                value.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f }?.let { seconds ->
                                                    runCatching { mutate { it.updateAnimatorKeyframe(selected.id, index, frame.copy(timeSeconds = seconds)) } }
                                                        .onSuccess { componentError = null }
                                                        .onFailure { componentError = it.message }
                                                }
                                            },
                                            label = { Text("Time (seconds)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        VectorEditor("Position", frame.position.x, frame.position.y, frame.position.z) { x, y, z ->
                                            if (listOf(x, y, z).all { it.isFinite() }) {
                                                runCatching { mutate { it.updateAnimatorKeyframe(selected.id, index, frame.copy(position = Float3(x, y, z))) } }
                                                    .onSuccess { componentError = null }
                                                    .onFailure { componentError = it.message }
                                            }
                                        }
                                        VectorEditor("Rotation (degrees)", frame.rotationDegrees.x, frame.rotationDegrees.y, frame.rotationDegrees.z) { x, y, z ->
                                            if (listOf(x, y, z).all { it.isFinite() }) {
                                                runCatching { mutate { it.updateAnimatorKeyframe(selected.id, index, frame.copy(rotationDegrees = Float3(x, y, z))) } }
                                                    .onSuccess { componentError = null }
                                                    .onFailure { componentError = it.message }
                                            }
                                        }
                                        VectorEditor("Scale (positive)", frame.scale.x, frame.scale.y, frame.scale.z) { x, y, z ->
                                            if (listOf(x, y, z).all { it.isFinite() && it > 0f }) {
                                                runCatching { mutate { it.updateAnimatorKeyframe(selected.id, index, frame.copy(scale = Float3(x, y, z))) } }
                                                    .onSuccess { componentError = null }
                                                    .onFailure { componentError = it.message }
                                            }
                                        }
                                    }
                                    if (index < animator.keyframes.lastIndex) Divider()
                                }
                                Text("Animation interpolates position, rotation and scale between keyframes. Use the editor's Play control to advance the scene preview; this component's Play/Pause control independently enables its timeline.", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = {
                                    runCatching { mutate { it.removeComponent(selected.id, "ANIMATOR") } }
                                        .onSuccess { componentError = null; componentNotice = "Animator component removed." }
                                        .onFailure { componentError = it.message }
                                }) { Text("Remove Animator Component") }
                            }
                        }
                        }

                        @Composable fun ScriptSection() {
                        selected.script?.let { script ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text("Script Component • Scene Runtime", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (script.enabled) "Enabled • commands execute during scene simulation"
                                    else "Disabled • this script is not executed",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = script.enabled,
                                        onCheckedChange = { value ->
                                            runCatching { mutate { it.setScript(selected.id, script.copy(enabled = value)) } }
                                                .onSuccess { componentError = null; componentNotice = if (value) "Script enabled." else "Script disabled." }
                                                .onFailure { componentError = it.message }
                                        }
                                    )
                                    Text("Enable Script")
                                }
                                var source by remember(selected.id, script.source) { mutableStateOf(script.source) }
                                var validationMessage by remember(selected.id, script.source) { mutableStateOf("Saved script is active in Play mode.") }
                                OutlinedTextField(
                                    source,
                                    { source = it; validationMessage = "Unsaved changes • validate and save before running." },
                                    label = { Text("Script source") },
                                    minLines = 7,
                                    maxLines = 14,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(onClick = {
                                        val errors = graph.validateScript(selected.id, source)
                                        if (errors.isEmpty()) {
                                            runCatching { mutate { it.setScript(selected.id, script.copy(source = source)) } }
                                                .onSuccess {
                                                    componentError = null
                                                    validationMessage = "Valid • script saved. Press Play in the scene preview to execute it."
                                                    componentNotice = "Script validated and saved."
                                                }
                                                .onFailure { componentError = it.message; validationMessage = it.message ?: "Could not save script." }
                                        } else {
                                            validationMessage = errors.joinToString("\n")
                                            componentError = validationMessage
                                        }
                                    }) { Text("Validate & Save") }
                                    OutlinedButton(onClick = {
                                        source = "move 1 0 0\nrotate 0 45 0"
                                        validationMessage = "Movement example inserted • validate and save to apply."
                                    }) { Text("Movement Example") }
                                    OutlinedButton(onClick = {
                                        source = "rotate 0 90 0"
                                        validationMessage = "Rotation example inserted • validate and save to apply."
                                    }) { Text("Spin Example") }
                                }
                                Text(
                                    validationMessage,
                                    color = if (validationMessage.startsWith("Valid") || validationMessage.startsWith("Saved")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text("Supported commands (one per line; # starts a comment):", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    "move x y z       • continuous movement in units/second\n" +
                                    "rotate x y z     • continuous rotation in degrees/second\n" +
                                    "set-position x y z • set an absolute position\n" +
                                    "set-rotation x y z • set an absolute rotation\n" +
                                    "set-scale x y z  • set positive scale values\n" +
                                    "set-active true|false • enable or disable this object",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text("Safe built-in command language only: no Kotlin/JVM execution, file access or network access. Maximum 128 lines and 8192 characters.", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = {
                                    runCatching { mutate { it.removeComponent(selected.id, "SCRIPT") } }
                                        .onSuccess { componentError = null; componentNotice = "Script Component removed." }
                                        .onFailure { componentError = it.message }
                                }) { Text("Remove Script Component") }
                            }
                        }
                        }

                        @Composable fun CameraLegacySection() {
                        selected.camera?.let { 

                                val c = selected.camera!!
                                var fov by remember(selected.id, c.fieldOfViewDegrees) { mutableStateOf(c.fieldOfViewDegrees.toString()) }
                                OutlinedTextField(fov, { fov = it; it.toFloatOrNull()?.takeIf { v -> v in 25f..110f }?.let { v -> mutate { it.find(selected.id)?.camera = c.copy(fieldOfViewDegrees = v) } } }, label = { Text("Field of view") })
                                var near by remember(selected.id, c.nearPlane) { mutableStateOf(c.nearPlane.toString()) }
                                OutlinedTextField(near, { near=it; it.toFloatOrNull()?.takeIf { v -> v > 0f && v < c.farPlane }?.let { v -> mutate { it.find(selected.id)?.camera=c.copy(nearPlane=v) } } }, label={Text("Near clip")})
                                var far by remember(selected.id, c.farPlane) { mutableStateOf(c.farPlane.toString()) }
                                OutlinedTextField(far, { far=it; it.toFloatOrNull()?.takeIf { v -> v > c.nearPlane }?.let { v -> mutate { it.find(selected.id)?.camera=c.copy(farPlane=v) } } }, label={Text("Far clip")})
                                Row { Checkbox(c.primary, { value -> mutate { it.find(selected.id)?.camera = c.copy(primary = value) } }); Text("Primary camera") }
                            
                        }
                        }

                        @Composable fun LightLegacySection() {
                        selected.light?.let {

                                val l = selected.light!!
                                var intensity by remember(selected.id, l.intensity) { mutableStateOf(l.intensity.toString()) }
                                OutlinedTextField(intensity, { intensity = it; it.toFloatOrNull()?.takeIf { v -> v in 0f..16f }?.let { v -> mutate { it.find(selected.id)?.light = l.copy(intensity = v) } } }, label = { Text("Intensity (0–16)") })
                                var range by remember(selected.id, l.range) { mutableStateOf(l.range.toString()) }
                                OutlinedTextField(range, { range = it; it.toFloatOrNull()?.takeIf { v -> v > 0f }?.let { v -> mutate { it.find(selected.id)?.light = l.copy(range = v) } } }, label = { Text("Range") })
                                VectorEditor("Light color (0–1)", l.color.x, l.color.y, l.color.z) { x,y,z ->
                                    if (listOf(x,y,z).all { it in 0f..1f }) mutate { it.find(selected.id)?.light=l.copy(color=Float3(x,y,z)) }
                                }
                                var kind by remember(selected.id, l.kind) { mutableStateOf(l.kind) }
                                OutlinedTextField(kind, { kind = it; val normalized = it.uppercase(); if (normalized in setOf("DIRECTIONAL", "POINT", "SPOT")) mutate { it.find(selected.id)?.light = l.copy(kind = normalized) } }, label = { Text("Type: DIRECTIONAL / POINT / SPOT") })
                            
                        }
                        }
                        var name by remember(selected.id, selected.name) { mutableStateOf(selected.name) }
                        OutlinedTextField(name, { name = it; mutate { graph -> graph.find(selected.id)?.name = it } }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(selected.type.name)
                            Checkbox(checked = selected.active, onCheckedChange = { enabled -> mutate { it.find(selected.id)?.active = enabled } })
                            Text("Active")
                        }

                        val componentOptions = listOf(
                            Triple("Mesh Renderer", "MESH_RENDERER", selected.mesh != null && selected.meshRenderer == null),
                            Triple("Mesh Filter", "MESH_FILTER", selected.mesh != null && selected.meshFilter == null),
                            Triple("Material", "MATERIAL", selected.mesh != null && selected.material == null),
                            Triple("Collider", "COLLIDER", selected.collider == null),
                            Triple("RigidBody", "RIGIDBODY", selected.collider != null && selected.rigidBody == null),
                            Triple("Camera Component", "CAMERA", selected.camera == null && selected.type != GameObjectType.CAMERA),
                            Triple("Light Component", "LIGHT", selected.light == null && selected.type != GameObjectType.LIGHT),
                            Triple("Audio Source", "AUDIO_SOURCE", selected.audioSource == null),
                            Triple("Animator", "ANIMATOR", selected.animator == null),
                            Triple("Script Component", "SCRIPT", selected.script == null)
                        ).filter { it.third }
                        var addMenuExpanded by remember(selected.id) { mutableStateOf(false) }
                        Box {
                            Button(onClick = { addMenuExpanded = true }) { Text("Add Component") }
                            DropdownMenu(expanded = addMenuExpanded, onDismissRequest = { addMenuExpanded = false }) {
                                if (componentOptions.isEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("All compatible components are already added") },
                                        enabled = false,
                                        onClick = {}
                                    )
                                } else {
                                    componentOptions.forEach { (label, key, _) ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(label)
                                                    Text(
                                                        when (key) {
                                                            "MESH_RENDERER" -> "Controls whether the object's mesh is rendered"
                                                            "MESH_FILTER" -> "Selects the mesh primitive used by the renderer"
                                                            "MATERIAL" -> "Edits base color, metallic, roughness and emission"
                                                            "COLLIDER" -> "Adds a collision shape and trigger setting"
                                                            "RIGIDBODY" -> "Enables mass, gravity and physics response"
                                                            "CAMERA" -> "Adds an editable camera with clipping and field of view"
                                                            "LIGHT" -> "Adds an editable directional, point or spot light"
                                                            "AUDIO_SOURCE" -> "Configures a WAV source, volume and playback"
                                                            "ANIMATOR" -> "Adds editable keyframes and animation playback"
                                                            else -> "Adds per-frame movement, rotation and active-state commands"
                                                        },
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                }
                                            },
                                            onClick = {
                                                val result = runCatching { mutate { it.addComponent(selected.id, key) } }
                                                if (result.isSuccess) {
                                                    componentError = null
                                                    componentNotice = "$label added to ${selected.name}. Its settings are now available below."
                                                } else {
                                                    componentNotice = null
                                                    componentError = result.exceptionOrNull()?.message ?: "Could not add $label."
                                                }
                                                addMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        Text("Components", style = MaterialTheme.typography.titleSmall)
                        componentNotice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                        componentError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        @Composable fun componentRow(label: String, key: String, present: Boolean) {
                            if (present) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(label)
                                TextButton(onClick = { componentError = runCatching { mutate { it.removeComponent(selected.id, key) }; null }.exceptionOrNull()?.message }) { Text("Remove") }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            TextButton(onClick = { transformExpanded = !transformExpanded }) {
                                Text((if (transformExpanded) "▾ " else "▸ ") + "Transform (mandatory)")
                            }
                            TextButton(onClick = {
                                runCatching { mutate { it.resetTransform(selected.id) } }
                                    .onSuccess { componentError = null; componentNotice = "Transform reset: position and rotation are zero; scale is one." }
                                    .onFailure { componentError = it.message }
                            }) { Text("Reset All") }
                        }
                        MeshRendererSection()
                        MeshFilterSection()
                        if (selected.mesh != null) {
                            Text("SCULPT & MESH EDITING", style = MaterialTheme.typography.titleSmall)
                            var brushRadius by remember(selected.id) { mutableStateOf("1.0") }
                            var brushStrength by remember(selected.id) { mutableStateOf("0.35") }
                            var brushCenter by remember(selected.id) { mutableStateOf(Float3()) }
                            val editable = selected.editableMesh
                            Text(
                                if (editable == null) "Create an editable copy of this object's primitive. Editing changes real vertex positions and triangle topology." else
                                    "Editable mesh active • " + editable.vertices.size + " vertices • " + editable.triangleCount + " triangles",
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (editable == null) {
                                Button(onClick = {
                                    runCatching {
                                        val primitive = if (selected.type == GameObjectType.TERRAIN) GameObjectType.PLANE else selected.meshFilter?.primitive ?: selected.mesh!!.primitive
                                        val geometry = MeshSculpting.createFromPrimitive(primitive)
                                        mutate { it.setEditableMesh(selected.id, geometry) }
                                        componentError = null
                                        componentNotice = "Editable mesh created from the selected primitive and connected to the live 3D viewport."
                                    }.onFailure { componentError = it.message }
                                }) { Text("Begin Mesh Editing") }
                            } else {
                                OutlinedTextField(
                                    brushRadius,
                                    { brushRadius = it },
                                    label = { Text("Brush radius (local units)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    brushStrength,
                                    { brushStrength = it },
                                    label = { Text("Brush strength (0–2)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                VectorEditor("Brush center (object-local X / Y / Z)", brushCenter.x, brushCenter.y, brushCenter.z) { x, y, z -> brushCenter = Float3(x, y, z) }
                                Text("The radius falloff affects nearby vertices only. Move the brush center to sculpt different regions of the mesh.", style = MaterialTheme.typography.bodySmall)
                                var vertexIndexText by remember(selected.id, editable.vertices.size) { mutableStateOf("0") }
                                var vertexPosition by remember(selected.id, editable) { mutableStateOf(editable.vertices.first()) }
                                OutlinedTextField(
                                    vertexIndexText,
                                    { value -> vertexIndexText = value; value.toIntOrNull()?.takeIf { index -> index in editable.vertices.indices }?.let { index -> vertexPosition = editable.vertices[index] } },
                                    label = { Text("Vertex index (0 to " + (editable.vertices.lastIndex) + ")") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                VectorEditor("Selected vertex position", vertexPosition.x, vertexPosition.y, vertexPosition.z) { x, y, z ->
                                    vertexPosition = Float3(x, y, z)
                                }
                                OutlinedButton(onClick = {
                                    runCatching {
                                        val index = vertexIndexText.toIntOrNull() ?: error("Enter a valid vertex index.")
                                        require(index in editable.vertices.indices) { "Vertex index is outside the editable mesh." }
                                        val vertices = editable.vertices.toMutableList()
                                        vertices[index] = vertexPosition
                                        mutate { it.setEditableMesh(selected.id, editable.copy(vertices = vertices)) }
                                        componentError = null
                                        componentNotice = "Vertex " + index + " position updated and rendered in the viewport."
                                    }.onFailure { componentError = it.message }
                                }) { Text("Apply Vertex Position") }
                                fun applySculpt(brush: MeshSculptBrush) {
                                    runCatching {
                                        val radius = brushRadius.toFloatOrNull() ?: error("Enter a valid brush radius.")
                                        val strength = brushStrength.toFloatOrNull() ?: error("Enter a valid brush strength.")
                                        val updated = MeshSculpting.applyBrush(
                                            editable,
                                            brushCenter,
                                            radius,
                                            strength,
                                            brush
                                        )
                                        mutate { it.setEditableMesh(selected.id, updated) }
                                        componentError = null
                                        componentNotice = brush.name + " applied to actual mesh vertices."
                                    }.onFailure { componentError = it.message }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(onClick = { applySculpt(MeshSculptBrush.INFLATE) }) { Text("Inflate") }
                                    OutlinedButton(onClick = { applySculpt(MeshSculptBrush.DEFLATE) }) { Text("Deflate") }
                                    OutlinedButton(onClick = { applySculpt(MeshSculptBrush.SMOOTH) }) { Text("Smooth") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { applySculpt(MeshSculptBrush.FLATTEN) }) { Text("Flatten") }
                                    OutlinedButton(onClick = { applySculpt(MeshSculptBrush.PINCH) }) { Text("Pinch") }
                                    OutlinedButton(onClick = {
                                        runCatching {
                                            val refined = MeshSculpting.subdivide(editable)
                                            mutate { it.setEditableMesh(selected.id, refined) }
                                            componentError = null
                                            componentNotice = "Mesh subdivided: each triangle was split into four real triangles."
                                        }.onFailure { componentError = it.message }
                                    }) { Text("Subdivide") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = {
                                        runCatching {
                                            val primitive = if (selected.type == GameObjectType.TERRAIN) GameObjectType.PLANE else selected.meshFilter?.primitive ?: selected.mesh!!.primitive
                                            val reset = MeshSculpting.createFromPrimitive(primitive)
                                            mutate { it.setEditableMesh(selected.id, reset) }
                                            componentError = null
                                            componentNotice = "Editable geometry regenerated from the source primitive."
                                        }.onFailure { componentError = it.message }
                                    }) { Text("Reset Mesh") }
                                }
                                Text("All edits are stored in the scene file, rendered in the viewport, and included in scene Undo/Redo.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        MaterialSection()
                        componentRow("RigidBody", "RIGIDBODY", selected.rigidBody != null)
                        CameraSection()
                        LightSection()
                        componentRow("Camera Component", "CAMERA", selected.camera != null && selected.type != GameObjectType.CAMERA)
                        componentRow("Light Component", "LIGHT", selected.light != null && selected.type != GameObjectType.LIGHT)
                        componentRow("Audio Source", "AUDIO_SOURCE", selected.audioSource != null)
                        componentRow("Animator", "ANIMATOR", selected.animator != null)
                        componentRow("Script Component", "SCRIPT", selected.script != null)
                        if (transformExpanded) {
                            Text("Local Transform • values are relative to the parent object", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = {
                                    mutate { graph -> graph.setTransform(selected.id, selected.transform.copy(position = Float3())) }
                                }) { Text("Reset Position") }
                                OutlinedButton(onClick = {
                                    mutate { graph -> graph.setTransform(selected.id, selected.transform.copy(rotationDegrees = Float3())) }
                                }) { Text("Reset Rotation") }
                                OutlinedButton(onClick = {
                                    mutate { graph -> graph.setTransform(selected.id, selected.transform.copy(scale = Float3(1f, 1f, 1f))) }
                                }) { Text("Reset Scale") }
                            }
                            VectorEditor("Position (X / Y / Z)", selected.transform.position.x, selected.transform.position.y, selected.transform.position.z) { x,y,z ->
                                mutate { graph -> graph.setTransform(selected.id, selected.transform.copy(position = Float3(x,y,z))) }
                            }
                            VectorEditor("Rotation in degrees (X / Y / Z)", selected.transform.rotationDegrees.x, selected.transform.rotationDegrees.y, selected.transform.rotationDegrees.z) { x,y,z ->
                                mutate { graph -> graph.setTransform(selected.id, selected.transform.copy(rotationDegrees = Float3(x,y,z))) }
                            }
                            VectorEditor("Scale (positive values)", selected.transform.scale.x, selected.transform.scale.y, selected.transform.scale.z) { x,y,z ->
                                if (x > 0f && y > 0f && z > 0f) {
                                    mutate { graph -> graph.setTransform(selected.id, selected.transform.copy(scale = Float3(x,y,z))) }
                                }
                            }
                            Text("Changes are applied to the selected object in the 3D preview. Parent transforms are inherited by child objects.", style = MaterialTheme.typography.bodySmall)
                        }

                        selected.material?.let { material ->
                            Text("Material Properties", style = MaterialTheme.typography.titleSmall)
                            VectorEditor("Base Color (0–1)", material.color.x, material.color.y, material.color.z) { x,y,z ->
                                if (listOf(x,y,z).all { it in 0f..1f }) mutate { it.find(selected.id)?.material = material.copy(color = Float3(x,y,z)) }
                            }
                            var metallic by remember(selected.id, material.metallic) { mutableStateOf(material.metallic.toString()) }
                            OutlinedTextField(metallic, { metallic=it; it.toFloatOrNull()?.takeIf { v -> v in 0f..1f }?.let { v -> mutate { it.find(selected.id)?.material=material.copy(metallic=v) } } }, label={Text("Metallic 0–1")})
                            var roughness by remember(selected.id, material.roughness) { mutableStateOf(material.roughness.toString()) }
                            OutlinedTextField(roughness, { roughness=it; it.toFloatOrNull()?.takeIf { v -> v in 0f..1f }?.let { v -> mutate { it.find(selected.id)?.material=material.copy(roughness=v) } } }, label={Text("Roughness 0–1")})
                            VectorEditor("Emissive", material.emissive.x, material.emissive.y, material.emissive.z) { x,y,z ->
                                if (listOf(x,y,z).all { it in 0f..1f }) mutate { it.find(selected.id)?.material=material.copy(emissive=Float3(x,y,z)) }
                            }
                        }
                        selected.meshRenderer?.let { renderer ->
                            Row { Checkbox(renderer.enabled, { v -> mutate { it.find(selected.id)?.meshRenderer=renderer.copy(enabled=v) } }); Text("Mesh Renderer enabled") }
                        }
                        selected.meshFilter?.let { filter ->
                            var primitive by remember(selected.id, filter.primitive) { mutableStateOf(filter.primitive.name) }
                            OutlinedTextField(primitive, { value -> primitive=value; runCatching { GameObjectType.valueOf(value.uppercase()) }.getOrNull()?.takeIf { it in setOf(GameObjectType.CUBE,GameObjectType.SPHERE,GameObjectType.PLANE,GameObjectType.CYLINDER,GameObjectType.CAPSULE) }?.let { type -> mutate { it.find(selected.id)?.meshFilter=filter.copy(primitive=type) } } }, label={Text("Mesh primitive")})
                            Row { Checkbox(filter.visible, { v -> mutate { it.find(selected.id)?.meshFilter=filter.copy(visible=v) } }); Text("Mesh visible") }
                        }
                        ColliderSection()
                        RigidBodySection()
                        AudioSourceSection()
                        AnimatorSection()
                        ScriptSection()
                        CameraLegacySection()
                        LightLegacySection()
                        when {


                            selected.type == GameObjectType.TERRAIN -> {
                                val t = selected.terrain!!
                                var width by remember(selected.id, t.width) { mutableStateOf(t.width.toString()) }
                                OutlinedTextField(width, { width = it; it.toFloatOrNull()?.takeIf { v -> v in 1f..512f }?.let { v -> mutate { it.find(selected.id)?.terrain = t.copy(width = v) } } }, label = { Text("Terrain width (1–512)") })
                                var depth by remember(selected.id, t.depth) { mutableStateOf(t.depth.toString()) }
                                OutlinedTextField(depth, { depth = it; it.toFloatOrNull()?.takeIf { v -> v in 1f..512f }?.let { v -> mutate { it.find(selected.id)?.terrain = t.copy(depth = v) } } }, label = { Text("Terrain depth (1–512)") })
                                var resolution by remember(selected.id, t.resolution) { mutableStateOf(t.resolution.toString()) }
                                OutlinedTextField(resolution, { resolution = it; it.toIntOrNull()?.takeIf { v -> v in 2..96 }?.let { v -> mutate { it.find(selected.id)?.terrain = t.copy(resolution = v) } } }, label = { Text("Terrain mesh resolution (2–96)") })
                                var amplitude by remember(selected.id, t.amplitude) { mutableStateOf(t.amplitude.toString()) }
                                OutlinedTextField(amplitude, { amplitude = it; it.toFloatOrNull()?.takeIf { v -> v in 0f..64f }?.let { v -> mutate { it.find(selected.id)?.terrain = t.copy(amplitude = v) } } }, label = { Text("Height amplitude (0–64)") })
                                var seed by remember(selected.id, t.seed) { mutableStateOf(t.seed.toString()) }
                                OutlinedTextField(seed, { seed = it; it.toIntOrNull()?.let { v -> mutate { it.find(selected.id)?.terrain = t.copy(seed = v) } } }, label = { Text("Procedural seed") })
                                Text("Terrain is a generated height-field surface. Changing these values regenerates its visible shape in the 3D Viewport.", style = MaterialTheme.typography.bodySmall)
                            }
                            selected.type == GameObjectType.CHARACTER -> {
                                val c = selected.character!!
                                var height by remember(selected.id, c.height) { mutableStateOf(c.height.toString()) }
                                OutlinedTextField(height, { height = it; it.toFloatOrNull()?.takeIf { v -> v > 0.1f && v <= 20f }?.let { v -> mutate { graph -> graph.find(selected.id)?.let { obj -> obj.character = c.copy(height = v); obj.collider = obj.collider?.copy(height = v) } } } }, label = { Text("Character height") })
                                var radius by remember(selected.id, c.radius) { mutableStateOf(c.radius.toString()) }
                                OutlinedTextField(radius, { radius = it; it.toFloatOrNull()?.takeIf { v -> v > 0.05f && v <= 5f }?.let { v -> mutate { graph -> graph.find(selected.id)?.let { obj -> obj.character = c.copy(radius = v); obj.collider = obj.collider?.copy(radius = v) } } } }, label = { Text("Capsule radius") })
                                var speed by remember(selected.id, c.moveSpeed) { mutableStateOf(c.moveSpeed.toString()) }
                                OutlinedTextField(speed, { speed = it; it.toFloatOrNull()?.takeIf { v -> v >= 0f && v <= 100f }?.let { v -> mutate { it.find(selected.id)?.character = c.copy(moveSpeed = v) } } }, label = { Text("Movement speed") })
                                var jumpHeight by remember(selected.id, c.jumpHeight) { mutableStateOf(c.jumpHeight.toString()) }
                                OutlinedTextField(jumpHeight, { jumpHeight = it; it.toFloatOrNull()?.takeIf { v -> v >= 0f && v <= 50f }?.let { v -> mutate { it.find(selected.id)?.character = c.copy(jumpHeight = v) } } }, label = { Text("Jump height") })
                                var gravity by remember(selected.id, c.gravity) { mutableStateOf(c.gravity.toString()) }
                                OutlinedTextField(gravity, { gravity = it; it.toFloatOrNull()?.takeIf { v -> v > 0f && v <= 100f }?.let { v -> mutate { it.find(selected.id)?.character = c.copy(gravity = v) } } }, label = { Text("Character gravity") })
                                Text("Character controller preview: movement is applied in the scene preview; jump uses the configured gravity and jump height.", style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "LEFT") }) { Text("← Move") }
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "RIGHT") }) { Text("Move →") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "FORWARD") }) { Text("Forward") }
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "BACK") }) { Text("Back") }
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "JUMP") }) { Text("Jump") }
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "RESET") }) { Text("Reset") }
                                }
                            }
                            selected.type == GameObjectType.PARTICLE_SYSTEM -> {
                                val p = selected.particleSystem!!
                                var capacity by remember(selected.id, p.capacity) { mutableStateOf(p.capacity.toString()) }
                                OutlinedTextField(capacity, { capacity = it; it.toIntOrNull()?.takeIf { v -> v in 1..4096 }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(capacity = v) } } }, label = { Text("Particle capacity (1–4096)") })
                                var rate by remember(selected.id, p.emissionRate) { mutableStateOf(p.emissionRate.toString()) }
                                OutlinedTextField(rate, { rate = it; it.toFloatOrNull()?.takeIf { v -> v in 0f..5000f }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(emissionRate = v) } } }, label = { Text("Emission rate / second (0–5000)") })
                                var lifetime by remember(selected.id, p.lifetimeSeconds) { mutableStateOf(p.lifetimeSeconds.toString()) }
                                OutlinedTextField(lifetime, { lifetime = it; it.toFloatOrNull()?.takeIf { v -> v in 0.05f..120f }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(lifetimeSeconds = v) } } }, label = { Text("Particle lifetime (0.05–120 seconds)") })
                                var speed by remember(selected.id, p.startSpeed) { mutableStateOf(p.startSpeed.toString()) }
                                OutlinedTextField(speed, { speed = it; it.toFloatOrNull()?.takeIf { v -> v in 0f..100f }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(startSpeed = v) } } }, label = { Text("Start speed (0–100)") })
                                var gravity by remember(selected.id, p.gravity) { mutableStateOf(p.gravity.toString()) }
                                OutlinedTextField(gravity, { gravity = it; it.toFloatOrNull()?.takeIf { v -> v in -100f..100f }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(gravity = v) } } }, label = { Text("Gravity (-100–100)") })
                                Text("The emitter runs in the live 3D preview. Emission rate controls particles per second; capacity limits simultaneous particles; lifetime, speed and gravity control each particle. Move or rotate the GameObject Transform to reposition the emitter.", style = MaterialTheme.typography.bodySmall)
                            }
                            else -> selected.mesh?.let { Text("Mesh primitive: ${it.primitive}") }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onClose) { Text("Close") }
                    }
                }
            }
        }
    }
    if (embedded) inspectorContent() else Dialog(onCloseRequest = onClose, title = "GameObject Hierarchy and Inspector") { inspectorContent() }
}

@Composable
private fun VectorEditor(label: String, x: Float, y: Float, z: Float, onChange: (Float, Float, Float) -> Unit) {
    var sx by remember(label, x) { mutableStateOf(x.toString()) }
    var sy by remember(label, y) { mutableStateOf(y.toString()) }
    var sz by remember(label, z) { mutableStateOf(z.toString()) }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            OutlinedTextField(sx, { sx = it; val a=it.toFloatOrNull(); val b=sy.toFloatOrNull(); val c=sz.toFloatOrNull(); if(a!=null&&b!=null&&c!=null) onChange(a,b,c) }, label = { Text("X") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(sy, { sy = it; val a=sx.toFloatOrNull(); val b=it.toFloatOrNull(); val c=sz.toFloatOrNull(); if(a!=null&&b!=null&&c!=null) onChange(a,b,c) }, label = { Text("Y") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(sz, { sz = it; val a=sx.toFloatOrNull(); val b=sy.toFloatOrNull(); val c=it.toFloatOrNull(); if(a!=null&&b!=null&&c!=null) onChange(a,b,c) }, label = { Text("Z") }, singleLine = true, modifier = Modifier.weight(1f))
        }
    }
}
