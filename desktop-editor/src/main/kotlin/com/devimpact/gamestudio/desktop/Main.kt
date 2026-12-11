package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.awt.ComposePanel
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.window.application
import com.devimpact.gamestudio.core.*
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.util.Properties
import java.util.prefs.Preferences
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.JFrame
import javax.swing.SwingUtilities
import javax.swing.JOptionPane

private data class SavedSpecification(val name: String, val file: File, val original: Boolean)
private data class GameProject(val name: String, val directory: File)

private val projectPreferences = Preferences.userNodeForPackage(DevImpactProjectStore::class.java)

private object DevImpactProjectStore {
    fun chooseDirectory(title: String, existingOnly: Boolean = false): File? {
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
            isMultiSelectionEnabled = false
        }
        val result = if (existingOnly) chooser.showOpenDialog(null) else chooser.showSaveDialog(null)
        return if (result == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    fun chooseProjectDirectory(initialDirectory: File?): File? {
        val chooser = JFileChooser().apply {
            dialogTitle = "Open GPlatform project folder"
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
            isMultiSelectionEnabled = false
            initialDirectory?.takeIf { it.isDirectory }?.let { currentDirectory = it }
        }
        return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile.canonicalFile
        } else null
    }

    fun validateProjectDirectory(directory: File): File {
        val root = directory.canonicalFile
        require(root.isDirectory && root.canRead()) { "Select an existing folder that you can read." }
        val specs = File(root, "specifications")
        require(specs.isDirectory) { "This folder is not a GPlatform project: the specifications folder is missing." }
        val hasProjectData = File(root, ".devimpact-game-project").isFile ||
            File(specs, "working-copy.txt").isFile || File(specs, "original.txt").isFile
        require(hasProjectData) { "This folder does not contain a recognizable GPlatform project." }
        return root
    }

    fun createProject(workspace: File, requestedName: String): GameProject {
        require(workspace.isDirectory && workspace.canWrite()) { "Choose a writable workspace folder." }
        val cleanName = requestedName.trim().replace(Regex("[\\\\/:*?\"<>|]+"), "-")
            .replace(Regex("\\s+"), " ").trim().take(80)
        require(cleanName.isNotBlank()) { "Enter a game name." }
        var directory = File(workspace, cleanName)
        var suffix = 2
        while (directory.exists()) { directory = File(workspace, "$cleanName ($suffix)"); suffix++ }
        require(directory.mkdirs()) { "Could not create the game project folder." }

        try {
            File(directory, ".devimpact-game-project").writeText(cleanName, Charsets.UTF_8)
            val specs = File(directory, "specifications")
            require(specs.mkdirs()) { "Could not create specifications folder." }
            File(specs, "original.txt").writeText("", Charsets.UTF_8)
            File(specs, "working-copy.txt").writeText("", Charsets.UTF_8)

            val folderNames = listOf(
                "scenes", "assets/models", "assets/textures", "assets/materials",
                "assets/audio", "assets/animations", "assets/prefabs", "scripts",
                "shaders", "build", "exports"
            )
            folderNames.forEach { relative ->
                val folder = File(directory, relative)
                require(folder.exists() || folder.mkdirs()) { "Could not create project folder: $relative" }
            }

            val initialSceneFile = File(directory, "scenes/main.scene.json")
            GameObjectSceneStore.saveTo(directory, initialSceneFile, GameObjectScene().document())
            File(directory, ".active-scene").writeText(
                "scenes/main.scene.json", Charsets.UTF_8
            )
            projectPreferences.put("lastWorkspaceDirectory", workspace.canonicalPath)
            projectPreferences.put("lastProjectDirectory", directory.canonicalPath)
            projectPreferences.flush()
            return GameProject(cleanName, directory)
        } catch (failure: Exception) {
            runCatching { directory.deleteRecursively() }
            throw IllegalStateException(
                "Project creation was rolled back because its files could not be initialized: ${failure.message}",
                failure
            )
        }
    }

    fun recordRecentProject(directory: File) {
        val canonicalPath = directory.canonicalPath
        val previous = (0 until 20).mapNotNull { projectPreferences.get("recentProject" + it, null) }
        val ordered = (listOf(canonicalPath) + previous).distinctBy { runCatching { File(it).canonicalPath }.getOrDefault(it) }
            .filter { path ->
                runCatching {
                    val candidate = validateProjectDirectory(File(path))
                    candidate.isDirectory
                }.getOrDefault(false)
            }.take(10)
        for (index in 0 until 20) projectPreferences.remove("recentProject" + index)
        ordered.forEachIndexed { index, path -> projectPreferences.put("recentProject" + index, path) }
        projectPreferences.put("lastProjectDirectory", canonicalPath)
        directory.parentFile?.let { projectPreferences.put("lastWorkspaceDirectory", it.canonicalPath) }
        projectPreferences.flush()
    }

    fun recentProjects(): List<File> {
        val stored = (0 until 20).mapNotNull { projectPreferences.get("recentProject" + it, null) }
        val valid = stored.mapNotNull { path ->
            runCatching { validateProjectDirectory(File(path)) }.getOrNull()
        }.distinctBy { it.canonicalPath }.take(10)
        for (index in 0 until 20) projectPreferences.remove("recentProject" + index)
        valid.forEachIndexed { index, file -> projectPreferences.put("recentProject" + index, file.canonicalPath) }
        projectPreferences.flush()
        return valid
    }

    fun removeRecentProject(directory: File) {
        val target = runCatching { directory.canonicalPath }.getOrDefault(directory.absolutePath)
        val remaining = recentProjects().filterNot {
            runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) == target
        }
        for (index in 0 until 20) projectPreferences.remove("recentProject" + index)
        remaining.forEachIndexed { index, file -> projectPreferences.put("recentProject" + index, file.canonicalPath) }
        projectPreferences.flush()
    }

    fun clearRecentProjects() {
        for (index in 0 until 20) projectPreferences.remove("recentProject" + index)
        projectPreferences.flush()
    }

    fun listProjects(workspace: File): List<GameProject> =
        workspace.listFiles { file -> file.isDirectory && File(file, ".devimpact-game-project").isFile }
            ?.mapNotNull { directory ->
                runCatching {
                    GameProject(File(directory, ".devimpact-game-project").readText(Charsets.UTF_8).trim().ifBlank { directory.name }, directory)
                }.getOrNull()
            }?.sortedBy { it.name.lowercase() } ?: emptyList()

    fun saveProject(directory: File, currentPrompt: String) {
        require(directory.exists() || directory.mkdirs()) { "Could not create project folder." }
        val specs = File(directory, "specifications").apply {
            require(exists() || mkdirs()) { "Could not create specifications folder." }
        }
        val original = File(specs, "original.txt")
        if (!original.exists()) original.writeText(currentPrompt, Charsets.UTF_8)
        File(specs, "working-copy.txt").writeText(currentPrompt, Charsets.UTF_8)
        projectPreferences.put("lastProjectDirectory", directory.absolutePath)
        projectPreferences.flush()
    }

    fun saveWorkingCopy(directory: File, prompt: String) {
        val specs = File(directory, "specifications")
        require(specs.exists() || specs.mkdirs()) { "Project folder is not writable." }
        File(specs, "working-copy.txt").writeText(prompt, Charsets.UTF_8)
    }

    fun saveVersion(directory: File, name: String, prompt: String): SavedSpecification {
        val specs = File(directory, "specifications/versions")
        require(specs.exists() || specs.mkdirs()) { "Could not create versions folder." }
        val base = name.trim().replace(Regex("[^A-Za-z0-9\\u0600-\\u06FF_-]+"), "-")
            .trim('-', '_').take(60).ifBlank { "revision" }
        var file = File(specs, "$base.txt")
        var suffix = 2
        while (file.exists()) {
            file = File(specs, "$base-$suffix.txt")
            suffix++
        }
        file.writeText(prompt, Charsets.UTF_8)
        return SavedSpecification(file.nameWithoutExtension, file, false)
    }

    fun loadProject(directory: File): Pair<String, List<SavedSpecification>> {
        val specs = File(directory, "specifications")
        require(specs.isDirectory) { "This folder does not contain a saved GPlatform project." }
        val original = File(specs, "original.txt")
        if (!File(directory, ".devimpact-game-project").exists()) {
            File(directory, ".devimpact-game-project").writeText(directory.name, Charsets.UTF_8)
        }
        val working = File(specs, "working-copy.txt")
        val versions = mutableListOf<SavedSpecification>()
        if (original.isFile) versions += SavedSpecification("Original specifications", original, true)
        File(specs, "versions").listFiles { f -> f.isFile && f.extension.equals("txt", true) }
            ?.sortedBy { it.lastModified() }
            ?.forEach { versions += SavedSpecification(it.nameWithoutExtension, it, false) }
        val prompt = if (working.isFile) working.readText(Charsets.UTF_8)
            else if (original.isFile) original.readText(Charsets.UTF_8) else ""
        return prompt to versions
    }

    fun read(snapshot: SavedSpecification): String = snapshot.file.readText(Charsets.UTF_8)
}

fun main() {
    ConsoleLogCapture.install()
    val previousExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        ConsoleLogStore.error("Uncaught", "Thread ${thread.name}: ${throwable.stackTraceToString()}")
        previousExceptionHandler?.uncaughtException(thread, throwable)
    }
    ConsoleLogStore.info("Startup", "GPlatform process started.")
    // Enable Compose/Swing interop blending before creating the Compose window.
    // The embedded LWJGL AWTGLCanvas is a heavyweight Swing surface; without
    // blending it is painted above Compose dialogs and blocks their controls.
    System.setProperty("compose.interop.blending", "true")
    application {
        var fullScreen by remember { mutableStateOf(false) }
        val windowState = rememberWindowState()
        Window(onCloseRequest = ::exitApplication, title = "GPlatform", state = windowState) {
            DevImpactEditorTheme {
                EditorScreen(
                    onExit = ::exitApplication,
                    isFullScreen = fullScreen,
                    onToggleFullScreen = {
                        fullScreen = !fullScreen
                        windowState.placement = if (fullScreen) WindowPlacement.Fullscreen else WindowPlacement.Floating
                    }
                )
            }
        }
    }
}

