package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.devimpact.gamestudio.core.GameSpec
import com.devimpact.gamestudio.core.PromptParser
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "DevImpact 3D Game Studio") {
        MaterialTheme(colorScheme = darkColorScheme()) { EditorScreen() }
    }
}

@Composable
private fun EditorScreen() {
    var prompt by remember { mutableStateOf("") }
    var spec by remember { mutableStateOf<GameSpec?>(null) }
    var status by remember { mutableStateOf("Describe your 3D endless-runner game to begin.") }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("DevImpact 3D Game Studio", style = MaterialTheme.typography.headlineMedium)
        Text("PROMPT → GAME SPECIFICATION → DESKTOP PREVIEW → ANDROID", style = MaterialTheme.typography.labelMedium)
        OutlinedTextField(
            value = prompt, onValueChange = { prompt = it },
            modifier = Modifier.fillMaxWidth().weight(1f),
            label = { Text("Describe the game you want to create") },
            placeholder = { Text("Example: A futuristic city runner with three lanes, trains, barriers, coins, jumping and sliding...") },
            minLines = 8
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (prompt.isBlank()) status = "Enter a game description first."
                else {
                    val parsed = PromptParser.parse(prompt)
                    val errors = parsed.validate()
                    if (errors.isEmpty()) { spec = parsed; status = "Starter specification generated locally." }
                    else status = errors.joinToString()
                }
            }) { Text("Generate specification") }
            OutlinedButton(onClick = {
                val current = spec
                if (current == null) status = "Generate a specification first."
                else {
                    val dialog = FileDialog(null as Frame?, "Save game specification", FileDialog.SAVE)
                    dialog.file = "game.project.json"
                    dialog.isVisible = true
                    if (dialog.file != null) {
                        File(dialog.directory, dialog.file).writeText(current.toJson())
                        status = "Saved: ${dialog.directory}${dialog.file}"
                    }
                }
            }) { Text("Save project specification") }
            OutlinedButton(onClick = {
                val current = spec
                if (current == null) status = "Generate a specification first."
                else try { PreviewWindow.open(current); status = "3D preview launched." }
                catch (e: Exception) { status = "Preview error: ${e.message}" }
            }) { Text("Open 3D preview") }
        }
        Text(status, color = MaterialTheme.colorScheme.secondary)
        spec?.let { current ->
            Text("Generated configuration", style = MaterialTheme.typography.titleMedium)
            Text(current.toJson(), modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()))
            Text("Theme: ${current.theme}  •  Lanes: ${current.laneCount}  •  Speed: ${current.startSpeed}")
        }
        Text("Foundation build: offline prompt parsing and a real OpenGL preview. AI source generation and automatic APK/AAB export are not implemented yet.", style = MaterialTheme.typography.bodySmall)
    }
}
