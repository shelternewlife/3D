package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.devimpact.gamestudio.core.*
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

/** Opens a dedicated character workspace whose scene is never connected to the live game scene. */
internal fun openCharacterCreatorStudioWindow() {
    SwingUtilities.invokeLater { CharacterCreatorStudioWindow.open() }
}

private object CharacterCreatorStudioWindow {
    private var frame: JFrame? = null

    fun open() {
        frame?.takeIf { it.isDisplayable }?.let {
            it.isVisible = true
            it.toFront()
            it.requestFocus()
            return
        }
        val composePanel = ComposePanel()
        composePanel.setContent {
            MaterialTheme { CharacterCreatorStudioContent() }
        }
        val created = JFrame("GPlatform — Character Creator Studio").apply {
            defaultCloseOperation = JFrame.DISPOSE_ON_CLOSE
            contentPane.add(composePanel)
            setSize(1500, 940)
            minimumSize = java.awt.Dimension(1100, 720)
            setLocationRelativeTo(null)
            addWindowListener(object : WindowAdapter() {
                override fun windowClosed(event: WindowEvent) {
                    if (frame === this@apply) frame = null
                }
            })
        }
        frame = created
        created.isVisible = true
    }
}

private data class CharacterStudioCommandResult(
    val accepted: Boolean,
    val description: String
)

