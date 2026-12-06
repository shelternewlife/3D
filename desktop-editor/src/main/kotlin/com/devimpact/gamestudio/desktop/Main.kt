package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.background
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
    var source by remember {
        mutableStateOf(
            "Create a futuristic endless runner in a neon city with three lanes. " +
                "The player can jump, slide, and move left or right. Add trains and barriers, " +
                "glowing coins, buildings, and a starting speed of 9.5."
        )
    }
    var spec by remember { mutableStateOf<GameSpec?>(null) }
    var status by remember {
        mutableStateOf("Edit the game description. The embedded 3D preview updates automatically.")
    }

    fun parseCurrentPrompt(): GameSpec {
        val parsed = PromptParser.parse(source)
        val errors = parsed.validate()
        require(errors.isEmpty()) { errors.joinToString("\n") }
        return parsed
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("DevImpact 3D Game Studio", style = MaterialTheme.typography.headlineMedium)
        Text("DESCRIBE YOUR GAME → LIVE 3D PREVIEW → ANDROID PROJECT")
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                modifier = Modifier.weight(0.48f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("GAME SPECIFICATION", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = source,
                    onValueChange = {
                        source = it
                        try {
                            val liveSpec = PromptParser.parse(it)
                            if (liveSpec.validate().isEmpty()) {
                                spec = liveSpec
                                status = "Live preview updated."
                            } else {
                                status = "Keep editing: the preview shows the last valid description."
                            }
                        } catch (_: Exception) {
                            status = "Keep editing: the preview shows the last valid description."
                        }
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    label = { Text("Game description (ordinary text)") },
                    placeholder = {
                        Text("Example: Create a 3D racing game in a desert with three lanes, traffic, ramps and coins...")
                    },
                    minLines = 12,
                    maxLines = 24
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        try {
                            spec = parseCurrentPrompt()
                            status = "Description understood. The embedded preview is synchronized."
                        } catch (e: Exception) {
                            status = e.message ?: "Could not understand the game description."
                        }
                    }) {
                        Text("Understand description")
                    }
                    OutlinedButton(
                        enabled = source.isNotBlank(),
                        onClick = {
                            try {
                                spec = parseCurrentPrompt()
                                status = "Description validated. The embedded 3D preview is ready."
                            } catch (e: Exception) {
                                status = e.message ?: "Description is not valid yet."
                            }
                        }
                    ) {
                        Text("Validate")
                    }
                }
            }

            Column(
                modifier = Modifier.weight(0.52f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("LIVE 3D PREVIEW", style = MaterialTheme.typography.titleMedium)
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    EmbeddedPreview(spec)
                }
                Text(
                    "The scene refreshes in this panel whenever the description parses successfully.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                enabled = source.isNotBlank(),
                onClick = {
                    try {
                        val parsed = parseCurrentPrompt()
                        spec = parsed
                        val slug = parsed.title.lowercase()
                            .replace(Regex("[^a-z0-9]+"), "")
                            .ifBlank { "runner" }
                        val projectSpec = RunnerProjectSpec(
                            title = parsed.title,
                            packageName = "com.devimpact.generated.$slug",
                            theme = parsed.theme.name.lowercase(),
                            laneCount = parsed.laneCount,
                            startSpeed = parsed.startSpeed,
                            obstacles = parsed.obstacles.map { ObstacleAsset(it) }
                        )
                        val errors = projectSpec.validate()
                        require(errors.isEmpty()) { errors.joinToString("\n") }

                        val dialog = FileDialog(null as Frame?, "Select parent folder", FileDialog.SAVE)
                        dialog.file = "Choose folder"
                        dialog.isVisible = true
                        val dir = dialog.directory
                        if (dir != null) {
                            val result = AndroidProjectGenerator.generate(projectSpec, File(dir))
                            status = "Generated ${result.files.size} files. The embedded 3D preview remains visible and synchronized."
                        } else {
                            status = "Project generation cancelled."
                        }
                    } catch (e: Exception) {
                        status = "Generation failed: ${e.message}"
                    }
                }
            ) {
                Text("Generate Android project")
            }
            Text(
                "Write naturally in English, Arabic, or French. JSON is not required or shown.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        Text(status, color = MaterialTheme.colorScheme.secondary)
        spec?.let {
            Text(
                "${it.title} • ${it.theme} • ${it.laneCount} lanes • " +
                    "${it.startSpeed} speed • ${it.obstacles.size} obstacle types",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
