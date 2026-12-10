package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.devimpact.gamestudio.core.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
internal fun GameplayScriptEditorDialog(
    projectDirectory: File, scene: GameObjectSceneDocument, selectedObjectId: String?,
    onSceneChange: (GameObjectSceneDocument) -> Unit, onStatus: (String) -> Unit, onDismiss: () -> Unit
) {
    val selected = scene.objects.firstOrNull { it.id == selectedObjectId }
    var source by remember(selected?.id) { mutableStateOf(selected?.script?.source ?: """# Gameplay script
var health = 100
fn recover
  set health = health + 10
end
on DAMAGE
  if health > 0
    set health = health - 10
  end
end
on UPDATE
  if health < 1
    emit DEFEATED
  end
end""") }
    var fileName by remember { mutableStateOf(selected?.name?.replace(Regex("[^A-Za-z0-9_-]"), "_")?.plus(".game") ?: "gameplay.game") }
    var message by remember { mutableStateOf("Edit, compile, test and attach a gameplay script to the selected scene object.") }
    var caseName by remember { mutableStateOf("Damage reduces health") }
    var eventName by remember { mutableStateOf("DAMAGE") }
    var initialValues by remember { mutableStateOf("health=50") }
    var expectedValues by remember { mutableStateOf("health=49") }
    var testOutput by remember { mutableStateOf<List<AiDecisionTestResult>>(emptyList()) }
    fun parseValues(raw: String): Map<String, Double> = raw.split(",").associate { token ->
        val pair = token.trim().split("=", limit = 2)
        require(pair.size == 2) { "Invalid variable assignment: $token" }
        pair[0].trim() to (pair[1].trim().toDoubleOrNull() ?: error("Invalid number: $token"))
    }
    AlertDialog(
        onDismissRequest = onDismiss, modifier = Modifier.fillMaxWidth(0.98f),
        title = { Text("Gameplay Script Editor & AI Decision Tests") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 740.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Selected object: \${selected?.name ?: "None — select an object in the Hierarchy first"}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(fileName, { fileName = it }, Modifier.weight(1f), label = { Text("Project script file (.game)") }, singleLine = true)
                    OutlinedButton(onClick = {
                        val root = File(projectDirectory, "scripts").canonicalFile
                        root.mkdirs()
                        val chooser = JFileChooser(root).apply { dialogTitle = "Open gameplay script"; fileFilter = FileNameExtensionFilter("Gameplay scripts", "game") }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                            val file = chooser.selectedFile.canonicalFile
                            require(file.toPath().startsWith(root.toPath())) { "Choose a script inside the project scripts folder." }
                            source = file.readText(Charsets.UTF_8); fileName = file.name
                        }.onFailure { message = it.message ?: "Could not open script." }
                    }) { Text("Open") }
                }
                OutlinedTextField(source, { source = it }, Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 380.dp), label = { Text("Gameplay DSL source") }, minLines = 14)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        runCatching { GameplayScriptCompiler.compile(source) }
                            .onSuccess { message = "Compile successful: \${it.events.size} event handlers, \${it.functions.size} functions, \${it.variables.size} variables." }
                            .onFailure { message = "Compile failed: \${it.message}" }
                    }) { Text("Compile") }
                    OutlinedButton(onClick = {
                        runCatching {
                            val root = File(projectDirectory, "scripts").canonicalFile
                            require(root.exists() || root.mkdirs()) { "Cannot create scripts folder." }
                            val safeName = fileName.substringAfterLast('/').substringAfterLast('\\\\').let { if (it.endsWith(".game")) it else "$it.game" }
                            val file = File(root, safeName).canonicalFile
                            require(file.toPath().startsWith(root.toPath())) { "Invalid script path." }
                            file.writeText(source, Charsets.UTF_8)
                            message = "Saved \${file.relativeTo(projectDirectory).invariantSeparatorsPath}"
                        }.onFailure { message = "Save failed: \${it.message}" }
                    }) { Text("Save .game") }
                    Button(enabled = selected != null, onClick = {
                        runCatching {
                            GameplayScriptCompiler.compile(source)
                            onSceneChange(scene.copy(objects = scene.objects.map { obj ->
                                if (obj.id == selectedObjectId) obj.copy(script = ScriptComponent(enabled = true, source = source)) else obj
                            }))
                            message = "Script compiled and attached to \${selected?.name}."
                            onStatus(message)
                        }.onFailure { message = "Attach failed: \${it.message}" }
                    }) { Text("Attach to selected object") }
                }
                Divider()
                Text("AI decision test case", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(caseName, { caseName = it }, Modifier.fillMaxWidth(), label = { Text("Test name") }, singleLine = true)
                OutlinedTextField(eventName, { eventName = it }, Modifier.fillMaxWidth(), label = { Text("Event to dispatch") }, singleLine = true)
                OutlinedTextField(initialValues, { initialValues = it }, Modifier.fillMaxWidth(), label = { Text("Initial variables: health=50, distance=4") }, singleLine = true)
                OutlinedTextField(expectedValues, { expectedValues = it }, Modifier.fillMaxWidth(), label = { Text("Expected variables: health=49") }, singleLine = true)
                Button(onClick = {
                    testOutput = runCatching {
                        AiDecisionTestRunner.run(GameplayScriptCompiler.compile(source), listOf(
                            AiDecisionTestCase(caseName, eventName, selectedObjectId, parseValues(initialValues), parseValues(expectedValues))
                        ))
                    }.getOrElse { listOf(AiDecisionTestResult(caseName, false, emptyMap(), it.message ?: "Test failed.")) }
                    message = if (testOutput.all { it.passed }) "AI decision test passed." else "AI decision test failed."
                }) { Text("Run AI decision test") }
                testOutput.forEach { result ->
                    Text("\${if (result.passed) "PASS" else "FAIL"} — \${result.caseName}", color = if (result.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Text("Actual variables: \${result.actualValues}")
                    result.failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                Text(message, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
internal fun GameplayPluginManagerDialog(projectDirectory: File, onStatus: (String) -> Unit, onDismiss: () -> Unit) {
    val manager = remember(projectDirectory.canonicalPath) { GameplayPluginManager(projectDirectory) { ConsoleLogStore.info("Plugins", it) } }
    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("Project-scoped JAR plugins run with editor-process permissions. Install trusted code only.") }
    val plugins = remember(projectDirectory, refresh) { manager.list() }
    DisposableEffect(manager) { onDispose { runCatching { manager.close() } } }
    AlertDialog(
        onDismissRequest = onDismiss, modifier = Modifier.fillMaxWidth(0.92f),
        title = { Text("Gameplay Plugin Manager") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val chooser = JFileChooser().apply { dialogTitle = "Install gameplay plugin JAR"; fileFilter = FileNameExtensionFilter("Java archives", "jar") }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                            message = "Installed \${manager.install(chooser.selectedFile).name}"; refresh++
                        }.onFailure { message = "Install failed: \${it.message}" }
                    }) { Text("Install JAR…") }
                    OutlinedButton(onClick = { refresh++ }) { Text("Refresh") }
                }
                if (plugins.isEmpty()) Text("No plugin JARs installed in the project's plugins folder.")
                plugins.forEach { plugin ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(plugin.id, style = MaterialTheme.typography.titleSmall)
                            Text("Version \${plugin.version} • API \${plugin.apiVersion}")
                            Text(plugin.message)
                            Text(if (plugin.compatible) "Compatibility: compatible / loadable" else "Compatibility: not verified or incompatible")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !plugin.loaded, onClick = {
                                    runCatching { manager.load(plugin.jar); message = "Loaded \${plugin.id}."; refresh++ }
                                        .onFailure { message = "Load failed: \${it.message}" }
                                }) { Text("Load") }
                                OutlinedButton(enabled = plugin.loaded, onClick = {
                                    runCatching { manager.unload(plugin.id); message = "Unloaded \${plugin.id}."; refresh++ }
                                        .onFailure { message = "Unload failed: \${it.message}" }
                                }) { Text("Unload") }
                            }
                        }
                    }
                }
                Text("Registered APIs: \${manager.apiFunctions().joinToString().ifBlank { "None" }}")
                Text(message, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onStatus(message); onDismiss() }) { Text("Close") } }
    )
}