@Composable
private fun CharacterCreatorStudioContent() {
    val emptyDocument = remember { GameObjectScene().document() }
    var sceneDocument by remember { mutableStateOf(emptyDocument) }
    var selectedCharacterId by remember { mutableStateOf<String?>(null) }
    var showBuilder by remember { mutableStateOf(false) }
    var showMorphTargets by remember { mutableStateOf(false) }
    var commandText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("No character loaded. Create a character or import a .gcharacter package to begin.") }
    var viewportCommand by remember { mutableStateOf<Triple<String, String?, Long>?>(null) }
    var viewportSequence by remember { mutableLongStateOf(0L) }
    var commandResult by remember { mutableStateOf<CharacterStudioCommandResult?>(null) }
    val history = remember { mutableStateListOf<GameObjectSceneDocument>(emptyDocument) }
    var historyIndex by remember { mutableIntStateOf(0) }

    fun commitDocument(document: GameObjectSceneDocument, message: String) {
        while (history.size > historyIndex + 1) history.removeAt(history.lastIndex)
        history.add(document)
        historyIndex = history.lastIndex
        sceneDocument = document
        status = message
    }

    fun undo() {
        if (historyIndex <= 0) return
        historyIndex--
        sceneDocument = history[historyIndex]
        selectedCharacterId = sceneDocument.objects.firstOrNull { it.type == GameObjectType.CHARACTER && it.parentId == null }?.id
        status = "Undid the previous character-scoped operation."
    }

    fun redo() {
        if (historyIndex >= history.lastIndex) return
        historyIndex++
        sceneDocument = history[historyIndex]
        selectedCharacterId = sceneDocument.objects.firstOrNull { it.type == GameObjectType.CHARACTER && it.parentId == null }?.id
        status = "Redid the character-scoped operation."
    }

    fun applyNaturalLanguageCommand(raw: String) {
        val selectedId = selectedCharacterId
        val target = sceneDocument.objects.firstOrNull { it.id == selectedId && it.type == GameObjectType.CHARACTER && it.parentId == null }
        if (target == null) {
            commandResult = CharacterStudioCommandResult(false, "Select or create a character before issuing an editing command.")
            status = commandResult!!.description
            return
        }
        val normalized = raw.trim().lowercase()
        if (normalized.isBlank()) return
        val percentage = Regex("""(\d+(?:\.\d+)?)\s*%?""").find(normalized)?.groupValues?.get(1)?.toFloatOrNull()
        val amount = ((percentage ?: 10f) / 100f).coerceIn(0.01f, 2f)
        val old = target.transform
        val scale = when {
            listOf("taller", "increase height", "increase the height", "heighten", "أطول", "زيادة الارتفاع", "ارفع ارتفاع").any(normalized::contains) ->
                old.scale.copy(y = (old.scale.y * (1f + amount)).coerceIn(0.05f, 20f))
            listOf("shorter", "reduce height", "decrease height", "أقصر", "خفض الارتفاع", "قلل الارتفاع").any(normalized::contains) ->
                old.scale.copy(y = (old.scale.y / (1f + amount)).coerceIn(0.05f, 20f))
            listOf("wider", "broader", "increase width", "widen", "أعرض", "أوسع", "زيادة العرض", "وسّع الشخصية").any(normalized::contains) ->
                old.scale.copy(x = (old.scale.x * (1f + amount)).coerceIn(0.05f, 20f))
            listOf("narrower", "reduce width", "decrease width", "أضيق", "تقليل العرض", "ضيّق الشخصية").any(normalized::contains) ->
                old.scale.copy(x = (old.scale.x / (1f + amount)).coerceIn(0.05f, 20f))
            listOf("reset proportions", "reset transform", "restore original scale", "أعد التناسب", "إعادة ضبط التحويل").any(normalized::contains) ->
                Float3(1f, 1f, 1f)
            else -> {
                val reason = "Unsupported command. This initial command engine supports character-level height and width scaling only; facial, anatomical, mesh, material and hair commands are not falsely reported as executed."
                commandResult = CharacterStudioCommandResult(false, reason)
                status = reason
                return
            }
        }
        runCatching {
            val isolated = GameObjectScene(sceneDocument)
            isolated.setTransform(selectedId, old.copy(scale = scale))
            commitDocument(isolated.document(), "Applied a character-only transform. The live game scene and other characters were not modified.")
            commandResult = CharacterStudioCommandResult(true, "Applied to ${target.name}: scale ${old.scale} → $scale.")
            viewportSequence++
            viewportCommand = Triple("FRAME_SELECTED", selectedId, viewportSequence)
        }.onFailure {
            commandResult = CharacterStudioCommandResult(false, "Command rejected; no character data was changed: ${it.message ?: it.javaClass.simpleName}")
            status = commandResult!!.description
        }
    }

    fun saveSession() {
        if (selectedCharacterId == null) {
            status = "There is no character session to save."
            return
        }
        val chooser = JFileChooser().apply {
            dialogTitle = "Save Character Creator session"
            selectedFile = File("character-session.scene.json")
            fileFilter = FileNameExtensionFilter("GPlatform scene document (*.json)", "json")
        }
        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
            runCatching {
                val target = chooser.selectedFile.canonicalFile
                require(target.parentFile.isDirectory) { "Choose an existing destination folder." }
                GameObjectSceneStore.saveTo(target.parentFile, target, sceneDocument)
                status = "Saved isolated Character Creator session to ${target.absolutePath}."
            }.onFailure { status = "Session save failed: ${it.message ?: it.javaClass.simpleName}" }
        }
    }

    val rootCharacter = sceneDocument.objects.firstOrNull { it.id == selectedCharacterId && it.type == GameObjectType.CHARACTER && it.parentId == null }
    val canUndo = historyIndex > 0
    val canRedo = historyIndex < history.lastIndex

    Column(
        Modifier.fillMaxSize().background(Color(0xFF171A20)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("CHARACTER CREATOR", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text("Isolated character authoring workspace", style = MaterialTheme.typography.bodySmall, color = Color(0xFFADB7C5))
            }
            OutlinedButton(onClick = { showBuilder = true }) { Text(if (rootCharacter == null) "Create / Import Character" else "Edit Character Definition") }
            OutlinedButton(onClick = { undo() }, enabled = canUndo) { Text("Undo") }
            OutlinedButton(onClick = { redo() }, enabled = canRedo) { Text("Redo") }
            Button(onClick = { saveSession() }, enabled = rootCharacter != null) { Text("Save Session") }
        }
        HorizontalDivider(color = Color(0xFF343B46))
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(Modifier.width(225.dp).fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = Color(0xFF202630))) {
                Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("CHARACTER HIERARCHY", color = Color.White, style = MaterialTheme.typography.titleSmall)
                    if (sceneDocument.objects.isEmpty()) {
                        Text("No character loaded.", color = Color(0xFFADB7C5))
                    } else {
                        sceneDocument.objects.forEach { item ->
                            val selected = item.id == selectedCharacterId
                            TextButton(
                                onClick = { if (item.type == GameObjectType.CHARACTER && item.parentId == null) selectedCharacterId = item.id },
                                modifier = Modifier.fillMaxWidth(),
                                colors = if (selected) ButtonDefaults.textButtonColors(containerColor = Color(0xFF34465D)) else ButtonDefaults.textButtonColors()
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(item.name, color = Color.White, maxLines = 1)
                                    Text(if (item.parentId == null) "Character root" else "Attached component", color = Color(0xFFADB7C5), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text("SESSION", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    Text(if (rootCharacter == null) "Empty" else "Character isolated", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(rootCharacter?.name ?: "3D Character Viewport", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = {
                            viewportSequence++
                            viewportCommand = Triple("FRAME_ALL", null, viewportSequence)
                        }) { Text("Frame All") }
                        OutlinedButton(onClick = {
                            selectedCharacterId?.let { id ->
                                viewportSequence++
                                viewportCommand = Triple("FRAME_SELECTED", id, viewportSequence)
                            }
                        }, enabled = rootCharacter != null) { Text("Focus") }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF0D1117))) {
                    EmbeddedPreview(
                        spec = null,
                        gameObjectScene = sceneDocument,
                        characterCommand = null,
                        audioCommand = null,
                        viewportCommand = viewportCommand,
                        runCommand = null,
                        sceneOnly = true,
                        editorCameraControls = true,
                        selectedObjectId = selectedCharacterId,
                        onSceneChange = { sceneDocument = it },
                        onSelectObject = { id ->
                            val selected = sceneDocument.objects.firstOrNull { it.id == id }
                            if (selected?.type == GameObjectType.CHARACTER && selected.parentId == null) selectedCharacterId = id
                        }
                    )
                }
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF202630))) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("NATURAL LANGUAGE COMMAND EDITOR", color = Color.White, style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = commandText,
                            onValueChange = { commandText = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4,
                            placeholder = { Text("Example: make the character 10% taller") },
                            label = { Text("Describe a character-only change") }
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(commandResult?.description ?: "Commands are validated against the currently implemented capabilities.", color = if (commandResult?.accepted == false) Color(0xFFFFB4AB) else Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Button(onClick = { applyNaturalLanguageCommand(commandText) }, enabled = rootCharacter != null && commandText.isNotBlank()) { Text("Apply Command") }
                        }
                    }
                }
            }
            Card(Modifier.width(260.dp).fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = Color(0xFF202630))) {
                Column(Modifier.fillMaxSize().padding(10.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PROPERTIES", color = Color.White, style = MaterialTheme.typography.titleSmall)
                    if (rootCharacter == null) {
                        Text("Create or import a character to inspect its properties.", color = Color(0xFFADB7C5))
                    } else {
                        Text(rootCharacter.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
                        Text("Type: ${rootCharacter.type}", color = Color(0xFFADB7C5))
                        Text("Position: ${rootCharacter.transform.position}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                        Text("Rotation: ${rootCharacter.transform.rotationDegrees}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                        Text("Scale: ${rootCharacter.transform.scale}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                        Text("Mesh vertices: ${rootCharacter.editableMesh?.vertices?.size ?: 0}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                        Text("Components: mesh=${rootCharacter.mesh != null}, material=${rootCharacter.material != null}, rig=${rootCharacter.autoRig != null}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                    }
                    Divider(color = Color(0xFF343B46))
                    Text("TOOLS", color = Color.White, style = MaterialTheme.typography.titleSmall)
                    Text("Move / Rotate / Scale are available through the viewport inspector and typed commands. Advanced sculpt, facial and material operations are exposed by the existing Character Definition editor where supported.", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { showBuilder = true }, modifier = Modifier.fillMaxWidth()) { Text("Open Character Tools") }
                    OutlinedButton(onClick = { showMorphTargets = true }, enabled = rootCharacter?.editableMesh != null, modifier = Modifier.fillMaxWidth()) { Text("Morph Targets") }
                    Text("HISTORY", color = Color.White, style = MaterialTheme.typography.titleSmall)
                    history.takeLast(8).forEachIndexed { index, _ ->
                        Text("${history.size - minOf(8, history.size) + index + 1}. ${if (index == history.takeLast(8).lastIndex) "Current state" else "Character edit"}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Text(status, color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
    }

    if (showMorphTargets) {
        MorphTargetsDialog(
            initial = rootCharacter?.morphWeights ?: emptyMap(),
            onDismiss = { showMorphTargets = false },
            onApply = { weights ->
                runCatching {
                    val targetId = selectedCharacterId ?: error("Select a character before applying morph targets.")
                    val isolated = GameObjectScene(sceneDocument)
                    val target = isolated.find(targetId) ?: error("The selected character no longer exists.")
                    require(target.type == GameObjectType.CHARACTER && target.parentId == null) {
                        "Morph targets can only be applied to the selected character root."
                    }
                    val deformed = isolated.applyMorphTargets(targetId, weights)
                    commitDocument(isolated.document(), "Applied ${weights.count { it.value > 0f }} morph target(s) to the isolated character mesh (${deformed.vertices.size} vertices).")
                }.onFailure {
                    status = "Morph target operation failed without changing the game scene: ${it.message ?: it.javaClass.simpleName}"
                }
                showMorphTargets = false
            }
        )
    }

    if (showBuilder) {
        CharacterCreatorDialog(
            initial = HumanBodyProportions(),
            initialEditableMesh = rootCharacter?.editableMesh,
            onDismiss = { showBuilder = false },
            onApply = { definition, report, editableMesh, anatomicalRig, mandibleState, _, materialModel ->
                runCatching {
                    val mesh = editableMesh ?: error("Character generation returned no editable skin mesh.")
                    val isolated = GameObjectScene()
                    val root = isolated.create(GameObjectType.CHARACTER, definition.name)
                    isolated.setEditableMesh(root.id, mesh)
                    val skinPrimitive = materialModel.primitives.firstOrNull { it.name == "skin" }
                    if (skinPrimitive != null) {
                        root.characterMaterialSet = CharacterPackageSceneImporter.materialSetForPrimitive(skinPrimitive, mesh.indices.size)
                        val material = skinPrimitive.material
                        root.material = MaterialComponent(
                            color = Float3(material.baseColor.x, material.baseColor.y, material.baseColor.z),
                            metallic = material.metallic.coerceIn(0f, 1f),
                            roughness = material.roughness.coerceIn(0f, 1f),
                            emissive = Float3(material.emissive.x, material.emissive.y, material.emissive.z)
                        )
                    }
                    isolated.setCharacterFacialAuthoringData(root.id, definition.facialRig, definition.facialBlendShapes, definition.facialBindMesh)
                    isolated.setAnatomicalFacialAuthoringData(
                        root.id, definition.anatomicalFacialRig, definition.anatomicalFacialBindMesh,
                        definition.anatomicalFacialPose, definition.anatomicalFacialActionUnits
                    )
                    anatomicalRig?.let { isolated.setAutoRigComponent(root.id, it) }
                    mandibleState?.let { isolated.setMandibleAuthoringState(root.id, it) }
                    materialModel.primitives.filter { it.name != "skin" }.forEach { primitive ->
                        val child = isolated.create(GameObjectType.CUBE, primitive.name, root.id)
                        isolated.setEditableMesh(child.id, CharacterPackageSceneImporter.editableMeshFromPrimitive(primitive))
                        child.characterMaterialSet = CharacterPackageSceneImporter.materialSetForPrimitive(primitive)
                        val material = primitive.material
                        child.material = MaterialComponent(
                            color = Float3(material.baseColor.x, material.baseColor.y, material.baseColor.z),
                            metallic = material.metallic.coerceIn(0f, 1f),
                            roughness = material.roughness.coerceIn(0f, 1f),
                            emissive = Float3(material.emissive.x, material.emissive.y, material.emissive.z)
                        )
                    }
                    selectedCharacterId = root.id
                    commandResult = null
                    commitDocument(isolated.document(), "Built '${definition.name}' in a private Character Creator scene: ${report.vertexCount} vertices, ${report.triangleCount} triangles. The live game scene was not touched.")
                    viewportSequence++
                    viewportCommand = Triple("FRAME_ALL", null, viewportSequence)
                }.onFailure {
                    status = "Character build was rolled back; the existing editing session is unchanged: ${it.message ?: it.javaClass.simpleName}"
                }
                showBuilder = false
            }
        )
    }
}
