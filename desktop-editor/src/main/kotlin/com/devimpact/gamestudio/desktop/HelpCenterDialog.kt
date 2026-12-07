package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.awt.Desktop
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import javax.swing.SwingUtilities

private const val HELP_REPOSITORY = "https://github.com/shelternewlife/3D"
private const val STUDIO_VERSION = "0.1.0"

@Composable
internal fun HelpCenterDialog(topic: String, onDismiss: () -> Unit, onStatus: (String) -> Unit) {
    var updateState by remember(topic) { mutableStateOf("Not checked yet.") }
    var checking by remember(topic) { mutableStateOf(false) }
    val paragraphs = when (topic) {
        "Getting Started" -> listOf(
            "1. Create a game project with + New Game Project, or use File > New Project. Choose a workspace folder and a project name.",
            "2. Describe the game in the Game Specification editor. The live preview refreshes when the specification parses and validates.",
            "3. Save the project. Its marker, specifications, scenes and assets are stored in the project directory.",
            "4. Use GameObject to create scene objects, Component to attach supported data components, Scene to save and manage scenes, and Assets to import or create project assets.",
            "5. Press Play in Run to start the desktop simulation. Pause, Stop and Restart control the running preview.",
            "6. Use Build to open the build manager. For repository validation and packaged Windows/Android outputs, run the repository's manual workflow yourself from GitHub Actions."
        )
        "User Manual" -> listOf(
            "PROJECTS — Create, open, save, save as, and reopen recent projects. A project contains specifications, scene files and an assets directory.",
            "SPECIFICATIONS — Edit the natural-language game specification. Valid parsed changes update the preview; save versions to preserve separate revisions.",
            "SCENES — Create, open, duplicate and save scene documents. Scene settings include environment, lighting, grid and snapping controls.",
            "GAMEOBJECTS AND COMPONENTS — Create supported primitive/game objects, select them in the hierarchy and inspect their transforms and attached component data.",
            "ASSETS — Import project files and create supported material, texture, shader, script, animation, prefab and audio asset files. Some asset authoring and conversion tools are inspection/basic-file workflows rather than full production pipelines.",
            "RUN AND PREVIEW — Play, pause, stop and restart the desktop simulation. Runtime metrics are diagnostic snapshots, not a full GPU profiler.",
            "WINDOWS AND TOOLS — Open auxiliary editor windows and inspect available project/runtime data. A tool's scope is described in its own panel; unavailable engine capabilities are not simulated.",
            "BUILD — Use the Build Manager for available targets. The repository's manual-build.yml workflow is manually dispatched and is not started automatically by editor changes."
        )
        "Keyboard Shortcuts" -> listOf(
            "Ctrl+Z — Undo", "Ctrl+Y — Redo", "Ctrl+X — Cut", "Ctrl+C — Copy", "Ctrl+V — Paste",
            "Ctrl+A — Select All", "Ctrl+F — Find", "Ctrl+H — Replace", "Ctrl+D — Duplicate",
            "Shortcuts are handled by the specification editor when it has keyboard focus. Menu commands remain available when a shortcut is not active."
        )
        "API Reference" -> listOf(
            "The shared engine API is in the :game-core Gradle module (platform-independent Kotlin). The desktop editor is in :desktop-editor; the Android renderer and app are in :android-game.",
            "Core public entry points documented by this repository include EndlessRunnerEngine (gameplay simulation), Scene3D (scene graph), GltfImporter (glTF 2.x / GLB import), GltfSkinning (hierarchical skeletal pose and CPU deformation), Material3D, CameraRig, AnimationClip, Animator3D and ParticleEmitter3D.",
            "Android rendering is implemented in the android-game module. Desktop preview integration and editor UI are implemented in desktop-editor.",
            "For exact declarations, parameter types and visibility, open the Kotlin source in the repository. This in-app reference intentionally does not invent signatures that may change between commits.",
            "Repository source: $HELP_REPOSITORY/tree/main/game-core/src/main/kotlin"
        )
        "Tutorials" -> listOf(
            "TUTORIAL 1 — Create a project: choose + New Game Project, select a workspace, name the game, then write a short specification and save.",
            "TUTORIAL 2 — Create a scene: open a project, choose GameObject > Cube (or another primitive), select it, adjust its Transform in the object editor, then use Scene > Save Scene.",
            "TUTORIAL 3 — Import a model: choose Assets > Import Assets and select a supported glTF/GLB asset. For a JSON glTF file, keep its referenced buffers and textures alongside the source as required by the importer.",
            "TUTORIAL 4 — Preview gameplay: use Run > Play, inspect FPS/runtime diagnostics, then Pause or Stop. Use Restart to reset the simulation.",
            "TUTORIAL 5 — Build: open Build > Build Game, choose an available target and review the build manager output. Repository CI packaging is a separate manual GitHub Actions operation."
        )
        else -> listOf(
            "DevImpact 3D Game Studio is a desktop editor backed by a shared Kotlin game engine.",
            "This help center covers project setup, editing, scenes, objects/components, assets, runtime preview and build workflow.",
            "The repository README describes the engine architecture, supported glTF/GLB features, rendering paths, current implementation boundaries and developer build tasks.",
            "Online documentation and source: $HELP_REPOSITORY"
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(topic) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (topic) {
                    "Report a Bug" -> {
                        Text("Open a prefilled bug report in the official GitHub issue tracker. Include reproduction steps, expected and actual results, your operating system, and relevant logs. Review the text before submitting.")
                        Text("No issue is created until you review and submit it on GitHub.")
                    }
                    "Send Feedback" -> {
                        Text("Open a prefilled feature/feedback issue in the official repository. Describe the workflow, the problem it solves and the expected behavior.")
                        Text("Your browser opens the draft; nothing is transmitted by the editor until you submit it.")
                    }
                    "Check for Updates" -> {
                        Text("Installed editor version: $STUDIO_VERSION")
                        Text(updateState)
                    }
                    "About DevImpact 3D Game Studio" -> {
                        Text("DevImpact 3D Game Studio")
                        Text("Version $STUDIO_VERSION")
                        Text("A Kotlin-based desktop game editor with a shared game-core module, desktop OpenGL preview and Android renderer.")
                        Text("Project repository: $HELP_REPOSITORY")
                        Text("This version string is the current desktop package version configured in desktop-editor/build.gradle.kts.")
                    }
                    else -> paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (topic) {
                    "Documentation", "Getting Started", "User Manual", "API Reference", "Tutorials", "About DevImpact 3D Game Studio" -> {
                        val onlineUrl = if (topic == "API Reference") "$HELP_REPOSITORY/tree/main/game-core/src/main/kotlin" else "$HELP_REPOSITORY/blob/main/README.md"
                        OutlinedButton(onClick = {
                            onStatus(if (openHelpUrl(onlineUrl)) "Opened the online repository reference." else "Could not open a browser on this computer.")
                        }) { Text("Open online reference") }
                    }
                    "Report a Bug" -> Button(onClick = {
                        val opened = openHelpUrl("$HELP_REPOSITORY/issues/new?title=" + enc("[Bug] ") + "&body=" + enc("## Environment\nOS/version:\nStudio version: $STUDIO_VERSION\n\n## Steps to reproduce\n1. \n2. \n\n## Expected result\n\n## Actual result\n\n## Logs / screenshots\n"))
                        onStatus(if (opened) "Opened a prefilled bug-report draft in the browser." else "Could not open a browser on this computer.")
                    }) { Text("Open bug report") }
                    "Send Feedback" -> Button(onClick = {
                        val opened = openHelpUrl("$HELP_REPOSITORY/issues/new?title=" + enc("[Feedback] ") + "&body=" + enc("## Problem / workflow\n\n## Proposed improvement\n\n## Expected behavior\n"))
                        onStatus(if (opened) "Opened a feedback draft in the browser." else "Could not open a browser on this computer.")
                    }) { Text("Send feedback") }
                    "Check for Updates" -> {
                        Button(enabled = !checking, onClick = {
                            checking = true
                            updateState = "Checking the latest GitHub release…"
                            Thread({
                                val result = fetchLatestRelease()
                                SwingUtilities.invokeLater {
                                    checking = false
                                    updateState = result.first
                                    result.second?.let { onStatus(if (result.third) "A newer release is available: $it" else "Update check completed: $it") }
                                }
                            }, "devimpact-update-check").apply { isDaemon = true }.start()
                        }) { Text(if (checking) "Checking…" else "Check now") }
                        OutlinedButton(onClick = { openHelpUrl("$HELP_REPOSITORY/releases") }) { Text("Releases") }
                    }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

private fun openHelpUrl(value: String): Boolean = runCatching {
    require(Desktop.isDesktopSupported()) { "Desktop browser integration is not available." }
    Desktop.getDesktop().browse(URI(value))
    true
}.getOrDefault(false)

private fun fetchLatestRelease(): Triple<String, String?, Boolean> {
    var connection: HttpURLConnection? = null
    return try {
        connection = URL("https://api.github.com/repos/shelternewlife/3D/releases/latest").openConnection() as HttpURLConnection
        connection.connectTimeout = 7000
        connection.readTimeout = 7000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "DevImpact-3D-Game-Studio")
        val code = connection.responseCode
        if (code == 404) {
            Triple("No published GitHub release was found yet. Open Releases to review available versions.", "$HELP_REPOSITORY/releases", false)
        } else {
            require(code in 200..299) { "GitHub returned HTTP $code" }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val tag = Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                ?: error("The latest-release response did not contain a tag_name.")
            val url = Regex("\"html_url\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                ?: "$HELP_REPOSITORY/releases"
            val latest = tag.removePrefix("v").substringBefore("-")
            val current = STUDIO_VERSION.removePrefix("v").substringBefore("-")
            val newer = compareVersionNumbers(latest, current) > 0
            Triple(if (newer) "A newer release is available: $tag (installed: $STUDIO_VERSION)." else "No newer release detected. Latest release: $tag (installed: $STUDIO_VERSION).", url, newer)
        }
    } catch (error: Exception) {
        Triple("Update check failed: \${error.message ?: error.javaClass.simpleName}. Check your internet connection and try again.", null, false)
    } finally {
        connection?.disconnect()
    }
}

private fun compareVersionNumbers(left: String, right: String): Int {
    val a = left.split(".").map { it.toIntOrNull() ?: 0 }
    val b = right.split(".").map { it.toIntOrNull() ?: 0 }
    for (index in 0 until maxOf(a.size, b.size)) {
        val difference = a.getOrElse(index) { 0 }.compareTo(b.getOrElse(index) { 0 })
        if (difference != 0) return difference
    }
    return 0
}