@Composable
private fun EditorScreen(onExit: () -> Unit, isFullScreen: Boolean, onToggleFullScreen: () -> Unit) {
    val initialPrompt = "Create a futuristic endless runner in a neon city with three lanes. " +
        "The player can jump, slide, and move left or right. Add trains and barriers, " +
        "glowing coins, buildings, and a starting speed of 9.5."
    var source by remember { mutableStateOf(initialPrompt) }
    var textSelection by remember { mutableStateOf(TextRange(0, 0)) }
    val specificationFocusRequester = remember { FocusRequester() }
    var undoIndex by remember { mutableIntStateOf(0) }
    val undoHistory = remember { mutableStateListOf(initialPrompt) }
    var historyDomain by remember { mutableStateOf("TEXT") }
    var autoSaveEdits by remember { mutableStateOf(projectPreferences.getBoolean("edit.autoSave", true)) }
    var confirmSceneDeletion by remember { mutableStateOf(projectPreferences.getBoolean("scene.confirmDeletion", true)) }
    var restoreLastProject by remember { mutableStateOf(projectPreferences.getBoolean("startup.restoreLastProject", true)) }
    var showPreferencesDialog by remember { mutableStateOf(false) }
    var showAdMobSettingsDialog by remember { mutableStateOf(false) }
    var showShortcutsDialog by remember { mutableStateOf(false) }
    var showAnatomyProportionsDialog by remember { mutableStateOf(false) }
    var showMorphTargetsDialog by remember { mutableStateOf(false) }
    var showCharacterCreatorDialog by remember { mutableStateOf(false) }
    var spec by remember { mutableStateOf(runCatching { PromptParser.parse(initialPrompt) }.getOrNull()) }
    var status by remember { mutableStateOf("Save your project to preserve the original specification and every later version.") }
    var projectDirectory by remember { mutableStateOf<File?>(null) }
    var workspaceDirectory by remember { mutableStateOf<File?>(null) }
    val gameProjects = remember { mutableStateListOf<GameProject>() }
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    val savedSpecifications = remember { mutableStateListOf<SavedSpecification>() }
    var showVersionNameDialog by remember { mutableStateOf(false) }
    var newVersionName by remember { mutableStateOf("") }
    var selectedSnapshot by remember { mutableStateOf<SavedSpecification?>(null) }
    var snapshotText by remember { mutableStateOf("") }
    var showAndroidToolchainManager by remember { mutableStateOf(false) }
    var projectSettingsSection by remember { mutableStateOf<String?>(null) }
    var gameObjectScene by remember { mutableStateOf(GameObjectSceneDocument()) }
    val sceneUndoHistory = remember { mutableStateListOf(gameObjectScene) }
    var sceneUndoIndex by remember { mutableIntStateOf(0) }
    var sceneClipboard by remember { mutableStateOf<List<GameObject>?>(null) }
    var clipboardDomain by remember { mutableStateOf("TEXT") }
    var selectedGameObjectId by remember { mutableStateOf<String?>(null) }
    var showGameObjectEditor by remember { mutableStateOf(false) }
    var showAssetManager by remember { mutableStateOf(false) }
    var assetManagerStartImport by remember { mutableStateOf(false) }
    var assetManagerStartCreateMaterial by remember { mutableStateOf(false) }
    var assetManagerStartCreateTexture by remember { mutableStateOf(false) }
    var assetManagerStartCreateShader by remember { mutableStateOf(false) }
    var assetManagerStartCreateScript by remember { mutableStateOf(false) }
    var assetManagerStartCreateAnimation by remember { mutableStateOf(false) }
    var assetManagerStartCreatePrefab by remember { mutableStateOf(false) }
    var assetManagerStartCreateAudio by remember { mutableStateOf(false) }
    var showAssetBrowser by remember { mutableStateOf(false) }
    var showAnimationTimeline by remember { mutableStateOf(false) }
    var showTerrainAudioWorkshop by remember { mutableStateOf(false) }
    var showGameplayAuthoring by remember { mutableStateOf(false) }
    var showGameplayScriptEditor by remember { mutableStateOf(false) }
    var showGameplayPluginManager by remember { mutableStateOf(false) }
    var showProjectBrowser by remember { mutableStateOf(false) }
    var showProjectVersionHistory by remember { mutableStateOf(false) }
    var showToolsWorkbench by remember { mutableStateOf(false) }
    var helpTopic by remember { mutableStateOf<String?>(null) }
    var activeToolsTool by remember { mutableStateOf("Tool Manager") }
    var showSceneManager by remember { mutableStateOf(false) }
    var showLightingDialog by remember { mutableStateOf(false) }
    var showEnvironmentDialog by remember { mutableStateOf(false) }
    var showEnvironmentAssetEditor by remember { mutableStateOf(false) }
    var showVehicleEditorDialog by remember { mutableStateOf(false) }
    var showWeaponEditorDialog by remember { mutableStateOf(false) }
    var showMilitaryCommandDialog by remember { mutableStateOf(false) }
    var showMilitaryFieldEquipmentDialog by remember { mutableStateOf(false) }
    var showFieldOperationsDialog by remember { mutableStateOf(false) }
    var showGridSettingsDialog by remember { mutableStateOf(false) }
    var showBuildManager by remember { mutableStateOf(false) }
    var showGPlatformEmulatorSystem by remember { mutableStateOf(false) }
    var buildManagerInitialAction by remember { mutableStateOf<String?>(null) }
    var activeSceneFile by remember { mutableStateOf<File?>(null) }
    var viewportCommand by remember { mutableStateOf<Triple<String, String?, Long>?>(null) }
    var viewportCommandSequence by remember { mutableStateOf(0L) }
    var characterPreviewCommand by remember { mutableStateOf<Triple<String, String, Long>?>(null) }
    var characterCommandSequence by remember { mutableStateOf(0L) }
    var audioPreviewCommand by remember { mutableStateOf<Triple<String, String, Long>?>(null) }
    var audioCommandSequence by remember { mutableStateOf(0L) }
    var runCommand by remember { mutableStateOf<Triple<String, String?, Long>?>(null) }
    var runCommandSequence by remember { mutableStateOf(0L) }
    var runtimeMetrics by remember { mutableStateOf(RuntimeMetrics()) }
    var showRunPreviewDialog by remember { mutableStateOf(false) }
    var showGameViewDialog by remember { mutableStateOf(false) }
    var showSceneView by remember { mutableStateOf(false) }
    var show3DViewportDialog by remember { mutableStateOf(false) }
    var showCreate3DObjectDialog by remember { mutableStateOf(false) }
    var selectedPrimitiveType by remember { mutableStateOf(GameObjectType.CUBE) }
    var simulationEnabled by remember { mutableStateOf(true) }
    var debugModeEnabled by remember { mutableStateOf(false) }
    var performanceMonitorEnabled by remember { mutableStateOf(true) }
    var frameRateMonitorEnabled by remember { mutableStateOf(true) }
    var runtimeDiagnosticsEnabled by remember { mutableStateOf(false) }
    val auxiliaryWindows = remember { mutableStateMapOf<String, JFrame>() }
    var auxiliaryWindowSequence by remember { mutableIntStateOf(0) }

    var sceneUndoAction by remember { mutableStateOf<() -> Unit>({}) }
    var sceneRedoAction by remember { mutableStateOf<() -> Unit>({}) }
    var createGameObjectAction by remember { mutableStateOf<(GameObjectType) -> Unit>({}) }
    var playAction by remember { mutableStateOf<() -> Unit>({}) }
    var pauseAction by remember { mutableStateOf<() -> Unit>({}) }
    var stopAction by remember { mutableStateOf<() -> Unit>({}) }
    var restartAction by remember { mutableStateOf<() -> Unit>({}) }
    var runCommandAction by remember { mutableStateOf<(String) -> Unit>({}) }
    var sceneUpdateAction by remember { mutableStateOf<(GameObjectSceneDocument) -> Unit>({}) }

    fun openAuxiliaryWindow(requestedKind: String) {
        val kind = if (requestedKind == "New Window") {
            auxiliaryWindowSequence += 1
            "Window ${auxiliaryWindowSequence}"
        } else requestedKind
        val existing = auxiliaryWindows[kind]
        if (existing != null && existing.isDisplayable) {
            existing.isVisible = true
            existing.toFront()
            existing.requestFocus()
            return
        }
        val panel = ComposePanel()
        panel.setContent {
            DevImpactEditorTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        kind == "Scene Window" -> Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("SCENE EDITOR", style = MaterialTheme.typography.titleMedium)
                                    Text(activeSceneFile?.name ?: "Unsaved Scene", style = MaterialTheme.typography.bodySmall)
                                }
                                Text("${gameObjectScene.objects.size} objects", style = MaterialTheme.typography.labelMedium)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(onClick = { createGameObjectAction(GameObjectType.CUBE) }) { Text("＋ Cube") }
                                OutlinedButton(onClick = { createGameObjectAction(GameObjectType.SPHERE) }) { Text("＋ Sphere") }
                                OutlinedButton(onClick = { createGameObjectAction(GameObjectType.LIGHT) }) { Text("＋ Light") }
                                OutlinedButton(onClick = { sceneUndoAction() }, enabled = sceneUndoIndex > 0) { Text("Undo") }
                                OutlinedButton(onClick = { sceneRedoAction() }, enabled = sceneUndoIndex < sceneUndoHistory.lastIndex) { Text("Redo") }
                            }
                            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(Modifier.width(250.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text("HIERARCHY", style = MaterialTheme.typography.labelLarge)
                                    if (gameObjectScene.objects.isEmpty()) Text("Scene is empty. Add an object to begin.")
                                    gameObjectScene.objects.forEach { obj ->
                                        val isSelected = obj.id == selectedGameObjectId
                                        OutlinedButton(
                                            onClick = {
                                                selectedGameObjectId = obj.id
                                                viewportCommandSequence += 1
                                                viewportCommand = Triple("FRAME_SELECTED", obj.id, viewportCommandSequence)
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = if (isSelected) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ButtonDefaults.outlinedButtonColors()
                                        ) {
                                            Column(Modifier.fillMaxWidth()) {
                                                Text(obj.name, style = MaterialTheme.typography.bodyMedium)
                                                Text(obj.type.toString() + if (obj.active) " • Active" else " • Inactive", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("SCENE VIEWPORT", style = MaterialTheme.typography.labelLarge)
                                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            OutlinedButton(onClick = { viewportCommandSequence += 1; viewportCommand = Triple("FRAME_ALL", null, viewportCommandSequence) }) { Text("Frame All") }
                                            OutlinedButton(onClick = {
                                                val id = selectedGameObjectId
                                                if (id != null) { viewportCommandSequence += 1; viewportCommand = Triple("FRAME_SELECTED", id, viewportCommandSequence) }
                                            }, enabled = selectedGameObjectId != null) { Text("Frame Selected") }
                                            OutlinedButton(onClick = { showGameObjectEditor = true }, enabled = selectedGameObjectId != null) { Text("Inspector") }
                                        }
                                    }
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        EmbeddedPreview(spec, gameObjectScene, characterPreviewCommand, audioPreviewCommand, viewportCommand, runCommand, { runtimeMetrics = it }, debugModeEnabled, sceneOnly = true, editorCameraControls = true, selectedObjectId = selectedGameObjectId, onSceneChange = { sceneUpdateAction(it) }, onSelectObject = { selectedGameObjectId = it })
                                    }
                                    val selected = gameObjectScene.objects.firstOrNull { it.id == selectedGameObjectId }
                                    Text(if (selected == null) "No object selected" else "${selected.name}  |  Position ${selected.transform.position}  |  Scale ${selected.transform.scale}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Scene changes are written through the active scene store when a project is open.", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { showGameObjectEditor = true }) { Text("Open full Inspector") }
                            }
                        }
                        kind == "Game Window" -> Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column {
                                    Text("GAME WINDOW", style = MaterialTheme.typography.titleLarge)
                                    Text(projectDirectory?.name ?: "Current unsaved scene", style = MaterialTheme.typography.bodySmall)
                                }
                                val stateColor = when (runtimeMetrics.state) {
                                    "PLAYING" -> Color(0xFF43A047)
                                    "PAUSED" -> Color(0xFFFFB300)
                                    "STOPPED" -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> MaterialTheme.colorScheme.primary
                                }
                                Text(runtimeMetrics.state, color = stateColor, style = MaterialTheme.typography.titleMedium)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(onClick = { playAction() }) { Text("Play") }
                                OutlinedButton(onClick = { pauseAction() }) { Text("Pause") }
                                OutlinedButton(onClick = { stopAction() }) { Text("Stop") }
                                OutlinedButton(onClick = { restartAction() }) { Text("Restart") }
                                OutlinedButton(onClick = {
                                    viewportCommandSequence += 1
                                    viewportCommand = Triple("FRAME_ALL", null, viewportCommandSequence)
                                }) { Text("Frame Scene") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    simulationEnabled = !simulationEnabled
                                    runCommandAction(if (simulationEnabled) "SIMULATION_ON" else "SIMULATION_OFF")
                                }) { Text(if (simulationEnabled) "Simulation: ON" else "Simulation: OFF") }
                                OutlinedButton(onClick = {
                                    debugModeEnabled = !debugModeEnabled
                                    runCommandAction(if (debugModeEnabled) "DEBUG_ON" else "DEBUG_OFF")
                                }) { Text(if (debugModeEnabled) "Debug: ON" else "Debug: OFF") }
                                Text("Objects: ${gameObjectScene.objects.size}", modifier = Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodyMedium)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Card(Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("FPS", style = MaterialTheme.typography.labelMedium); Text(if (runtimeMetrics.fps > 0f) "%.1f".format(runtimeMetrics.fps) else "--", style = MaterialTheme.typography.headlineSmall) } }
                                Card(Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Frame time", style = MaterialTheme.typography.labelMedium); Text("%.2f ms".format(runtimeMetrics.frameTimeMs), style = MaterialTheme.typography.headlineSmall) } }
                                Card(Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Elapsed", style = MaterialTheme.typography.labelMedium); Text("%.1f s".format(runtimeMetrics.elapsedSeconds), style = MaterialTheme.typography.headlineSmall) } }
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                EmbeddedPreview(spec, gameObjectScene, characterPreviewCommand, audioPreviewCommand, viewportCommand, runCommand, { runtimeMetrics = it }, debugModeEnabled)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Renderer: ${runtimeMetrics.renderer}", style = MaterialTheme.typography.bodySmall)
                                Text("Active objects: ${runtimeMetrics.activeObjectCount}/${runtimeMetrics.objectCount}", style = MaterialTheme.typography.bodySmall)
                            }
                            Text("Elapsed simulation: %.2f s  •  ${runtimeMetrics.state}".format(runtimeMetrics.elapsedSeconds), style = MaterialTheme.typography.bodySmall)
                        }
                        kind.startsWith("Window ") -> {
                            var detachedSource by remember { mutableStateOf(source) }
                            LaunchedEffect(source) { detachedSource = source }
                            Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column {
                                        Text("DETACHED EDITOR WORKSPACE", style = MaterialTheme.typography.titleMedium)
                                        Text(projectDirectory?.name ?: "Unsaved workspace", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(kind, style = MaterialTheme.typography.labelMedium)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(onClick = {
                                        val parsed = runCatching { PromptParser.parse(detachedSource) }
                                        parsed.onSuccess { document ->
                                            val validationIssues = document.validate()
                                            if (validationIssues.isNotEmpty()) {
                                                status = "Cannot apply detached editor text: " + validationIssues.joinToString("; ")
                                            } else {
                                                source = detachedSource
                                                spec = document
                                                projectDirectory?.let { directory ->
                                                    runCatching { DevImpactProjectStore.saveWorkingCopy(directory, detachedSource) }
                                                        .onFailure { status = "Detached editor applied, but autosave failed: " + (it.message ?: it.javaClass.simpleName) }
                                                }
                                                status = "Changes from $kind applied to the main editor and preview."
                                            }
                                        }.onFailure { status = "Cannot apply detached editor text: " + (it.message ?: it.javaClass.simpleName) }
                                    }) { Text("Apply to Main Editor") }
                                    OutlinedButton(onClick = { detachedSource = source }) { Text("Reload Main Text") }
                                    OutlinedButton(onClick = { runCommandAction("PLAY") }) { Text("Play") }
                                    OutlinedButton(onClick = { runCommandAction("PAUSE") }) { Text("Pause") }
                                    OutlinedButton(onClick = { runCommandAction("STOP") }) { Text("Stop") }
                                }
                                Text("Game specification", style = MaterialTheme.typography.titleSmall)
                                OutlinedTextField(value = detachedSource, onValueChange = { detachedSource = it }, modifier = Modifier.fillMaxWidth().weight(0.42f), label = { Text("Editable project specification") }, minLines = 5)
                                Text("Live 3D preview", style = MaterialTheme.typography.titleSmall)
                                Box(Modifier.weight(0.58f).fillMaxWidth()) {
                                    EmbeddedPreview(spec, gameObjectScene, characterPreviewCommand, audioPreviewCommand, viewportCommand, runCommand, { runtimeMetrics = it }, debugModeEnabled)
                                }
                            }
                        }
                        kind == "Inspector Window" -> GameObjectEditorPanel(
                            scene = gameObjectScene,
                            selectedId = selectedGameObjectId,
                            onSelect = { selectedGameObjectId = it },
                            onSceneChange = { sceneUpdateAction(it) },
                            canUndoScene = sceneUndoIndex > 0,
                            canRedoScene = sceneUndoIndex < sceneUndoHistory.lastIndex,
                            onUndoScene = { sceneUndoAction() },
                            onRedoScene = { sceneRedoAction() },
                            onCharacterCommand = { id, command ->
                                characterCommandSequence += 1
                                characterPreviewCommand = Triple(id, command, characterCommandSequence)
                            },
                            onAudioCommand = { id, command ->
                                audioCommandSequence += 1
                                audioPreviewCommand = Triple(id, command, audioCommandSequence)
                            },
                            onClose = { auxiliaryWindows[kind]?.isVisible = false },
                            embedded = true
                        )
                        kind == "Console Window" -> ConsoleDialog()
                        kind == "Frame Rate Monitor Window" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val fps = runtimeMetrics.fps
                            val frameMs = runtimeMetrics.frameTimeMs
                            val targetFrameMs = 1000f / 60f
                            val frameStatus = when {
                                runtimeMetrics.state == "STOPPED" || runtimeMetrics.state == "PAUSED" -> "WAITING FOR GAME PLAYBACK"
                                fps >= 55f -> "GOOD — TARGET 60 FPS"
                                fps >= 30f -> "ACCEPTABLE — BELOW 60 FPS"
                                else -> "LOW FRAME RATE"
                            }
                            Text("FRAME RATE MONITOR", style = MaterialTheme.typography.titleLarge)
                            Text(if (fps > 0f) "%.1f".format(fps) else "--", style = MaterialTheme.typography.displayLarge)
                            Text("Frames per second (FPS)", style = MaterialTheme.typography.titleMedium)
                            Text(frameStatus, style = MaterialTheme.typography.titleMedium)
                            Divider()
                            Text("Frame time: %.2f ms".format(frameMs))
                            Text("60 FPS budget: %.2f ms".format(targetFrameMs))
                            Text("Frame budget used: %.0f%%".format(if (targetFrameMs > 0f) (frameMs / targetFrameMs * 100f).coerceAtLeast(0f) else 0f))
                            Text("Runtime state: ${runtimeMetrics.state}")
                            Text("Renderer: ${runtimeMetrics.renderer}")
                            Text("Elapsed game time: %.2f s".format(runtimeMetrics.elapsedSeconds))
                            Text("Scene objects: ${runtimeMetrics.activeObjectCount}/${runtimeMetrics.objectCount}")
                            Text("Measurement updates are received directly from the active OpenGL preview.")
                        }
                        kind == "Runtime Diagnostics Window" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val memory = Runtime.getRuntime()
                            val usedHeapMb = (memory.totalMemory() - memory.freeMemory()) / 1048576
                            val committedHeapMb = memory.totalMemory() / 1048576
                            val maxHeapMb = memory.maxMemory() / 1048576
                            Text("RUNTIME DIAGNOSTICS", style = MaterialTheme.typography.titleLarge)
                            Text("Runtime state: ${runtimeMetrics.state}", style = MaterialTheme.typography.titleMedium)
                            Text("Renderer: ${runtimeMetrics.renderer}")
                            Text("Graphics diagnostics: ${runtimeMetrics.diagnostics}")
                            Divider()
                            Text("FRAME TIMING", style = MaterialTheme.typography.titleMedium)
                            Text("FPS: %.1f".format(runtimeMetrics.fps))
                            Text("Frame time: %.3f ms".format(runtimeMetrics.frameTimeMs))
                            Text("Elapsed simulation time: %.2f s".format(runtimeMetrics.elapsedSeconds))
                            Divider()
                            Text("SCENE", style = MaterialTheme.typography.titleMedium)
                            Text("Active objects: ${runtimeMetrics.activeObjectCount}")
                            Text("Total objects: ${runtimeMetrics.objectCount}")
                            Divider()
                            Text("JVM MEMORY", style = MaterialTheme.typography.titleMedium)
                            Text("Used heap: $usedHeapMb MiB")
                            Text("Committed heap: $committedHeapMb MiB")
                            Text("Maximum heap: $maxHeapMb MiB")
                            Text("Available processors: ${Runtime.getRuntime().availableProcessors()}")
                            Divider()
                            Text("DIAGNOSTIC STATUS", style = MaterialTheme.typography.titleMedium)
                            Text(when {
                                runtimeMetrics.state == "STOPPED" -> "Game runtime is stopped. Start playback to collect live frame measurements."
                                runtimeMetrics.state == "PAUSED" -> "Game runtime is paused. Rendering diagnostics remain available; simulation time is frozen."
                                runtimeMetrics.fps <= 0f -> "Waiting for valid frame measurements from the OpenGL preview."
                                runtimeMetrics.fps < 30f -> "Warning: frame rate is below 30 FPS."
                                runtimeMetrics.fps < 55f -> "Notice: frame rate is below the 60 FPS target."
                                else -> "No frame-rate threshold warning detected."
                            })
                        }
                        kind == "Profiler Window" -> {
                            data class Sample(val time: String, val fps: Float, val frameMs: Float, val heapMb: Long, val cpuPercent: Float?, val threads: Int, val gcCount: Long, val gcMs: Long)
                            val samples = remember { mutableStateListOf<Sample>() }
                            val runtime = Runtime.getRuntime()
                            val memoryBean = java.lang.management.ManagementFactory.getMemoryMXBean()
                            val threadBean = java.lang.management.ManagementFactory.getThreadMXBean()
                            val gcBeans = java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()
                            val usedHeapMb = (runtime.totalMemory() - runtime.freeMemory()) / 1048576
                            val committedHeapMb = runtime.totalMemory() / 1048576
                            val maxHeapMb = runtime.maxMemory() / 1048576
                            val cpuPercent = runCatching {
                                val bean = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean
                                bean?.processCpuLoad?.takeIf { it >= 0.0 }?.times(100.0)?.toFloat()
                            }.getOrNull()
                            val validFps = samples.map { it.fps }.filter { it > 0f }
                            val averageFps = validFps.average().takeIf { !it.isNaN() } ?: 0.0
                            val peakFps = validFps.maxOrNull() ?: 0f
                            val averageFrame = samples.map { it.frameMs }.filter { it > 0f }.average().takeIf { !it.isNaN() } ?: 0.0
                            LaunchedEffect(Unit) {
                                while (true) {
                                    val used = (runtime.totalMemory() - runtime.freeMemory()) / 1048576
                                    val cpu = runCatching {
                                        val bean = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean
                                        bean?.processCpuLoad?.takeIf { it >= 0.0 }?.times(100.0)?.toFloat()
                                    }.getOrNull()
                                    samples.add(Sample(java.time.LocalTime.now().toString().take(8), runtimeMetrics.fps, runtimeMetrics.frameTimeMs, used, cpu, threadBean.threadCount, gcBeans.sumOf { it.collectionCount.coerceAtLeast(0) }, gcBeans.sumOf { it.collectionTime.coerceAtLeast(0) }))
                                    while (samples.size > 120) samples.removeAt(0)
                                    kotlinx.coroutines.delay(1000)
                                }
                            }
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("RUNTIME PROFILER", style = MaterialTheme.typography.titleLarge)
                                    Text("${samples.size}/120 samples", style = MaterialTheme.typography.labelMedium)
                                }
                                Text("Runtime: ${runtimeMetrics.state}  •  Renderer: ${runtimeMetrics.renderer}")
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Card(Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("FPS", style = MaterialTheme.typography.labelMedium); Text(if (runtimeMetrics.fps > 0f) "%.1f".format(runtimeMetrics.fps) else "--", style = MaterialTheme.typography.headlineSmall); Text("Avg %.1f • Peak %.1f".format(averageFps, peakFps), style = MaterialTheme.typography.bodySmall) } }
                                    Card(Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Frame time", style = MaterialTheme.typography.labelMedium); Text("%.2f ms".format(runtimeMetrics.frameTimeMs), style = MaterialTheme.typography.headlineSmall); Text("Avg %.2f ms".format(averageFrame), style = MaterialTheme.typography.bodySmall) } }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Card(Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Heap used", style = MaterialTheme.typography.labelMedium); Text("$usedHeapMb MiB", style = MaterialTheme.typography.headlineSmall); Text("Committed $committedHeapMb / $maxHeapMb MiB", style = MaterialTheme.typography.bodySmall) } }
                                    Card(Modifier.weight(1f)) { Column(Modifier.padding(10.dp)) { Text("Process CPU", style = MaterialTheme.typography.labelMedium); Text(cpuPercent?.let { "%.1f%%".format(it) } ?: "N/A", style = MaterialTheme.typography.headlineSmall); Text("Threads: ${threadBean.threadCount}", style = MaterialTheme.typography.bodySmall) } }
                                }
                                Text("SCENE / RENDER", style = MaterialTheme.typography.titleMedium)
                                Text("Elapsed: %.2f s  •  Active objects: %d/%d".format(runtimeMetrics.elapsedSeconds, runtimeMetrics.activeObjectCount, runtimeMetrics.objectCount))
                                Text("Graphics: ${runtimeMetrics.diagnostics}")
                                Text("GARBAGE COLLECTION", style = MaterialTheme.typography.titleMedium)
                                Text("Collections: ${gcBeans.sumOf { it.collectionCount.coerceAtLeast(0) }}  •  Time: ${gcBeans.sumOf { it.collectionTime.coerceAtLeast(0) }} ms")
                                Text("FPS HISTORY (1 sample / second)", style = MaterialTheme.typography.titleMedium)
                                if (samples.isEmpty()) Text("Collecting first performance sample…")
                                samples.takeLast(40).forEach { sample ->
                                    val bars = "▮".repeat((sample.fps / 3f).toInt().coerceIn(0, 30))
                                    Text("${sample.time}  ${bars.ifBlank { "—" }}  ${"%.1f".format(sample.fps)} FPS  •  ${sample.heapMb} MiB", style = MaterialTheme.typography.bodySmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { samples.clear() }) { Text("Clear Samples") }
                                    Button(onClick = {
                                        val header = "time,fps,frame_ms,heap_mb,cpu_percent,threads,gc_count,gc_ms"
                                        val rows = samples.map { "${it.time},${it.fps},${it.frameMs},${it.heapMb},${it.cpuPercent ?: ""},${it.threads},${it.gcCount},${it.gcMs}" }
                                        val chooser = JFileChooser().apply { dialogTitle = "Export profiler samples"; selectedFile = File("devimpact-profiler.csv"); fileFilter = FileNameExtensionFilter("CSV files", "csv") }
                                        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching { chooser.selectedFile.writeText((listOf(header) + rows).joinToString("\n"), Charsets.UTF_8) }
                                            .onSuccess { ConsoleLogStore.info("Profiler", "Exported ${samples.size} profiler samples to ${chooser.selectedFile.absolutePath}") }
                                            .onFailure { ConsoleLogStore.error("Profiler", "Profiler export failed: ${it.message}") }
                                    }) { Text("Export CSV") }
                                }
                                Text("Sampling uses live renderer metrics and JVM management beans. Process CPU is shown only when the current JVM exposes it.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        kind == "Asset Window" -> {
                            var refreshAssets by remember { mutableIntStateOf(0) }
                            var selectedAssetPath by remember { mutableStateOf<String?>(null) }
                            var assetFilter by remember { mutableStateOf("") }
                            var newFolderName by remember { mutableStateOf("") }
                            var assetMessage by remember { mutableStateOf("Select an asset to inspect, open, reveal or remove it.") }
                            val project = projectDirectory
                            val assetRoot = project?.let { File(it, "assets") }
                            val allAssets = remember(project, refreshAssets) {
                                assetRoot?.takeIf { it.isDirectory }?.walkTopDown()?.filter { file ->
                                    file.isFile && !file.name.endsWith(".asset.json") && !file.name.endsWith(".texture.json") && !file.name.endsWith(".audio.json") && !file.name.endsWith(".shader.json")
                                }?.sortedBy { it.relativeTo(assetRoot).invariantSeparatorsPath.lowercase() }?.toList().orEmpty()
                            }
                            val visibleAssets = allAssets.filter { file ->
                                val relative = runCatching { file.relativeTo(assetRoot!!).invariantSeparatorsPath }.getOrDefault(file.name)
                                relative.contains(assetFilter, ignoreCase = true)
                            }
                            val selectedAsset = allAssets.firstOrNull { it.relativeTo(assetRoot!!).invariantSeparatorsPath == selectedAssetPath }
                            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column {
                                        Text("PROJECT ASSET BROWSER", style = MaterialTheme.typography.titleLarge)
                                        Text(project?.name ?: "No project opened", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text("${visibleAssets.size} / ${allAssets.size} files", style = MaterialTheme.typography.labelMedium)
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(onClick = {
                                        if (project == null) assetMessage = "Open a project before importing assets."
                                        else {
                                            val chooser = JFileChooser().apply { dialogTitle = "Import project assets"; isMultiSelectionEnabled = true; fileSelectionMode = JFileChooser.FILES_ONLY }
                                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                                val imported = ProjectAssetPipeline.importFiles(project, chooser.selectedFiles.toList())
                                                refreshAssets++; selectedAssetPath = imported.firstOrNull()?.relativeTo(assetRoot!!)?.invariantSeparatorsPath
                                                assetMessage = "Imported ${imported.size} asset(s) into assets/imported."
                                            }.onFailure { assetMessage = "Import failed: ${it.message}" }
                                        }
                                    }) { Text("Import Files…") }
                                    OutlinedButton(onClick = { refreshAssets++ }) { Text("Refresh") }
                                    OutlinedButton(onClick = {
                                        if (project == null) assetMessage = "Open a project before reimporting."
                                        else runCatching { ProjectAssetPipeline.reimportAll(project) }.onSuccess { report ->
                                            refreshAssets++; assetMessage = "Reimport scan: ${report.scanned} scanned, ${report.refreshed} refreshed, ${report.failed} failed. " + report.details.take(3).joinToString(" | ")
                                        }.onFailure { assetMessage = "Reimport failed: ${it.message}" }
                                    }) { Text("Reimport / Validate") }
                                }
                                OutlinedTextField(value = assetFilter, onValueChange = { assetFilter = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Filter by file or folder name") })
                                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Column(Modifier.weight(1.1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (project == null) Text("Open a project to browse and manage its assets.")
                                        else if (visibleAssets.isEmpty()) Text(if (allAssets.isEmpty()) "No assets yet. Use Import Files to add files." else "No assets match this filter.")
                                        visibleAssets.forEach { file ->
                                            val relative = file.relativeTo(assetRoot!!).invariantSeparatorsPath
                                            val isSelected = relative == selectedAssetPath
                                            OutlinedButton(onClick = { selectedAssetPath = relative }, modifier = Modifier.fillMaxWidth(), colors = if (isSelected) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ButtonDefaults.outlinedButtonColors()) {
                                                Column(Modifier.fillMaxWidth()) {
                                                    Text(file.name, maxLines = 1)
                                                    Text(relative, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                    Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        Text("ASSET DETAILS", style = MaterialTheme.typography.titleMedium)
                                        if (selectedAsset == null) Text("Choose a file from the asset list.")
                                        else {
                                            Text(selectedAsset.name, style = MaterialTheme.typography.titleSmall)
                                            Text(selectedAsset.relativeTo(assetRoot!!).invariantSeparatorsPath)
                                            Text("Type: ${selectedAsset.extension.uppercase().ifBlank { "Unknown" }}")
                                            Text("Size: ${selectedAsset.length()} bytes")
                                            Text("Modified: ${java.time.Instant.ofEpochMilli(selectedAsset.lastModified())}")
                                            Text("Readable: ${selectedAsset.canRead()} • Writable: ${selectedAsset.canWrite()}")
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Button(onClick = { runCatching { java.awt.Desktop.getDesktop().open(selectedAsset) }.onSuccess { assetMessage = "Opened ${selectedAsset.name} with the system default application." }.onFailure { assetMessage = "Could not open file: ${it.message}" } }) { Text("Open") }
                                                OutlinedButton(onClick = { runCatching { java.awt.Desktop.getDesktop().open(selectedAsset.parentFile) }.onFailure { assetMessage = "Could not reveal file: ${it.message}" } }) { Text("Reveal") }
                                                OutlinedButton(onClick = {
                                                    val confirmed = JOptionPane.showConfirmDialog(null, "Delete ${selectedAsset.name}? This removes the file from the project.", "Delete Asset", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION
                                                    if (confirmed) runCatching {
                                                        val root = assetRoot!!.canonicalFile
                                                        val target = selectedAsset.canonicalFile
                                                        require(target.toPath().startsWith(root.toPath()) && target.isFile) { "Selected file is outside the project assets directory." }
                                                        require(target.delete()) { "Could not delete asset file." }
                                                        listOf(".asset.json", ".texture.json", ".audio.json", ".shader.json").forEach { suffix ->
                                                            val sidecar = File(target.parentFile, target.name + suffix).canonicalFile
                                                            if (sidecar.toPath().startsWith(root.toPath()) && sidecar.isFile) sidecar.delete()
                                                        }
                                                        selectedAssetPath = null; refreshAssets++; assetMessage = "Deleted ${selectedAsset.name} and its generated metadata files."
                                                    }.onFailure { assetMessage = "Delete failed: ${it.message}" }
                                                }) { Text("Delete") }
                                            }
                                        }
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(value = newFolderName, onValueChange = { newFolderName = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("New asset folder") })
                                    OutlinedButton(onClick = {
                                        if (project == null) assetMessage = "Open a project before creating folders."
                                        else runCatching {
                                            val clean = newFolderName.trim().replace(Regex("[\\\\/:*?\"<>|]+"), "-").trim().take(64)
                                            require(clean.isNotBlank()) { "Enter a folder name." }
                                            val root = ProjectAssetPipeline.root(project).canonicalFile
                                            val folder = File(root, clean).canonicalFile
                                            require(folder.toPath().startsWith(root.toPath())) { "Folder path is outside assets." }
                                            require(folder.mkdirs()) { "Folder already exists or could not be created." }
                                            newFolderName = ""; refreshAssets++; assetMessage = "Created assets/${folder.relativeTo(root).invariantSeparatorsPath}."
                                        }.onFailure { assetMessage = "Folder creation failed: ${it.message}" }
                                    }) { Text("Create Folder") }
                                }
                                Text(assetMessage, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        else -> Column(Modifier.fillMaxSize().padding(12.dp)) {
                            Text(kind, style = MaterialTheme.typography.titleMedium)
                            Text("Independent editor window. Choose a dedicated Window command to open a specialized view.")
                        }
                    }
                }
            }
        }
        lateinit var createdFrame: JFrame
        val frame = JFrame(kind).apply {
            defaultCloseOperation = JFrame.DISPOSE_ON_CLOSE
            contentPane.add(panel)
            setSize(850, 620)
            setLocationRelativeTo(null)
            addWindowListener(object : java.awt.event.WindowAdapter() {
                override fun windowClosed(e: java.awt.event.WindowEvent) {
                    if (auxiliaryWindows[kind] === createdFrame) auxiliaryWindows.remove(kind)
                }
            })
            isVisible = true
        }
        createdFrame = frame
        auxiliaryWindows[kind] = frame
    }

    fun tileAuxiliaryWindows() {
        val frames = auxiliaryWindows.entries
            .filter { it.value.isDisplayable && it.value.isVisible }
            .sortedBy { it.key.lowercase() }
            .map { it.value }
        if (frames.isEmpty()) { status = "No visible auxiliary windows are open. Open Scene, Game, Inspector or Console first."; return }
        runCatching {
            val environment = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
            val devices = environment.screenDevices.sortedWith(compareBy({ it.defaultConfiguration.bounds.x }, { it.defaultConfiguration.bounds.y }))
            require(devices.isNotEmpty()) { "No display is available for window tiling." }
            val assignments = devices.associateWith { mutableListOf<JFrame>() }
            frames.forEachIndexed { index, frame -> assignments.getValue(devices[index % devices.size]).add(frame) }
            var placed = 0
            assignments.forEach { (device, screenFrames) ->
                if (screenFrames.isNotEmpty()) {
                    val configuration = device.defaultConfiguration
                    val bounds = configuration.bounds
                    val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
                    val left = bounds.x + insets.left
                    val top = bounds.y + insets.top
                    val usableWidth = (bounds.width - insets.left - insets.right).coerceAtLeast(1)
                    val usableHeight = (bounds.height - insets.top - insets.bottom).coerceAtLeast(1)
                    val aspect = usableWidth.toDouble() / usableHeight.toDouble()
                    val columns = kotlin.math.ceil(kotlin.math.sqrt(screenFrames.size * aspect)).toInt().coerceIn(1, screenFrames.size)
                    val rows = kotlin.math.ceil(screenFrames.size.toDouble() / columns).toInt().coerceAtLeast(1)
                    screenFrames.forEachIndexed { index, frame ->
                        val column = index % columns
                        val row = index / columns
                        val x1 = left + column * usableWidth / columns
                        val x2 = left + (column + 1) * usableWidth / columns
                        val y1 = top + row * usableHeight / rows
                        val y2 = top + (row + 1) * usableHeight / rows
                        frame.extendedState = Frame.NORMAL
                        frame.setBounds(x1, y1, (x2 - x1).coerceAtLeast(1), (y2 - y1).coerceAtLeast(1))
                        frame.isVisible = true
                        placed++
                    }
                }
            }
            frames.lastOrNull()?.toFront()
            status = "Tiled $placed auxiliary windows across ${devices.size} display(s), respecting taskbar/dock insets."
        }.onFailure { error ->
            status = "Window tiling failed: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    fun cascadeAuxiliaryWindows() {
        val frames = auxiliaryWindows.entries
            .filter { it.value.isDisplayable && it.value.isVisible }
            .sortedBy { it.key.lowercase() }
            .map { it.value }
        if (frames.isEmpty()) {
            status = "No visible auxiliary windows are open. Open editor windows before cascading."
            return
        }
        runCatching {
            val devices = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
                .sortedWith(compareBy({ it.defaultConfiguration.bounds.x }, { it.defaultConfiguration.bounds.y }))
            require(devices.isNotEmpty()) { "No display is available for window cascading." }
            val assignments = devices.associateWith { mutableListOf<JFrame>() }
            frames.forEachIndexed { index, frame ->
                assignments.getValue(devices[index % devices.size]).add(frame)
            }
            var arranged = 0
            assignments.forEach { (device, screenFrames) ->
                if (screenFrames.isNotEmpty()) {
                    val configuration = device.defaultConfiguration
                    val bounds = configuration.bounds
                    val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
                    val left = bounds.x + insets.left
                    val top = bounds.y + insets.top
                    val workWidth = (bounds.width - insets.left - insets.right).coerceAtLeast(1)
                    val workHeight = (bounds.height - insets.top - insets.bottom).coerceAtLeast(1)
                    val count = screenFrames.size
                    val step = 34
                    val visibleStripX = (step * (count - 1)).coerceAtMost((workWidth / 3).coerceAtLeast(0))
                    val visibleStripY = (step * (count - 1)).coerceAtMost((workHeight / 3).coerceAtLeast(0))
                    val windowWidth = (workWidth - visibleStripX).coerceAtLeast(1)
                    val windowHeight = (workHeight - visibleStripY).coerceAtLeast(1)
                    screenFrames.forEachIndexed { index, frame ->
                        val offset = index * step
                        val x = left + offset.coerceAtMost((workWidth - 1).coerceAtLeast(0))
                        val y = top + offset.coerceAtMost((workHeight - 1).coerceAtLeast(0))
                        frame.extendedState = Frame.NORMAL
                        frame.isVisible = true
                        frame.setBounds(
                            x.coerceAtMost(left + workWidth - 1),
                            y.coerceAtMost(top + workHeight - 1),
                            windowWidth.coerceAtMost((left + workWidth - x).coerceAtLeast(1)),
                            windowHeight.coerceAtMost((top + workHeight - y).coerceAtLeast(1))
                        )
                        arranged++
                    }
                }
            }
            frames.lastOrNull()?.let { it.toFront(); it.requestFocus() }
            status = "Cascaded ${arranged} auxiliary windows across ${devices.size} display(s), with title bars visible."
        }.onFailure { error ->
            status = "Window cascading failed: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    fun restoreDefaultWindows() {
        runCatching {
            // Dispose every detached/custom window first so the default workspace is deterministic.
            auxiliaryWindows.values.toList().forEach { frame ->
                runCatching { frame.isVisible = false }
                runCatching { frame.dispose() }
            }
            auxiliaryWindows.clear()

            val defaults = listOf("Scene Window", "Game Window", "Inspector Window", "Console Window")
            defaults.forEach { openAuxiliaryWindow(it) }

            val frames = defaults.mapNotNull { kind ->
                auxiliaryWindows[kind]?.takeIf { it.isDisplayable }
            }
            require(frames.size == defaults.size) {
                "Could not create all four default editor windows."
            }

            val device = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
            val configuration = device.defaultConfiguration
            val bounds = configuration.bounds
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
            val left = bounds.x + insets.left
            val top = bounds.y + insets.top
            val workWidth = (bounds.width - insets.left - insets.right).coerceAtLeast(2)
            val workHeight = (bounds.height - insets.top - insets.bottom).coerceAtLeast(2)
            val cellWidth = workWidth / 2
            val cellHeight = workHeight / 2

            frames.forEachIndexed { index, frame ->
                val column = index % 2
                val row = index / 2
                val x = left + column * cellWidth
                val y = top + row * cellHeight
                val width = if (column == 0) cellWidth else workWidth - cellWidth
                val height = if (row == 0) cellHeight else workHeight - cellHeight
                frame.extendedState = Frame.NORMAL
                frame.isVisible = true
                frame.setBounds(x, y, width.coerceAtLeast(1), height.coerceAtLeast(1))
            }
            frames.firstOrNull()?.let { it.toFront(); it.requestFocus() }
            status = "Restored the default workspace: Scene, Game, Inspector and Console in a 2 × 2 layout. Custom detached windows were closed."
        }.onFailure { error ->
            status = "Restoring default windows failed: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    fun resetEditorLayout() {
        // Restore the built-in two-pane editor without touching project or scene data.
        auxiliaryWindows.values.toList().forEach { frame -> runCatching { frame.dispose() } }
        auxiliaryWindows.clear()

        showPreferencesDialog = false
        showShortcutsDialog = false
        showAndroidToolchainManager = false
        projectSettingsSection = null
        showNewProjectDialog = false
        showVersionNameDialog = false
        selectedSnapshot = null
        showSceneManager = false
        showBuildManager = false
        showRunPreviewDialog = false
        showGameViewDialog = false
        showSceneView = false
        show3DViewportDialog = false
        showGameObjectEditor = false
        showAssetManager = false
        assetManagerStartImport = false
        assetManagerStartCreateMaterial = false
        assetManagerStartCreateTexture = false
        assetManagerStartCreateShader = false
        showAssetBrowser = false
        showAnimationTimeline = false
        showProjectBrowser = false
        showToolsWorkbench = false
        helpTopic = null

        simulationEnabled = true
        debugModeEnabled = false
        performanceMonitorEnabled = true
        frameRateMonitorEnabled = true
        runtimeDiagnosticsEnabled = false
        if (isFullScreen) onToggleFullScreen()

        status = "Editor layout reset. Default specification and live 3D preview are restored; project, scene, and saved files were preserved."
    }

    fun sendRunCommand(action: String) {
        runCommandSequence += 1
        runCommand = Triple(action, null, runCommandSequence)
        status = when (action) {
            "PLAY" -> "Game runtime resumed."
            "PAUSE" -> "Game runtime paused; rendering remains active."
            "STOP" -> "Game runtime stopped and reset to the initial scene state."
            "RESTART" -> "Game runtime restarted from the initial scene state."
            "SIMULATION_ON" -> "Game simulation enabled."
            "SIMULATION_OFF" -> "Game simulation disabled; preview rendering continues."
            "DEBUG_ON" -> "Runtime debug instrumentation enabled."
            "DEBUG_OFF" -> "Runtime debug instrumentation disabled."
            else -> "Runtime command sent: $action"
        }
    }

    fun playGame() {
        showGameViewDialog = true
        sendRunCommand("PLAY")
        ConsoleLogStore.info("Runtime", "Play command sent to the game preview.")
        status = "Game started in Game View. Use Pause, Stop or Restart to control the runtime."
    }

    fun pauseGame() {
        showGameViewDialog = true
        sendRunCommand("PAUSE")
        ConsoleLogStore.info("Runtime", "Pause command sent to the game preview.")
        status = "Pause command sent. Game View will confirm PAUSED when the runtime processes it."
    }

    fun stopGame() {
        showGameViewDialog = true
        sendRunCommand("STOP")
        ConsoleLogStore.info("Runtime", "Stop command sent to the game preview.")
        status = "Stop command sent. The runtime will stop audio and reset the game to its initial state."
    }

    fun restartGame() {
        showGameViewDialog = true
        sendRunCommand("RESTART")
        ConsoleLogStore.info("Runtime", "Restart command sent to the game preview.")
        status = "Restart command sent. The runtime will reset the scene, animation, particles, controllers, audio and elapsed game time, then resume playback."
    }

    fun open3DPreview() {
        viewportCommandSequence += 1
        viewportCommand = Triple("FRAME_ALL", null, viewportCommandSequence)
        showRunPreviewDialog = true
        status = "3D Preview opened with the current scene. The camera is framed to show all scene objects; use the preview controls to run or inspect the scene."
    }

    fun toggleGameSimulation() {
        simulationEnabled = !simulationEnabled
        showRunPreviewDialog = true
        sendRunCommand(if (simulationEnabled) "SIMULATION_ON" else "SIMULATION_OFF")
        status = if (simulationEnabled) "Game simulation enabled. Runtime updates, animation and gameplay time will advance while the game is playing."
            else "Game simulation disabled. Runtime updates, animation and gameplay time are frozen; the 3D preview remains visible."
    }

    fun toggleDebugMode() {
        debugModeEnabled = !debugModeEnabled
        showRunPreviewDialog = true
        sendRunCommand(if (debugModeEnabled) "DEBUG_ON" else "DEBUG_OFF")
        status = if (debugModeEnabled) "Debug Mode enabled. The live 3D preview now uses wireframe rendering and displays runtime instrumentation, graphics API, GPU and frame timing diagnostics."
            else "Debug Mode disabled. Normal filled rendering is restored and the debug overlay is hidden."
    }

    fun openPerformanceMonitor() {
        performanceMonitorEnabled = true
        showRunPreviewDialog = true
        openAuxiliaryWindow("Profiler Window")
        status = "Performance Monitor opened. Live FPS, frame time, elapsed runtime, active scene objects, renderer diagnostics and JVM heap usage are displayed in the Profiler Window."
    }
    fun openFrameRateMonitor() {
        frameRateMonitorEnabled = true
        showRunPreviewDialog = true
        openAuxiliaryWindow("Frame Rate Monitor Window")
        status = "Frame Rate Monitor opened. Live FPS, frame time, 60 FPS frame budget and runtime state are shown using measurements from the active OpenGL preview."
    }

    fun openRuntimeDiagnostics() {
        runtimeDiagnosticsEnabled = true
        showRunPreviewDialog = true
        openAuxiliaryWindow("Runtime Diagnostics Window")
        status = "Runtime Diagnostics opened. Live renderer data, frame timing, scene counts, JVM memory and diagnostic warnings are displayed."
    }

    fun setEditorText(value: String, recordUndo: Boolean = true) {
        if (value == source) return
        historyDomain = "TEXT"
        source = value
        textSelection = TextRange(value.length)
        if (recordUndo) {
            while (undoHistory.size > undoIndex + 1) undoHistory.removeAt(undoHistory.lastIndex)
            undoHistory.add(value)
            if (undoHistory.size > 200) undoHistory.removeAt(0)
            undoIndex = undoHistory.lastIndex
        }
        if (autoSaveEdits) projectDirectory?.let { directory -> runCatching { DevImpactProjectStore.saveWorkingCopy(directory, value) } }
    }
    fun resetEditorHistory(value: String) {
        source = value; textSelection = TextRange(0, 0); undoHistory.clear(); undoHistory.add(value); undoIndex = 0
    }
    fun applyPrompt(prompt: String) {
        resetEditorHistory(prompt)
        try {
            val parsed = PromptParser.parse(prompt)
            if (parsed.validate().isEmpty()) {
                spec = parsed
                status = "Specification loaded. The embedded 3D preview has been updated."
            } else {
                status = "Specification opened. Resolve validation issues before generating the Android project."
            }
        } catch (e: Exception) {
            status = "Specification opened, but parsing needs attention: ${e.message}"
        }
    }

    fun updateGameObjectScene(document: GameObjectSceneDocument) {
        val previous = gameObjectScene.objects.associateBy { it.id }
        val next = if (document.settings.snapToGrid) {
            val step = document.settings.gridSize
            document.copy(objects = document.objects.map { obj ->
                val old = previous[obj.id]
                if (old != null && old.transform.position != obj.transform.position) {
                    val p = obj.transform.position
                    obj.copy(transform = obj.transform.copy(position = Float3(
                        kotlin.math.round(p.x / step) * step,
                        kotlin.math.round(p.y / step) * step,
                        kotlin.math.round(p.z / step) * step
                    )))
                } else obj
            })
        } else document
        if (next != gameObjectScene) {
            while (sceneUndoHistory.size > sceneUndoIndex + 1) sceneUndoHistory.removeAt(sceneUndoHistory.lastIndex)
            sceneUndoHistory.add(next)
            if (sceneUndoHistory.size > 100) sceneUndoHistory.removeAt(0)
            sceneUndoIndex = sceneUndoHistory.lastIndex
        }
        val sceneChanged = next != gameObjectScene
        if (sceneChanged) historyDomain = "SCENE"
        gameObjectScene = next
        val directory = projectDirectory
        if (directory != null) runCatching {
            val target = activeSceneFile ?: File(directory, "scenes/main.scene.json")
            GameObjectSceneStore.saveTo(directory, target, next)
            activeSceneFile = target
            if (sceneChanged) ConsoleLogStore.info("Scene", "Scene saved to ${target.relativeTo(directory).invariantSeparatorsPath}.")
        }.onFailure {
            ConsoleLogStore.error("Scene", "Scene save failed: ${it.message}")
            status = "Scene save failed: ${it.message}"
        }
    }
    fun restoreSceneHistory(index: Int) {
        if (index !in sceneUndoHistory.indices) return
        sceneUndoIndex = index
        gameObjectScene = sceneUndoHistory[index]
        if (selectedGameObjectId !in gameObjectScene.objects.map { it.id }) {
            selectedGameObjectId = gameObjectScene.objects.firstOrNull()?.id
        }
        projectDirectory?.let { directory ->
            runCatching {
                val target = activeSceneFile ?: File(directory, "scenes/main.scene.json")
                GameObjectSceneStore.saveTo(directory, target, gameObjectScene)
                activeSceneFile = target
            }.onFailure { status = "Scene history restore failed: ${it.message}" }
        }
    }
    fun undoSceneEdit() {
        if (sceneUndoIndex > 0) {
            restoreSceneHistory(sceneUndoIndex - 1)
            status = "Scene edit undone."
        } else status = "No scene edit to undo."
    }
    fun redoSceneEdit() {
        if (sceneUndoIndex < sceneUndoHistory.lastIndex) {
            restoreSceneHistory(sceneUndoIndex + 1)
            status = "Scene edit redone."
        } else status = "No scene edit to redo."
    }

    fun createGameObject(type: GameObjectType) {
        try {
            val graph = GameObjectScene(gameObjectScene)
            val previousSelection = selectedGameObjectId?.let(graph::find)
            // An Empty is a transform-only hierarchy node. When an object is selected,
            // create it beneath that object so the new node has an immediate, visible
            // relationship in the Hierarchy instead of appearing as an unrelated root.
            val parentId = if (type == GameObjectType.EMPTY) previousSelection?.id else null
            val created = if (type == GameObjectType.EMPTY_PARENT && previousSelection != null) {
                graph.createEmptyParentFor(previousSelection.id)
            } else {
                graph.create(type, parentId = parentId)
            }
            if (type == GameObjectType.CAMERA) {
                // A newly created camera becomes the active scene camera so Game View
                // immediately renders from this camera instead of silently ignoring it.
                graph.all().filter { it.id != created.id && it.camera?.primary == true }
                    .forEach { existing -> existing.camera = existing.camera?.copy(primary = false) }
                graph.find(created.id)?.camera = created.camera?.copy(primary = true)
            }
            updateGameObjectScene(graph.document())
            selectedGameObjectId = created.id
            showGameObjectEditor = true
            if (type in setOf(GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE, GameObjectType.CAMERA, GameObjectType.LIGHT, GameObjectType.TERRAIN, GameObjectType.CHARACTER, GameObjectType.PARTICLE_SYSTEM)) {
                // Scene objects with a visible mesh or editor gizmo open the viewport
                // and frame the newly created object so creation has an immediate result.
                viewportCommandSequence += 1
                viewportCommand = Triple("FRAME_SELECTED", created.id, viewportCommandSequence)
                show3DViewportDialog = true
                status = when (type) {
                    GameObjectType.SPHERE ->
                        "Created Sphere in the active scene. A spherical Mesh Filter, Mesh Renderer, Material and Sphere Collider are attached; the 3D Viewport is focused on the new sphere and it is selected in the Inspector."
                    GameObjectType.PLANE ->
                        "Created Plane in the active scene. A flat Plane Mesh Filter, Mesh Renderer, Material and Box Collider are attached; the 3D Viewport is focused on the new surface and it is selected in the Inspector. Edit its Transform and Material in the Inspector."
                    GameObjectType.CYLINDER ->
                        "Created Cylinder in the active scene. A Cylinder Mesh Filter, Mesh Renderer, Material and current Box Collider approximation are attached; the 3D Viewport is focused on the new cylinder and it is selected in the Inspector. Edit its Transform and Material in the Inspector."
                    GameObjectType.CAPSULE ->
                        "Created Capsule in the active scene. A Capsule Mesh Filter, Mesh Renderer, Material and Capsule Collider are attached; the 3D Viewport is focused on the new capsule and it is selected in the Inspector. Edit its Transform, Material and Capsule Collider dimensions in the Inspector."
                    GameObjectType.CAMERA ->
                        "Created Camera in the active scene. Its Camera Component is enabled as the Primary Camera; the camera gizmo is visible and framed in the 3D Viewport. Edit Transform, Field of View and clipping planes in the Inspector. Game View now uses this camera."
                    GameObjectType.LIGHT ->
                        "Created Light in the active scene. Its Light Component is active and contributes to scene illumination; the light gizmo is framed in the 3D Viewport. Edit Directional / Point / Spot type, color, intensity, range and Transform in the Inspector. The renderer applies active scene lights (up to the GPU-supported limit)."
                    GameObjectType.TERRAIN ->
                        "Created Terrain in the active scene with a generated height-field mesh, Mesh Filter, Mesh Renderer and editable Material. The 3D Viewport is focused on the new terrain. Edit width, depth, resolution, height amplitude, seed, color and Transform in the Inspector; the preview regenerates the terrain from these settings."
                    GameObjectType.CHARACTER ->
                        "Created a controllable Character in the active scene with a capsule mesh, Mesh Renderer, Material and Capsule Collider. The 3D Viewport is focused on the character. Use the Character controls in Inspector to move left/right/forward/back, jump and reset; edit height, radius, speed, jump height and gravity."
                    GameObjectType.PARTICLE_SYSTEM ->
                        "Created a live Particle System in the active scene. Its emitter continuously spawns particles in the 3D Viewport using the configured capacity, emission rate, lifetime, start speed and gravity. Select it in the Inspector to tune the simulation; change its Transform to move the emitter."
                    else ->
                        "Created Cube in the active scene. Mesh Filter, Mesh Renderer, Material and Box Collider are attached; the 3D Viewport is focused on the new cube and it is selected in the Inspector."
                }
            } else {
                status = when {
                    type == GameObjectType.EMPTY && previousSelection != null ->
                        "Created Empty under ${previousSelection.name}. Its Transform can group and position child objects."
                    type == GameObjectType.EMPTY ->
                        "Created Empty as a root Transform object. It is ready for renaming, positioning, components and child objects."
                    type == GameObjectType.EMPTY_PARENT ->
                        "Created an Empty Parent at the scene root. Select objects and use this command to group them under a transform parent without changing their world-space placement."
                    type == GameObjectType.EMPTY_PARENT && previousSelection != null ->
                        "Created an Empty Parent around ${previousSelection.name}. Its previous world-space transform is preserved; the selected object is now an identity-local child. Move, rotate or scale the parent to control the entire child hierarchy."
                    else -> "Created ${created.name} with ${created.type} component data in the active scene."
                }
            }
        } catch (e: Exception) { status = "Could not create GameObject: ${e.message}" }
    }

    sceneUndoAction = { undoSceneEdit() }
    sceneRedoAction = { redoSceneEdit() }
    createGameObjectAction = { createGameObject(it) }
    playAction = { playGame() }
    pauseAction = { pauseGame() }
    stopAction = { stopGame() }
    restartAction = { restartGame() }
    runCommandAction = { sendRunCommand(it) }
    sceneUpdateAction = { updateGameObjectScene(it) }

    fun saveProjectNow(saveAll: Boolean = false) {
        try {
            var directory = projectDirectory
            if (directory == null) {
                val workspace = DevImpactProjectStore.chooseDirectory("Choose the workspace folder for your new project", existingOnly = true)
                    ?: run { status = "Save cancelled. Choose a workspace to create a project."; return }
                val enteredName = JOptionPane.showInputDialog(null, "Enter a name for the new GPlatform project:", "Save New Project", JOptionPane.PLAIN_MESSAGE)?.trim()
                if (enteredName.isNullOrBlank()) { status = "Save cancelled. A project name is required."; return }
                val created = DevImpactProjectStore.createProject(workspace, enteredName)
                directory = created.directory
                projectDirectory = directory
                GameplayPluginManagerRegistry.activate(directory)
                workspaceDirectory = workspace
                gameProjects.clear()
                gameProjects.addAll(DevImpactProjectStore.listProjects(workspace))
                activeSceneFile = File(directory, "scenes/main.scene.json")
                gameObjectScene = GameObjectSceneStore.readDocument(activeSceneFile!!)
                sceneUndoHistory.clear()
                sceneUndoHistory.add(gameObjectScene)
                sceneUndoIndex = 0
                selectedGameObjectId = gameObjectScene.objects.firstOrNull()?.id
            }
            val projectRoot = DevImpactProjectStore.validateProjectDirectory(directory)
            require(projectRoot.canWrite()) { "The selected project folder is not writable." }
            val scenesRoot = File(projectRoot, "scenes").canonicalFile
            val targetScene = (activeSceneFile ?: File(scenesRoot, "main.scene.json")).canonicalFile
            require(targetScene.toPath().startsWith(scenesRoot.toPath())) { "The active scene must be saved inside this project's scenes folder." }
            require(targetScene.parentFile.exists() || targetScene.parentFile.mkdirs()) { "Could not create the active scene folder." }
            DevImpactProjectStore.saveProject(projectRoot, source)
            GameObjectSceneStore.saveTo(projectRoot, targetScene, gameObjectScene)
            File(projectRoot, ".active-scene").writeText(targetScene.relativeTo(projectRoot.canonicalFile).invariantSeparatorsPath, Charsets.UTF_8)

            var savedSceneCount = 1
            if (saveAll) {
                // Flush every scene document in the project, not only the currently open scene.
                // The active scene is written from the live editor state above; other scene files
                // are loaded and re-serialized so their persisted document data is validated too.
                val sceneFiles = scenesRoot.walkTopDown()
                    .filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
                    .toList()
                sceneFiles.forEach { sceneFile ->
                    val canonicalScene = sceneFile.canonicalFile
                    require(canonicalScene.toPath().startsWith(scenesRoot.toPath())) {
                        "A scene file resolves outside the project's scenes folder: ${sceneFile.name}"
                    }
                    if (canonicalScene != targetScene) {
                        val storedDocument = GameObjectSceneStore.readDocument(canonicalScene)
                        GameObjectSceneStore.saveTo(projectRoot, canonicalScene, storedDocument)
                    }
                    savedSceneCount++
                }
                projectPreferences.flush()
            }

            DevImpactProjectStore.recordRecentProject(projectRoot)
            val savedRevision = ProjectVersionControl(projectRoot).createSnapshot(if (saveAll) "Save All" else "Save")
            activeSceneFile = targetScene
            if (savedSpecifications.none { it.original }) {
                val original = File(projectRoot, "specifications/original.txt")
                savedSpecifications.add(0, SavedSpecification("Original specifications", original, true))
            }
            ConsoleLogStore.info("Project", "Saved project: " + projectRoot.name + ", specifications and active scene: " + targetScene.name)
            status = if (saveAll) {
                "Save All completed: " + projectRoot.name + ". Working specifications, " + savedSceneCount +
                    " scene file(s), active scene marker, settings and revision " + savedRevision.id + " were saved."
            } else {
                "Project saved successfully: " + projectRoot.name + ". Revision " + savedRevision.id + " records the saved project files."
            }
        } catch (e: Exception) {
            ConsoleLogStore.error("Project", "Save failed: " + e.stackTraceToString())
            status = "Could not save project: " + e.message
        }
    }
    fun loadProjectFrom(directory: File) {
        try {
            val validatedDirectory = DevImpactProjectStore.validateProjectDirectory(directory)
            val (prompt, snapshots) = DevImpactProjectStore.loadProject(validatedDirectory)
            val scenesRoot = File(validatedDirectory, "scenes").canonicalFile
            val rememberedScene = File(validatedDirectory, ".active-scene").takeIf { it.isFile }?.readText(Charsets.UTF_8)?.let { File(validatedDirectory, it).canonicalFile }
            activeSceneFile = rememberedScene?.takeIf { it.toPath().startsWith(scenesRoot.toPath()) && it.isFile }
                ?: File(validatedDirectory, "scenes/main.scene.json").takeIf { it.isFile }
            gameObjectScene = activeSceneFile?.let { GameObjectSceneStore.readDocument(it) } ?: GameObjectScene().document()
            sceneUndoHistory.clear()
            sceneUndoHistory.add(gameObjectScene)
            sceneUndoIndex = 0
            selectedGameObjectId = gameObjectScene.objects.firstOrNull()?.id
            projectDirectory = validatedDirectory
            ProjectVersionControl(validatedDirectory).ensureBaseline()
            GameplayPluginManagerRegistry.activate(validatedDirectory)
            val physicsProperties = readProjectSettings(directory)
            PhysicsSettingsRuntime.apply(
                PhysicsSettings(
                    gravityX = physicsProperties.getProperty("physics.gravityX", "0").toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-1000f, 1000f) ?: 0f,
                    gravityY = physicsProperties.getProperty("physics.gravityY", "-9.81").toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-1000f, 1000f) ?: -9.81f,
                    gravityZ = physicsProperties.getProperty("physics.gravityZ", "0").toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-1000f, 1000f) ?: 0f,
                    fixedDelta = physicsProperties.getProperty("physics.fixedDelta", "0.02").toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0.001f, 0.1f) ?: 0.02f,
                    solverIterations = (physicsProperties.getProperty("physics.solverIterations", "8").toIntOrNull() ?: 8).coerceIn(1, 128)
                )
            )
            val frameLimit = (physicsProperties.getProperty("graphics.frameLimit", "60").toIntOrNull() ?: 60).coerceIn(1, 1000)
            val msaaSamples = (physicsProperties.getProperty("graphics.msaaSamples", "4").toIntOrNull() ?: 4)
                .let { if (it in setOf(0, 2, 4, 8)) it else 4 }
            val softwareVsync = physicsProperties.getProperty("graphics.vsync", "true").toBooleanStrictOrNull() ?: true
            GraphicsSettingsRuntime.apply(DesktopGraphicsSettings(frameLimit, softwareVsync, msaaSamples))
            QualitySettingsRuntime.apply(
                DesktopQualitySettings(
                    preset = physicsProperties.getProperty("quality.preset", "high").takeIf { it in setOf("low", "medium", "high", "ultra") } ?: "high"
                )
            )
            AudioSettingsRuntime.apply(
                DesktopAudioSettings(
                    enabled = physicsProperties.getProperty("audio.enabled", "true").toBooleanStrictOrNull() ?: true,
                    masterVolume = physicsProperties.getProperty("audio.master", "1.0").toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
                )
            )
            workspaceDirectory = validatedDirectory.parentFile
            gameProjects.clear()
            gameProjects.addAll(DevImpactProjectStore.listProjects(validatedDirectory.parentFile))
            savedSpecifications.clear()
            savedSpecifications.addAll(snapshots)
            applyPrompt(prompt)
            DevImpactProjectStore.recordRecentProject(validatedDirectory)
            status = "Project loaded from ${validatedDirectory.name} with ${snapshots.size} saved specification version(s)."
        } catch (e: Exception) {
            status = "Could not load project: ${e.message}"
        }
    }

    fun editSceneCommand(command: String) {
        val graph = GameObjectScene(gameObjectScene)
        val selected = selectedGameObjectId?.let(graph::find)
        when (command) {
            "Undo" -> undoSceneEdit()
            "Redo" -> redoSceneEdit()
            "Copy" -> {
                if (selected == null) status = "Select a GameObject in the Hierarchy first."
                else { sceneClipboard = graph.subtree(selected.id); clipboardDomain = "SCENE"; status = "GameObject hierarchy copied." }
            }
            "Cut" -> {
                if (selected == null) status = "Select a GameObject in the Hierarchy first."
                else {
                    sceneClipboard = graph.subtree(selected.id)
                    clipboardDomain = "SCENE"
                    graph.remove(selected.id)
                    updateGameObjectScene(graph.document())
                    selectedGameObjectId = null
                    status = "GameObject hierarchy cut."
                }
            }
            "Paste" -> {
                val source = sceneClipboard
                if (source == null) status = "The scene clipboard is empty."
                else {
                    val newIds = source.associate { it.id to java.util.UUID.randomUUID().toString() }
                    val rootId = source.first().id
                    val parent = source.first().parentId?.takeIf { graph.find(it) != null }
                    val copies = source.map { item ->
                        item.copy(
                            id = newIds.getValue(item.id),
                            name = if (item.id == rootId) item.name + " Copy" else item.name,
                            parentId = if (item.id == rootId) parent else item.parentId?.let { newIds[it] }
                        )
                    }
                    copies.forEach(graph::add)
                    updateGameObjectScene(graph.document())
                    selectedGameObjectId = newIds.getValue(rootId)
                    status = "GameObject hierarchy pasted."
                }
            }
            "Duplicate" -> {
                if (selected == null) {
                    status = "Duplicate failed: select an existing GameObject in the Hierarchy first."
                } else {
                    runCatching {
                        // Duplicate the complete selected subtree with fresh IDs and remapped parent links.
                        val originalSubtree = graph.subtree(selected.id)
                        require(originalSubtree.isNotEmpty()) { "The selected GameObject has no duplicable hierarchy." }
                        val newIds = originalSubtree.associate { it.id to java.util.UUID.randomUUID().toString() }
                        val rootId = selected.id
                        val rootParent = selected.parentId?.takeIf { graph.find(it) != null }
                        val copies = originalSubtree.map { item ->
                            val isRoot = item.id == rootId
                            val transform = if (isRoot) {
                                val position = item.transform.position
                                item.transform.copy(position = Float3(position.x + 1f, position.y, position.z + 1f))
                            } else item.transform
                            item.copy(id = newIds.getValue(item.id), name = if (isRoot) item.name + " Copy" else item.name, parentId = if (isRoot) rootParent else item.parentId?.let { newIds[it] }, transform = transform)
                        }
                        copies.forEach(graph::add)
                        updateGameObjectScene(graph.document())
                        selectedGameObjectId = newIds.getValue(rootId)
                        showGameObjectEditor = true
                        viewportCommandSequence += 1
                        viewportCommand = Triple("FRAME_SELECTED", newIds.getValue(rootId), viewportCommandSequence)
                        status = "Duplicated GameObject hierarchy (${copies.size} object(s)). The independent copy is offset in the scene and selected."
                    }.onFailure {
                        status = "Duplicate failed: ${it.message}"
                        ConsoleLogStore.error("Duplicate", "Could not duplicate GameObject hierarchy: ${it.message}")
                    }
                }
            }
            "Delete" -> {
                if (selected == null) {
                    status = "Delete failed: select an existing GameObject in the Hierarchy first."
                } else {
                    val deletingId = selected.id
                    val deletingName = selected.name
                    val parentId = selected.parentId?.takeIf { graph.find(it) != null }
                    val subtreeSize = graph.subtree(deletingId).size
                    val confirmation = if (confirmSceneDeletion) JOptionPane.showConfirmDialog(
                        null,
                        "Delete \"$deletingName\" and its $subtreeSize object(s) from the active scene? This cannot be undone outside Undo.",
                        "Confirm GameObject Deletion",
                        JOptionPane.YES_NO_OPTION,
                        JOptionPane.WARNING_MESSAGE
                    ) else JOptionPane.YES_OPTION
                    if (confirmation == JOptionPane.YES_OPTION) {
                        runCatching {
                            require(graph.find(deletingId) != null) { "The selected GameObject no longer exists." }
                            graph.remove(deletingId)
                            val updatedScene = graph.document()
                            require(updatedScene.objects.none { it.id == deletingId }) { "The GameObject was not removed from the scene graph." }
                            updateGameObjectScene(updatedScene)
                            selectedGameObjectId = parentId?.takeIf { id -> updatedScene.objects.any { it.id == id } }
                                ?: updatedScene.objects.firstOrNull()?.id
                            selectedGameObjectId?.let { remainingId ->
                                viewportCommandSequence += 1
                                viewportCommand = Triple("FRAME_SELECTED", remainingId, viewportCommandSequence)
                            }
                            status = "Deleted \"$deletingName\" and its $subtreeSize object(s) from the active scene. Use Undo to restore them."
                        }.onFailure {
                            status = "Delete failed: ${it.message}"
                            ConsoleLogStore.error("Delete", "Could not delete GameObject hierarchy: ${it.message}")
                        }
                    } else {
                        status = "Delete cancelled; the scene was not changed."
                    }
                }
            }
            "Replace" -> {
                if (selected == null) status = "Select a GameObject in the Hierarchy first."
                else {
                    val options = GameObjectType.values().map { it.name.replace('_', ' ') }.toTypedArray()
                    val choice = JOptionPane.showInputDialog(
                        null, "Replace selected GameObject with:", "Replace GameObject",
                        JOptionPane.PLAIN_MESSAGE, null, options, selected.type.name.replace('_', ' ')
                    ) as? String
                    val selectedIndex = choice?.let { options.indexOf(it) } ?: -1
                    val type = selectedIndex.takeIf { it >= 0 }?.let { GameObjectType.values()[it] }
                    if (type != null) {
                        runCatching {
                            graph.replace(selected.id, type)
                            updateGameObjectScene(graph.document())
                            selectedGameObjectId = selected.id
                            status = "GameObject replaced with $type; compatible components and transform were retained."
                        }.onFailure { status = "Replace failed: ${it.message}" }
                    }
                }
            }
        }
    }

    fun editCommand(command: String, sceneContext: Boolean = false) {
        val selectionStart = minOf(textSelection.start, textSelection.end).coerceIn(0, source.length)
        val selectionEnd = maxOf(textSelection.start, textSelection.end).coerceIn(0, source.length)
        val hasSelectedText = selectionEnd > selectionStart
        val hasSelectedSceneObject = selectedGameObjectId?.let { id ->
            GameObjectScene(gameObjectScene).find(id) != null
        } == true
        val sceneHistoryCanHandleCommand = when (command) {
            "Undo" -> sceneUndoIndex > 0
            "Redo" -> sceneUndoIndex < sceneUndoHistory.lastIndex
            // Copy/Cut use the scene only when no text is selected. Paste follows the
            // domain of the most recent successful Copy/Cut operation.
            "Copy", "Cut" -> !hasSelectedText && hasSelectedSceneObject
            "Paste" -> clipboardDomain == "SCENE" && sceneClipboard != null
            else -> command in setOf("Duplicate", "Delete", "Replace")
        }
        val textHistoryCanHandleCommand = when (command) {
            "Undo" -> undoIndex > 0
            "Redo" -> undoIndex < undoHistory.lastIndex
            else -> false
        }
        // Undo/Redo follow the domain of the most recently edited document. This prevents
        // an older scene redo entry from stealing a redo intended for specification text,
        // and falls back to the other history only when the preferred history has no entry.
        val preferSceneHistory = historyDomain == "SCENE"
        val useSceneHistory = if (command == "Undo" || command == "Redo") {
            if (preferSceneHistory) sceneHistoryCanHandleCommand
            else !textHistoryCanHandleCommand && sceneHistoryCanHandleCommand
        } else sceneHistoryCanHandleCommand
        if (sceneContext && showGameObjectEditor && useSceneHistory) {
            editSceneCommand(command)
            return
        }
        val start = minOf(textSelection.start, textSelection.end).coerceIn(0, source.length)
        val end = maxOf(textSelection.start, textSelection.end).coerceIn(0, source.length)
        val selected = source.substring(start, end)
        when (command) {
            "Undo" -> if (undoIndex > 0) {
                undoIndex--; source = undoHistory[undoIndex]; textSelection = TextRange(source.length)
                projectDirectory?.let { if (autoSaveEdits) runCatching { DevImpactProjectStore.saveWorkingCopy(it, source) } }
                runCatching { spec = PromptParser.parse(source) }; status = "Undo completed."
            } else status = "Nothing to undo."
            "Redo" -> if (undoIndex < undoHistory.lastIndex) {
                undoIndex++; source = undoHistory[undoIndex]; textSelection = TextRange(source.length)
                projectDirectory?.let { if (autoSaveEdits) runCatching { DevImpactProjectStore.saveWorkingCopy(it, source) } }
                runCatching { spec = PromptParser.parse(source) }; status = "Redo completed."
            } else status = "Nothing to redo."
            "Copy", "Cut" -> if (selected.isEmpty()) status = "Select text first." else try { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(selected), null); clipboardDomain = "TEXT"; if (command == "Cut") setEditorText(source.removeRange(start, end)); status = command + " completed." } catch (e: Exception) { status = command + " failed: " + e.message }
            "Paste" -> try { val clipboard = Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String; if (clipboard == null) status = "Clipboard does not contain text." else { setEditorText(source.replaceRange(start, end, clipboard)); textSelection = TextRange(start + clipboard.length); status = "Paste completed." } } catch (e: Exception) { status = "Paste failed: " + e.message }
            "Duplicate" -> if (selected.isEmpty()) status = "Select text to duplicate." else { setEditorText(source.substring(0, end) + selected + source.substring(end)); textSelection = TextRange(end, end + selected.length); status = "Selection duplicated." }
            "Delete" -> if (selected.isEmpty()) status = "Select text to delete." else { setEditorText(source.removeRange(start, end)); status = "Selected text deleted." }
            "Select All" -> {
                textSelection = TextRange(0, source.length)
                specificationFocusRequester.requestFocus()
                status = if (source.isEmpty()) "The specification is empty; there is no text to select."
                    else "Selected all ${source.length} characters in the game specification. You can now copy, cut or replace the selection."
            }
            "Find" -> {
                val query = JOptionPane.showInputDialog(
                    null,
                    "Enter the exact text to find in the game specification:",
                    "Find",
                    JOptionPane.QUESTION_MESSAGE
                )
                if (query != null && query.isNotEmpty()) {
                    // Continue after the current selection, then wrap to the beginning.
                    val searchFrom = maxOf(textSelection.start, textSelection.end)
                        .coerceIn(0, source.length)
                    val nextMatch = source.indexOf(query, searchFrom)
                    val matchIndex = if (nextMatch >= 0) nextMatch else source.indexOf(query)
                    if (matchIndex >= 0) {
                        textSelection = TextRange(matchIndex, matchIndex + query.length)
                        specificationFocusRequester.requestFocus()
                        val occurrence = Regex(Regex.escape(query)).findAll(source).count { it.range.first <= matchIndex }
                        status = "Found occurrence $occurrence at character ${matchIndex + 1}; the matching text is selected."
                    } else {
                        status = "No exact match found in the game specification."
                    }
                } else if (query != null) {
                    status = "Find cancelled: enter text to search for."
                }
            }
            "Replace" -> {
                val query = JOptionPane.showInputDialog(
                    null, "Enter the exact text to find:", "Replace", JOptionPane.QUESTION_MESSAGE
                )
                if (query != null && query.isNotEmpty()) {
                    val replacement = JOptionPane.showInputDialog(
                        null, "Replace each occurrence with:", "Replace", JOptionPane.QUESTION_MESSAGE
                    )
                    if (replacement != null) {
                        val matches = Regex(Regex.escape(query)).findAll(source).toList()
                        if (matches.isEmpty()) {
                            status = "No exact match found; the specification was not changed."
                        } else if (replacement == query) {
                            status = "Replacement text is identical to the search text; nothing changed."
                        } else {
                            val confirmation = JOptionPane.showConfirmDialog(
                                null,
                                "Replace all ${matches.size} occurrence(s) of the selected search text? This change can be undone with Undo.",
                                "Confirm Replace All",
                                JOptionPane.YES_NO_OPTION,
                                JOptionPane.QUESTION_MESSAGE
                            )
                            if (confirmation == JOptionPane.YES_OPTION) {
                                val firstMatch = matches.first().range.first
                                val updatedText = source.replace(query, replacement)
                                setEditorText(updatedText)
                                val selectedStart = firstMatch.coerceAtMost((updatedText.length - replacement.length).coerceAtLeast(0))
                                textSelection = TextRange(selectedStart, selectedStart + replacement.length)
                                specificationFocusRequester.requestFocus()
                                status = "Replaced all ${matches.size} occurrence(s). The first replacement is selected; use Undo to restore the previous text."
                            } else {
                                status = "Replace cancelled; the specification was not changed."
                            }
                        }
                    } else {
                        status = "Replace cancelled; the specification was not changed."
                    }
                } else if (query != null) {
                    status = "Replace cancelled: enter text to find."
                }
            }
            "Preferences" -> showPreferencesDialog = true
            "Keyboard Shortcuts" -> showShortcutsDialog = true
        }
    }

        LaunchedEffect(status) {
        val message = status.lowercase()
        when {
            listOf("failed", "could not", "exception", "error", "crash").any(message::contains) ->
                ConsoleLogStore.error("Editor", status)
            listOf("warning", "requires", "not found", "cancelled", "no ").any(message::contains) ->
                ConsoleLogStore.warning("Editor", status)
            else -> ConsoleLogStore.info("Editor", status)
        }
    }
    LaunchedEffect(runtimeMetrics.state, runtimeMetrics.diagnostics) {
        if (runtimeMetrics.state.isNotBlank()) ConsoleLogStore.info("Runtime", "State: ${runtimeMetrics.state}")
        if (runtimeMetrics.diagnostics.isNotBlank()) ConsoleLogStore.debug("Runtime Diagnostics", runtimeMetrics.diagnostics)
    }

    LaunchedEffect(Unit) {
        val workspacePath = projectPreferences.get("lastWorkspaceDirectory", null)
        if (workspacePath != null) {
            val workspace = File(workspacePath)
            if (workspace.isDirectory) {
                workspaceDirectory = workspace
                gameProjects.addAll(DevImpactProjectStore.listProjects(workspace))
            }
        }
        val lastPath = projectPreferences.get("lastProjectDirectory", null)
        if (restoreLastProject && lastPath != null) {
            val directory = File(lastPath)
            if (directory.isDirectory) loadProjectFrom(directory)
        }
    }

    Column(
        Modifier.fillMaxSize()
            .background(Color(0xFFE0E0E0))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        EditorMenuBar { command ->
            when (command) {
                "Character" -> {
                    openCharacterCreatorStudioWindow()
                    status = "Character Creator Studio opened in an isolated editing session. Changes remain separate from the live game scene until saved or exported."
                }
                "AdMob Settings" -> showAdMobSettingsDialog = true
                "Undo", "Redo", "Cut", "Copy", "Paste", "Duplicate", "Delete", "Select All", "Find", "Replace", "Preferences" -> editCommand(command, sceneContext = true)
                "Documentation", "Getting Started", "User Manual", "Keyboard Shortcuts", "API Reference", "Tutorials", "Report a Bug", "Send Feedback", "Check for Updates", "About GPlatform" -> helpTopic = command
                "New Project" -> { runCatching { projectDirectory?.let { DevImpactProjectStore.saveWorkingCopy(it, source) } }; newProjectName = ""; showNewProjectDialog = true }
                "Open Project" -> {
                    try {
                        val current = projectDirectory
                        if (current != null) {
                            DevImpactProjectStore.saveWorkingCopy(current, source)
                            GameObjectSceneStore.saveTo(current, activeSceneFile ?: File(current, "scenes/main.scene.json"), gameObjectScene)
                        }
                        val selected = DevImpactProjectStore.chooseProjectDirectory(workspaceDirectory)
                        if (selected != null) {
                            val validated = DevImpactProjectStore.validateProjectDirectory(selected)
                            loadProjectFrom(validated)
                        } else {
                            status = "Open Project cancelled. The current project remains open."
                        }
                    } catch (e: Exception) {
                        status = "Could not open project: ${e.message}"
                    }
                }
                "Open Recent" -> {
                    try {
                        val recent = DevImpactProjectStore.recentProjects()
                        if (recent.isEmpty()) {
                            status = "There are no recent projects. Create or open a project first."
                        } else {
                            val labels = recent.mapIndexed { index, file ->
                                "${index + 1}. ${file.name}    —    ${file.absolutePath}"
                            }.toTypedArray()
                            val action = JOptionPane.showOptionDialog(
                                null,
                                "Recent projects are stored on this computer. Choose an action:",
                                "Open Recent Projects",
                                JOptionPane.DEFAULT_OPTION,
                                JOptionPane.PLAIN_MESSAGE,
                                null,
                                arrayOf("Open selected project", "Remove selected from list", "Clear recent list", "Cancel"),
                                "Open selected project"
                            )
                            if (action == 0 || action == 1) {
                                val selected = JOptionPane.showInputDialog(
                                    null,
                                    "Choose a project:",
                                    if (action == 0) "Open Recent" else "Remove Recent Project",
                                    JOptionPane.PLAIN_MESSAGE,
                                    null,
                                    labels,
                                    labels.first()
                                )
                                val index = labels.indexOf(selected?.toString() ?: "")
                                if (index >= 0 && action == 0) {
                                    loadProjectFrom(recent[index])
                                } else if (index >= 0 && action == 1) {
                                    DevImpactProjectStore.removeRecentProject(recent[index])
                                    status = "Removed ${recent[index].name} from the recent-project list. Project files were not deleted."
                                } else {
                                    status = "Open Recent cancelled. The current project remains open."
                                }
                            } else if (action == 2) {
                                val confirm = JOptionPane.showConfirmDialog(
                                    null,
                                    "Clear the recent-project list? Project folders and files will not be deleted.",
                                    "Clear Recent Projects",
                                    JOptionPane.YES_NO_OPTION,
                                    JOptionPane.WARNING_MESSAGE
                                )
                                if (confirm == JOptionPane.YES_OPTION) {
                                    DevImpactProjectStore.clearRecentProjects()
                                    status = "Recent-project list cleared. No project files were deleted."
                                } else {
                                    status = "Clear Recent cancelled."
                                }
                            } else {
                                status = "Open Recent cancelled. The current project remains open."
                            }
                        }
                    } catch (e: Exception) {
                        status = "Could not manage recent projects: ${e.message}"
                    }
                }
                "Project Version History" -> {
                    val current = projectDirectory
                    if (current == null) status = "Open or create a project before viewing version history."
                    else showProjectVersionHistory = true
                }
                "Project Browser" -> {
                    val current = projectDirectory
                    if (current == null) {
                        val chosen = DevImpactProjectStore.chooseDirectory("Choose a GPlatform project to browse", true)
                        if (chosen != null) {
                            loadProjectFrom(chosen)
                            showProjectBrowser = true
                        } else status = "Project Browser requires an open project."
                    } else {
                        showProjectBrowser = true
                        status = "Project Browser opened for ${current.name}."
                    }
                }
                "Console" -> {
                    openAuxiliaryWindow("Console Window")
                    status = "Console opened. Live editor and runtime events are being recorded."
                }
                "Inspector", "Inspector Window" -> {
                    // Open the live scene inspector, not the old read-only snapshot window.
                    // Preserve the current selection; otherwise select the first scene object.
                    if (selectedGameObjectId !in gameObjectScene.objects.map { it.id }) {
                        selectedGameObjectId = gameObjectScene.objects.firstOrNull()?.id
                    }
                    showGameObjectEditor = true
                    status = if (selectedGameObjectId == null) {
                        "Inspector opened. Create a GameObject to begin editing its properties and components."
                    } else {
                        "Inspector opened for the selected GameObject. Property and component edits update the active scene."
                    }
                }
                "Scene View" -> {
                    viewportCommandSequence += 1
                    viewportCommand = Triple(
                        if (selectedGameObjectId != null) "FRAME_SELECTED" else "FRAME_ALL",
                        selectedGameObjectId,
                        viewportCommandSequence
                    )
                    showSceneView = true
                }
                "Save" -> saveProjectNow()
                "Save All" -> saveProjectNow(saveAll = true)
                "Save As" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Save As requires an open project. Create or open a project first."
                    } else {
                        try {
                            val sourceRoot = DevImpactProjectStore.validateProjectDirectory(current)
                            require(sourceRoot.canRead() && sourceRoot.canWrite()) {
                                "The current project folder must be readable and writable."
                            }
                            val targetParent = DevImpactProjectStore.chooseDirectory(
                                "Choose the destination parent folder for Save As",
                                existingOnly = true
                            )
                            if (targetParent == null) {
                                status = "Save As cancelled. The current project remains open."
                            } else {
                                val suggestedName = sourceRoot.name + " Copy"
                                val requestedName = JOptionPane.showInputDialog(
                                    null,
                                    "Enter a name for the copied project:",
                                    "Save Project As",
                                    JOptionPane.PLAIN_MESSAGE
                                )?.trim()
                                if (requestedName.isNullOrBlank()) {
                                    status = "Save As cancelled. A project name is required."
                                } else {
                                    val safeName = requestedName
                                        .replace(Regex("[\\\\/:*?\"<>|]+"), "-")
                                        .replace(Regex("\\s+"), " ")
                                        .trim()
                                        .take(80)
                                    require(safeName.isNotBlank()) { "Enter a valid project name." }
                                    val parent = targetParent.canonicalFile
                                    val destination = File(parent, safeName).canonicalFile
                                    require(destination != sourceRoot) {
                                        "Save As destination must be different from the current project folder."
                                    }
                                    require(!destination.exists()) {
                                        "A folder with this project name already exists. Choose another name or destination."
                                    }

                                    val currentScenesRoot = File(sourceRoot, "scenes").canonicalFile
                                    val currentScene = (activeSceneFile
                                        ?: File(currentScenesRoot, "main.scene.json")).canonicalFile
                                    require(currentScene.toPath().startsWith(currentScenesRoot.toPath())) {
                                        "The active scene is outside the current project's scenes folder."
                                    }
                                    DevImpactProjectStore.saveProject(sourceRoot, source)
                                    GameObjectSceneStore.saveTo(sourceRoot, currentScene, gameObjectScene)
                                    File(sourceRoot, ".active-scene").writeText(
                                        currentScene.relativeTo(sourceRoot).invariantSeparatorsPath,
                                        Charsets.UTF_8
                                    )

                                    ProjectFileOperations.copyProject(sourceRoot, destination)
                                    val copiedRoot = DevImpactProjectStore.validateProjectDirectory(destination)
                                    val copiedScene = File(copiedRoot, currentScene.relativeTo(sourceRoot).invariantSeparatorsPath)
                                    require(copiedScene.isFile) {
                                        "The project copy was created but its active scene is missing."
                                    }
                                    DevImpactProjectStore.recordRecentProject(copiedRoot)
                                    loadProjectFrom(copiedRoot)
                                    status = "Save As completed: '${copiedRoot.name}'. The original project remains unchanged and available."
                                }
                            }
                        } catch (e: Exception) {
                            ConsoleLogStore.error("Project", "Save As failed: " + e.stackTraceToString())
                            status = "Save As failed: " + e.message
                        }
                    }
                }
                "New Scene", "Open Scene", "Save Scene", "Save Scene As", "Duplicate Scene", "Scene Settings", "Lighting", "Environment", "Grid Settings", "Snap to Grid", "Frame Selected", "Frame All" -> {
                    if (projectDirectory == null) status = "Open or create a project before managing scenes."
                    else if (command == "New Scene") {
                        try {
                            val directory = projectDirectory!!
                            val scenesRoot = File(directory, "scenes").apply { require(exists() || mkdirs()) { "Could not create scenes folder." } }
                            val previousFile = activeSceneFile ?: File(scenesRoot, "main.scene.json")
                            GameObjectSceneStore.saveTo(directory, previousFile, gameObjectScene)
                            var target = File(scenesRoot, "Untitled.scene.json")
                            var suffix = 2
                            while (target.exists()) target = File(scenesRoot, "Untitled-${suffix++}.scene.json")
                            val freshScene = GameObjectSceneDocument()
                            GameObjectSceneStore.saveTo(directory, target, freshScene)
                            gameObjectScene = freshScene
                            activeSceneFile = target
                            File(directory, ".active-scene").writeText(target.canonicalFile.relativeTo(directory.canonicalFile).invariantSeparatorsPath, Charsets.UTF_8)
                            sceneUndoHistory.clear()
                            sceneUndoHistory.add(freshScene)
                            sceneUndoIndex = 0
                            selectedGameObjectId = null
                            showSceneManager = false
                            status = "Created and opened new scene: ${target.name}. Previous scene saved: ${previousFile.name}."
                        } catch (e: Exception) { status = "New Scene failed: ${e.message}" }
                    } else if (command == "Open Scene") {
                        try {
                            val directory = projectDirectory!!
                            val scenesRoot = File(directory, "scenes").apply { require(exists() || mkdirs()) { "Could not create scenes folder." } }
                            val chooser = JFileChooser(scenesRoot).apply {
                                dialogTitle = "Open GPlatform Scene"
                                fileFilter = FileNameExtensionFilter("GPlatform Scene (*.scene.json)", "json")
                                isAcceptAllFileFilterUsed = false
                                isMultiSelectionEnabled = false
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val target = chooser.selectedFile.canonicalFile
                                val canonicalRoot = scenesRoot.canonicalFile.toPath()
                                require(target.toPath().startsWith(canonicalRoot) && target.isFile) {
                                    "Choose an existing scene file inside this project's scenes folder."
                                }
                                require(target.name.endsWith(".scene.json", ignoreCase = true)) {
                                    "Selected file must use the .scene.json extension."
                                }
                                val loadedScene = GameObjectSceneStore.readDocument(target)
                                GameObjectScene(loadedScene)
                                val previousFile = activeSceneFile ?: File(scenesRoot, "main.scene.json")
                                GameObjectSceneStore.saveTo(directory, previousFile, gameObjectScene)
                                gameObjectScene = loadedScene
                                activeSceneFile = target
                                File(directory, ".active-scene").writeText(
                                    target.relativeTo(directory.canonicalFile).invariantSeparatorsPath,
                                    Charsets.UTF_8
                                )
                                sceneUndoHistory.clear()
                                sceneUndoHistory.add(loadedScene)
                                sceneUndoIndex = 0
                                selectedGameObjectId = loadedScene.objects.firstOrNull()?.id
                                showSceneManager = false
                                viewportCommandSequence += 1
                                viewportCommand = Triple(
                                    if (selectedGameObjectId != null) "FRAME_SELECTED" else "FRAME_ALL",
                                    selectedGameObjectId,
                                    viewportCommandSequence
                                )
                                status = "Opened scene: ${target.name}. Previous scene saved: ${previousFile.name}."
                            }
                        } catch (e: Exception) { status = "Open Scene failed: ${e.message}" }
                    }
                    else if (command == "Save Scene" || command == "Save Scene As") {
                        try {
                            val directory = projectDirectory!!
                            val scenesRoot = File(directory, "scenes").apply {
                                require(exists() || mkdirs()) { "Could not create scenes folder." }
                            }
                            val current = activeSceneFile?.canonicalFile
                            val currentIsInsideProject = current != null &&
                                current.toPath().startsWith(scenesRoot.canonicalFile.toPath()) &&
                                current.name.endsWith(".scene.json", ignoreCase = true)
                            val target = if (command == "Save Scene" && currentIsInsideProject) {
                                current!!
                            } else {
                                val chooser = JFileChooser(scenesRoot).apply {
                                    dialogTitle = if (command == "Save Scene As") "Save Scene As" else "Save Scene"
                                    dialogType = JFileChooser.SAVE_DIALOG
                                    fileFilter = FileNameExtensionFilter("GPlatform Scene (*.scene.json)", "json")
                                    isAcceptAllFileFilterUsed = false
                                    isMultiSelectionEnabled = false
                                    selectedFile = File(scenesRoot, current?.name ?: "main.scene.json")
                                }
                                if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) null
                                else {
                                    val selected = chooser.selectedFile
                                    val named = if (selected.name.endsWith(".scene.json", true)) selected
                                        else File(selected.parentFile, selected.name + ".scene.json")
                                    named.canonicalFile
                                }
                            }
                            if (target == null) {
                                status = "Save Scene cancelled; the active scene was not changed."
                            } else {
                                val canonicalRoot = scenesRoot.canonicalFile.toPath()
                                require(target.toPath().startsWith(canonicalRoot)) {
                                    "Scene files must be saved inside this project's scenes folder."
                                }
                                require(target.name.endsWith(".scene.json", ignoreCase = true)) {
                                    "Scene filename must end with .scene.json."
                                }
                                val mayOverwrite = !target.exists() || JOptionPane.showConfirmDialog(
                                    null,
                                    "The scene file '${target.name}' already exists. Replace it?",
                                    "Confirm Scene Overwrite",
                                    JOptionPane.YES_NO_OPTION,
                                    JOptionPane.WARNING_MESSAGE
                                ) == JOptionPane.YES_OPTION
                                if (!mayOverwrite) {
                                    status = "Save Scene As cancelled; the existing file was preserved."
                                } else {
                                    GameObjectScene(gameObjectScene)
                                    GameObjectSceneStore.saveTo(directory, target, gameObjectScene)
                                    activeSceneFile = target
                                    File(directory, ".active-scene").writeText(
                                        target.relativeTo(directory.canonicalFile).invariantSeparatorsPath,
                                        Charsets.UTF_8
                                    )
                                    status = "Scene saved successfully: ${target.name} (${gameObjectScene.objects.size} GameObject(s))."
                                }
                            }
                        } catch (e: Exception) {
                            status = "Save Scene failed: ${e.message}"
                        }
                    }
                    else if (command == "Duplicate Scene") {
                        try {
                            val directory = projectDirectory!!
                            val scenesRoot = File(directory, "scenes").apply {
                                require(exists() || mkdirs()) { "Could not create scenes folder." }
                            }.canonicalFile
                            val source = (activeSceneFile ?: File(scenesRoot, "main.scene.json")).canonicalFile
                            require(source.toPath().startsWith(scenesRoot.toPath())) {
                                "The active scene must be inside this project's scenes folder."
                            }
                            require(source.name.endsWith(".scene.json", ignoreCase = true)) {
                                "The active scene must use the .scene.json extension."
                            }
                            GameObjectScene(gameObjectScene)
                            GameObjectSceneStore.saveTo(directory, source, gameObjectScene)

                            val baseName = source.name.removeSuffix(".scene.json")
                            var duplicate = File(scenesRoot, "$baseName-copy.scene.json")
                            var suffix = 2
                            while (duplicate.exists()) {
                                duplicate = File(scenesRoot, "$baseName-copy-$suffix.scene.json")
                                suffix++
                            }
                            GameObjectSceneStore.saveTo(directory, duplicate, gameObjectScene)
                            activeSceneFile = duplicate
                            File(directory, ".active-scene").writeText(
                                duplicate.relativeTo(directory.canonicalFile).invariantSeparatorsPath,
                                Charsets.UTF_8
                            )
                            sceneUndoHistory.clear()
                            sceneUndoHistory.add(gameObjectScene)
                            sceneUndoIndex = 0
                            showSceneManager = false
                            viewportCommandSequence += 1
                            viewportCommand = Triple(
                                if (selectedGameObjectId != null) "FRAME_SELECTED" else "FRAME_ALL",
                                selectedGameObjectId,
                                viewportCommandSequence
                            )
                            status = "Duplicated scene: ${source.name} → ${duplicate.name}. The copy is now active."
                        } catch (e: Exception) {
                            status = "Duplicate Scene failed: ${e.message}"
                        }
                    }
                    else if (command == "Scene Settings") {
                        showSceneManager = true
                        status = "Scene Settings opened for the active scene. Changes are applied and saved as you edit."
                    }
                    else if (command == "Lighting") {
                        showLightingDialog = true
                        status = "Lighting manager opened for the active scene."
                    }
                    else if (command == "Environment") {
                        showEnvironmentDialog = true
                        status = "Environment settings opened for the active scene."
                    }
                    else if (command == "Grid Settings") {
                        showGridSettingsDialog = true
                        status = "Grid settings opened for the active scene."
                    }
                    else if (command == "Snap to Grid") {
                        val currentSettings = gameObjectScene.settings
                        val step = currentSettings.gridSize
                        if (!step.isFinite() || step <= 0f) {
                            status = "Cannot enable grid snapping: grid cell size must be greater than zero."
                        } else if (currentSettings.snapToGrid) {
                            updateGameObjectScene(gameObjectScene.copy(
                                settings = currentSettings.copy(snapToGrid = false)
                            ))
                            status = "Snap to Grid disabled. Object transforms will no longer be rounded automatically."
                        } else {
                            val snapped = gameObjectScene.objects.map { obj ->
                                val p = obj.transform.position
                                obj.copy(transform = obj.transform.copy(position = Float3(
                                    kotlin.math.round(p.x / step) * step,
                                    kotlin.math.round(p.y / step) * step,
                                    kotlin.math.round(p.z / step) * step
                                )))
                            }
                            updateGameObjectScene(gameObjectScene.copy(
                                settings = currentSettings.copy(snapToGrid = true),
                                objects = snapped
                            ))
                            status = "Snap to Grid enabled. Snapped ${snapped.size} scene objects to ${step}-unit increments; future position edits will also snap."
                        }
                    } else if (command == "Frame Selected") {
                        val selected = gameObjectScene.objects.firstOrNull { it.id == selectedGameObjectId }
                        if (selected == null) {
                            status = "Frame Selected requires a valid GameObject selection. Select an object in the Hierarchy first."
                        } else if (!selected.active) {
                            status = "Cannot focus '${selected.name}' because it is inactive. Activate it first, then use Frame Selected."
                        } else {
                            viewportCommandSequence += 1
                            viewportCommand = Triple("FRAME_SELECTED", selected.id, viewportCommandSequence)
                            show3DViewportDialog = true
                            status = "Focusing 3D Viewport on '${selected.name}'."
                        }
                    } else if (command == "Frame All") {
                        if (gameObjectScene.objects.none { it.active }) {
                            status = "There are no active scene objects to frame."
                        } else {
                            viewportCommandSequence += 1
                            viewportCommand = Triple("FRAME_ALL", null, viewportCommandSequence)
                            show3DViewportDialog = true
                            status = "Framing all active objects in the 3D Viewport."
                        }
                    } else showSceneManager = true
                }
                "Build Game" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a game project before building."
                    } else try {
                        // Persist the exact editor state before invoking the Gradle build.
                        DevImpactProjectStore.saveProject(current, source)
                        val sceneFile = activeSceneFile ?: File(current, "scenes/main.scene.json")
                        GameObjectSceneStore.saveTo(current, sceneFile, gameObjectScene)
                        activeSceneFile = sceneFile
                        buildManagerInitialAction = "Build Game"
                        showBuildManager = true
                        status = "Project and active scene saved. Starting the configured game build."
                    } catch (e: Exception) {
                        status = "Build cancelled because the project could not be saved: ${e.message}"
                    }
                }
                "Build for Windows" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a game project before building."
                    } else try {
                        // Save the actual editor document and active scene before packaging the Windows desktop target.
                        DevImpactProjectStore.saveProject(current, source)
                        val sceneFile = activeSceneFile ?: File(current, "scenes/main.scene.json")
                        GameObjectSceneStore.saveTo(current, sceneFile, gameObjectScene)
                        activeSceneFile = sceneFile
                        buildManagerInitialAction = "Build for Windows"
                        showBuildManager = true
                        status = "Project and active scene saved. Starting the Windows EXE/MSI build."
                    } catch (e: Exception) {
                        status = "Windows build cancelled because the project could not be saved: ${e.message}"
                    }
                }
                "Build for Android" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a game project before building."
                    } else try {
                        // Persist the editor specification and active scene before compiling the Android package.
                        DevImpactProjectStore.saveProject(current, source)
                        val sceneFile = activeSceneFile ?: File(current, "scenes/main.scene.json")
                        GameObjectSceneStore.saveTo(current, sceneFile, gameObjectScene)
                        activeSceneFile = sceneFile
                        buildManagerInitialAction = "Build for Android"
                        showBuildManager = true
                        status = "Project and active scene saved. Starting the Android APK build with the configured variant."
                    } catch (e: Exception) {
                        status = "Android build cancelled because the project could not be saved: ${e.message}"
                    }
                }
                "Build for Linux" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a game project before building."
                    } else try {
                        // Persist the exact editor document and active scene before creating Linux packages.
                        DevImpactProjectStore.saveProject(current, source)
                        val sceneFile = activeSceneFile ?: File(current, "scenes/main.scene.json")
                        GameObjectSceneStore.saveTo(current, sceneFile, gameObjectScene)
                        activeSceneFile = sceneFile
                        buildManagerInitialAction = "Build for Linux"
                        showBuildManager = true
                        status = "Project and active scene saved. Starting the Linux DEB/RPM and application-image build."
                    } catch (e: Exception) {
                        status = "Linux build cancelled because the project could not be saved: ${e.message}"
                    }
                }
                "Build for Web" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a game project before exporting Web."
                    } else try {
                        // Save the exact editor document and active scene before producing the browser build.
                        DevImpactProjectStore.saveProject(current, source)
                        val sceneFile = activeSceneFile ?: File(current, "scenes/main.scene.json")
                        GameObjectSceneStore.saveTo(current, sceneFile, gameObjectScene)
                        activeSceneFile = sceneFile
                        buildManagerInitialAction = "Build for Web"
                        showBuildManager = true
                        status = "Project and active scene saved. Starting the Web browser export."
                    } catch (e: Exception) {
                        status = "Web export cancelled because the project could not be saved: ${e.message}"
                    }
                }
                "Clean Build" -> {
                    if (projectDirectory == null) status = "Open or create a game project before cleaning build outputs."
                    else {
                        buildManagerInitialAction = "Clean Build"
                        showBuildManager = true
                    }
                }
                "Rebuild Project" -> {
                    val current = projectDirectory
                    if (current == null) status = "Open or create a game project before rebuilding."
                    else try {
                        DevImpactProjectStore.saveProject(current, source)
                        val sceneFile = activeSceneFile ?: File(current, "scenes/main.scene.json")
                        GameObjectSceneStore.saveTo(current, sceneFile, gameObjectScene)
                        activeSceneFile = sceneFile
                        buildManagerInitialAction = "Rebuild Project"
                        showBuildManager = true
                        status = "Project and active scene saved. Starting a clean rebuild for the selected target."
                    } catch (e: Exception) {
                        status = "Rebuild cancelled because the project could not be saved: ${e.message}"
                    }
                }
                "Export APK" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a game project before exporting an APK."
                    } else try {
                        // Persist the current project and active scene before starting the APK export pipeline.
                        DevImpactProjectStore.saveProject(current, source)
                        val sceneFile = activeSceneFile ?: File(current, "scenes/main.scene.json")
                        GameObjectSceneStore.saveTo(current, sceneFile, gameObjectScene)
                        activeSceneFile = sceneFile
                        buildManagerInitialAction = "Export APK"
                        showBuildManager = true
                        status = "Project and active scene saved. Building the configured Android APK, staging it in the project output folder, then opening the APK save dialog."
                    } catch (e: Exception) {
                        status = "APK export cancelled because the project could not be saved: ${e.message}"
                    }
                }
                "Export AAB" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a game project before exporting an Android App Bundle."
                    } else try {
                        // Persist the current project and active scene before starting the release AAB pipeline.
                        DevImpactProjectStore.saveProject(current, source)
                        val sceneFile = activeSceneFile ?: File(current, "scenes/main.scene.json")
                        GameObjectSceneStore.saveTo(current, sceneFile, gameObjectScene)
                        activeSceneFile = sceneFile
                        buildManagerInitialAction = "Export AAB"
                        showBuildManager = true
                        status = "Project and active scene saved. Building the Android release App Bundle, staging the artifacts, then opening the AAB save dialog."
                    } catch (e: Exception) {
                        status = "AAB export cancelled because the project could not be saved: ${e.message}"
                    }
                }
                "Build Report" -> {
                    if (projectDirectory == null) {
                        status = "Open a game project to view its build reports."
                    } else {
                        buildManagerInitialAction = "Build Report"
                        showBuildManager = true
                        status = "Loading the latest build report for this project."
                    }
                }
                "Build Configuration" -> {
                    if (projectDirectory == null) status = "Open or create a game project before building."
                    else {
                        buildManagerInitialAction = null
                        showBuildManager = true
                    }
                }
                "New Window", "Scene Window", "Game Window", "Inspector Window", "Console Window", "Profiler Window" -> {
                    if (command == "Asset Window" && projectDirectory == null) status = "Open a project before browsing project assets."
                    else openAuxiliaryWindow(command)
                }
                "Tile All Windows" -> tileAuxiliaryWindows()
                "Cascade Windows" -> cascadeAuxiliaryWindows()
                "Restore Default Windows" -> restoreDefaultWindows()
                "Play" -> playGame()
                "Pause" -> pauseGame()
                "Stop" -> stopGame()
                "Restart" -> restartGame()
                "Open 3D Preview" -> open3DPreview()
                "Game Simulation" -> toggleGameSimulation()
                "Debug Mode" -> toggleDebugMode()
                "Performance Monitor" -> openPerformanceMonitor()
                "Frame Rate Monitor" -> openFrameRateMonitor()
                "Runtime Diagnostics" -> openRuntimeDiagnostics()
                "Animation Timeline" -> {
                    if (projectDirectory == null) status = "Open or create a project before editing animation timelines."
                    else showAnimationTimeline = true
                }
                "Full Screen" -> {
                    onToggleFullScreen()
                    status = if (isFullScreen) "Exited full screen mode." else "Entered full screen mode. Use the menu command again to restore the window."
                }
                "Reset Layout" -> resetEditorLayout()
                "Asset Browser", "Browse Assets", "Asset Window" -> {
                    if (projectDirectory == null) status = "Open or create a project before browsing assets."
                    else showAssetBrowser = true
                }
                "Import Assets" -> {
                    if (projectDirectory == null) status = "Open or create a project before importing assets."
                    else {
                        showAssetManager = true
                        assetManagerStartImport = true
                    }
                }
                "Create Material" -> {
                    if (projectDirectory == null) status = "Open or create a project before creating materials."
                    else {
                        assetManagerStartImport = false
                        assetManagerStartCreateMaterial = true
                        showAssetManager = true
                    }
                }
                "Create Texture" -> {
                    if (projectDirectory == null) status = "Open or create a project before creating textures."
                    else {
                        assetManagerStartImport = false
                        assetManagerStartCreateMaterial = false
                        assetManagerStartCreateTexture = true
                        showAssetManager = true
                    }
                }
                "Create Shader" -> {
                    if (projectDirectory == null) status = "Open or create a project before creating shaders."
                    else {
                        assetManagerStartImport = false
                        assetManagerStartCreateMaterial = false
                        assetManagerStartCreateTexture = false
                        assetManagerStartCreateShader = true
                        showAssetManager = true
                    }
                }
                "Create Script" -> {
                    if (projectDirectory == null) status = "Open or create a project before creating scripts."
                    else {
                        assetManagerStartImport = false
                        assetManagerStartCreateMaterial = false
                        assetManagerStartCreateTexture = false
                        assetManagerStartCreateShader = false
                        assetManagerStartCreateScript = true
                        showAssetManager = true
                    }
                }
                "Create Animation" -> {
                    if (projectDirectory == null) status = "Open or create a project before creating animations."
                    else {
                        assetManagerStartImport = false
                        assetManagerStartCreateMaterial = false
                        assetManagerStartCreateTexture = false
                        assetManagerStartCreateShader = false
                        assetManagerStartCreateScript = false
                        assetManagerStartCreateAnimation = true
                        showAssetManager = true
                    }
                }
                "Create Prefab" -> {
                    if (projectDirectory == null) status = "Open or create a project before creating a prefab."
                    else {
                        assetManagerStartImport = false
                        assetManagerStartCreateMaterial = false
                        assetManagerStartCreateTexture = false
                        assetManagerStartCreateShader = false
                        assetManagerStartCreateScript = false
                        assetManagerStartCreateAnimation = false
                        assetManagerStartCreatePrefab = true
                        showAssetManager = true
                    }
                }
                "Create Audio Asset" -> {
                    if (projectDirectory == null) status = "Open or create a project before importing audio."
                    else {
                        assetManagerStartImport = false
                        assetManagerStartCreateMaterial = false
                        assetManagerStartCreateTexture = false
                        assetManagerStartCreateShader = false
                        assetManagerStartCreateScript = false
                        assetManagerStartCreateAnimation = false
                        assetManagerStartCreatePrefab = false
                        assetManagerStartCreateAudio = true
                        showAssetManager = true
                    }
                }
                "Reimport All", "Asset Dependencies", "Asset Optimization" -> {
                    if (projectDirectory == null) status = "Open or create a project before managing assets."
                    else {
                        assetManagerStartImport = false
                        assetManagerStartCreateMaterial = false
                        assetManagerStartCreateTexture = false
                        assetManagerStartCreateShader = false
                        assetManagerStartCreateScript = false
                        assetManagerStartCreateAnimation = false
                        assetManagerStartCreatePrefab = false
                        assetManagerStartCreateAudio = false
                        showAssetManager = true
                    }
                }
                "Import File" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a project before importing files."
                    } else {
                        val chooser = JFileChooser().apply {
                            dialogTitle = "Import files into the current GPlatform project"
                            fileSelectionMode = JFileChooser.FILES_ONLY
                            isMultiSelectionEnabled = true
                            isAcceptAllFileFilterUsed = true
                            currentDirectory = File(current, "assets").takeIf { it.isDirectory } ?: current
                        }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            try {
                                val selected = chooser.selectedFiles.toList()
                                val added = ProjectFileOperations.importFiles(current, selected)
                                val names = added.take(5).joinToString { it.name }
                                val extra = if (added.size > 5) " and ${added.size - 5} more" else ""
                                ConsoleLogStore.info(
                                    "Assets",
                                    "Imported ${added.size} file(s) into assets/imported: ${added.joinToString { it.name }}"
                                )
                                status = "Import successful: ${added.size} file(s) copied and verified in assets/imported: ${names}${extra}."
                            } catch (e: Exception) {
                                ConsoleLogStore.error("Assets", "File import failed: ${e.stackTraceToString()}")
                                status = "Import failed; no partial batch was kept: ${e.message}"
                            }
                        } else {
                            status = "Import cancelled. No project files were changed."
                        }
                    }
                }
                "Export Project" -> {
                    try {
                        // Export always starts by persisting the active editor state.
                        var current = projectDirectory
                        if (current == null) {
                            saveProjectNow()
                            current = projectDirectory
                        } else {
                            DevImpactProjectStore.saveProject(current, source)
                            GameObjectSceneStore.saveTo(current, activeSceneFile ?: File(current, "scenes/main.scene.json"), gameObjectScene)
                        }
                        if (current == null) {
                            status = "Export cancelled: save or create a game project first."
                        } else {
                            val sourceRoot = BuildManager.locateSourceRoot()
                            val chooser = JFileChooser().apply {
                                dialogTitle = "Choose a destination for the exported game project"
                                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                isAcceptAllFileFilterUsed = false
                                isMultiSelectionEnabled = false
                                selectedFile = File(current.parentFile, current.name + "-Export")
                            }
                            if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val selected = chooser.selectedFile.canonicalFile
                                val destination = if (selected.name.equals(current.name + "-Export", true)) selected
                                    else File(selected, current.name + "-Export")
                                val exported = ProjectFileOperations.exportProjectBundle(current, sourceRoot, destination)
                                val includedPlatforms = exported.filter { it.name in setOf("Android-Studio", "Windows-Desktop", "Linux-Desktop") }
                                    .joinToString(", ") { it.name }
                                status = if (includedPlatforms.isBlank()) {
                                    "Game project data exported successfully to: ${destination.absolutePath}. Included: Game-Project. Studio platform source was unavailable, so only the complete editable game project was exported."
                                } else {
                                    "Game project exported successfully to: ${destination.absolutePath}. Included: Game-Project and $includedPlatforms."
                                }
                                ConsoleLogStore.info("Project Export", "Exported '${current.name}' to ${destination.absolutePath}; platform source included: ${includedPlatforms.ifBlank { "none" }}.")
                            } else status = "Export cancelled; the game project was saved."
                        }
                    } catch (e: Exception) {
                        status = "Project export failed: ${e.message}"
                    }
                }
                "Package Project" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "Open or create a project before packaging it."
                    } else try {
                        val projectRoot = DevImpactProjectStore.validateProjectDirectory(current)
                        DevImpactProjectStore.saveProject(projectRoot, source)
                        val sceneRoot = File(projectRoot, "scenes").canonicalFile
                        val sceneFile = (activeSceneFile ?: File(sceneRoot, "main.scene.json")).canonicalFile
                        require(sceneFile.toPath().startsWith(sceneRoot.toPath())) {
                            "The active scene is outside this project's scenes folder."
                        }
                        GameObjectSceneStore.saveTo(projectRoot, sceneFile, gameObjectScene)
                        File(projectRoot, ".active-scene").writeText(
                            sceneFile.relativeTo(projectRoot).invariantSeparatorsPath,
                            Charsets.UTF_8
                        )
                        DevImpactProjectStore.recordRecentProject(projectRoot)

                        val chooser = JFileChooser().apply {
                            dialogTitle = "Create a verified ZIP package of the game project"
                            dialogType = JFileChooser.SAVE_DIALOG
                            isAcceptAllFileFilterUsed = false
                            fileFilter = javax.swing.filechooser.FileNameExtensionFilter("ZIP package (*.zip)", "zip")
                            selectedFile = File(projectRoot.parentFile, projectRoot.name + "-package.zip")
                        }
                        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val chosen = chooser.selectedFile
                            val archive = if (chosen.extension.equals("zip", true)) chosen
                                else File(chosen.parentFile, chosen.name + ".zip")
                            val overwrite = !archive.exists() || JOptionPane.showConfirmDialog(
                                null,
                                "The file already exists. Replace it only after the new package has been verified?\n${archive.absolutePath}",
                                "Replace existing package",
                                JOptionPane.YES_NO_OPTION,
                                JOptionPane.WARNING_MESSAGE
                            ) == JOptionPane.YES_OPTION
                            if (!overwrite) {
                                status = "Packaging cancelled. The existing archive was not changed."
                            } else {
                                ProjectFileOperations.archiveProject(projectRoot, archive, true)
                                val sizeKb = (archive.length() + 1023L) / 1024L
                                status = "Project package created and verified: ${archive.absolutePath} ($sizeKb KB)."
                                ConsoleLogStore.info("Project Packaging", "Created verified ZIP package for '${projectRoot.name}' at ${archive.absolutePath} ($sizeKb KB).")
                            }
                        } else {
                            status = "Packaging cancelled. The project was saved; no archive was created."
                        }
                    } catch (e: Exception) {
                        ConsoleLogStore.error("Project Packaging", "Package creation failed: " + e.stackTraceToString())
                        status = "Project packaging failed: ${e.message}"
                    }
                }
                "Build Settings" -> {
                    if (projectDirectory == null) status = "Open or create a game project before configuring or building it."
                    else showBuildManager = true
                }
                "Project Settings", "Input Settings", "Physics Settings", "Graphics Settings",
                "Audio Settings", "Quality Settings", "Platform Settings" -> {
                    if (projectDirectory == null) status = "Open or create a project before editing project settings."
                    else projectSettingsSection = command
                }
                "Project Validation" -> {
                    if (projectDirectory == null) status = "Open a project before validating it."
                    else projectSettingsSection = "Project Validation"
                }
                "Project Information" -> {
                    if (projectDirectory == null) status = "Open a project before viewing project information."
                    else projectSettingsSection = "Project Information"
                }
                "Close Project" -> {
                    val current = projectDirectory
                    if (current == null) {
                        status = "No project is open."
                    } else {
                        val choice = JOptionPane.showOptionDialog(
                            null,
                            "Close '${current.name}'? Save writes the current specification, active scene and active-scene marker before closing. Discard closes without saving the current editor state. Cancel keeps the project open.",
                            "Close Project",
                            JOptionPane.DEFAULT_OPTION,
                            JOptionPane.WARNING_MESSAGE,
                            null,
                            arrayOf("Save and Close", "Discard Changes", "Cancel"),
                            "Save and Close"
                        )
                        if (choice == 0 || choice == 1) {
                            try {
                                val projectRoot = DevImpactProjectStore.validateProjectDirectory(current)
                                if (choice == 0) {
                                    require(projectRoot.canWrite()) { "The project folder is not writable; it cannot be closed safely after saving." }
                                    val scenesRoot = File(projectRoot, "scenes").canonicalFile
                                    val targetScene = (activeSceneFile ?: File(scenesRoot, "main.scene.json")).canonicalFile
                                    require(targetScene.toPath().startsWith(scenesRoot.toPath())) {
                                        "The active scene is outside this project's scenes folder."
                                    }
                                    require(targetScene.parentFile.exists() || targetScene.parentFile.mkdirs()) {
                                        "Could not create the active scene folder."
                                    }
                                    DevImpactProjectStore.saveProject(projectRoot, source)
                                    GameObjectSceneStore.saveTo(projectRoot, targetScene, gameObjectScene)
                                    File(projectRoot, ".active-scene").writeText(
                                        targetScene.relativeTo(projectRoot.canonicalFile).invariantSeparatorsPath,
                                        Charsets.UTF_8
                                    )
                                    DevImpactProjectStore.recordRecentProject(projectRoot)
                                }
                                GameplayPluginManagerRegistry.closeProject(current)
                                projectDirectory = null
                                activeSceneFile = null
                                savedSpecifications.clear()
                                resetEditorHistory("")
                                source = ""
                                spec = null
                                gameObjectScene = GameObjectSceneDocument()
                                selectedGameObjectId = null
                                sceneUndoHistory.clear()
                                sceneUndoHistory.add(gameObjectScene)
                                sceneUndoIndex = 0
                                sceneClipboard = null
                                showGameObjectEditor = false
                                showAssetManager = false
                                showAssetBrowser = false
                                showAnimationTimeline = false
                                showProjectBrowser = false
                                showToolsWorkbench = false
                                showSceneManager = false
                                showLightingDialog = false
                                showEnvironmentDialog = false
                                showVehicleEditorDialog = false
                                showWeaponEditorDialog = false
                                showMilitaryCommandDialog = false
                                showGridSettingsDialog = false
                                showBuildManager = false
                                showRunPreviewDialog = false
                                showGameViewDialog = false
                                showSceneView = false
                                show3DViewportDialog = false
                                showCreate3DObjectDialog = false
                                showVersionNameDialog = false
                                runCatching {
                                    projectPreferences.remove("lastProjectDirectory")
                                    projectPreferences.flush()
                                }.onFailure {
                                    ConsoleLogStore.warning("Project", "Project closed, but the last-opened project preference could not be cleared: ${it.message}")
                                }
                                val message = if (choice == 0) {
                                    "Project '${projectRoot.name}' saved and closed. Its files remain on disk and it is available in Open Recent."
                                } else {
                                    "Project '${projectRoot.name}' closed without saving the current editor state. Project files were not deleted."
                                }
                                status = message
                                ConsoleLogStore.info("Project", message)
                            } catch (e: Exception) {
                                ConsoleLogStore.error("Project", "Close Project failed: " + e.stackTraceToString())
                                status = "Close failed; the project remains open so no unsaved work is lost: ${e.message}"
                            }
                        } else {
                            status = "Close Project cancelled. The current project remains open."
                        }
                    }
                }
                "Save new version" -> { if (projectDirectory == null) status = "Save the project first." else { newVersionName = ""; showVersionNameDialog = true } }
                "Project Information" -> {
                    if (projectDirectory == null) status = "Open a project before viewing project information."
                    else projectSettingsSection = "Project Information"
                }
                "Create Empty" -> createGameObject(GameObjectType.EMPTY)
                "Create Empty Parent" -> createGameObject(GameObjectType.EMPTY_PARENT)
                "Cube" -> createGameObject(GameObjectType.CUBE)
                "Sphere" -> createGameObject(GameObjectType.SPHERE)
                "Plane" -> createGameObject(GameObjectType.PLANE)
                "Cylinder" -> createGameObject(GameObjectType.CYLINDER)
                "Capsule" -> createGameObject(GameObjectType.CAPSULE)
                "Create Camera" -> createGameObject(GameObjectType.CAMERA)
                "Create Light" -> createGameObject(GameObjectType.LIGHT)
                "Create Terrain" -> createGameObject(GameObjectType.TERRAIN)
                "Create Character" -> createGameObject(GameObjectType.CHARACTER)
                "Create Particle System" -> createGameObject(GameObjectType.PARTICLE_SYSTEM)
                "Create 3D Object" -> {
                    selectedPrimitiveType = GameObjectType.CUBE
                    showCreate3DObjectDialog = true
                }
                "SDK Manager", "NDK Manager", "CMake Manager", "Android Development Tools" -> showAndroidToolchainManager = true
                "Military Command Center" -> showMilitaryCommandDialog = true
                "Military Field Equipment" -> showMilitaryFieldEquipmentDialog = true
                "Field Operations & Surveillance" -> showFieldOperationsDialog = true
                "Terrain & Audio Workshop" -> {
                    if (projectDirectory == null) status = "Open or create a project before editing terrain, materials or audio."
                    else showTerrainAudioWorkshop = true
                }
                "Gameplay Script Editor" -> { if (projectDirectory == null) status = "Open a project before editing scripts." else showGameplayScriptEditor = true }
                "Plugin Manager" -> { if (projectDirectory == null) status = "Open a project before managing plugins." else showGameplayPluginManager = true }
                "Gameplay Authoring Studio" -> {
                    if (projectDirectory == null) status = "Open a project before authoring gameplay UI, audio events, particles or AI graphs."
                    else showGameplayAuthoring = true
                }
                "Weapon Workshop" -> {
                    if (projectDirectory == null) status = "Open or create a game project before editing weapon definitions."
                    else showWeaponEditorDialog = true
                }
                "Tool Manager", "Asset Pipeline", "3D Model Inspector", "Mesh Tools", "UV Editor", "Material Editor", "Shader Editor", "Texture Tools", "Animation Tools", "Rigging Tools", "Skeletal Skinning Inspector", "Physics Debugger", "Collision Visualizer", "Scene Profiler", "Memory Profiler", "GPU Profiler", "CPU Profiler", "Render Diagnostics", "GLTF/GLB Inspector", "KTX2/BasisU Inspector", "Texture Compression", "Model Optimization", "Batch Asset Converter", "Project Validator", "Dependency Analyzer", "Log Viewer", "Crash Analyzer", "System Information", "Gameplay Script Editor", "Plugin Manager", "Reset Editor Cache" -> { activeToolsTool = command; showToolsWorkbench = true }
                "Hierarchy" -> { showGameObjectEditor = true; status = "Hierarchy opened: select, create, parent, duplicate and edit scene GameObjects." }
                "Game View" -> playGame()
                "Open 3D Preview" -> open3DPreview()
                "3D Viewport" -> {
                    viewportCommandSequence += 1
                    viewportCommand = Triple(if (selectedGameObjectId != null) "FRAME_SELECTED" else "FRAME_ALL", selectedGameObjectId, viewportCommandSequence)
                    show3DViewportDialog = true
                }
                "Exit" -> {
                    val current = projectDirectory
                    val choice = if (current == null) {
                        JOptionPane.showConfirmDialog(
                            null,
                            "Exit GPlatform?",
                            "Exit Application",
                            JOptionPane.OK_CANCEL_OPTION,
                            JOptionPane.QUESTION_MESSAGE
                        ).let { if (it == JOptionPane.OK_OPTION) 1 else 2 }
                    } else {
                        JOptionPane.showOptionDialog(
                            null,
                            "Exit GPlatform with project '${current.name}' open? Save and Exit writes the current specification and active scene first. Exit Without Saving discards unsaved editor changes. Cancel returns to the editor.",
                            "Exit GPlatform",
                            JOptionPane.DEFAULT_OPTION,
                            JOptionPane.WARNING_MESSAGE,
                            null,
                            arrayOf("Save and Exit", "Exit Without Saving", "Cancel"),
                            "Save and Exit"
                        )
                    }
                    if (choice == 0 || choice == 1) {
                        try {
                            if (choice == 0 && current != null) {
                                val projectRoot = DevImpactProjectStore.validateProjectDirectory(current)
                                require(projectRoot.canWrite()) { "The project folder is not writable." }
                                val scenesRoot = File(projectRoot, "scenes").canonicalFile
                                val targetScene = (activeSceneFile ?: File(scenesRoot, "main.scene.json")).canonicalFile
                                require(targetScene.toPath().startsWith(scenesRoot.toPath())) {
                                    "The active scene is outside this project's scenes folder."
                                }
                                require(targetScene.parentFile.exists() || targetScene.parentFile.mkdirs()) {
                                    "Could not create the active scene folder."
                                }
                                DevImpactProjectStore.saveProject(projectRoot, source)
                                GameObjectSceneStore.saveTo(projectRoot, targetScene, gameObjectScene)
                                File(projectRoot, ".active-scene").writeText(
                                    targetScene.relativeTo(projectRoot.canonicalFile).invariantSeparatorsPath,
                                    Charsets.UTF_8
                                )
                                DevImpactProjectStore.recordRecentProject(projectRoot)
                            }
                            // Stop the running preview before tearing down editor windows and the application.
                            runCatching { sendRunCommand("STOP") }
                            showRunPreviewDialog = false
                            showGameViewDialog = false
                            show3DViewportDialog = false
                            auxiliaryWindows.values.toList().forEach { frame ->
                                runCatching { frame.isVisible = false }
                                runCatching { frame.dispose() }
                            }
                            auxiliaryWindows.clear()
                            val message = if (choice == 0 && current != null) {
                                "Application exit requested. Project '${current.name}' was saved; runtime preview and auxiliary windows were closed."
                            } else if (choice == 1 && current != null) {
                                "Application exit requested without saving the current editor state for '${current.name}'. Existing project files were retained."
                            } else {
                                "Application exit requested."
                            }
                            ConsoleLogStore.info("Application", message)
                            onExit()
                        } catch (e: Exception) {
                            ConsoleLogStore.error("Application", "Exit was cancelled because saving or shutdown preparation failed: " + e.stackTraceToString())
                            status = "Exit cancelled; the application remains open and your project is still loaded: ${e.message}"
                        }
                    } else {
                        status = "Exit cancelled. GPlatform remains open."
                    }
                }
                else -> status = command + ": this command is not implemented yet."
            }
        }

        // Sponsor banner sits immediately below the top menu. DEMO Firebase URL must be replaced before production.
        SponsorBanner()

        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                modifier = Modifier.weight(0.48f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("GAME SPECIFICATION", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = TextFieldValue(source, textSelection),
                    onValueChange = {
                        if (it.text != source) setEditorText(it.text)
                        textSelection = it.selection
                        status = "Specification text changed. Press Apply Specification to generate and display the game in the live 3D preview."
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f).focusRequester(specificationFocusRequester).onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed) false else when (event.key) {
                            Key.Z -> { editCommand(if (event.isShiftPressed) "Redo" else "Undo"); true }
                            Key.Y -> { editCommand("Redo"); true }
                            Key.X -> { editCommand("Cut"); true }
                            Key.C -> { editCommand("Copy"); true }
                            Key.V -> { editCommand("Paste"); true }
                            Key.A -> { editCommand("Select All"); true }
                            Key.F -> { editCommand("Find"); true }
                            Key.H -> { editCommand("Replace"); true }
                            Key.D -> { editCommand("Duplicate"); true }
                            else -> false
                        }
                    },
                    label = { Text("Current game specification (ordinary text)") },
                    placeholder = { Text("Describe the game and the changes you want to make...") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.Black,
                        unfocusedTextColor = Color.Black,
                        disabledTextColor = Color.Black,
                        cursorColor = Color.Black,
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        disabledContainerColor = Color.White,
                        focusedLabelColor = Color.DarkGray,
                        unfocusedLabelColor = Color.DarkGray,
                        focusedPlaceholderColor = Color.DarkGray,
                        unfocusedPlaceholderColor = Color.DarkGray
                    ),
                    minLines = 10,
                    maxLines = 24
                )
                Button(onClick = { showCharacterCreatorDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Character Creator")
                }
                OutlinedButton(
                    onClick = { showAnatomyProportionsDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Independent Anatomical Body Proportions")
                }
                OutlinedButton(
                    onClick = { showMorphTargetsDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Facial Features / Body Morph Controls")
                }
                Button(
                    onClick = {
                        runCatching {
                            val appliedSpec = PromptParser.parse(source)
                            val validationIssues = appliedSpec.validate()
                            if (validationIssues.isNotEmpty()) {
                                status = "Cannot apply game specification: " + validationIssues.joinToString("; ")
                            } else {
                                spec = appliedSpec
                                viewportCommandSequence += 1
                                viewportCommand = Triple("FRAME_ALL", null, viewportCommandSequence)
                                sendRunCommand("RESTART")
                                ConsoleLogStore.info(
                                    "Game Specification",
                                    "Applied specification '" + appliedSpec.title + "' to the live 3D preview."
                                )
                                status = "Game specification applied. The generated " + appliedSpec.theme.name.lowercase() + " runner is rebuilding and playing in the live 3D preview."
                            }
                        }.onFailure { failure ->
                            status = "Could not apply game specification: " + (failure.message ?: failure.javaClass.simpleName)
                            ConsoleLogStore.error("Game Specification", status)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = source.isNotBlank()
                ) {
                    Text("Apply Specification — Generate 3D Game")
                }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.width(142.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("TOP 3 GAMES", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Text("PLAY ON GOOGLE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val featuredGames = listOf(
                    Triple("🥇", "Game One", "https://play.google.com/store/apps/details?id=com.devimpact.placeholder.game1"),
                    Triple("🥈", "Game Two", "https://play.google.com/store/apps/details?id=com.devimpact.placeholder.game2"),
                    Triple("🥉", "Game Three", "https://play.google.com/store/apps/details?id=com.devimpact.placeholder.game3")
                )
                featuredGames.forEach { (medal, gameName, storeUrl) ->
                    Surface(
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .clickable {
                                runCatching {
                                    require(java.awt.Desktop.isDesktopSupported()) { "Opening web links is not supported on this computer." }
                                    val desktop = java.awt.Desktop.getDesktop()
                                    require(desktop.isSupported(java.awt.Desktop.Action.BROWSE)) { "This computer does not provide a browser action." }
                                    desktop.browse(java.net.URI(storeUrl))
                                }.onSuccess {
                                    status = "Opening $gameName on Google Play. Replace its placeholder store URL when the game is ready."
                                }.onFailure { failure ->
                                    status = "Could not open $gameName store link: ${failure.message ?: failure.javaClass.simpleName}"
                                }
                            },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(medal, style = MaterialTheme.typography.titleLarge)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(gameName, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                Text("Google Play ↗", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
            }

            Column(
                modifier = Modifier.weight(0.52f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("LIVE 3D PREVIEW", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledIconButton(onClick = { playGame() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play game", modifier = Modifier.size(25.dp))
                    }
                    OutlinedIconButton(onClick = { pauseGame() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Filled.Pause, contentDescription = "Pause game", modifier = Modifier.size(24.dp))
                    }
                    OutlinedIconButton(onClick = { stopGame() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Filled.Stop, contentDescription = "Stop game", modifier = Modifier.size(24.dp))
                    }
                    OutlinedIconButton(onClick = { restartGame() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Restart game", modifier = Modifier.size(24.dp))
                    }
                    OutlinedIconButton(onClick = { open3DPreview() }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Filled.Fullscreen, contentDescription = "Open 3D preview", modifier = Modifier.size(24.dp))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedIconButton(
                        onClick = { toggleGameSimulation() },
                        modifier = Modifier.size(40.dp),
                        colors = IconButtonDefaults.outlinedIconButtonColors(
                            contentColor = if (simulationEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = if (simulationEnabled) "Simulation enabled" else "Simulation disabled", modifier = Modifier.size(23.dp))
                    }
                    OutlinedIconButton(
                        onClick = { toggleDebugMode() },
                        modifier = Modifier.size(40.dp),
                        colors = IconButtonDefaults.outlinedIconButtonColors(
                            contentColor = if (debugModeEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Icon(Icons.Filled.BugReport, contentDescription = if (debugModeEnabled) "Debug enabled" else "Debug disabled", modifier = Modifier.size(23.dp))
                    }
                    OutlinedIconButton(
                        onClick = { performanceMonitorEnabled = !performanceMonitorEnabled },
                        modifier = Modifier.size(40.dp),
                        colors = IconButtonDefaults.outlinedIconButtonColors(
                            contentColor = if (performanceMonitorEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Icon(Icons.Filled.Speed, contentDescription = "Toggle performance monitor", modifier = Modifier.size(23.dp))
                    }
                    OutlinedIconButton(onClick = { openFrameRateMonitor() }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.MonitorHeart, contentDescription = "Open FPS monitor", modifier = Modifier.size(23.dp))
                    }
                    OutlinedIconButton(onClick = { openRuntimeDiagnostics() }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.BugReport, contentDescription = "Open runtime diagnostics", modifier = Modifier.size(23.dp))
                    }
                }
                if (performanceMonitorEnabled || frameRateMonitorEnabled || runtimeDiagnosticsEnabled) {
                    Text(buildString {
                        append("Runtime: ").append(runtimeMetrics.state).append("  ")
                        if (frameRateMonitorEnabled) append("FPS: ").append("%.1f".format(runtimeMetrics.fps)).append("  ")
                        if (performanceMonitorEnabled) append("Frame: ").append("%.2f".format(runtimeMetrics.frameTimeMs)).append(" ms  Time: ").append("%.2f".format(runtimeMetrics.elapsedSeconds)).append(" s  ")
                        if (runtimeDiagnosticsEnabled) append(runtimeMetrics.diagnostics).append("  Objects: ").append(runtimeMetrics.activeObjectCount).append("/").append(runtimeMetrics.objectCount)
                    }, style = MaterialTheme.typography.bodySmall)
                }
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    EmbeddedPreview(spec, gameObjectScene, characterPreviewCommand, audioPreviewCommand, viewportCommand, runCommand, { runtimeMetrics = it }, debugModeEnabled)
                }
                OutlinedButton(
                    onClick = { showGPlatformEmulatorSystem = true },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = projectDirectory != null
                ) { Text("GPlatform Emulator System — Run exported game") }
                Text(
                    "The scene refreshes when the current specification parses successfully.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    if (showGPlatformEmulatorSystem) {
        GPlatformEmulatorSystemDialog(
            projectDirectory = projectDirectory,
            spec = spec,
            gameObjectScene = gameObjectScene,
            onDismiss = { showGPlatformEmulatorSystem = false },
            onStatus = { status = it }
        )
    }

    if (showBuildManager) {
        BuildManagerDialog(
            projectDirectory = projectDirectory,
            initialAction = buildManagerInitialAction,
            onInitialActionConsumed = { buildManagerInitialAction = null },
            onDismiss = { showBuildManager = false; buildManagerInitialAction = null },
            onStatus = { status = it }
        )
    }

    if (showSceneView) {
        Dialog(onDismissRequest = { showSceneView = false }) {
            Surface(
                Modifier.fillMaxWidth().fillMaxHeight(0.94f),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Text("Scene View", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${gameObjectScene.objects.count { it.active }} active / ${gameObjectScene.objects.size} objects",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(onClick = {
                            viewportCommandSequence += 1
                            viewportCommand = Triple("FRAME_SELECTED", selectedGameObjectId, viewportCommandSequence)
                        }, enabled = selectedGameObjectId != null) { Text("Frame Selected") }
                        OutlinedButton(onClick = {
                            viewportCommandSequence += 1
                            viewportCommand = Triple("FRAME_ALL", null, viewportCommandSequence)
                        }) { Text("Frame All") }
                        OutlinedButton(onClick = { showGameObjectEditor = true }) { Text("Hierarchy") }
                        OutlinedButton(onClick = { showSceneManager = true }) { Text("Scene Settings") }
                        OutlinedButton(onClick = { showVehicleEditorDialog = true }) { Text("Vehicles") }
                        TextButton(onClick = { showSceneView = false }) { Text("Close") }
                    }
                    Box(
                        Modifier.fillMaxWidth().weight(1f)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        EmbeddedPreview(
                            spec = spec,
                            gameObjectScene = gameObjectScene,
                            characterCommand = characterPreviewCommand,
                            audioCommand = null,
                            viewportCommand = viewportCommand,
                            runCommand = null,
                            onRuntimeMetrics = { runtimeMetrics = it },
                            showDebugOverlay = debugModeEnabled,
                            sceneOnly = true,
                            editorCameraControls = true,
                            selectedObjectId = selectedGameObjectId,
                            onSceneChange = { updateGameObjectScene(it) },
                            onSelectObject = { selectedGameObjectId = it }
                        )
                    }
                    Text(
                        "Mesh editing: choose OBJECT / VERTEX / EDGE / FACE / SCULPT / MOVE • Ctrl+click adds vertices • Alt+left drag orbits • Shift+left / right drag pans • Wheel zooms",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }

    if (show3DViewportDialog) {
        Dialog(onDismissRequest = { show3DViewportDialog = false }) {
            Surface(Modifier.fillMaxWidth().fillMaxHeight(0.96f), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Text("3D Viewport", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${gameObjectScene.objects.count { it.active }} active / ${gameObjectScene.objects.size} objects",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(onClick = {
                            viewportCommandSequence += 1
                            viewportCommand = Triple("FRAME_SELECTED", selectedGameObjectId, viewportCommandSequence)
                        }, enabled = selectedGameObjectId != null) { Text("Focus Selected") }
                        OutlinedButton(onClick = {
                            viewportCommandSequence += 1
                            viewportCommand = Triple("FRAME_ALL", null, viewportCommandSequence)
                        }) { Text("Frame All") }
                        OutlinedButton(onClick = { showGameObjectEditor = true }) { Text("Hierarchy") }
                        OutlinedButton(onClick = { createGameObject(GameObjectType.CUBE) }) { Text("Add Cube") }
                        TextButton(onClick = { show3DViewportDialog = false }) { Text("Close") }
                    }
                    Box(
                        Modifier.fillMaxWidth().weight(1f)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        EmbeddedPreview(
                            spec = spec,
                            gameObjectScene = gameObjectScene,
                            characterCommand = characterPreviewCommand,
                            audioCommand = null,
                            viewportCommand = viewportCommand,
                            runCommand = null,
                            onRuntimeMetrics = { runtimeMetrics = it },
                            showDebugOverlay = debugModeEnabled,
                            sceneOnly = true,
                            editorCameraControls = true
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val selectedObject = gameObjectScene.objects.firstOrNull { it.id == selectedGameObjectId }
                        Text("Selected: ${selectedObject?.name ?: "None"}")
                        Text("Total: ${gameObjectScene.objects.size}")
                        Text("Active: ${gameObjectScene.objects.count { it.active }}")
                    }
                    Text(
                        "Click a mesh to select • Choose VERTEX / EDGE / FACE / SCULPT / MOVE for component editing • Ctrl+click adds vertices • Alt+left drag orbits • Shift+left / right drag pans • Wheel zooms",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }

    if (showGameViewDialog) {
        Dialog(onDismissRequest = { showGameViewDialog = false }) {
            Surface(Modifier.fillMaxWidth().fillMaxHeight(0.94f), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Text("Game View", style = MaterialTheme.typography.titleLarge)
                        Text("Live game output", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { sendRunCommand("PLAY") }) { Text("Play") }
                        TextButton(onClick = { pauseGame() }) { Text("Pause") }
                        TextButton(onClick = { stopGame() }) { Text("Stop") }
                        TextButton(onClick = { restartGame() }) { Text("Restart") }
                        TextButton(onClick = { showGameViewDialog = false }) { Text("Close") }
                    }
                    Box(
                        Modifier.fillMaxWidth().weight(1f)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        EmbeddedPreview(
                            spec = spec,
                            gameObjectScene = gameObjectScene,
                            characterCommand = characterPreviewCommand,
                            audioCommand = audioPreviewCommand,
                            viewportCommand = viewportCommand,
                            runCommand = runCommand,
                            onRuntimeMetrics = { runtimeMetrics = it },
                            showDebugOverlay = debugModeEnabled
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("FPS: ${runtimeMetrics.fps}")
                        Text("Frame: ${runtimeMetrics.frameTimeMs} ms")
                        Text("Objects: ${runtimeMetrics.activeObjectCount}/${runtimeMetrics.objectCount}")
                        Text("State: ${runtimeMetrics.state}")
                    }
                    Text(runtimeMetrics.diagnostics, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (showRunPreviewDialog) {
        Dialog(onDismissRequest = { showRunPreviewDialog = false }) {
            Surface(Modifier.fillMaxWidth().fillMaxHeight(0.92f), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("3D Game Preview", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { sendRunCommand("PLAY") }) { Text("Play") }
                        TextButton(onClick = { pauseGame() }) { Text("Pause") }
                        TextButton(onClick = { stopGame() }) { Text("Stop") }
                        TextButton(onClick = { restartGame() }) { Text("Restart") }
                        TextButton(onClick = { showRunPreviewDialog = false }) { Text("Close") }
                    }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        EmbeddedPreview(spec, gameObjectScene, characterPreviewCommand, audioPreviewCommand, viewportCommand, runCommand, { runtimeMetrics = it }, debugModeEnabled)
                    }
                    Text(runtimeMetrics.diagnostics, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (showGridSettingsDialog) {
        GridSettingsDialog(
            document = gameObjectScene,
            onDocumentChange = { updateGameObjectScene(it) },
            onStatus = { status = it },
            onDismiss = { showGridSettingsDialog = false }
        )
    }

    if (showEnvironmentDialog) {
        EnvironmentDialog(
            document = gameObjectScene,
            onDocumentChange = { updateGameObjectScene(it) },
            onStatus = { status = it },
            onOpenAssetEditor = { showEnvironmentDialog = false; showEnvironmentAssetEditor = true },
            onDismiss = { showEnvironmentDialog = false }
        )
    }

    if (showEnvironmentAssetEditor) {
        EnvironmentAssetEditorDialog(projectDirectory, gameObjectScene, { updateGameObjectScene(it) }, { status = it }, { showEnvironmentAssetEditor = false })
    }

    if (showWeaponEditorDialog) {
        val currentProject = projectDirectory
        if (currentProject != null) {
            WeaponEditorDialog(
                projectDirectory = currentProject,
                scene = gameObjectScene,
                selectedSceneObjectId = selectedGameObjectId,
                onSceneChange = { updateGameObjectScene(it) },
                onSelectObject = { selectedGameObjectId = it },
                onStatus = { status = it },
                onDismiss = { showWeaponEditorDialog = false }
            )
        } else {
            showWeaponEditorDialog = false
        }
    }

    if (showMilitaryFieldEquipmentDialog) {
        MilitaryFieldEquipmentDialog(
            scene = gameObjectScene,
            onSceneChange = { updateGameObjectScene(it) },
            onStatus = { status = it },
            onDismiss = { showMilitaryFieldEquipmentDialog = false }
        )
    }

    if (showFieldOperationsDialog) {
        FieldOperationsDialog(
            scene = gameObjectScene,
            onSceneChange = { updateGameObjectScene(it) },
            onStatus = { status = it },
            onDismiss = { showFieldOperationsDialog = false }
        )
    }

    if (showMilitaryCommandDialog) {
        MilitaryCommandDialog(
            scene = gameObjectScene,
            onSceneChange = { updateGameObjectScene(it) },
            onStatus = { status = it },
            onDismiss = { showMilitaryCommandDialog = false }
        )
    }

    if (showVehicleEditorDialog) {
        VehicleEditorDialog(
            scene = gameObjectScene,
            onSceneChange = { updateGameObjectScene(it) },
            onStatus = { status = it },
            onDismiss = { showVehicleEditorDialog = false }
        )
    }

    if (showLightingDialog) {
        LightingDialog(
            scene = gameObjectScene,
            onSceneChange = { updateGameObjectScene(it) },
            onSelectObject = { selectedGameObjectId = it },
            onFrameObject = { objectId ->
                viewportCommandSequence += 1
                viewportCommand = Triple("FRAME_SELECTED", objectId, viewportCommandSequence)
            },
            onStatus = { status = it },
            onDismiss = { showLightingDialog = false }
        )
    }

    if (showSceneManager) {
        val currentProject = projectDirectory
        if (currentProject != null) {
            SceneManagerDialog(
                projectDirectory = currentProject,
                document = gameObjectScene,
                activeFile = activeSceneFile,
                selectedObjectId = selectedGameObjectId,
                onDocumentChange = { updatedScene -> updateGameObjectScene(updatedScene) },
                onActiveFileChange = { file ->
                    activeSceneFile = file
                    val marker = File(currentProject, ".active-scene")
                    if (file == null) marker.delete() else {
                        val root = File(currentProject, "scenes").canonicalFile
                        val selected = file.canonicalFile
                        if (selected.toPath().startsWith(root.toPath())) marker.writeText(selected.relativeTo(currentProject).invariantSeparatorsPath, Charsets.UTF_8)
                    }
                },
                onFrame = { action, objectId ->
                    viewportCommandSequence += 1
                    viewportCommand = Triple(action, objectId, viewportCommandSequence)
                },
                onStatus = { status = it },
                onDismiss = { showSceneManager = false }
            )
        } else showSceneManager = false
    }

    helpTopic?.let { topic ->
        HelpCenterDialog(
            topic = topic,
            onDismiss = { helpTopic = null },
            onStatus = { status = it },
            onAction = { action ->
                helpTopic = null
                when (action) {
                    "CREATE_PROJECT" -> {
                        runCatching { projectDirectory?.let { DevImpactProjectStore.saveWorkingCopy(it, source) } }
                        newProjectName = ""
                        showNewProjectDialog = true
                    }
                    "FOCUS_SPECIFICATION" -> {
                        specificationFocusRequester.requestFocus()
                        status = "Game Specification editor focused. Enter or revise your game description here."
                    }
                    "ADD_CUBE" -> createGameObject(GameObjectType.CUBE)
                    "IMPORT_ASSETS" -> {
                        if (projectDirectory == null) {
                            status = "Open or create a project before importing assets."
                        } else {
                            assetManagerStartImport = true
                            showAssetManager = true
                        }
                    }
                    "PLAY_GAME" -> playGame()
                    "OPEN_BUILD_MANAGER" -> showBuildManager = true
                    "OPEN_TOOLS" -> showToolsWorkbench = true
                    "OPEN_DOCUMENTATION" -> helpTopic = "Documentation"
                    "SHORTCUT_FOCUS_EDITOR" -> {
                        specificationFocusRequester.requestFocus()
                        status = "Specification editor focused. Keyboard shortcuts are ready to use."
                    }
                    else -> {
                        val command = when (action.removePrefix("SHORTCUT_")) {
                            "UNDO" -> "Undo"; "REDO" -> "Redo"; "CUT" -> "Cut"; "COPY" -> "Copy";
                            "PASTE" -> "Paste"; "SELECT_ALL" -> "Select All"; "FIND" -> "Find";
                            "REPLACE" -> "Replace"; "DUPLICATE" -> "Duplicate"; else -> null
                        }
                        if (action.startsWith("SHORTCUT_") && command != null) {
                            helpTopic = null
                            editCommand(command, sceneContext = true)
                            status = "Executed shortcut command: $command"
                        } else status = "Unknown help action: $action"
                    }
                }
            }
        )
    }

    if (showToolsWorkbench) {
        ToolsWorkbenchDialog(
            projectDirectory = projectDirectory,
            scene = gameObjectScene,
            initialTool = activeToolsTool,
            onDismiss = { showToolsWorkbench = false },
            onStatus = { status = it }
        )
    }

    if (showProjectBrowser) {
        val currentProject = projectDirectory
        if (currentProject != null) {
            ProjectBrowserDialog(
                projectDirectory = currentProject,
                onDismiss = { showProjectBrowser = false },
                onStatus = { status = it }
            )
        } else showProjectBrowser = false
    }

    if (showProjectVersionHistory) {
        projectDirectory?.let { currentProject ->
            ProjectVersionHistoryDialog(currentProject, { status = it }, { showProjectVersionHistory = false })
        } ?: run { showProjectVersionHistory = false }
    }

    if (showGameplayScriptEditor) {
        projectDirectory?.let { currentProject ->
            GameplayScriptEditorDialog(currentProject, gameObjectScene, selectedGameObjectId,
                { updateGameObjectScene(it) }, { status = it }, { showGameplayScriptEditor = false })
        } ?: run { showGameplayScriptEditor = false }
    }
    if (showGameplayPluginManager) {
        projectDirectory?.let { currentProject ->
            GameplayPluginManagerDialog(currentProject, { status = it }, { showGameplayPluginManager = false })
        } ?: run { showGameplayPluginManager = false }
    }

    if (showGameplayAuthoring) {
        projectDirectory?.let { currentProject ->
            GameplayAuthoringDialog(
                projectDirectory = currentProject,
                onStatus = { status = it },
                onDismiss = { showGameplayAuthoring = false }
            )
        } ?: run { showGameplayAuthoring = false }
    }

    if (showTerrainAudioWorkshop) {
        val currentProject = projectDirectory
        if (currentProject != null) {
            TerrainAudioWorkshopDialog(
                projectDirectory = currentProject,
                scene = gameObjectScene,
                selectedObjectId = selectedGameObjectId,
                onSelectObject = { selectedGameObjectId = it },
                onSceneChange = { updateGameObjectScene(it) },
                onStatus = { status = it },
                onDismiss = { showTerrainAudioWorkshop = false }
            )
        } else showTerrainAudioWorkshop = false
    }

    if (showAnimationTimeline) {
        if (projectDirectory != null) {
            AnimationTimelineDialog(
                scene = gameObjectScene,
                selectedId = selectedGameObjectId,
                onSelect = { selectedGameObjectId = it },
                onSceneChange = { updateGameObjectScene(it) },
                onDismiss = { showAnimationTimeline = false }
            )
        } else showAnimationTimeline = false
    }

    if (showAssetBrowser) {
        val currentProject = projectDirectory
        if (currentProject != null) {
            AssetBrowserDialog(
                projectDirectory = currentProject,
                onDismiss = { showAssetBrowser = false },
                onStatus = { status = it }
            )
        } else showAssetBrowser = false
    }

    if (showAssetManager) {
        val currentProject = projectDirectory
        if (currentProject != null) {
            AssetManagerDialog(
                projectDirectory = currentProject,
                scene = gameObjectScene,
                startWithImport = assetManagerStartImport,
                startWithCreateMaterial = assetManagerStartCreateMaterial,
                startWithCreateTexture = assetManagerStartCreateTexture,
                startWithCreateShader = assetManagerStartCreateShader,
                startWithCreateScript = assetManagerStartCreateScript,
                startWithCreateAnimation = assetManagerStartCreateAnimation,
                startWithCreatePrefab = assetManagerStartCreatePrefab,
                startWithCreateAudio = assetManagerStartCreateAudio,
                selectedObjectId = selectedGameObjectId,
                onSceneChange = { updateGameObjectScene(it) },
                onDismiss = {
                    showAssetManager = false
                    assetManagerStartImport = false
                    assetManagerStartCreateMaterial = false
                    assetManagerStartCreateTexture = false
                    assetManagerStartCreateShader = false
                    assetManagerStartCreateScript = false
                    assetManagerStartCreateAnimation = false
                    assetManagerStartCreatePrefab = false
                    assetManagerStartCreateAudio = false
                },
                onStatus = { status = it }
            )
        } else showAssetManager = false
    }

    if (showGameObjectEditor) {
        GameObjectEditorPanel(
            scene = gameObjectScene,
            selectedId = selectedGameObjectId,
            onSelect = { selectedGameObjectId = it },
            onSceneChange = { updateGameObjectScene(it) },
            canUndoScene = sceneUndoIndex > 0,
            canRedoScene = sceneUndoIndex < sceneUndoHistory.lastIndex,
            onUndoScene = ::undoSceneEdit,
            onRedoScene = ::redoSceneEdit,
            onCharacterCommand = { id, command ->
                characterCommandSequence += 1
                characterPreviewCommand = Triple(id, command, characterCommandSequence)
            },
            onAudioCommand = { id, command ->
                audioCommandSequence += 1
                audioPreviewCommand = Triple(id, command, audioCommandSequence)
            },
            onClose = { showGameObjectEditor = false }
        )
    }
    if (showCreate3DObjectDialog) {
        val primitiveOptions = listOf(
            GameObjectType.CUBE to ("Cube" to "Six-sided solid primitive for blocks, platforms and props."),
            GameObjectType.SPHERE to ("Sphere" to "Round primitive for balls, planets and spherical props."),
            GameObjectType.PLANE to ("Plane" to "Flat surface primitive for floors, walls and simple surfaces."),
            GameObjectType.CYLINDER to ("Cylinder" to "Circular solid primitive for pillars, wheels and columns."),
            GameObjectType.CAPSULE to ("Capsule" to "Rounded capsule primitive for props and character-shaped meshes.")
        )
        AlertDialog(
            onDismissRequest = { showCreate3DObjectDialog = false },
            title = { Text("Create 3D Object") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose a mesh primitive to add to the active scene.")
                    primitiveOptions.forEach { (type, details) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            RadioButton(selected = selectedPrimitiveType == type, onClick = { selectedPrimitiveType = type })
                            Column(Modifier.weight(1f)) {
                                Text(details.first, style = MaterialTheme.typography.titleSmall)
                                Text(details.second, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Divider()
                    Text("The created object includes Mesh Filter, Mesh Renderer, Material and Collider components. You can edit its Transform, material and collider in Inspector.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    createGameObject(selectedPrimitiveType)
                    showCreate3DObjectDialog = false
                }) { Text("Create in Scene") }
            },
            dismissButton = {
                TextButton(onClick = { showCreate3DObjectDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPreferencesDialog) {
        AlertDialog(
            onDismissRequest = { showPreferencesDialog = false },
            title = { Text("Editor Preferences") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Changes are saved immediately and remain active after restarting the editor.", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = autoSaveEdits, onCheckedChange = { enabled ->
                            runCatching {
                                projectPreferences.putBoolean("edit.autoSave", enabled)
                                projectPreferences.flush()
                                autoSaveEdits = enabled
                                status = if (enabled) "Preference saved: specification edits are automatically written to the project working copy." else "Preference saved: automatic specification saving is disabled; use Save to preserve changes."
                            }.onFailure { status = "Could not save Auto Save preference: ${it.message}" }
                        })
                        Column {
                            Text("Automatically save specification edits", style = MaterialTheme.typography.bodyLarge)
                            Text("Write changes to the project working copy as you edit.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = confirmSceneDeletion, onCheckedChange = { enabled ->
                            runCatching {
                                projectPreferences.putBoolean("scene.confirmDeletion", enabled)
                                projectPreferences.flush()
                                confirmSceneDeletion = enabled
                                status = if (enabled) "Preference saved: deleting scene objects requires confirmation." else "Preference saved: scene objects will be deleted immediately; Undo remains available."
                            }.onFailure { status = "Could not save deletion-confirmation preference: ${it.message}" }
                        })
                        Column {
                            Text("Confirm before deleting scene objects", style = MaterialTheme.typography.bodyLarge)
                            Text("When disabled, Delete removes the selected object and its children immediately.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = restoreLastProject, onCheckedChange = { enabled ->
                            runCatching {
                                projectPreferences.putBoolean("startup.restoreLastProject", enabled)
                                projectPreferences.flush()
                                restoreLastProject = enabled
                                status = if (enabled) "Preference saved: the last project will be restored at startup." else "Preference saved: the editor will start without reopening the previous project."
                            }.onFailure { status = "Could not save startup preference: ${it.message}" }
                        })
                        Column {
                            Text("Reopen the last project at startup", style = MaterialTheme.typography.bodyLarge)
                            Text("Restore the most recently opened project when the editor launches.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextButton(onClick = {
                        runCatching {
                            projectPreferences.putBoolean("edit.autoSave", true)
                            projectPreferences.putBoolean("scene.confirmDeletion", true)
                            projectPreferences.putBoolean("startup.restoreLastProject", true)
                            projectPreferences.flush()
                            autoSaveEdits = true
                            confirmSceneDeletion = true
                            restoreLastProject = true
                            status = "Editor preferences restored to defaults and saved."
                        }.onFailure { status = "Could not restore preference defaults: ${it.message}" }
                    }) { Text("Restore Defaults") }
                }
            },
            confirmButton = { TextButton(onClick = { showPreferencesDialog = false }) { Text("Done") } }
        )
    }
    if (showShortcutsDialog) {
        val shortcutEntries = listOf(
            "Ctrl+Z" to "Undo the last specification edit",
            "Ctrl+Shift+Z" to "Redo the last specification edit",
            "Ctrl+Y" to "Redo the last specification edit",
            "Ctrl+X" to "Cut selected specification text",
            "Ctrl+C" to "Copy selected specification text",
            "Ctrl+V" to "Paste text at the cursor or replace the selection",
            "Ctrl+A" to "Select the entire game specification",
            "Ctrl+F" to "Find the next occurrence in the specification",
            "Ctrl+H" to "Replace all matching text after confirmation",
            "Ctrl+D" to "Duplicate the selected specification text"
        )
        AlertDialog(
            onDismissRequest = { showShortcutsDialog = false },
            title = { Text("Keyboard Shortcuts") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("These shortcuts work while the Game Specification editor has keyboard focus.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    shortcutEntries.forEach { (keys, description) ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                                Text(keys, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
                            }
                            Text(description, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val shortcutText = shortcutEntries.joinToString("\n") { (keys, description) -> "$keys — $description" }
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(shortcutText), null)
                        status = "Keyboard shortcut reference copied to the system clipboard."
                    } catch (e: Exception) {
                        status = "Could not copy keyboard shortcuts: ${e.message}"
                    }
                }) { Text("Copy Shortcuts") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showShortcutsDialog = false
                        specificationFocusRequester.requestFocus()
                        status = "Specification editor focused. Keyboard shortcuts are ready to use."
                    }) { Text("Focus Editor") }
                    TextButton(onClick = { showShortcutsDialog = false }) { Text("Close") }
                }
            }
        )
    }
    if (showNewProjectDialog) {
        AlertDialog(
            onDismissRequest = { showNewProjectDialog = false },
            title = { Text("Create a completely new game project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Game name") },
                        placeholder = { Text("Example: Neon Drift") },
                        singleLine = true
                    )
                    Text("Project location", style = MaterialTheme.typography.labelLarge)
                    Text(
                        workspaceDirectory?.absolutePath ?: "No workspace selected",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            DevImpactProjectStore.chooseDirectory("Choose the games workspace folder", true)?.let {
                                workspaceDirectory = it
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Choose workspace folder…") }
                    Text(
                        "A complete project folder will be created with a default scene, asset folders, scripts, shaders and separate specification files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val workspace = workspaceDirectory
                            ?: throw IllegalStateException("Choose a workspace folder before creating the project.")
                        projectDirectory?.let { current -> DevImpactProjectStore.saveWorkingCopy(current, source) }
                        val game = DevImpactProjectStore.createProject(workspace, newProjectName)
                        gameProjects.add(game)
                        projectDirectory = game.directory
                        GraphicsSettingsRuntime.apply(DesktopGraphicsSettings())
                        QualitySettingsRuntime.apply(DesktopQualitySettings())
                        AudioSettingsRuntime.apply(DesktopAudioSettings())
                        DevImpactProjectStore.recordRecentProject(game.directory)
                        savedSpecifications.clear()
                        resetEditorHistory("")
                        spec = null
                        gameObjectScene = GameObjectSceneStore.readDocument(File(game.directory, "scenes/main.scene.json"))
                        activeSceneFile = File(game.directory, "scenes/main.scene.json")
                        selectedGameObjectId = gameObjectScene.objects.firstOrNull()?.id
                        sceneUndoHistory.clear()
                        sceneUndoHistory.add(gameObjectScene)
                        sceneUndoIndex = 0
                        status = "Created ${game.name}. A new project with its own default scene and asset structure is ready."
                        showNewProjectDialog = false
                    } catch (e: Exception) { status = "Could not create game project: ${e.message}" }
                }, enabled = newProjectName.isNotBlank()) { Text("Create game") }
            },
            dismissButton = { TextButton(onClick = { showNewProjectDialog = false }) { Text("Cancel") } }
        )
    }

    if (showVersionNameDialog) {
        AlertDialog(
            onDismissRequest = { showVersionNameDialog = false },
            title = { Text("Save a separate specification version") },
            text = {
                OutlinedTextField(
                    value = newVersionName,
                    onValueChange = { newVersionName = it },
                    label = { Text("Version name") },
                    placeholder = { Text("Example: Add two new obstacles") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val directory = requireNotNull(projectDirectory)
                        val saved = DevImpactProjectStore.saveVersion(directory, newVersionName, source)
                        savedSpecifications.add(saved)
                        DevImpactProjectStore.saveWorkingCopy(directory, source)
                        status = "Saved new independent version: ${saved.name}"
                        showVersionNameDialog = false
                    } catch (e: Exception) {
                        status = "Could not save version: ${e.message}"
                    }
                }, enabled = newVersionName.isNotBlank()) { Text("Save version") }
            },
            dismissButton = {
                TextButton(onClick = { showVersionNameDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAdMobSettingsDialog) {
        AdMobSettingsDialog(projectDirectory = projectDirectory, onDismiss = { showAdMobSettingsDialog = false }, onSaved = { status = it })
    }

    if (showAndroidToolchainManager) {
        AndroidToolchainManagerDialog(projectDirectory = projectDirectory, onDismiss = { showAndroidToolchainManager = false })
    }

    projectSettingsSection?.let { section ->
        val current = projectDirectory
        if (current != null) {
            ProjectSettingsDialog(
                projectDirectory = current,
                prompt = source,
                initialSection = section,
                onDismiss = { projectSettingsSection = null },
                onStatus = { status = it }
            )
        } else projectSettingsSection = null
    }


    if (showCharacterCreatorDialog) {
        CharacterCreatorDialog(
            initial = runCatching { PromptParser.parse(source).bodyProportions }
                .getOrElse { spec?.bodyProportions ?: HumanBodyProportions() },
            initialEditableMesh = gameObjectScene.objects.firstOrNull {
                it.id == selectedGameObjectId && it.type == GameObjectType.CHARACTER
            }?.editableMesh,
            onDismiss = { showCharacterCreatorDialog = false },
            onApply = { definition, report, editableMesh, anatomicalRig, mandibleState, eyeModel, materialModel ->
                val body = definition.body
                val appearance = definition.appearance
                val directives = buildList {
                    add("height ${body.heightMeters} m")
                    add("shoulder width ${body.shoulderWidth}")
                    add("chest width ${body.chestWidth}")
                    add("waist width ${body.waistWidth}")
                    add("hip width ${body.hipWidth}")
                    add("muscularity ${body.muscularity}")
                    add("body fat ${body.bodyFat}")
                    add(if (appearance.style == "CARTOON") "cartoon character" else "realistic character")
                    add(when (appearance.clothing) {
                        "RED" -> "red clothing"
                        "BLACK" -> "black clothing"
                        "WHITE" -> "white clothing"
                        "GREEN" -> "green clothing"
                        else -> "blue clothing"
                    })
                    add(when (appearance.skinTone) {
                        "LIGHT" -> "light skin"
                        "DARK" -> "dark skin"
                        else -> "medium skin tone"
                    })
                    add(when (appearance.hairStyle) {
                        "PONYTAIL" -> "ponytail"
                        "CURLY" -> "curly hair"
                        "LONG" -> "long hair"
                        "BUZZ" -> "buzz cut"
                        else -> "short hair"
                    })
                    add(when (appearance.hairColor) {
                        "BLONDE" -> "blonde hair"
                        "BROWN" -> "brown hair"
                        "RED" -> "red hair"
                        "SILVER" -> "silver hair"
                        else -> "black hair"
                    })
                    add(when (appearance.outfitStyle) {
                        "SUIT" -> "business suit"
                        "HOODIE" -> "hoodie"
                        "JACKET" -> "jacket"
                        "SPORT" -> "sportswear"
                        else -> "casual outfit"
                    })
                }
                val marker = "\n\nCHARACTER CREATOR OVERRIDES\n"
                val cleanSource = source.substringBefore(marker)
                val updatedSource = cleanSource.trimEnd() + marker + directives.joinToString("\n")
                setEditorText(updatedSource)
                runCatching { PromptParser.parse(updatedSource) }
                    .onSuccess { parsed ->
                        spec = parsed
                        viewportCommandSequence += 1
                        viewportCommand = Triple("FRAME_ALL", null, viewportCommandSequence)
                        sendRunCommand("RESTART")
                        status = "Built '${definition.name}': ${report.vertexCount} vertices, ${report.triangleCount} triangles. Character settings applied; live 3D preview is rebuilding."
                        if (editableMesh != null) {
                            runCatching {
                                val scene = GameObjectScene(gameObjectScene)
                                val selected = selectedGameObjectId?.let { scene.find(it) }
                                    ?.takeIf { it.type == GameObjectType.CHARACTER }
                                val target = selected?.takeIf {
                                    it.editableMesh == null || it.editableMesh == editableMesh
                                } ?: scene.create(GameObjectType.CHARACTER, definition.name)
                                target.name = definition.name
                                scene.setEditableMesh(target.id, editableMesh)
                                val skinPrimitive = materialModel.primitives.firstOrNull { it.name == "skin" }
                                if (skinPrimitive != null) {
                                    scene.find(target.id)!!.characterMaterialSet =
                                        CharacterPackageSceneImporter.materialSetForPrimitive(
                                            skinPrimitive, editableMesh.indices.size
                                        )
                                    val skinMaterial = skinPrimitive.material
                                    scene.find(target.id)!!.material = MaterialComponent(
                                        color = Float3(skinMaterial.baseColor.x, skinMaterial.baseColor.y, skinMaterial.baseColor.z),
                                        metallic = skinMaterial.metallic.coerceIn(0f, 1f),
                                        roughness = skinMaterial.roughness.coerceIn(0f, 1f),
                                        emissive = Float3(skinMaterial.emissive.x, skinMaterial.emissive.y, skinMaterial.emissive.z)
                                    )
                                }
                                // Apply the exact facial authoring data from CharacterDefinition
                                // after mesh assignment, which may invalidate rigs on topology changes.
                                scene.setCharacterFacialAuthoringData(
                                    target.id, definition.facialRig, definition.facialBlendShapes,
                                    definition.facialBindMesh
                                )
                                scene.setAnatomicalFacialAuthoringData(
                                    target.id, definition.anatomicalFacialRig,
                                    definition.anatomicalFacialBindMesh, definition.anatomicalFacialPose,
                                    definition.anatomicalFacialActionUnits
                                )
                                scene.subtree(target.id)
                                    .filter {
                                        it.id != target.id &&
                                            (it.name.startsWith("__gplatform_eye_") ||
                                                it.name.startsWith("__gplatform_material_"))
                                    }
                                    .forEach { scene.remove(it.id) }
                                val eyePrimitives = materialModel.primitives.filter {
                                    it.name.startsWith("eye-white-") || it.name.startsWith("iris-") ||
                                        it.name.startsWith("pupil-") || it.name.startsWith("eyelid-")
                                }
                                require(eyePrimitives.count { it.name.startsWith("eye-white-") || it.name.startsWith("iris-") || it.name.startsWith("pupil-") } == 6) {
                                    "Character eye geometry is incomplete: expected six independent eyeball/iris/pupil primitives."
                                }
                                require(eyePrimitives.count { it.name.startsWith("eyelid-") } == 4) {
                                    "Character eyelid geometry is incomplete: expected upper and lower lid surfaces for both eyes."
                                }
                                materialModel.primitives
                                    .filter { primitive ->
                                        primitive.name != "skin" &&
                                            !primitive.name.startsWith("eye-white-") &&
                                            !primitive.name.startsWith("iris-") &&
                                            !primitive.name.startsWith("pupil-") &&
                                            !primitive.name.startsWith("eyelid-")
                                    }
                                    .forEach { primitive ->
                                        val submesh = scene.create(
                                            GameObjectType.CUBE,
                                            "__gplatform_material_${primitive.name}",
                                            target.id
                                        )
                                        scene.setEditableMesh(
                                            submesh.id,
                                            CharacterPackageSceneImporter.editableMeshFromPrimitive(primitive)
                                        )
                                        submesh.characterMaterialSet =
                                            CharacterPackageSceneImporter.materialSetForPrimitive(primitive)
                                        val sourceMaterial = primitive.material
                                        submesh.material = MaterialComponent(
                                            color = Float3(sourceMaterial.baseColor.x, sourceMaterial.baseColor.y, sourceMaterial.baseColor.z),
                                            metallic = sourceMaterial.metallic.coerceIn(0f, 1f),
                                            roughness = sourceMaterial.roughness.coerceIn(0f, 1f),
                                            emissive = Float3(sourceMaterial.emissive.x, sourceMaterial.emissive.y, sourceMaterial.emissive.z)
                                        )
                                    }
                                eyePrimitives.forEach { primitive ->
                                    val eyeGeometry = CharacterPackageSceneImporter.editableMeshFromPrimitive(primitive)
                                    val eyeObject = scene.create(
                                        GameObjectType.CHARACTER,
                                        "__gplatform_eye_${primitive.name}",
                                        target.id
                                    )
                                    scene.setEditableMesh(eyeObject.id, eyeGeometry)
                                    eyeObject.characterMaterialSet =
                                        CharacterPackageSceneImporter.materialSetForPrimitive(primitive)
                                    val color = primitive.material.baseColor
                                    eyeObject.material = MaterialComponent(
                                        color = Float3(color.x, color.y, color.z),
                                        metallic = primitive.material.metallic.coerceIn(0f, 1f),
                                        roughness = primitive.material.roughness.coerceIn(0f, 1f)
                                    )
                                }
                                anatomicalRig?.let { scene.setAutoRigComponent(target.id, it) }
                                mandibleState?.let { scene.setMandibleAuthoringState(target.id, it) }
                                updateGameObjectScene(scene.document())
                                selectedGameObjectId = target.id
                                showGameObjectEditor = true
                                status = "Restored character mesh, six independent eyeball/iris/pupil meshes, and four upper/lower eyelid surfaces as child objects in the live scene. Skin surface: ${editableMesh.vertices.size} vertices, ${editableMesh.triangleCount} triangles."
                            }.onFailure {
                                status = "Character definition applied, but the sculpted mesh could not be inserted into the scene: ${it.message}"
                            }
                        }
                    }
                    .onFailure { status = "Character was built, but the editor preview could not be updated: ${it.message}" }
                showCharacterCreatorDialog = false
            }
        )
    }

    if (showMorphTargetsDialog) {
        MorphTargetsDialog(
            initial = runCatching { PromptParser.parse(source).morphWeights }
                .getOrElse { spec?.morphWeights ?: emptyMap() },
            onDismiss = { showMorphTargetsDialog = false },
            onApply = { weights ->
                runCatching {
                    val targetId = selectedGameObjectId ?: error("Select a CHARACTER mesh in the scene before applying Morph Targets.")
                    val scene = GameObjectScene(gameObjectScene)
                    val target = scene.find(targetId) ?: error("The selected scene object no longer exists.")
                    require(target.type == GameObjectType.CHARACTER) { "Morph Targets can only be applied to a CHARACTER mesh." }
                    val deformed = scene.applyMorphTargets(targetId, weights)
                    updateGameObjectScene(scene.document())
                    status = "Applied " + weights.count { it.value > 0f } + " Morph Targets to the selected character's actual mesh (" + deformed.vertices.size + " vertices). The base mesh and weights are stored in the scene."
                }.onFailure {
                    status = "Morph Targets were not applied: " + (it.message ?: it.javaClass.simpleName)
                }
                showMorphTargetsDialog = false
            }
        )
    }

    if (showAnatomyProportionsDialog) {
        AnatomyProportionsDialog(
            initial = runCatching { PromptParser.parse(source).bodyProportions }
                .getOrElse { spec?.bodyProportions ?: HumanBodyProportions() },
            onDismiss = { showAnatomyProportionsDialog = false },
            onApply = { proportions ->
                val explicit = listOf(
                    "head width" to proportions.headWidth,
                    "head height" to proportions.headHeight,
                    "head depth" to proportions.headDepth,
                    "neck width" to proportions.neckWidth,
                    "neck length" to proportions.neckLength,
                    "shoulder width" to proportions.shoulderWidth,
                    "shoulder depth" to proportions.shoulderDepth,
                    "chest width" to proportions.chestWidth,
                    "chest depth" to proportions.chestDepth,
                    "waist width" to proportions.waistWidth,
                    "waist depth" to proportions.waistDepth,
                    "hip width" to proportions.hipWidth,
                    "hip depth" to proportions.hipDepth,
                    "upper arm length" to proportions.upperArmLength,
                    "forearm length" to proportions.forearmLength,
                    "upper arm width" to proportions.upperArmWidth,
                    "forearm width" to proportions.forearmWidth,
                    "thigh length" to proportions.upperLegLength,
                    "lower leg length" to proportions.lowerLegLength,
                    "thigh width" to proportions.thighWidth,
                    "calf width" to proportions.calfWidth,
                    "muscularity" to proportions.muscularity,
                    "body fat" to proportions.bodyFat
                ).joinToString("\n") { it.first + " " + it.second }
                val updatedSource = source.trimEnd() + "\n\nBODY PROPORTION OVERRIDES\n" + explicit
                setEditorText(updatedSource)
                runCatching { PromptParser.parse(updatedSource) }
                    .onSuccess { parsed ->
                        spec = parsed
                        status = "Anatomical dimensions applied. The live 3D character preview is rebuilding from the updated geometry."
                    }
                    .onFailure { status = "Anatomical values could not be applied: " + (it.message ?: it.javaClass.simpleName) }
                showAnatomyProportionsDialog = false
            }
        )
    }

    selectedSnapshot?.let { saved ->
        Dialog(onDismissRequest = { selectedSnapshot = null }) {
            Surface(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (saved.original) "Original game specifications" else saved.name,
                        style = MaterialTheme.typography.titleLarge
                    )
                    OutlinedTextField(
                        value = snapshotText,
                        onValueChange = { snapshotText = it },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        label = { Text("Saved specification") },
                        minLines = 12
                    )
                    Text(
                        "This window edits a copy. The saved version on disk is not overwritten.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            applyPrompt(snapshotText)
                            selectedSnapshot = null
                        }) { Text("Open in editor") }
                        OutlinedButton(onClick = {
                            selectedSnapshot = null
                            newVersionName = if (saved.original) "Revision of original" else "Revision of ${saved.name}"
                            showVersionNameDialog = true
                        }) { Text("Save as new version") }
                        TextButton(onClick = { selectedSnapshot = null }) { Text("Close") }
                    }
                }
            }
        }
    }
}
