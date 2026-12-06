package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.devimpact.gamestudio.core.*
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "DevImpact 3D Game Studio") {
        MaterialTheme(colorScheme = darkColorScheme()) {
            EditorScreen()
        }
    }
}

@Composable
private fun EditorScreen() {
    var source by remember { mutableStateOf(exampleJson) }
    var spec by remember { mutableStateOf<RunnerProjectSpec?>(null) }
    var status by remember { mutableStateOf("Paste your structured JSON specification, then validate or open the preview.") }

    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("DevImpact 3D Game Studio", style = MaterialTheme.typography.headlineMedium)
        Text("MANUAL JSON SPECIFICATION → VALIDATION → KOTLIN CONFIG + SVG ASSETS → ANDROID PROJECT")
        OutlinedTextField(
            value = source,
            onValueChange = {
                source = it
                spec = null
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
            label = { Text("Paste game specification JSON") },
            minLines = 14
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                try {
                    spec = RunnerSpecCodec.decode(source)
                    status = "Specification valid. Ready to generate."
                } catch (e: Exception) {
                    spec = null
                    status = e.message ?: "Validation failed."
                }
            }) {
                Text("Validate JSON")
            }

            OutlinedButton(
                enabled = spec != null,
                onClick = {
                    val validatedSpec = spec ?: return@OutlinedButton
                    val dialog = FileDialog(null as Frame?, "Select parent folder", FileDialog.SAVE)
                    dialog.file = "Choose folder"
                    dialog.isVisible = true
                    val dir = dialog.directory
                    if (dir != null) {
                        try {
                            val result = AndroidProjectGenerator.generate(validatedSpec, File(dir))
                            status = "Generated ${result.files.size} files at ${result.directory.absolutePath}"
                        } catch (e: Exception) {
                            status = "Generation failed: ${e.message}"
                        }
                    }
                }
            ) {
                Text("Generate Android project")
            }

            // Preview validates the current editor text itself; users do not need to
            // press Validate JSON as a separate prerequisite.
            OutlinedButton(onClick = {
                try {
                    val validatedSpec = RunnerSpecCodec.decode(source)
                    spec = validatedSpec
                    val theme = when (validatedSpec.theme) {
                        "jungle" -> EnvironmentTheme.JUNGLE
                        "desert" -> EnvironmentTheme.DESERT
                        "snow" -> EnvironmentTheme.SNOW
                        "futuristic" -> EnvironmentTheme.FUTURISTIC
                        else -> EnvironmentTheme.CITY
                    }
                    status = "Launching 3D preview..."
                    PreviewWindow.open(
                        GameSpec(
                            title = validatedSpec.title,
                            theme = theme,
                            laneCount = validatedSpec.laneCount,
                            startSpeed = validatedSpec.startSpeed,
                            obstacles = validatedSpec.obstacles.map { it.id }
                        )
                    ) { previewStatus ->
                        status = previewStatus
                    }
                } catch (e: Exception) {
                    spec = null
                    status = e.message ?: "Preview could not be started."
                }
            }) {
                Text("Open 3D preview")
            }
        }
        Text(status, color = MaterialTheme.colorScheme.secondary)
        spec?.let {
            Text("${it.title} • ${it.theme} • ${it.laneCount} lanes • ${it.obstacles.size} obstacle types")
        }
        Text(
            "The JSON you paste is authoritative. No AI specification-writing engine is used.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private val exampleJson = """
{
 "schemaVersion":1,"title":"Neon Metro Runner","packageName":"com.devimpact.neonmetrorunner",
 "theme":"futuristic","laneCount":3,"startSpeed":9.5,
 "player":{"id":"hero","shape":"capsule","color":"#16C7E8","height":1.8},
 "environment":{"id":"metro","groundColor":"#29364A","skyColor":"#101A2B","props":["lamps","buildings"]},
 "obstacles":[{"id":"barrier","shape":"box","color":"#F05252","width":0.8,"height":1.0},{"id":"train","shape":"box","color":"#F6A23A","width":1.1,"height":1.7}],
 "coin":{"color":"#FFC928","radius":0.22,"value":1},"actions":["left","right","jump","slide"]
}
""".trimIndent()
