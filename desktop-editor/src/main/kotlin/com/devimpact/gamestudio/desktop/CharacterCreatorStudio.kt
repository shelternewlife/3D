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
import java.util.UUID
import javax.swing.JOptionPane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
    val commandHistory = remember { mutableStateListOf<String>() }
    val history = remember { mutableStateListOf<GameObjectSceneDocument>(emptyDocument) }
    var historyIndex by remember { mutableIntStateOf(0) }

    val documentStore = remember { CharacterCreatorDocumentStore() }
    var documentId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var documentName by remember { mutableStateOf("Untitled Character") }
    var documentCreatedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var documentFile by remember { mutableStateOf<File?>(null) }
    var documentRevision by remember { mutableLongStateOf(0L) }
    var documentSavedRevision by remember { mutableLongStateOf(0L) }
    var showVersionHistory by remember { mutableStateOf(false) }
    var recoveryCandidate by remember { mutableStateOf<CharacterCreatorRecoveryCandidate?>(null) }


    fun commitDocument(document: GameObjectSceneDocument, message: String) {
        while (history.size > historyIndex + 1) history.removeAt(history.lastIndex)
        history.add(document)
        historyIndex = history.lastIndex
        sceneDocument = document
        documentRevision++
        status = message
    }

    fun undo() {
        if (historyIndex <= 0) return
        historyIndex--
        sceneDocument = history[historyIndex]
        documentRevision++
        selectedCharacterId = sceneDocument.objects.firstOrNull { it.type == GameObjectType.CHARACTER && it.parentId == null }?.id
        status = "Undid the previous character-scoped operation."
    }

    fun redo() {
        if (historyIndex >= history.lastIndex) return
        historyIndex++
        sceneDocument = history[historyIndex]
        documentRevision++
        selectedCharacterId = sceneDocument.objects.firstOrNull { it.type == GameObjectType.CHARACTER && it.parentId == null }?.id
        status = "Redid the character-scoped operation."
    }

    fun applyNaturalLanguageCommand(raw: String) {
        val selectedId = selectedCharacterId
        val isolated = GameObjectScene(sceneDocument)
        val result = CharacterNaturalLanguageCommandEngine.execute(raw, isolated, selectedId)
        commandResult = CharacterStudioCommandResult(result.accepted, result.message)
        commandHistory.add(0, raw.trim() + " — " + result.message)
        while (commandHistory.size > 20) commandHistory.removeAt(commandHistory.lastIndex)
        status = result.message
        if (result.accepted) {
            commitDocument(isolated.document(), result.message)
            viewportSequence++
            viewportCommand = Triple("FRAME_SELECTED", selectedId, viewportSequence)
        }
    }
    fun saveTo(target: File): Boolean {
        return runCatching {
            val manifest = documentStore.save(target, sceneDocument, documentId, documentName, documentCreatedAt)
            documentFile = target.canonicalFile
            documentName = manifest.documentName
            documentSavedRevision = documentRevision
            status = "Saved '${manifest.documentName}' to ${target.canonicalPath}."
        }.fold(onSuccess = { true }, onFailure = {
            status = "Document save failed; the previous file was preserved: ${it.message ?: it.javaClass.simpleName}"
            false
        })
    }

    fun chooseSaveAs(): Boolean {
        val chooser = JFileChooser().apply {
            dialogTitle = "Save Character Creator Document"
            selectedFile = File("${documentName.replace(Regex("[^A-Za-z0-9._-]"), "_")}.gcreator")
            fileFilter = FileNameExtensionFilter("GPlatform Character Creator document (*.gcreator)", "gcreator")
        }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return false
        var target = chooser.selectedFile
        if (!target.name.endsWith(".gcreator", ignoreCase = true)) target = File(target.parentFile, target.name + ".gcreator")
        if (target.exists() && JOptionPane.showConfirmDialog(
                null, "Replace the selected document? A verified backup will be created first.",
                "Confirm Save As", JOptionPane.YES_NO_OPTION
            ) != JOptionPane.YES_OPTION) return false
        return saveTo(target)
    }

    fun saveDocument(): Boolean = documentFile?.let(::saveTo) ?: chooseSaveAs()

    fun mayDiscardCurrentChanges(): Boolean {
        if (documentRevision == documentSavedRevision) return true
        return when (JOptionPane.showConfirmDialog(
            null, "The current Character Creator document has unsaved changes. Save them before continuing?",
            "Unsaved Character Document", JOptionPane.YES_NO_CANCEL_OPTION
        )) {
            JOptionPane.YES_OPTION -> saveDocument()
            JOptionPane.NO_OPTION -> { documentStore.clearRecoveries(documentId); true }
            else -> false
        }
    }

    fun openDocument() {
        if (!mayDiscardCurrentChanges()) return
        val chooser = JFileChooser().apply {
            dialogTitle = "Open Character Creator Document"
            fileFilter = FileNameExtensionFilter("GPlatform Character Creator document (*.gcreator)", "gcreator")
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return
        runCatching { documentStore.load(chooser.selectedFile) }.onSuccess { loaded ->
            sceneDocument = loaded.scene
            documentId = loaded.manifest.documentId
            documentName = loaded.manifest.documentName
            documentCreatedAt = loaded.manifest.createdAtMillis
            documentFile = chooser.selectedFile.canonicalFile
            documentRevision++
            documentSavedRevision = documentRevision
            history.clear()
            history.add(sceneDocument)
            historyIndex = 0
            selectedCharacterId = sceneDocument.objects.firstOrNull { it.type == GameObjectType.CHARACTER && it.parentId == null }?.id
            status = "Opened and checksum-verified '${documentName}'."
            viewportSequence++
            viewportCommand = Triple("FRAME_ALL", null, viewportSequence)
        }.onFailure {
            status = "Document was not opened; no current session data was changed: ${it.message ?: it.javaClass.simpleName}"
        }
    }

    fun createNewDocument() {
        if (!mayDiscardCurrentChanges()) return
        sceneDocument = GameObjectScene().document()
        selectedCharacterId = null
        documentId = UUID.randomUUID().toString()
        documentName = "Untitled Character"
        documentCreatedAt = System.currentTimeMillis()
        documentFile = null
        documentRevision = 0L
        documentSavedRevision = 0L
        history.clear()
        history.add(sceneDocument)
        historyIndex = 0
        status = "Created a new isolated Character Creator document."
    }

    val rootCharacter = sceneDocument.objects.firstOrNull { it.id == selectedCharacterId && it.type == GameObjectType.CHARACTER && it.parentId == null }
    val canUndo = historyIndex > 0
    val canRedo = historyIndex < history.lastIndex

    LaunchedEffect(Unit) {
        recoveryCandidate = withContext(Dispatchers.IO) { documentStore.listRecoveries().firstOrNull() }
    }
    LaunchedEffect(documentId) {
        while (true) {
            delay(60_000)
            if (documentRevision > documentSavedRevision && sceneDocument.objects.isNotEmpty()) {
                val snapshot = sceneDocument
                runCatching {
                    withContext(Dispatchers.IO) { documentStore.autosave(documentId, documentName, snapshot, documentCreatedAt) }
                }.onFailure { status = "Periodic autosave failed: ${it.message ?: it.javaClass.simpleName}" }
            }
        }
    }
    LaunchedEffect(documentId, documentRevision, documentSavedRevision) {
        if (documentRevision > documentSavedRevision && sceneDocument.objects.isNotEmpty()) {
            delay(1800)
            val snapshot = sceneDocument
            val revision = documentRevision
            runCatching {
                withContext(Dispatchers.IO) {
                    documentStore.autosave(documentId, documentName, snapshot, documentCreatedAt)
                }
            }.onSuccess {
                if (revision == documentRevision) status = "Autosaved recovery checkpoint for '${documentName}'."
            }.onFailure {
                status = "Autosave failed; the original document remains untouched: ${it.message ?: it.javaClass.simpleName}"
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF171A20)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("CHARACTER CREATOR", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text("Isolated character authoring workspace", style = MaterialTheme.typography.bodySmall, color = Color(0xFFADB7C5))
            }
            OutlinedButton(onClick = { createNewDocument() }) { Text("New") }
            OutlinedButton(onClick = { openDocument() }) { Text("Open") }
            Button(onClick = { saveDocument() }, enabled = rootCharacter != null) { Text("Save") }
            OutlinedButton(onClick = { chooseSaveAs() }, enabled = rootCharacter != null) { Text("Save As") }
            OutlinedButton(onClick = { showVersionHistory = true }, enabled = rootCharacter != null) { Text("Versions") }
            OutlinedButton(onClick = { showBuilder = true }) { Text(if (rootCharacter == null) "Create / Import Character" else "Edit Character Definition") }
            OutlinedButton(onClick = { undo() }, enabled = canUndo) { Text("Undo") }
            OutlinedButton(onClick = { redo() }, enabled = canRedo) { Text("Redo") }
        }
        HorizontalDivider(color = Color(0xFF343B46))
        DockingWorkspace(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            panelDefinitions = listOf(
                DockPanelSpec("hierarchy", "Scene Hierarchy") {
                    Column(Modifier.fillMaxSize().background(Color(0xFF202630)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("CHARACTER HIERARCHY", color = Color.White, style = MaterialTheme.typography.titleSmall)
                        if (sceneDocument.objects.isEmpty()) Text("No character loaded.", color = Color(0xFFADB7C5))
                        else sceneDocument.objects.forEach { item ->
                            val selected = item.id == selectedCharacterId
                            TextButton(onClick = { if (item.type == GameObjectType.CHARACTER && item.parentId == null) selectedCharacterId = item.id },
                                modifier = Modifier.fillMaxWidth(),
                                colors = if (selected) ButtonDefaults.textButtonColors(containerColor = Color(0xFF34465D)) else ButtonDefaults.textButtonColors()) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(item.name, color = Color.White, maxLines = 1)
                                    Text(if (item.parentId == null) "Character root" else "Attached component", color = Color(0xFFADB7C5), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text("SESSION", color = Color.White, style = MaterialTheme.typography.labelLarge)
                        Text(if (rootCharacter == null) "Empty" else "Character isolated", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                    }
                },
                DockPanelSpec("viewport", "3D Viewport") {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(rootCharacter?.name ?: "3D Character Viewport", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(onClick = { viewportSequence++; viewportCommand = Triple("FRAME_ALL", null, viewportSequence) }) { Text("Frame All") }
                                OutlinedButton(onClick = {
                                    selectedCharacterId?.let { id -> viewportSequence++; viewportCommand = Triple("FRAME_SELECTED", id, viewportSequence) }
                                }, enabled = rootCharacter != null) { Text("Focus") }
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF0D1117))) {
                            EmbeddedPreview(spec = null, gameObjectScene = sceneDocument, characterCommand = null, audioCommand = null,
                                viewportCommand = viewportCommand, runCommand = null, sceneOnly = true, editorCameraControls = true,
                                selectedObjectId = selectedCharacterId,
                                onSceneChange = { changed -> if (changed != sceneDocument) commitDocument(changed, "Committed character mesh edit to the isolated sculpting session.") },
                                onSelectObject = { id ->
                                    val selected = sceneDocument.objects.firstOrNull { it.id == id }
                                    if (selected?.type == GameObjectType.CHARACTER && selected.parentId == null) selectedCharacterId = id
                                })
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF202630))) {
                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("NATURAL LANGUAGE COMMAND EDITOR", color = Color.White, style = MaterialTheme.typography.titleSmall)
                                OutlinedTextField(value = commandText, onValueChange = { commandText = it }, modifier = Modifier.fillMaxWidth(),
                                    minLines = 2, maxLines = 4, placeholder = { Text("Example: make the character 10% taller") },
                                    label = { Text("Describe a character-only change") })
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(commandResult?.description ?: "Commands are validated against the currently implemented capabilities.",
                                        color = if (commandResult?.accepted == false) Color(0xFFFFB4AB) else Color(0xFFADB7C5),
                                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    Button(onClick = { applyNaturalLanguageCommand(commandText) }, enabled = rootCharacter != null && commandText.isNotBlank()) { Text("Apply Command") }
                                }
                                commandResult?.intent?.let { intent ->
                                    Text("Parsed intent: " + intent.domain + " / " + intent.operation + " / " + intent.target +
                                        if (intent.side == "both") "" else " (" + intent.side + ")",
                                        color = Color(0xFF8FC7FF), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                },
                DockPanelSpec("properties", "Properties Inspector") {
                    Column(Modifier.fillMaxSize().background(Color(0xFF202630)).padding(10.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("PROPERTIES", color = Color.White, style = MaterialTheme.typography.titleSmall)
                        if (rootCharacter == null) Text("Create or import a character to inspect its properties.", color = Color(0xFFADB7C5))
                        else {
                            Text(rootCharacter.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Text("Type: \${rootCharacter.type}", color = Color(0xFFADB7C5))
                            Text("Position: \${rootCharacter.transform.position}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                            Text("Rotation: \${rootCharacter.transform.rotationDegrees}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                            Text("Scale: \${rootCharacter.transform.scale}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                            Text("Mesh vertices: \${rootCharacter.editableMesh?.vertices?.size ?: 0}", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                            Text("Components: mesh=\${rootCharacter.mesh != null}, material=\${rootCharacter.material != null}, rig=\${rootCharacter.autoRig != null}",
                                color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                        }
                        Divider(color = Color(0xFF343B46))
                        Text("TOOLS", color = Color.White, style = MaterialTheme.typography.titleSmall)
                        Text("Move / Rotate / Scale are available through the viewport inspector and typed commands. Advanced sculpt, facial and material operations are exposed by the existing Character Definition editor where supported.",
                            color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { showBuilder = true }, modifier = Modifier.fillMaxWidth()) { Text("Open Character Tools") }
                        OutlinedButton(onClick = { showMorphTargets = true }, enabled = rootCharacter?.editableMesh != null, modifier = Modifier.fillMaxWidth()) { Text("Morph Targets") }
                        Text("HISTORY", color = Color.White, style = MaterialTheme.typography.titleSmall)
                        history.takeLast(8).forEachIndexed { index, _ ->
                            Text("\${history.size - minOf(8, history.size) + index + 1}. \${if (index == history.takeLast(8).lastIndex) "Current state" else "Character edit"}",
                                color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                        }
                        Text("COMMAND HISTORY", color = Color.White, style = MaterialTheme.typography.titleSmall)
                        if (commandHistory.isEmpty()) Text("No commands executed in this session.", color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
                        else commandHistory.take(8).forEach { entry ->
                            Text(entry, color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall, maxLines = 3)
                        }
                    }
                },
                DockPanelSpec("diagnostics", "Character Validation & Diagnostics") {
                    CharacterValidationDiagnosticsPanel(
                        document = sceneDocument,
                        documentId = documentId,
                        revision = documentRevision,
                        onSelectObject = { id ->
                            val target = sceneDocument.objects.firstOrNull { it.id == id }
                            selectedCharacterId = if (target?.type == GameObjectType.CHARACTER && target.parentId == null) {
                                target.id
                            } else target?.parentId
                        }
                    )
                }
            )
        )
        Text("Document: $documentName • " + (if (documentRevision == documentSavedRevision) "Saved" else "Modified") + (documentFile?.let { " • " + it.name } ?: " • Not saved to a document file"), color = Color(0xFF8FC7FF), style = MaterialTheme.typography.labelSmall)
        Text(status, color = Color(0xFFADB7C5), style = MaterialTheme.typography.bodySmall)
    }


    if (showVersionHistory) {
        CharacterCreatorVersionHistoryDialog(
            store = documentStore,
            documentId = documentId,
            documentName = documentName,
            createdAtMillis = documentCreatedAt,
            currentScene = sceneDocument,
            onRestore = { loaded ->
                sceneDocument = loaded.scene
                documentRevision++
                selectedCharacterId = sceneDocument.objects.firstOrNull { it.type == GameObjectType.CHARACTER && it.parentId == null }?.id
                history.clear()
                history.add(sceneDocument)
                historyIndex = 0
                status = "Restored a previous version. Save the document to make this the official file revision."
                showVersionHistory = false
            },
            onStatus = { status = it },
            onDismiss = { showVersionHistory = false }
        )
    }

    recoveryCandidate?.let { candidate ->
        CharacterCreatorRecoveryDialog(
            candidate = candidate,
            store = documentStore,
            onRestore = { loaded ->
                sceneDocument = loaded.scene
                documentId = loaded.manifest.documentId
                documentName = loaded.manifest.documentName
                documentCreatedAt = loaded.manifest.createdAtMillis
                documentFile = null
                documentStore.clearRecoveries(loaded.manifest.documentId)
                documentRevision++
                documentSavedRevision = documentRevision - 1L
                selectedCharacterId = sceneDocument.objects.firstOrNull { it.type == GameObjectType.CHARACTER && it.parentId == null }?.id
                history.clear()
                history.add(sceneDocument)
                historyIndex = 0
                recoveryCandidate = null
            },
            onDismiss = { recoveryCandidate = null },
            onStatus = { status = it }
        )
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
                    isolated.characterDefinitions = mapOf(root.id to definition)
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
