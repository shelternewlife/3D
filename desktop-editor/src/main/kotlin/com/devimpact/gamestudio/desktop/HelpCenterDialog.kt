package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import javax.swing.SwingUtilities

private const val HELP_REPOSITORY = "https://github.com/shelternewlife/3D"
private const val STUDIO_VERSION = "0.1.0"

private data class ManualSection(val first: String, val second: String, val third: String, val fourth: Pair<String, String>)
private data class TutorialLesson(val title: String, val goal: String, val instructions: String, val action: Pair<String, String>)

@Composable
internal fun HelpCenterDialog(topic: String, onDismiss: () -> Unit, onStatus: (String) -> Unit, onAction: (String) -> Unit = {}) {
    var updateState by remember(topic) { mutableStateOf("Not checked yet.") }
    var checking by remember(topic) { mutableStateOf(false) }
    var updateUrl by remember(topic) { mutableStateOf<String?>(null) }
    var documentationQuery by remember(topic) { mutableStateOf("") }
    var selectedDocumentationSection by remember(topic) { mutableStateOf("Overview") }
    var gettingStartedStep by remember(topic) { mutableIntStateOf(0) }
    var tutorialIndex by remember(topic) { mutableIntStateOf(0) }
    var bugTitle by remember(topic) { mutableStateOf("") }
    var bugSteps by remember(topic) { mutableStateOf("") }
    var bugExpected by remember(topic) { mutableStateOf("") }
    var bugActual by remember(topic) { mutableStateOf("") }
    var bugLogs by remember(topic) { mutableStateOf("") }
    var feedbackType by remember(topic) { mutableStateOf("Feature request") }
    var feedbackTitle by remember(topic) { mutableStateOf("") }
    var feedbackWorkflow by remember(topic) { mutableStateOf("") }
    var feedbackProblem by remember(topic) { mutableStateOf("") }
    var feedbackProposal by remember(topic) { mutableStateOf("") }
    var feedbackImpact by remember(topic) { mutableStateOf("") }
    val documentationSections = listOf(
        "Overview" to """GPlatform is a desktop game editor backed by a shared Kotlin game-core module. The repository is organized into :game-core (shared simulation and scene systems), :desktop-editor (desktop editor and preview), and :android-game (Android application and OpenGL ES renderer).

Use the top menu bar to access project, editing, scene, asset, build, runtime, tools, window and help commands. This documentation describes repository-backed workflows and calls out current implementation boundaries rather than implying unsupported engine features.""",
        "Create and manage projects" to """Create a project from File > New Project or + New Game Project. Choose a workspace folder and a project name. Use File > Open Project to open an existing project, File > Open Recent to reopen a recent one, and File > Save / Save As / Save All to persist your work.

Before closing a project, use the save/discard/cancel choice presented by the editor. Project files include the project marker, specifications, scene documents and Assets directory. Package Project creates a project archive; Export Project creates a distributable project copy. Keep backups before moving or manually editing project files.""",
        "Game specification editor" to """Write and edit the game's natural-language specification in the Game Specification editor. The parser validates supported specification content and the preview can refresh from successfully parsed changes. Use Edit > Find and Edit > Replace for text search and replacement. Undo and Redo track specification edits and scene edits in their respective histories.

Keyboard shortcuts are active while the specification editor has focus: Ctrl+Z Undo, Ctrl+Shift+Z or Ctrl+Y Redo, Ctrl+X Cut, Ctrl+C Copy, Ctrl+V Paste, Ctrl+A Select All, Ctrl+F Find, Ctrl+H Replace and Ctrl+D Duplicate. Preferences controls automatic saving of specification edits.""",
        "Scenes, objects and components" to """Use GameObject to create supported scene objects such as cubes, spheres, planes, cameras and lights. Select an object in the hierarchy to inspect its available properties. Use Component to attach supported component data. The Scene menu provides scene creation, opening, saving, duplication, settings, lighting, environment, grid, snapping and framing commands.

Use the Inspector to edit the selected object's supported properties. Scene changes participate in the scene undo/redo history. Deleting an object can include its child subtree; the confirmation preference controls whether a confirmation prompt is shown.""",
        "Assets and supported formats" to """Use Assets > Import Assets to bring supported files into the project. The editor includes asset inspection and authoring panels for supported material, texture, shader, script, animation, prefab and audio workflows. Use the GLTF/GLB Inspector and asset tools to inspect imported model data.

The shared importer supports glTF 2.x JSON and GLB v2 with documented resource-resolution paths. Actual format support depends on the importer and renderer. Review the Current limitations section and README before relying on advanced material, animation, mesh or texture features. Do not assume every asset tool is a complete production conversion pipeline.""",
        "Run, preview and diagnostics" to """Use Run > Play to start the desktop simulation. Pause, Stop and Restart control the active preview. Open 3D Preview or Game View to inspect the available rendering path. Tools and Window menus expose diagnostics, logs, profilers and auxiliary inspectors.

Diagnostic panels report the measurements and scope implemented by each tool. A snapshot or CPU-side measurement is not equivalent to a full hardware GPU profiler. Use Console and Log Viewer to inspect reported errors and warnings.""",
        "Build and export" to """Use Build > Build Game or a platform-specific build command to open the Build Manager and review available targets. The repository also provides a manual GitHub Actions workflow named GPlatform - Manual Build. It is manually dispatched from the Actions page on the main branch and is not started automatically by editor changes.

The workflow can run repository tests and package Windows desktop and Android outputs. A successful source edit or commit does not prove that a build or device runtime test has passed. Review the build log and validate generated APK/AAB or desktop packages on their target platforms.""",
        "Current implementation limits" to """GPlatform is an evolving engine foundation, not a finished AAA engine. The desktop renderer uses an OpenGL compatibility path; Android rendering uses OpenGL ES 3.0. The current desktop preview, Android runner, web export, physics, audio and scripting paths have different supported scopes.

The repository README's Current implementation boundary section documents known glTF limitations, renderer differences and validation still required. In particular, do not assume full FBX support, arbitrary gameplay scripting, production-grade physics, every glTF extension, or identical rendering behavior across desktop, Android and Web. Check the implementation and test the exact asset and target you intend to ship.""",
        "Source code and API" to """The shared engine API is in :game-core (platform-independent Kotlin). The desktop editor is in :desktop-editor. The Android app and renderer are in :android-game.

Important source entry points include EndlessRunnerEngine, Scene3D, GltfImporter, GltfSkinning, Material3D, CameraRig, AnimationClip, Animator3D and ParticleEmitter3D. For exact declarations, parameter types and visibility, inspect the current Kotlin source rather than relying on copied signatures that may change.

Repository: $HELP_REPOSITORY
Core source: $HELP_REPOSITORY/tree/main/game-core/src/main/kotlin
"""
    )
    val manualSections = listOf(
        ManualSection("Projects", "Create, open and save projects", "Create projects from File > New Project. Open existing folders with File > Open Project. Save regularly; Save As creates a separate project copy. Recent projects can be reopened from File > Open Recent.", "CREATE_PROJECT" to "Create a project"),
        ManualSection("Game specification", "Describe and validate your game", "Use the Game Specification editor to describe gameplay and supported systems. Parsed and validated edits refresh the preview. Use Find, Replace, Undo and Redo while the editor is focused. Save a named version when you want an independent revision.", "FOCUS_SPECIFICATION" to "Open the specification editor"),
        ManualSection("Scenes and objects", "Build the scene hierarchy", "Create supported primitives from GameObject. Select objects in the hierarchy and edit supported Transform, material and collider properties in the Inspector. Scene edits have their own Undo and Redo history. Save the active scene from the Scene menu.", "ADD_CUBE" to "Add a cube to the scene"),
        ManualSection("Assets", "Import and organize project assets", "Import supported files into the current project's Assets directory. The importer supports glTF 2.x JSON and GLB v2 within its documented resource-resolution limits. Some authoring panels create or inspect basic asset data and are not complete production conversion pipelines.", "IMPORT_ASSETS" to "Open asset import"),
        ManualSection("Run and preview", "Test the current game", "Use Run > Play to start the desktop simulation. Pause, Stop and Restart control the active preview. Game View and 3D Preview expose the rendering paths available in this build. Runtime diagnostics are not a full hardware GPU profiler.", "PLAY_GAME" to "Run the game"),
        ManualSection("Build and export", "Review platform build targets", "Open Build Manager from Build > Build Game. Review the available target and configuration before building. Repository packaging through GitHub Actions is a separate manual workflow; editor changes do not automatically start CI.", "OPEN_BUILD_MANAGER" to "Open Build Manager"),
        ManualSection("Tools and windows", "Inspect editor tools and diagnostics", "Use Tools and Window menus to open the available workbench, asset manager, inspectors, logs and diagnostic panels. Each panel reports only the data its implementation currently supports. Check the built-in Documentation for implementation boundaries.", "OPEN_TOOLS" to "Open Tools Workbench"),
        ManualSection("Known limitations", "Understand current engine boundaries", "GPlatform is an evolving engine foundation. Desktop and Android renderers have different implementation scopes. Do not assume full FBX support, every glTF extension, arbitrary gameplay scripting, production-grade physics or identical behavior across desktop, Android and Web. Validate the exact assets and target platform you intend to ship.", "OPEN_DOCUMENTATION" to "Read technical documentation")
    )
    var manualQuery by remember(topic) { mutableStateOf("") }
    var selectedManualSection by remember(topic) { mutableStateOf("Projects") }
    val visibleManualSections = manualSections.filter { (title, subtitle, body, _) ->
        manualQuery.isBlank() || title.contains(manualQuery, true) || subtitle.contains(manualQuery, true) || body.contains(manualQuery, true)
    }
    val currentManual = manualSections.firstOrNull { it.first == selectedManualSection } ?: manualSections.first()
    val visibleDocumentationSections = documentationSections.filter { (title, body) ->
        documentationQuery.isBlank() || title.contains(documentationQuery, ignoreCase = true) ||
            body.contains(documentationQuery, ignoreCase = true)
    }
    val currentDocumentation = documentationSections.firstOrNull { it.first == selectedDocumentationSection }
        ?: documentationSections.first()
    val shortcutEntries = listOf(
        Triple("Ctrl+Z", "Undo the last specification edit", "UNDO"),
        Triple("Ctrl+Shift+Z", "Redo the last specification edit", "REDO"),
        Triple("Ctrl+Y", "Redo the last specification edit", "REDO"),
        Triple("Ctrl+X", "Cut selected specification text", "CUT"),
        Triple("Ctrl+C", "Copy selected specification text", "COPY"),
        Triple("Ctrl+V", "Paste text at the cursor or replace the selection", "PASTE"),
        Triple("Ctrl+A", "Select the entire game specification", "SELECT_ALL"),
        Triple("Ctrl+F", "Find the next occurrence in the specification", "FIND"),
        Triple("Ctrl+H", "Replace matching text after confirmation", "REPLACE"),
        Triple("Ctrl+D", "Duplicate the selected specification text", "DUPLICATE")
    )
    var shortcutQuery by remember(topic) { mutableStateOf("") }
    val visibleShortcutEntries = shortcutEntries.filter { (keys, description, _) ->
        shortcutQuery.isBlank() || keys.contains(shortcutQuery, true) || description.contains(shortcutQuery, true)
    }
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
        "API Reference" -> emptyList()
        "Tutorials" -> emptyList()
        else -> listOf(
            "GPlatform is a desktop editor backed by a shared Kotlin game engine.",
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
                        Text("Describe the problem below. GPlatform will prepare a complete issue draft in the official GitHub tracker; you can review and edit it before submitting.")
                        OutlinedTextField(value = bugTitle, onValueChange = { bugTitle = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Problem title *") }, placeholder = { Text("Example: Scene does not save after editing") })
                        OutlinedTextField(value = bugSteps, onValueChange = { bugSteps = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Steps to reproduce *") }, placeholder = { Text("1. Open a project\n2. Select an object\n3. ...") })
                        OutlinedTextField(value = bugExpected, onValueChange = { bugExpected = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Expected result") })
                        OutlinedTextField(value = bugActual, onValueChange = { bugActual = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Actual result *") })
                        OutlinedTextField(value = bugLogs, onValueChange = { bugLogs = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Logs / additional details (optional)") })
                        Text("Environment is added automatically: ${System.getProperty("os.name")} ${System.getProperty("os.version")} • GPlatform $STUDIO_VERSION", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Required: title, reproduction steps and actual result. No report is sent automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    "Send Feedback" -> {
                        Text("Share an idea or describe how GPlatform could work better. Choose a feedback type and complete the details; you will review the draft before submitting it.")
                        Text("Feedback type", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf("Feature request", "Usability", "General").forEach { type ->
                                FilterChip(selected = feedbackType == type, onClick = { feedbackType = type }, label = { Text(type) })
                            }
                        }
                        OutlinedTextField(value = feedbackTitle, onValueChange = { feedbackTitle = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Feedback title *") }, placeholder = { Text("Example: Add a searchable scene hierarchy") })
                        OutlinedTextField(value = feedbackWorkflow, onValueChange = { feedbackWorkflow = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("What are you trying to do? *") }, placeholder = { Text("Describe the task or workflow…") })
                        OutlinedTextField(value = feedbackProblem, onValueChange = { feedbackProblem = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("What is difficult or missing? *") })
                        OutlinedTextField(value = feedbackProposal, onValueChange = { feedbackProposal = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("What would you like GPlatform to do? *") })
                        OutlinedTextField(value = feedbackImpact, onValueChange = { feedbackImpact = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Additional context / impact (optional)") })
                        Text("Environment is added automatically: ${System.getProperty("os.name")} ${System.getProperty("os.version")} • GPlatform $STUDIO_VERSION", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Required: title, workflow, problem and proposed improvement. Nothing is submitted automatically.")
                    }
                    "Check for Updates" -> {
                        Text("Installed editor version: $STUDIO_VERSION")
                        Text("GPlatform checks the latest stable GitHub release and compares its version with this installation.")
                        Text(updateState)
                        if (updateUrl != null) {
                            Text("Release page: $updateUrl", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            Text("Open the release page to review platform installers and download the update. Installation is performed by you; GPlatform does not replace running application files automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    "Keyboard Shortcuts" -> {
                        Text("Search available editor shortcuts. Select Run to invoke the matching command. Keyboard shortcuts are currently active while the Game Specification editor has keyboard focus.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(value = shortcutQuery, onValueChange = { shortcutQuery = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search shortcuts") }, placeholder = { Text("Try: Ctrl+Z, copy, find, duplicate…") })
                        Text("Available shortcuts (${visibleShortcutEntries.size}/${shortcutEntries.size})", style = MaterialTheme.typography.labelLarge)
                        if (visibleShortcutEntries.isEmpty()) Text("No shortcuts match this search.")
                        else visibleShortcutEntries.forEach { (keys, description, action) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) { Text(keys, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium) }
                                Text(description, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { onAction("SHORTCUT_${action}") }) { Text("Run") }
                            }
                        }
                    }
                    "Tutorials" -> {
                        val lessons = listOf(
                            TutorialLesson("01 - Create a project", "Create a real GPlatform project workspace.", "Choose a workspace folder and project name. The editor creates the project structure, default scene and asset directory.", "CREATE_PROJECT" to "Create Project"),
                            TutorialLesson("02 - Write the game specification", "Open the actual game specification editor.", "Describe the game mechanics and supported systems. Valid parsed changes can refresh the preview. Save the project after editing.", "FOCUS_SPECIFICATION" to "Open Specification Editor"),
                            TutorialLesson("03 - Build a scene", "Create a real object in the active scene.", "Add a cube, select it in the hierarchy and inspect its Transform and supported component properties. Save the scene when ready.", "ADD_CUBE" to "Add Cube to Scene"),
                            TutorialLesson("04 - Import a 3D model", "Import supported assets into the current project.", "Choose a glTF 2.x JSON or GLB v2 file. For JSON glTF, keep external buffers and textures available to the importer. An open project is required.", "IMPORT_ASSETS" to "Open Asset Import"),
                            TutorialLesson("05 - Run and inspect", "Launch the desktop game simulation.", "Start the preview and inspect the game view. Use runtime controls to pause, stop or restart. Diagnostics are not a full GPU profiler.", "PLAY_GAME" to "Play Game"),
                            TutorialLesson("06 - Review build targets", "Open the build manager and inspect supported targets.", "Review the target and configuration. This opens the manager but does not claim a platform build has completed. CI packaging remains a separate manual workflow.", "OPEN_BUILD_MANAGER" to "Open Build Manager")
                        )
                        val lesson = lessons[tutorialIndex.coerceIn(0, lessons.lastIndex)]
                        Text("Hands-on tutorials run real editor commands. Choose a lesson, read its goal and instructions, then launch its linked editor operation.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        lessons.forEachIndexed { index, item ->
                            TextButton(onClick = { tutorialIndex = index }, modifier = Modifier.fillMaxWidth()) { Text(item.title, modifier = Modifier.fillMaxWidth()) }
                        }
                        LinearProgressIndicator(progress = (tutorialIndex + 1).toFloat() / lessons.size.toFloat(), modifier = Modifier.fillMaxWidth())
                        Text("LESSON " + (tutorialIndex + 1) + " OF " + lessons.size, style = MaterialTheme.typography.labelLarge)
                        Text(lesson.title, style = MaterialTheme.typography.titleMedium)
                        Text("Goal: " + lesson.goal, style = MaterialTheme.typography.bodyMedium)
                        Text(lesson.instructions, style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { onAction(lesson.action.first) }, modifier = Modifier.fillMaxWidth()) { Text(lesson.action.second) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(enabled = tutorialIndex > 0, onClick = { tutorialIndex = (tutorialIndex - 1).coerceAtLeast(0) }) { Text("Previous lesson") }
                            TextButton(enabled = tutorialIndex < lessons.lastIndex, onClick = { tutorialIndex = (tutorialIndex + 1).coerceAtMost(lessons.lastIndex) }) { Text("Next lesson") }
                        }
                    }

                    "Getting Started" -> {
                        val steps = listOf(
                            Triple("Create your first project", "Choose a workspace and give your game a name. GPlatform creates the project marker, specification files, default scene and asset folders.", "CREATE_PROJECT" to "Create Project"),
                            Triple("Write the game specification", "Describe the game in the main specification editor. Valid parsed changes refresh the preview. Save your work with File > Save Project.", "FOCUS_SPECIFICATION" to "Open Specification Editor"),
                            Triple("Add an object to the scene", "Create a real scene object and inspect it in the hierarchy and Inspector. The starter action adds a cube to the active scene.", "ADD_CUBE" to "Add Cube to Scene"),
                            Triple("Import an asset", "Import supported files into the open project's Assets directory. Import is unavailable until a project is open.", "IMPORT_ASSETS" to "Import Assets"),
                            Triple("Run the game preview", "Start the desktop Game View. Use its runtime controls to pause, stop or restart the simulation.", "PLAY_GAME" to "Play Game"),
                            Triple("Open the build manager", "Review the available build targets and configuration. Building or packaging is a separate operation and must be validated on its target platform.", "OPEN_BUILD_MANAGER" to "Open Build Manager")
                        )
                        val step = steps[gettingStartedStep.coerceIn(0, steps.lastIndex)]
                        Text("A hands-on onboarding path. Each action below opens or performs the corresponding editor operation; it is not just a link to external documentation.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("STEP \${gettingStartedStep + 1} OF \${steps.size}", style = MaterialTheme.typography.labelLarge)
                            Text("\${((gettingStartedStep + 1) * 100 / steps.size)}% guide", style = MaterialTheme.typography.labelSmall)
                        }
                        LinearProgressIndicator(
                            progress = (gettingStartedStep + 1).toFloat() / steps.size.toFloat(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(step.first, style = MaterialTheme.typography.titleMedium)
                        Text(step.second, style = MaterialTheme.typography.bodyMedium)
                        Button(
                            onClick = { onAction(step.third.first) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(step.third.second) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(
                                enabled = gettingStartedStep > 0,
                                onClick = { gettingStartedStep = (gettingStartedStep - 1).coerceAtLeast(0) }
                            ) { Text("Previous") }
                            TextButton(
                                enabled = gettingStartedStep < steps.lastIndex,
                                onClick = { gettingStartedStep = (gettingStartedStep + 1).coerceAtMost(steps.lastIndex) }
                            ) { Text("Next Step") }
                        }
                        Text("You can revisit this guide at any time from Help > Getting Started.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    "User Manual" -> {
                        Text("Search the user guide, choose a topic, and use its action button to perform the related task in the editor.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = manualQuery,
                            onValueChange = { manualQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Search user manual") },
                            placeholder = { Text("Try: project, scene, assets, preview, build…") }
                        )
                        Text("Sections (${visibleManualSections.size}/${manualSections.size})", style = MaterialTheme.typography.labelLarge)
                        if (visibleManualSections.isEmpty()) {
                            Text("No sections match this search. Try another term.")
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                visibleManualSections.forEach { section ->
                                    TextButton(onClick = { selectedManualSection = section.first }, modifier = Modifier.fillMaxWidth()) {
                                        Text(if (selectedManualSection == section.first) "●  ${section.first}" else section.first, modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                            Divider()
                            Text(currentManual.first, style = MaterialTheme.typography.titleMedium)
                            Text(currentManual.second, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(currentManual.third, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { onAction(currentManual.fourth.first) }, modifier = Modifier.fillMaxWidth()) {
                                Text(currentManual.fourth.second)
                            }
                        }
                    }
                    "API Reference" -> {
                        ApiReferencePanel(onStatus = onStatus)
                    }
                    "Documentation" -> {
                        Text("Search the built-in GPlatform manual, select a topic, and read its instructions below.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = documentationQuery,
                            onValueChange = { documentationQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Search documentation") },
                            placeholder = { Text("Try: scene, assets, build, shortcuts…") }
                        )
                        Text("Topics (${visibleDocumentationSections.size}/${documentationSections.size})", style = MaterialTheme.typography.labelLarge)
                        if (visibleDocumentationSections.isEmpty()) {
                            Text("No documentation topics match this search. Try a different word.")
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                visibleDocumentationSections.forEach { (title, _) ->
                                    TextButton(
                                        onClick = { selectedDocumentationSection = title },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(if (selectedDocumentationSection == title) "●  $title" else title, modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                            Divider()
                            Text(currentDocumentation.first, style = MaterialTheme.typography.titleMedium)
                            Text(currentDocumentation.second, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    "About GPlatform" -> {
                        Text("GPlatform")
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
                    "Keyboard Shortcuts" -> {
                        OutlinedButton(onClick = {
                            try {
                                val text = shortcutEntries.joinToString("\n") { (keys, description, _) -> "$keys — $description" }
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
                                onStatus("Keyboard shortcut reference copied to the system clipboard.")
                            } catch (error: Exception) { onStatus("Could not copy shortcuts: ${error.message}") }
                        }) { Text("Copy Shortcuts") }
                        OutlinedButton(onClick = { onAction("SHORTCUT_FOCUS_EDITOR") }) { Text("Focus Editor") }
                    }
                    "Getting Started" -> {
                        OutlinedButton(onClick = { gettingStartedStep = 0 }) { Text("Restart Guide") }
                    }
                    "Tutorials" -> {
                        OutlinedButton(onClick = { tutorialIndex = 0 }) { Text("Restart Tutorials") }
                        OutlinedButton(onClick = { tutorialIndex = (tutorialIndex + 1).coerceAtMost(5) }) { Text("Next Lesson") }
                    }
                    "User Manual" -> {
                        OutlinedButton(onClick = {
                            try {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                    StringSelection(currentManual.first + "\n" + currentManual.second + "\n\n" + currentManual.third),
                                    null
                                )
                                onStatus("Copied the '${currentManual.first}' user-manual section to the system clipboard.")
                            } catch (error: Exception) {
                                onStatus("Could not copy user-manual section: ${error.message}")
                            }
                        }) { Text("Copy section") }
                        OutlinedButton(onClick = { selectedManualSection = "Projects"; manualQuery = "" }) { Text("Start manual") }
                    }
                    "Documentation" -> {
                        OutlinedButton(onClick = {
                            try {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                    StringSelection(currentDocumentation.first + "\n\n" + currentDocumentation.second),
                                    null
                                )
                                onStatus("Copied the '${currentDocumentation.first}' documentation section to the system clipboard.")
                            } catch (error: Exception) {
                                onStatus("Could not copy documentation: ${error.message}")
                            }
                        }) { Text("Copy section") }
                        OutlinedButton(onClick = {
                            onStatus(if (openHelpUrl("$HELP_REPOSITORY/blob/main/README.md")) "Opened the GPlatform repository documentation." else "Could not open a browser on this computer.")
                        }) { Text("Open repository docs") }
                    }
                    "Getting Started", "User Manual", "About GPlatform" -> {
                        val onlineUrl = if (topic == "API Reference") "$HELP_REPOSITORY/tree/main/game-core/src/main/kotlin" else "$HELP_REPOSITORY/blob/main/README.md"
                        OutlinedButton(onClick = {
                            onStatus(if (openHelpUrl(onlineUrl)) "Opened the online repository reference." else "Could not open a browser on this computer.")
                        }) { Text("Open online reference") }
                    }
                    "Report a Bug" -> {
                        val environment = "${System.getProperty("os.name")} ${System.getProperty("os.version")}";
                        val reportBody = "## Environment\nOS/version: $environment\nGPlatform version: $STUDIO_VERSION\n\n## Steps to reproduce\n$bugSteps\n\n## Expected result\n${bugExpected.ifBlank { "Not specified" }}\n\n## Actual result\n$bugActual\n\n## Logs / additional details\n${bugLogs.ifBlank { "Not provided" }}\n";
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = bugTitle.isNotBlank() && bugSteps.isNotBlank() && bugActual.isNotBlank(),
                                onClick = {
                                    val url = "$HELP_REPOSITORY/issues/new?title=" + enc("[Bug] ${bugTitle.trim()}") + "&body=" + enc(reportBody)
                                    val opened = openHelpUrl(url)
                                    onStatus(if (opened) "Opened your completed bug-report draft in GitHub. Review it and press Submit new issue there." else "Could not open a browser. Use Copy report to copy the complete report and paste it into GitHub Issues.")
                                }
                            ) { Text("Create GitHub draft") }
                            OutlinedButton(onClick = {
                                runCatching {
                                    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection("[Bug] ${bugTitle.trim()}\n\n$reportBody"), null)
                                    onStatus("Complete bug report copied to the system clipboard.")
                                }.onFailure { onStatus("Could not copy bug report: ${it.message}") }
                            }, enabled = bugTitle.isNotBlank() && bugSteps.isNotBlank() && bugActual.isNotBlank()) { Text("Copy report") }
                        }
                    }
                    "Send Feedback" -> {
                        val environment = "${System.getProperty("os.name")} ${System.getProperty("os.version")}";
                        val feedbackBody = "## Feedback type\n$feedbackType\n\n## Environment\nOS/version: $environment\nGPlatform version: $STUDIO_VERSION\n\n## Workflow / goal\n$feedbackWorkflow\n\n## Problem or missing capability\n$feedbackProblem\n\n## Proposed improvement\n$feedbackProposal\n\n## Additional context / impact\n${feedbackImpact.ifBlank { "Not provided" }}\n";
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = feedbackTitle.isNotBlank() && feedbackWorkflow.isNotBlank() && feedbackProblem.isNotBlank() && feedbackProposal.isNotBlank(),
                                onClick = {
                                    val url = "$HELP_REPOSITORY/issues/new?title=" + enc("[Feedback] ${feedbackTitle.trim()}") + "&body=" + enc(feedbackBody)
                                    val opened = openHelpUrl(url)
                                    onStatus(if (opened) "Opened your completed feedback draft in GitHub. Review it and press Submit new issue there." else "Could not open a browser. Use Copy feedback to copy the complete suggestion and paste it into GitHub Issues.")
                                }
                            ) { Text("Create feedback draft") }
                            OutlinedButton(
                                enabled = feedbackTitle.isNotBlank() && feedbackWorkflow.isNotBlank() && feedbackProblem.isNotBlank() && feedbackProposal.isNotBlank(),
                                onClick = {
                                    runCatching {
                                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection("[Feedback] ${feedbackTitle.trim()}\n\n$feedbackBody"), null)
                                        onStatus("Complete feedback copied to the system clipboard.")
                                    }.onFailure { onStatus("Could not copy feedback: ${it.message}") }
                                }
                            ) { Text("Copy feedback") }
                        }
                    }
                    "Check for Updates" -> {
                        Button(enabled = !checking, onClick = {
                            checking = true
                            updateUrl = null
                            updateState = "Connecting to GitHub and checking the latest stable release…"
                            Thread({
                                val result = fetchLatestRelease()
                                SwingUtilities.invokeLater {
                                    checking = false
                                    updateState = result.first
                                    updateUrl = result.second
                                    onStatus(
                                        when {
                                            result.third -> "A newer GPlatform release is available. Open the release page to review and download it."
                                            result.second != null -> "Update check completed. No newer stable release was found."
                                            else -> "Update check failed. See the details in the Check for Updates window."
                                        }
                                    )
                                }
                            }, "gplatform-update-check").apply { isDaemon = true }.start()
                        }) { Text(if (checking) "Checking…" else "Check now") }
                        OutlinedButton(enabled = updateUrl != null && !checking, onClick = {
                            val opened = updateUrl?.let(::openHelpUrl) == true
                            onStatus(if (opened) "Opened the official GPlatform release page." else "Could not open the release page in a browser.")
                        }) { Text("Open release page") }
                        OutlinedButton(onClick = {
                            val opened = openHelpUrl("$HELP_REPOSITORY/releases")
                            onStatus(if (opened) "Opened all published GPlatform releases." else "Could not open a browser on this computer.")
                        }) { Text("All releases") }
                    }
                }
                    "Send Feedback" -> {
                        Text("Share an idea or describe how GPlatform could work better. Choose a feedback type and complete the details; you will review the draft before submitting it.")
                        Text("Feedback type", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf("Feature request", "Usability", "General").forEach { type ->
                                FilterChip(selected = feedbackType == type, onClick = { feedbackType = type }, label = { Text(type) })
                            }
                        }
                        OutlinedTextField(value = feedbackTitle, onValueChange = { feedbackTitle = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Feedback title *") }, placeholder = { Text("Example: Add a searchable scene hierarchy") })
                        OutlinedTextField(value = feedbackWorkflow, onValueChange = { feedbackWorkflow = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("What are you trying to do? *") }, placeholder = { Text("Describe the task or workflow…") })
                        OutlinedTextField(value = feedbackProblem, onValueChange = { feedbackProblem = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("What is difficult or missing? *") })
                        OutlinedTextField(value = feedbackProposal, onValueChange = { feedbackProposal = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("What would you like GPlatform to do? *") })
                        OutlinedTextField(value = feedbackImpact, onValueChange = { feedbackImpact = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Additional context / impact (optional)") })
                        Text("Environment is added automatically: ${System.getProperty("os.name")} ${System.getProperty("os.version")} • GPlatform $STUDIO_VERSION", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Required: title, workflow, problem and proposed improvement. Nothing is submitted automatically.")
                    }
                    "Check for Updates" -> {
                        Text("Installed editor version: $STUDIO_VERSION")
                        Text("GPlatform checks the latest stable GitHub release and compares its version with this installation.")
                        Text(updateState)
                        if (updateUrl != null) {
                            Text("Release page: $updateUrl", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            Text("Open the release page to review platform installers and download the update. Installation is performed by you; GPlatform does not replace running application files automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    "Keyboard Shortcuts" -> {
                        Text("Search available editor shortcuts. Select Run to invoke the matching command. Keyboard shortcuts are currently active while the Game Specification editor has keyboard focus.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(value = shortcutQuery, onValueChange = { shortcutQuery = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search shortcuts") }, placeholder = { Text("Try: Ctrl+Z, copy, find, duplicate…") })
                        Text("Available shortcuts (${visibleShortcutEntries.size}/${shortcutEntries.size})", style = MaterialTheme.typography.labelLarge)
                        if (visibleShortcutEntries.isEmpty()) Text("No shortcuts match this search.")
                        else visibleShortcutEntries.forEach { (keys, description, action) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) { Text(keys, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium) }
                                Text(description, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { onAction("SHORTCUT_${action}") }) { Text("Run") }
                            }
                        }
                    }
                    "Tutorials" -> {
                        val lessons = listOf(
                            TutorialLesson("01 - Create a project", "Create a real GPlatform project workspace.", "Choose a workspace folder and project name. The editor creates the project structure, default scene and asset directory.", "CREATE_PROJECT" to "Create Project"),
                            TutorialLesson("02 - Write the game specification", "Open the actual game specification editor.", "Describe the game mechanics and supported systems. Valid parsed changes can refresh the preview. Save the project after editing.", "FOCUS_SPECIFICATION" to "Open Specification Editor"),
                            TutorialLesson("03 - Build a scene", "Create a real object in the active scene.", "Add a cube, select it in the hierarchy and inspect its Transform and supported component properties. Save the scene when ready.", "ADD_CUBE" to "Add Cube to Scene"),
                            TutorialLesson("04 - Import a 3D model", "Import supported assets into the current project.", "Choose a glTF 2.x JSON or GLB v2 file. For JSON glTF, keep external buffers and textures available to the importer. An open project is required.", "IMPORT_ASSETS" to "Open Asset Import"),
                            TutorialLesson("05 - Run and inspect", "Launch the desktop game simulation.", "Start the preview and inspect the game view. Use runtime controls to pause, stop or restart. Diagnostics are not a full GPU profiler.", "PLAY_GAME" to "Play Game"),
                            TutorialLesson("06 - Review build targets", "Open the build manager and inspect supported targets.", "Review the target and configuration. This opens the manager but does not claim a platform build has completed. CI packaging remains a separate manual workflow.", "OPEN_BUILD_MANAGER" to "Open Build Manager")
                        )
                        val lesson = lessons[tutorialIndex.coerceIn(0, lessons.lastIndex)]
                        Text("Hands-on tutorials run real editor commands. Choose a lesson, read its goal and instructions, then launch its linked editor operation.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        lessons.forEachIndexed { index, item ->
                            TextButton(onClick = { tutorialIndex = index }, modifier = Modifier.fillMaxWidth()) { Text(item.title, modifier = Modifier.fillMaxWidth()) }
                        }
                        LinearProgressIndicator(progress = (tutorialIndex + 1).toFloat() / lessons.size.toFloat(), modifier = Modifier.fillMaxWidth())
                        Text("LESSON " + (tutorialIndex + 1) + " OF " + lessons.size, style = MaterialTheme.typography.labelLarge)
                        Text(lesson.title, style = MaterialTheme.typography.titleMedium)
                        Text("Goal: " + lesson.goal, style = MaterialTheme.typography.bodyMedium)
                        Text(lesson.instructions, style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { onAction(lesson.action.first) }, modifier = Modifier.fillMaxWidth()) { Text(lesson.action.second) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(enabled = tutorialIndex > 0, onClick = { tutorialIndex = (tutorialIndex - 1).coerceAtLeast(0) }) { Text("Previous lesson") }
                            TextButton(enabled = tutorialIndex < lessons.lastIndex, onClick = { tutorialIndex = (tutorialIndex + 1).coerceAtMost(lessons.lastIndex) }) { Text("Next lesson") }
                        }
                    }

                    "Getting Started" -> {
                        val steps = listOf(
                            Triple("Create your first project", "Choose a workspace and give your game a name. GPlatform creates the project marker, specification files, default scene and asset folders.", "CREATE_PROJECT" to "Create Project"),
                            Triple("Write the game specification", "Describe the game in the main specification editor. Valid parsed changes refresh the preview. Save your work with File > Save Project.", "FOCUS_SPECIFICATION" to "Open Specification Editor"),
                            Triple("Add an object to the scene", "Create a real scene object and inspect it in the hierarchy and Inspector. The starter action adds a cube to the active scene.", "ADD_CUBE" to "Add Cube to Scene"),
                            Triple("Import an asset", "Import supported files into the open project's Assets directory. Import is unavailable until a project is open.", "IMPORT_ASSETS" to "Import Assets"),
                            Triple("Run the game preview", "Start the desktop Game View. Use its runtime controls to pause, stop or restart the simulation.", "PLAY_GAME" to "Play Game"),
                            Triple("Open the build manager", "Review the available build targets and configuration. Building or packaging is a separate operation and must be validated on its target platform.", "OPEN_BUILD_MANAGER" to "Open Build Manager")
                        )
                        val step = steps[gettingStartedStep.coerceIn(0, steps.lastIndex)]
                        Text("A hands-on onboarding path. Each action below opens or performs the corresponding editor operation; it is not just a link to external documentation.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("STEP \${gettingStartedStep + 1} OF \${steps.size}", style = MaterialTheme.typography.labelLarge)
                            Text("\${((gettingStartedStep + 1) * 100 / steps.size)}% guide", style = MaterialTheme.typography.labelSmall)
                        }
                        LinearProgressIndicator(
                            progress = (gettingStartedStep + 1).toFloat() / steps.size.toFloat(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(step.first, style = MaterialTheme.typography.titleMedium)
                        Text(step.second, style = MaterialTheme.typography.bodyMedium)
                        Button(
                            onClick = { onAction(step.third.first) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(step.third.second) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(
                                enabled = gettingStartedStep > 0,
                                onClick = { gettingStartedStep = (gettingStartedStep - 1).coerceAtLeast(0) }
                            ) { Text("Previous") }
                            TextButton(
                                enabled = gettingStartedStep < steps.lastIndex,
                                onClick = { gettingStartedStep = (gettingStartedStep + 1).coerceAtMost(steps.lastIndex) }
                            ) { Text("Next Step") }
                        }
                        Text("You can revisit this guide at any time from Help > Getting Started.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    "User Manual" -> {
                        Text("Search the user guide, choose a topic, and use its action button to perform the related task in the editor.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = manualQuery,
                            onValueChange = { manualQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Search user manual") },
                            placeholder = { Text("Try: project, scene, assets, preview, build…") }
                        )
                        Text("Sections (${visibleManualSections.size}/${manualSections.size})", style = MaterialTheme.typography.labelLarge)
                        if (visibleManualSections.isEmpty()) {
                            Text("No sections match this search. Try another term.")
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                visibleManualSections.forEach { section ->
                                    TextButton(onClick = { selectedManualSection = section.first }, modifier = Modifier.fillMaxWidth()) {
                                        Text(if (selectedManualSection == section.first) "●  ${section.first}" else section.first, modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                            Divider()
                            Text(currentManual.first, style = MaterialTheme.typography.titleMedium)
                            Text(currentManual.second, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(currentManual.third, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { onAction(currentManual.fourth.first) }, modifier = Modifier.fillMaxWidth()) {
                                Text(currentManual.fourth.second)
                            }
                        }
                    }
                    "API Reference" -> {
                        ApiReferencePanel(onStatus = onStatus)
                    }
                    "Documentation" -> {
                        Text("Search the built-in GPlatform manual, select a topic, and read its instructions below.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = documentationQuery,
                            onValueChange = { documentationQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Search documentation") },
                            placeholder = { Text("Try: scene, assets, build, shortcuts…") }
                        )
                        Text("Topics (${visibleDocumentationSections.size}/${documentationSections.size})", style = MaterialTheme.typography.labelLarge)
                        if (visibleDocumentationSections.isEmpty()) {
                            Text("No documentation topics match this search. Try a different word.")
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                visibleDocumentationSections.forEach { (title, _) ->
                                    TextButton(
                                        onClick = { selectedDocumentationSection = title },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(if (selectedDocumentationSection == title) "●  $title" else title, modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                            Divider()
                            Text(currentDocumentation.first, style = MaterialTheme.typography.titleMedium)
                            Text(currentDocumentation.second, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    "About GPlatform" -> {
                        Text("GPlatform")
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
                    "Keyboard Shortcuts" -> {
                        OutlinedButton(onClick = {
                            try {
                                val text = shortcutEntries.joinToString("\n") { (keys, description, _) -> "$keys — $description" }
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
                                onStatus("Keyboard shortcut reference copied to the system clipboard.")
                            } catch (error: Exception) { onStatus("Could not copy shortcuts: ${error.message}") }
                        }) { Text("Copy Shortcuts") }
                        OutlinedButton(onClick = { onAction("SHORTCUT_FOCUS_EDITOR") }) { Text("Focus Editor") }
                    }
                    "Getting Started" -> {
                        OutlinedButton(onClick = { gettingStartedStep = 0 }) { Text("Restart Guide") }
                    }
                    "Tutorials" -> {
                        OutlinedButton(onClick = { tutorialIndex = 0 }) { Text("Restart Tutorials") }
                        OutlinedButton(onClick = { tutorialIndex = (tutorialIndex + 1).coerceAtMost(5) }) { Text("Next Lesson") }
                    }
                    "User Manual" -> {
                        OutlinedButton(onClick = {
                            try {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                    StringSelection(currentManual.first + "\n" + currentManual.second + "\n\n" + currentManual.third),
                                    null
                                )
                                onStatus("Copied the '${currentManual.first}' user-manual section to the system clipboard.")
                            } catch (error: Exception) {
                                onStatus("Could not copy user-manual section: ${error.message}")
                            }
                        }) { Text("Copy section") }
                        OutlinedButton(onClick = { selectedManualSection = "Projects"; manualQuery = "" }) { Text("Start manual") }
                    }
                    "Documentation" -> {
                        OutlinedButton(onClick = {
                            try {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                    StringSelection(currentDocumentation.first + "\n\n" + currentDocumentation.second),
                                    null
                                )
                                onStatus("Copied the '${currentDocumentation.first}' documentation section to the system clipboard.")
                            } catch (error: Exception) {
                                onStatus("Could not copy documentation: ${error.message}")
                            }
                        }) { Text("Copy section") }
                        OutlinedButton(onClick = {
                            onStatus(if (openHelpUrl("$HELP_REPOSITORY/blob/main/README.md")) "Opened the GPlatform repository documentation." else "Could not open a browser on this computer.")
                        }) { Text("Open repository docs") }
                    }
                    "Getting Started", "User Manual", "About GPlatform" -> {
                        val onlineUrl = if (topic == "API Reference") "$HELP_REPOSITORY/tree/main/game-core/src/main/kotlin" else "$HELP_REPOSITORY/blob/main/README.md"
                        OutlinedButton(onClick = {
                            onStatus(if (openHelpUrl(onlineUrl)) "Opened the online repository reference." else "Could not open a browser on this computer.")
                        }) { Text("Open online reference") }
                    }
                    "Report a Bug" -> {
                        val environment = "${System.getProperty("os.name")} ${System.getProperty("os.version")}";
                        val reportBody = "## Environment\nOS/version: $environment\nGPlatform version: $STUDIO_VERSION\n\n## Steps to reproduce\n$bugSteps\n\n## Expected result\n${bugExpected.ifBlank { "Not specified" }}\n\n## Actual result\n$bugActual\n\n## Logs / additional details\n${bugLogs.ifBlank { "Not provided" }}\n";
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = bugTitle.isNotBlank() && bugSteps.isNotBlank() && bugActual.isNotBlank(),
                                onClick = {
                                    val url = "$HELP_REPOSITORY/issues/new?title=" + enc("[Bug] ${bugTitle.trim()}") + "&body=" + enc(reportBody)
                                    val opened = openHelpUrl(url)
                                    onStatus(if (opened) "Opened your completed bug-report draft in GitHub. Review it and press Submit new issue there." else "Could not open a browser. Use Copy report to copy the complete report and paste it into GitHub Issues.")
                                }
                            ) { Text("Create GitHub draft") }
                            OutlinedButton(onClick = {
                                runCatching {
                                    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection("[Bug] ${bugTitle.trim()}\n\n$reportBody"), null)
                                    onStatus("Complete bug report copied to the system clipboard.")
                                }.onFailure { onStatus("Could not copy bug report: ${it.message}") }
                            }, enabled = bugTitle.isNotBlank() && bugSteps.isNotBlank() && bugActual.isNotBlank()) { Text("Copy report") }
                        }
                    }
                    "Send Feedback" -> {
                        val environment = "${System.getProperty("os.name")} ${System.getProperty("os.version")}";
                        val feedbackBody = "## Feedback type\n$feedbackType\n\n## Environment\nOS/version: $environment\nGPlatform version: $STUDIO_VERSION\n\n## Workflow / goal\n$feedbackWorkflow\n\n## Problem or missing capability\n$feedbackProblem\n\n## Proposed improvement\n$feedbackProposal\n\n## Additional context / impact\n${feedbackImpact.ifBlank { "Not provided" }}\n";
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = feedbackTitle.isNotBlank() && feedbackWorkflow.isNotBlank() && feedbackProblem.isNotBlank() && feedbackProposal.isNotBlank(),
                                onClick = {
                                    val url = "$HELP_REPOSITORY/issues/new?title=" + enc("[Feedback] ${feedbackTitle.trim()}") + "&body=" + enc(feedbackBody)
                                    val opened = openHelpUrl(url)
                                    onStatus(if (opened) "Opened your completed feedback draft in GitHub. Review it and press Submit new issue there." else "Could not open a browser. Use Copy feedback to copy the complete suggestion and paste it into GitHub Issues.")
                                }
                            ) { Text("Create feedback draft") }
                            OutlinedButton(
                                enabled = feedbackTitle.isNotBlank() && feedbackWorkflow.isNotBlank() && feedbackProblem.isNotBlank() && feedbackProposal.isNotBlank(),
                                onClick = {
                                    runCatching {
                                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection("[Feedback] ${feedbackTitle.trim()}\n\n$feedbackBody"), null)
                                        onStatus("Complete feedback copied to the system clipboard.")
                                    }.onFailure { onStatus("Could not copy feedback: ${it.message}") }
                                }
                            ) { Text("Copy feedback") }
                        }
                    }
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
        connection.setRequestProperty("User-Agent", "GPlatform-Desktop")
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
        Triple("Update check failed: ${error.message ?: error.javaClass.simpleName}. Check your internet connection and try again.", null, false)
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
