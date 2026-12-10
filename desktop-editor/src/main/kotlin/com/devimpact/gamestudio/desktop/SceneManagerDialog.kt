package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.JOptionPane

@Composable
internal fun SceneManagerDialog(
    projectDirectory: File,
    document: GameObjectSceneDocument,
    activeFile: File?,
    selectedObjectId: String?,
    onDocumentChange: (GameObjectSceneDocument) -> Unit,
    onActiveFileChange: (File?) -> Unit,
    onFrame: (String, String?) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var settings by remember(document.settings) { mutableStateOf(document.settings) }
    fun updateSettings(next: SceneSettings) {
        settings = next
        onDocumentChange(document.copy(settings = next))
    }
    fun sceneFileChooser(save: Boolean): File? {
        val root = File(projectDirectory, "scenes").apply { mkdirs() }
        val chooser = JFileChooser(root).apply {
            dialogTitle = if (save) "Save Scene As" else "Open Scene"
            fileFilter = FileNameExtensionFilter("DevImpact Scene (*.scene.json)", "json")
            isAcceptAllFileFilterUsed = false
            if (save) selectedFile = File(root, "NewScene.scene.json")
        }
        val result = if (save) chooser.showSaveDialog(null) else chooser.showOpenDialog(null)
        if (result != JFileChooser.APPROVE_OPTION) return null
        val selected = chooser.selectedFile
        val target = if (selected.name.endsWith(".scene.json")) selected else File(selected.parentFile, selected.name + ".scene.json")
        val canonicalRoot = root.canonicalFile.toPath()
        require(target.canonicalFile.toPath().startsWith(canonicalRoot)) { "Scene file must be inside the project's scenes folder." }
        return target
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.widthIn(min = 620.dp, max = 820.dp).heightIn(max = 760.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Scene Manager", style = MaterialTheme.typography.titleLarge)
                Text(activeFile?.name ?: "Unsaved Scene", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(onClick = {
                        try {
                            val root = File(projectDirectory, "scenes").apply { mkdirs() }
                            var target = File(root, "Untitled.scene.json")
                            var suffix = 2
                            while (target.exists()) target = File(root, "Untitled-${suffix++}.scene.json")
                            val fresh = GameObjectSceneDocument()
                            GameObjectSceneStore.saveTo(projectDirectory, target, fresh)
                            onDocumentChange(fresh)
                            onActiveFileChange(target)
                            onStatus("Created new scene: ${target.name}")
                        } catch (e: Exception) { onStatus("New Scene failed: ${e.message}") }
                    }) { Text("New Scene") }
                    OutlinedButton(onClick = {
                        try {
                            val file = sceneFileChooser(false) ?: return@OutlinedButton
                            val loaded = GameObjectSceneStore.readDocument(file)
                            GameObjectScene(loaded)
                            onDocumentChange(loaded)
                            onActiveFileChange(file)
                            onStatus("Opened scene: ${file.name}")
                        } catch (e: Exception) { onStatus("Open Scene failed: ${e.message}") }
                    }) { Text("Open Scene") }
                    OutlinedButton(onClick = {
                        try {
                            val file = activeFile ?: File(projectDirectory, "scenes/main.scene.json")
                            GameObjectSceneStore.saveTo(projectDirectory, file, document)
                            onActiveFileChange(file)
                            onStatus("Saved scene: ${file.name}")
                        } catch (e: Exception) { onStatus("Save Scene failed: ${e.message}") }
                    }) { Text("Save Scene") }
                    OutlinedButton(onClick = {
                        try {
                            val file = sceneFileChooser(true) ?: return@OutlinedButton
                            GameObjectSceneStore.saveTo(projectDirectory, file, document)
                            onActiveFileChange(file)
                            onStatus("Saved scene as: ${file.name}")
                        } catch (e: Exception) { onStatus("Save Scene As failed: ${e.message}") }
                    }) { Text("Save As") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedButton(onClick = {
                        try {
                            val source = activeFile ?: File(projectDirectory, "scenes/main.scene.json")
                            val target = File(source.parentFile, source.nameWithoutExtension + "-copy.scene.json")
                            var unique = target
                            var n = 2
                            while (unique.exists()) { unique = File(source.parentFile, source.nameWithoutExtension + "-copy-${n++}.scene.json") }
                            GameObjectSceneStore.saveTo(projectDirectory, unique, document)
                            onActiveFileChange(unique)
                            onStatus("Duplicated scene: ${unique.name}")
                        } catch (e: Exception) { onStatus("Duplicate Scene failed: ${e.message}") }
                    }) { Text("Duplicate Scene") }
                    OutlinedButton(onClick = {
                        val selected = document.objects.firstOrNull { it.id == selectedObjectId }
                        if (selected == null) onStatus("Select a GameObject before Frame Selected.")
                        else onFrame("FRAME_SELECTED", selected.id)
                    }) { Text("Frame Selected") }
                    OutlinedButton(onClick = { onFrame("FRAME_ALL", null) }) { Text("Frame All") }
                    OutlinedButton(onClick = {
                        try {
                            val report = PlatformSceneBridge.convert(document)
                            val details = buildString {
                                append("Android primitive preview: ${report.renderedObjectCount} object(s) ready; ")
                                append("${report.skippedObjectIds.size} object(s) skipped.")
                                if (report.warnings.isNotEmpty()) {
                                    append("\\n\\n")
                                    append(report.warnings.joinToString("\\n"))
                                }
                            }
                            JOptionPane.showMessageDialog(null, details, "Android Scene Compatibility", JOptionPane.INFORMATION_MESSAGE)
                            onStatus("Android compatibility checked: ${report.renderedObjectCount} renderable, ${report.skippedObjectIds.size} skipped.")
                        } catch (failure: Exception) {
                            onStatus("Android compatibility check failed: ${failure.message}")
                            JOptionPane.showMessageDialog(null, failure.message ?: "Scene validation failed.", "Android Scene Compatibility", JOptionPane.ERROR_MESSAGE)
                        }
                    }) { Text("Android Compatibility") }
                }
                Divider()
                Text("Scene Settings", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row { Checkbox(settings.gridVisible, { updateSettings(settings.copy(gridVisible = it)) }); Text("Show Grid") }
                        Row { Checkbox(settings.snapToGrid, { updateSettings(settings.copy(snapToGrid = it)) }); Text("Snap to Grid") }
                        Row { Checkbox(settings.environmentEnabled, { updateSettings(settings.copy(environmentEnabled = it)) }); Text("Environment enabled") }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        var gridSize by remember(settings.gridSize) { mutableStateOf(settings.gridSize.toString()) }
                        OutlinedTextField(gridSize, { gridSize = it; it.toFloatOrNull()?.takeIf { v -> v in 0.1f..100f }?.let { v -> updateSettings(settings.copy(gridSize = v)) } }, label = { Text("Grid cell size") }, singleLine = true)
                        var extent by remember(settings.gridExtent) { mutableStateOf(settings.gridExtent.toString()) }
                        OutlinedTextField(extent, { extent = it; it.toIntOrNull()?.takeIf { v -> v in 1..200 }?.let { v -> updateSettings(settings.copy(gridExtent = v)) } }, label = { Text("Grid half extent") }, singleLine = true)
                        var ambient by remember(settings.ambientIntensity) { mutableStateOf(settings.ambientIntensity.toString()) }
                        OutlinedTextField(ambient, { ambient = it; it.toFloatOrNull()?.takeIf { v -> v in 0f..1f }?.let { v -> updateSettings(settings.copy(ambientIntensity = v)) } }, label = { Text("Ambient intensity (0–1)") }, singleLine = true)
                    }
                }
                Text("Environment background color (RGB 0–1)", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    var red by remember(settings.environmentColor.x) { mutableStateOf(settings.environmentColor.x.toString()) }
                    var green by remember(settings.environmentColor.y) { mutableStateOf(settings.environmentColor.y.toString()) }
                    var blue by remember(settings.environmentColor.z) { mutableStateOf(settings.environmentColor.z.toString()) }
                    OutlinedTextField(red, { red = it; val r=it.toFloatOrNull(); val g=green.toFloatOrNull(); val b=blue.toFloatOrNull(); if(r!=null&&g!=null&&b!=null&&listOf(r,g,b).all { v -> v in 0f..1f }) updateSettings(settings.copy(environmentColor=Float3(r,g,b))) }, label={Text("R")}, singleLine=true, modifier=Modifier.weight(1f))
                    OutlinedTextField(green, { green = it; val r=red.toFloatOrNull(); val g=it.toFloatOrNull(); val b=blue.toFloatOrNull(); if(r!=null&&g!=null&&b!=null&&listOf(r,g,b).all { v -> v in 0f..1f }) updateSettings(settings.copy(environmentColor=Float3(r,g,b))) }, label={Text("G")}, singleLine=true, modifier=Modifier.weight(1f))
                    OutlinedTextField(blue, { blue = it; val r=red.toFloatOrNull(); val g=green.toFloatOrNull(); val b=it.toFloatOrNull(); if(r!=null&&g!=null&&b!=null&&listOf(r,g,b).all { v -> v in 0f..1f }) updateSettings(settings.copy(environmentColor=Float3(r,g,b))) }, label={Text("B")}, singleLine=true, modifier=Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val step = settings.gridSize
                        val snapped = document.objects.map { obj ->
                            obj.copy(transform = obj.transform.copy(position = Float3(
                                kotlin.math.round(obj.transform.position.x / step) * step,
                                kotlin.math.round(obj.transform.position.y / step) * step,
                                kotlin.math.round(obj.transform.position.z / step) * step
                            )))
                        }
                        onDocumentChange(document.copy(objects = snapped))
                        onStatus("Snapped all scene object positions to a ${step}-unit grid.")
                    }) { Text("Apply Snap to All") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}
