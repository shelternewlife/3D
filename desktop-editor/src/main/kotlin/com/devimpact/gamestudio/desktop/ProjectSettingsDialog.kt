package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.devimpact.gamestudio.core.PromptParser
import com.devimpact.gamestudio.core.PhysicsSettings
import com.devimpact.gamestudio.core.PhysicsSettingsRuntime
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.Properties

private data class ProjectSettingField(val key: String, val label: String, val defaultValue: String, val help: String = "")

private val projectSettingGroups = linkedMapOf(
    "Project Settings" to listOf(
        ProjectSettingField("project.name", "Project name", "", "Display name used by the editor"),
        ProjectSettingField("project.description", "Description", "", "Project description"),
        ProjectSettingField("project.version", "Project version", "1.0.0"),
        ProjectSettingField("project.company", "Company / developer", "DevImpact")
    ),
    "Build Settings" to listOf(
        ProjectSettingField("build.applicationId", "Android application ID", "com.devimpact.generated.game", "Reverse-DNS package identifier"),
        ProjectSettingField("build.compileSdk", "Compile SDK", "35"),
        ProjectSettingField("build.minSdk", "Minimum SDK", "26"),
        ProjectSettingField("build.targetSdk", "Target SDK", "35"),
        ProjectSettingField("build.variant", "Build variant", "debug", "debug or release"),
        ProjectSettingField("build.outputDirectory", "Build output directory", "build/outputs")
    ),
    "Input Settings" to listOf(
        ProjectSettingField("input.scheme", "Input scheme", "touch", "touch, keyboard, or gamepad"),
        ProjectSettingField("input.sensitivity", "Control sensitivity", "1.0"),
        ProjectSettingField("input.invertY", "Invert Y axis", "false", "true or false"),
        ProjectSettingField("input.deadZone", "Gamepad dead zone", "0.15")
    ),
    "Accessibility Settings" to listOf(
        ProjectSettingField("accessibility.colorVision", "Color-vision mode", "STANDARD"),
        ProjectSettingField("accessibility.textScale", "Text scale", "1.0"),
        ProjectSettingField("accessibility.locale", "Visible text locale", "en"),
        ProjectSettingField("accessibility.controls", "Alternative controls", "STANDARD"),
        ProjectSettingField("accessibility.sensitivity", "Accessibility input sensitivity", "1.0"),
        ProjectSettingField("accessibility.reduceMotion", "Reduce motion", "false")
    ),
    "Privacy Settings" to listOf(
        ProjectSettingField("privacy.analytics", "Analytics consent", "false"),
        ProjectSettingField("privacy.crashReports", "Crash-report consent", "false"),
        ProjectSettingField("privacy.diagnostics", "Diagnostic telemetry consent", "false"),
        ProjectSettingField("privacy.personalization", "Personalization consent", "false"),
        ProjectSettingField("privacy.targetedAds", "Targeted advertising consent", "false")
    ),
    "Physics Settings" to listOf(
        ProjectSettingField("physics.gravityX", "Gravity X", "0"),
        ProjectSettingField("physics.gravityY", "Gravity Y", "-9.81"),
        ProjectSettingField("physics.gravityZ", "Gravity Z", "0"),
        ProjectSettingField("physics.fixedDelta", "Fixed timestep (seconds)", "0.02"),
        ProjectSettingField("physics.solverIterations", "Solver iterations", "8")
    ),
    "Graphics Settings" to listOf(
        ProjectSettingField("graphics.vsync", "Software frame pacing", "true", "true or false; applies a 60 FPS ceiling"),
        ProjectSettingField("graphics.frameLimit", "Frame-rate limit", "60"),
        ProjectSettingField("graphics.msaaSamples", "MSAA samples", "4", "0, 2, 4, or 8")
    ),
    "Audio Settings" to listOf(
        ProjectSettingField("audio.enabled", "Enable audio", "true", "true or false; controls desktop preview playback"),
        ProjectSettingField("audio.master", "Master volume", "1.0", "0.0 = mute, 1.0 = full volume")
    ),
    "Camera Settings" to listOf(
        ProjectSettingField("camera.orbitSensitivity", "Orbit sensitivity", "0.45", "Applied to Alt + left-drag in the 3D editor viewport"),
        ProjectSettingField("camera.zoomSensitivity", "Zoom sensitivity", "1.12", "Applied to mouse-wheel camera zoom"),
        ProjectSettingField("camera.invertY", "Invert camera vertical orbit", "false", "true or false"),
        ProjectSettingField("camera.startDistance", "Initial camera distance", "12.0", "Applied when a preview canvas is created; range 1.5 to 500")
    ),
    "Performance Settings" to listOf(
        ProjectSettingField("performance.lowPowerMode", "Low-power mode", "false", "Caps preview at 30 FPS and selects low render quality while enabled")
    ),
    "Quality Settings" to listOf(
        ProjectSettingField("quality.preset", "Render quality preset", "high", "low, medium, high, ultra; controls desktop OpenGL shading, fog, dithering and perspective-correction hints")
    ),
    "Platform Settings" to listOf(
        ProjectSettingField("platform.android", "Android enabled", "true", "true or false"),
        ProjectSettingField("platform.windows", "Windows enabled", "true", "true or false"),
        ProjectSettingField("platform.linux", "Linux enabled", "false", "true or false"),
        ProjectSettingField("platform.web", "Web enabled", "true", "true or false; exports a static browser build with a WebGL scene viewer"),
        ProjectSettingField("platform.orientation", "Android orientation", "portrait", "portrait or landscape")
    )
)

private fun defaultProjectSettingValues(project: File): Map<String, String> =
    projectSettingGroups.values.flatten().associate { field ->
        field.key to if (field.key == "project.name") project.name else field.defaultValue
    }

internal fun readProjectSettings(project: File): Properties = Properties().apply {
    defaultProjectSettingValues(project).forEach { (key, value) -> setProperty(key, value) }
    val file = File(project, ".devimpact/settings.properties")
    if (file.isFile) SecureProjectFiles(project).read(".devimpact/settings.properties").inputStream().use(::load)
}

private fun writeProjectSettings(project: File, values: Properties) {
    require(project.isDirectory && project.canWrite()) { "The project folder is not writable." }
    val output = java.io.ByteArrayOutputStream()
    values.store(output, "GPlatform project configuration")
    SecureProjectFiles(project).write(".devimpact/settings.properties", output.toByteArray())
}

private fun applyProjectRuntimeSettings(project: File) {
    val settings = readProjectSettings(project)
    fun decimal(key: String, fallback: Float): Float =
        settings.getProperty(key)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: fallback
    fun integer(key: String, fallback: Int): Int =
        settings.getProperty(key)?.toIntOrNull() ?: fallback

    PhysicsSettingsRuntime.apply(
        PhysicsSettings(
            gravityX = decimal("physics.gravityX", 0f),
            gravityY = decimal("physics.gravityY", -9.81f),
            gravityZ = decimal("physics.gravityZ", 0f),
            fixedDelta = decimal("physics.fixedDelta", 0.02f).coerceIn(0.001f, 0.1f),
            solverIterations = integer("physics.solverIterations", 8).coerceIn(1, 128)
        )
    )
    GraphicsSettingsRuntime.apply(
        DesktopGraphicsSettings(
            frameLimit = integer("graphics.frameLimit", 60).coerceIn(1, 1000),
            softwareVsync = settings.getProperty("graphics.vsync", "true").toBoolean(),
            msaaSamples = integer("graphics.msaaSamples", 4).takeIf { it in setOf(0, 2, 4, 8) } ?: 4
        )
    )
    AudioSettingsRuntime.apply(
        DesktopAudioSettings(
            enabled = settings.getProperty("audio.enabled", "true").toBoolean(),
            masterVolume = decimal("audio.master", 1f).coerceIn(0f, 1f)
        )
    )
    val lowPower = settings.getProperty("performance.lowPowerMode", "false").toBoolean()
    val configuredFrameLimit = integer("graphics.frameLimit", 60).coerceIn(1, 1000)
    GraphicsSettingsRuntime.apply(
        DesktopGraphicsSettings(
            frameLimit = if (lowPower) minOf(configuredFrameLimit, 30) else configuredFrameLimit,
            softwareVsync = settings.getProperty("graphics.vsync", "true").toBoolean(),
            msaaSamples = integer("graphics.msaaSamples", 4).takeIf { it in setOf(0, 2, 4, 8) } ?: 4
        )
    )
    QualitySettingsRuntime.apply(
        DesktopQualitySettings(
            preset = if (lowPower) "low" else settings.getProperty("quality.preset", "high").takeIf { it in setOf("low", "medium", "high", "ultra") } ?: "high"
        )
    )
    CameraSettingsRuntime.apply(
        DesktopCameraSettings(
            orbitSensitivity = decimal("camera.orbitSensitivity", 0.45f).coerceIn(0.05f, 3f),
            zoomSensitivity = decimal("camera.zoomSensitivity", 1.12f).coerceIn(1.01f, 2f),
            invertY = settings.getProperty("camera.invertY", "false").toBoolean(),
            startDistance = decimal("camera.startDistance", 12f).coerceIn(1.5f, 500f)
        )
    )
    DesktopPrivacyAccessibilitySettings.apply(settings)
}

private fun settingsToProperties(values: Map<String, String>) = Properties().apply {
    values.forEach { (key, value) -> setProperty(key, value) }
}

private fun validateProjectConfiguration(project: File, prompt: String, values: Properties): List<String> {
    val errors = mutableListOf<String>()
    try {
        val spec = PromptParser.parse(prompt)
        errors += spec.validate().map { "Game specification: $it" }
    } catch (e: Exception) {
        errors += "Game specification cannot be parsed: ${e.message}"
    }
    fun int(key: String, min: Int, max: Int) {
        val value = values.getProperty(key, projectSettingGroups.values.flatten().firstOrNull { it.key == key }?.defaultValue ?: "")
        val parsed = value.toIntOrNull()
        if (parsed == null || parsed !in min..max) errors += "$key must be an integer between $min and $max."
    }
    fun decimal(key: String, min: Double, max: Double) {
        val value = values.getProperty(key, projectSettingGroups.values.flatten().firstOrNull { it.key == key }?.defaultValue ?: "")
        val parsed = value.toDoubleOrNull()
        if (parsed == null || !parsed.isFinite() || parsed !in min..max) errors += "$key must be a number between $min and $max."
    }
    int("build.compileSdk", 26, 100)
    int("build.minSdk", 21, 100)
    int("build.targetSdk", 21, 100)
    val minSdk = values.getProperty("build.minSdk", "26").toIntOrNull()
    val targetSdk = values.getProperty("build.targetSdk", "35").toIntOrNull()
    val compileSdk = values.getProperty("build.compileSdk", "35").toIntOrNull()
    if (minSdk != null && targetSdk != null && minSdk > targetSdk) errors += "Minimum SDK cannot exceed target SDK."
    if (targetSdk != null && compileSdk != null && targetSdk > compileSdk) errors += "Target SDK cannot exceed compile SDK."
    decimal("input.sensitivity", 0.01, 10.0)
    decimal("input.deadZone", 0.0, 0.9)
    decimal("accessibility.textScale", 0.75, 2.5)
    decimal("accessibility.sensitivity", 0.1, 5.0)
    if (!values.getProperty("accessibility.locale", "en").matches(Regex("[a-z]{2,3}(-[A-Z]{2})?"))) errors += "Accessibility locale must be a language tag such as en, fr, or ar."
    if (values.getProperty("accessibility.colorVision", "STANDARD") !in setOf("STANDARD", "PROTANOPIA", "DEUTERANOPIA", "TRITANOPIA", "HIGH_CONTRAST")) errors += "Unsupported color-vision mode."
    if (values.getProperty("accessibility.controls", "STANDARD") !in setOf("STANDARD", "LEFT_HANDED", "ONE_HANDED", "KEYBOARD_ONLY", "GAMEPAD_ONLY")) errors += "Unsupported alternative control mode."
    decimal("physics.gravityX", -1000.0, 1000.0)
    decimal("physics.gravityY", -1000.0, 1000.0)
    decimal("physics.gravityZ", -1000.0, 1000.0)
    decimal("physics.fixedDelta", 0.001, 0.1)
    decimal("audio.master", 0.0, 1.0)
    decimal("camera.orbitSensitivity", 0.05, 3.0)
    decimal("camera.zoomSensitivity", 1.01, 2.0)
    decimal("camera.startDistance", 1.5, 500.0)
    int("physics.solverIterations", 1, 128)
    int("graphics.frameLimit", 1, 1000)
    int("graphics.msaaSamples", 0, 8)
    if (values.getProperty("graphics.msaaSamples", "4") !in setOf("0", "2", "4", "8")) errors += "Graphics MSAA samples must be 0, 2, 4, or 8."
    val appId = values.getProperty("build.applicationId", "com.devimpact.generated.game")
    if (!appId.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) errors += "Android application ID is not a valid package name."
    if (!values.getProperty("project.version", "1.0.0").matches(Regex("[0-9]+(\\.[0-9A-Za-z-]+){1,3}"))) errors += "Project version must look like 1.2.3."
    if (values.getProperty("project.name", project.name).isBlank()) errors += "Project name cannot be empty."
    if (values.getProperty("build.outputDirectory", "build/outputs").isBlank()) errors += "Build output directory cannot be empty."
    if (values.getProperty("build.variant", "debug") !in setOf("debug", "release")) errors += "Build variant must be debug or release."
    if (values.getProperty("input.scheme", "touch") !in setOf("touch", "keyboard", "gamepad")) errors += "Input scheme must be touch, keyboard, or gamepad."
    if (values.getProperty("quality.preset", "high") !in setOf("low", "medium", "high", "ultra")) errors += "Quality preset must be low, medium, high, or ultra."
    if (values.getProperty("platform.orientation", "portrait") !in setOf("portrait", "landscape")) errors += "Platform orientation must be portrait or landscape."
    if (listOf("platform.android", "platform.windows", "platform.linux", "platform.web").none { values.getProperty(it, if (it == "platform.web") "true" else "false").toBoolean() }) errors += "Enable at least one supported build platform."
    listOf("input.invertY", "graphics.vsync", "audio.enabled", "camera.invertY", "performance.lowPowerMode", "platform.android", "platform.windows", "platform.linux", "platform.web", "accessibility.reduceMotion", "privacy.analytics", "privacy.crashReports", "privacy.diagnostics", "privacy.personalization", "privacy.targetedAds").forEach {
        if (values.getProperty(it, "false") !in setOf("true", "false")) errors += "$it must be true or false."
    }
    if (!project.isDirectory || !project.canWrite()) errors += "Project directory is missing or not writable."
    return errors
}

@Composable
internal fun ProjectSettingsDialog(
    projectDirectory: File,
    prompt: String,
    initialSection: String,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit
) {
    val values = remember(projectDirectory) {
        mutableStateMapOf<String, String>().apply {
            val loaded = readProjectSettings(projectDirectory)
            putAll(loaded.stringPropertyNames().associateWith { loaded.getProperty(it) })
        }
    }
    var section by remember { mutableStateOf(initialSection.takeIf { it in projectSettingGroups } ?: "Project Settings") }
    var validation by remember { mutableStateOf<List<String>?>(if (initialSection == "Project Validation") validateProjectConfiguration(projectDirectory, prompt, settingsToProperties(values)) else null) }
    var info by remember { mutableStateOf(initialSection == "Project Information") }
    var informationRefresh by remember { mutableIntStateOf(0) }
    fun resetDefaults() {
        values.clear()
        values.putAll(defaultProjectSettingValues(projectDirectory))
        validation = null
    }

    LaunchedEffect(projectDirectory) {
        runCatching { applyProjectRuntimeSettings(projectDirectory) }
            .onFailure { onStatus("Could not apply saved project settings: ${it.message}") }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (info) "Project Information" else if (initialSection == "Project Validation") "Project Validation" else section) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
                if (info) {
                    key(informationRefresh) {
                        val files = runCatching { projectDirectory.walkTopDown().filter { it.isFile && it.canRead() }.toList() }.getOrDefault(emptyList())
                        val totalBytes = files.sumOf { runCatching { it.length() }.getOrDefault(0L) }
                        val assetsRoot = File(projectDirectory, "assets")
                        val scenesRoot = File(projectDirectory, "scenes")
                        val assets = runCatching { assetsRoot.walkTopDown().filter { it.isFile }.toList() }.getOrDefault(emptyList())
                        val scenes = runCatching { scenesRoot.walkTopDown().filter { it.isFile && it.extension.equals("json", true) }.toList() }.getOrDefault(emptyList())
                        val settingsFile = File(projectDirectory, ".devimpact/settings.properties")
                        val originalFile = File(projectDirectory, "specifications/original.txt")
                        val workingFile = File(projectDirectory, "specifications/working-copy.txt")
                        val projectSettings = runCatching { readProjectSettings(projectDirectory) }.getOrDefault(Properties())
                        val projectName = projectSettings.getProperty("project.name", projectDirectory.name)
                        val projectVersion = projectSettings.getProperty("project.version", "1.0.0")
                        val company = projectSettings.getProperty("project.company", "DevImpact")
                        val description = projectSettings.getProperty("project.description", "").ifBlank { "No description set" }
                        val modified = runCatching {
                            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(java.util.Date(projectDirectory.lastModified()))
                        }.getOrDefault("Unknown")
                        Column(
                            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Text("PROJECT OVERVIEW", style = MaterialTheme.typography.titleSmall)
                            Text(projectName, style = MaterialTheme.typography.titleLarge)
                            Text(description)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    runCatching {
                                        require(Desktop.isDesktopSupported()) { "Desktop folder opening is unavailable." }
                                        Desktop.getDesktop().open(projectDirectory)
                                    }.onFailure { onStatus("Could not open project folder: ${it.message}") }
                                }) { Text("Open project folder") }
                                OutlinedButton(onClick = {
                                    runCatching {
                                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(projectDirectory.absolutePath), null)
                                        onStatus("Project path copied to clipboard.")
                                    }.onFailure { onStatus("Could not copy project path: ${it.message}") }
                                }) { Text("Copy path") }
                                TextButton(onClick = { informationRefresh++ }) { Text("Refresh") }
                            }
                            Divider()
                            Text("IDENTITY", style = MaterialTheme.typography.titleSmall)
                            Text("Version: $projectVersion")
                            Text("Company / developer: $company")
                            Text("Folder name: ${projectDirectory.name}")
                            Text("Last folder modification: $modified")
                            Text("Absolute path: ${projectDirectory.absolutePath}")
                            Divider()
                            Text("PROJECT CONTENTS", style = MaterialTheme.typography.titleSmall)
                            Text("Readable files: ${files.size}")
                            Text("Total size: ${"%.2f".format(totalBytes / 1024.0 / 1024.0)} MiB")
                            Text("Assets: ${assets.size} files • ${"%.2f".format(assets.sumOf { it.length() } / 1024.0 / 1024.0)} MiB")
                            Text("Scene JSON files: ${scenes.size}")
                            Text("Project root exists: ${projectDirectory.isDirectory}")
                            Text("Project writable: ${projectDirectory.canWrite()}")
                            Divider()
                            Text("SPECIFICATIONS & CONFIGURATION", style = MaterialTheme.typography.titleSmall)
                            Text("Current editor specification: ${prompt.length} characters")
                            Text("Original specification: ${if (originalFile.isFile) "Available • ${originalFile.length()} bytes" else "Not found"}")
                            Text("Working copy: ${if (workingFile.isFile) "Available • ${workingFile.length()} bytes" else "Not found"}")
                            Text("Project settings file: ${if (settingsFile.isFile) "Available • ${settingsFile.length()} bytes" else "Using defaults (file not created)"}")
                            Text("Android application ID: ${projectSettings.getProperty("build.applicationId", "com.devimpact.generated.game")}")
                            Text("Build variant: ${projectSettings.getProperty("build.variant", "debug")}")
                            Text("Enabled targets: " + listOf("Android" to "platform.android", "Windows" to "platform.windows", "Linux" to "platform.linux", "Web" to "platform.web")
                                .filter { projectSettings.getProperty(it.second, if (it.first == "Linux") "false" else "true").toBoolean() }
                                .joinToString { it.first }.ifBlank { "None" })
                            Text("Information is read from the currently opened project on this computer. Refresh rescans its files and settings.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        projectSettingGroups.keys.forEach { name ->
                            TextButton(onClick = { section = name; validation = null }) { Text(name.removeSuffix(" Settings")) }
                        }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (section == "Input Settings") {
                            Text("Control scheme", style = MaterialTheme.typography.titleSmall)
                            listOf("touch", "keyboard", "gamepad").forEach { scheme ->
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = (values["input.scheme"] ?: "touch") == scheme,
                                        onClick = { values["input.scheme"] = scheme; validation = null }
                                    )
                                    Column {
                                        Text(scheme.replaceFirstChar { it.uppercase() })
                                        Text(
                                            when (scheme) {
                                                "touch" -> "Swipe left/right to change lane; swipe up to jump and down to slide"
                                                "keyboard" -> "A / Left, D / Right, W / Space to jump, S / Down to slide"
                                                else -> "Gamepad left stick or D-pad controls lane, jump and slide"
                                            },
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                            val sensitivity = (values["input.sensitivity"] ?: "1.0").toFloatOrNull()?.coerceIn(0.01f, 10f) ?: 1f
                            Text("Control sensitivity: ${"%.2f".format(sensitivity)}")
                            Slider(
                                value = sensitivity,
                                onValueChange = { values["input.sensitivity"] = it.toString(); validation = null },
                                valueRange = 0.01f..10f
                            )
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Invert Y axis")
                                    Text("Reverses up/down gestures and the gamepad vertical axis", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(
                                    checked = (values["input.invertY"] ?: "false").toBoolean(),
                                    onCheckedChange = { values["input.invertY"] = it.toString(); validation = null }
                                )
                            }
                            val deadZone = (values["input.deadZone"] ?: "0.15").toFloatOrNull()?.coerceIn(0f, 0.9f) ?: 0.15f
                            Text("Gamepad dead zone: ${"%.2f".format(deadZone)}")
                            Slider(
                                value = deadZone,
                                onValueChange = { values["input.deadZone"] = it.toString(); validation = null },
                                valueRange = 0f..0.9f
                            )
                            Text("The selected input settings are embedded into Android builds and read by the game at runtime.", style = MaterialTheme.typography.bodySmall)
                        } else if (section == "Graphics Settings") {
                            val frameLimit = (values["graphics.frameLimit"] ?: "60").toIntOrNull()?.coerceIn(1, 1000) ?: 60
                            Text("Frame-rate limit: $frameLimit FPS")
                            Slider(
                                value = frameLimit.toFloat(),
                                onValueChange = { values["graphics.frameLimit"] = it.toInt().coerceIn(1, 1000).toString(); validation = null },
                                valueRange = 1f..1000f,
                                steps = 998
                            )
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Software frame pacing (60 FPS ceiling)")
                                    Text("Limits preview repaint frequency to 60 FPS or the selected frame limit, whichever is lower. This is a software cap, not hardware VSync.", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(
                                    checked = (values["graphics.vsync"] ?: "true").toBoolean(),
                                    onCheckedChange = { values["graphics.vsync"] = it.toString(); validation = null }
                                )
                            }
                            val samples = (values["graphics.msaaSamples"] ?: "4").toIntOrNull()?.takeIf { it in setOf(0, 2, 4, 8) } ?: 4
                            Text("Multisample anti-aliasing (MSAA): $samples samples")
                            listOf(0, 2, 4, 8).forEach { option ->
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = samples == option,
                                        onClick = { values["graphics.msaaSamples"] = option.toString(); validation = null }
                                    )
                                    Text(if (option == 0) "Off" else "$option× MSAA")
                                }
                            }
                            Text("MSAA is applied when the OpenGL preview context is created. Changing it recreates the preview canvas so the new framebuffer sample count takes effect.", style = MaterialTheme.typography.bodySmall)
                            Divider()
                            Text("Renderer: OpenGL 2.1 compatibility (LWJGL AWTGLCanvas)")
                            Text("Renderer selection is fixed by the current desktop backend; switching to OpenGL ES or Vulkan is not supported.", style = MaterialTheme.typography.bodySmall)
                            Text("HDR: Not supported by the current fixed-function renderer. The setting is intentionally unavailable rather than pretending to enable HDR.", style = MaterialTheme.typography.bodySmall)
                        } else if (section == "Quality Settings") {
                            val preset = values["quality.preset"] ?: "high"
                            Text("Desktop render quality")
                            listOf(
                                "low" to "Low — flat shading, fog and dithering disabled; fastest perspective correction",
                                "medium" to "Medium — smooth shading, fog, dithering and balanced perspective correction",
                                "high" to "High — smooth shading, fog, dithering and best perspective-correction hint",
                                "ultra" to "Ultra — high-quality shading with extended fog range"
                            ).forEach { (value, description) ->
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = preset == value,
                                        onClick = { values["quality.preset"] = value; validation = null }
                                    )
                                    Column {
                                        Text(value.replaceFirstChar { it.uppercase() })
                                        Text(description, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            Text("The preset changes OpenGL render state in the desktop preview: smooth/flat shading, fog distance, color dithering and perspective-correction hint. It is applied to the next rendered frame after saving.", style = MaterialTheme.typography.bodySmall)
                            Text("Texture-resolution scaling and real-time shadow quality are not exposed because the current fixed-function renderer does not implement those quality pipelines.", style = MaterialTheme.typography.bodySmall)
                        } else if (section == "Camera Settings") {
                            val orbit = (values["camera.orbitSensitivity"] ?: "0.45").toFloatOrNull()?.coerceIn(0.05f, 3f) ?: 0.45f
                            Text("Orbit sensitivity: " + "%.2f".format(orbit))
                            Slider(value = orbit, onValueChange = { values["camera.orbitSensitivity"] = it.toString(); validation = null }, valueRange = 0.05f..3f)
                            val zoom = (values["camera.zoomSensitivity"] ?: "1.12").toFloatOrNull()?.coerceIn(1.01f, 2f) ?: 1.12f
                            Text("Zoom sensitivity: " + "%.2f".format(zoom))
                            Slider(value = zoom, onValueChange = { values["camera.zoomSensitivity"] = it.toString(); validation = null }, valueRange = 1.01f..2f)
                            val distance = (values["camera.startDistance"] ?: "12.0").toFloatOrNull()?.coerceIn(1.5f, 500f) ?: 12f
                            Text("Initial camera distance: " + "%.1f".format(distance))
                            Slider(value = distance, onValueChange = { values["camera.startDistance"] = it.toString(); validation = null }, valueRange = 1.5f..100f)
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Invert vertical orbit")
                                    Text("Reverses vertical mouse drag direction for editor camera orbit.", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(checked = (values["camera.invertY"] ?: "false").toBoolean(), onCheckedChange = { values["camera.invertY"] = it.toString(); validation = null })
                            }
                            Text("Camera changes are applied to newly created preview canvases. Existing canvases keep their current orbit until reopened.", style = MaterialTheme.typography.bodySmall)
                        } else if (section == "Performance Settings") {
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Low-power mode")
                                    Text("Caps the desktop preview to 30 FPS and selects the Low render-quality preset. It does not change the operating system power plan.", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(checked = (values["performance.lowPowerMode"] ?: "false").toBoolean(), onCheckedChange = { values["performance.lowPowerMode"] = it.toString(); validation = null })
                            }
                            Text("Fine-grained frame pacing and MSAA remain available under Graphics; render quality is under Quality.", style = MaterialTheme.typography.bodySmall)
                        } else if (section == "Audio Settings") {
                            val enabled = (values["audio.enabled"] ?: "true").toBoolean()
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Enable audio playback")
                                    Text("Disabling this stops all active WAV clips in the desktop preview.", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(
                                    checked = enabled,
                                    onCheckedChange = { values["audio.enabled"] = it.toString(); validation = null }
                                )
                            }
                            val master = (values["audio.master"] ?: "1.0").toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
                            Text("Master volume: ${"%.0f".format(master * 100f)}%")
                            Slider(
                                value = master,
                                onValueChange = { values["audio.master"] = it.toString(); validation = null },
                                valueRange = 0f..1f,
                                enabled = enabled
                            )
                            Text("These controls are applied to WAV Audio Source playback in the desktop editor preview. Each Audio Source keeps its own local volume; the master volume is multiplied by that value.", style = MaterialTheme.typography.bodySmall)
                            Text("Music/effects split is not offered because Audio Source components currently have no category field to distinguish those buses.", style = MaterialTheme.typography.bodySmall)
                        } else if (section == "Accessibility Settings") {
                            val mode = values["accessibility.colorVision"] ?: "STANDARD"
                            Text("Color-vision support", style = MaterialTheme.typography.titleSmall)
                            listOf("STANDARD", "PROTANOPIA", "DEUTERANOPIA", "TRITANOPIA", "HIGH_CONTRAST").forEach { option ->
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    RadioButton(selected = mode == option, onClick = { values["accessibility.colorVision"] = option; validation = null })
                                    Text(option.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })
                                }
                            }
                            val scale = (values["accessibility.textScale"] ?: "1.0").toFloatOrNull()?.coerceIn(0.75f, 2.5f) ?: 1f
                            Text("Text size: " + "%.0f".format(scale * 100f) + "%")
                            Slider(value = scale, onValueChange = { values["accessibility.textScale"] = it.toString(); validation = null }, valueRange = 0.75f..2.5f)
                            OutlinedTextField(value = values["accessibility.locale"] ?: "en", onValueChange = { values["accessibility.locale"] = it; validation = null }, label = { Text("Visible text locale (e.g. en, fr, ar)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                            val controls = values["accessibility.controls"] ?: "STANDARD"
                            listOf("STANDARD", "LEFT_HANDED", "ONE_HANDED", "KEYBOARD_ONLY", "GAMEPAD_ONLY").forEach { option ->
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    RadioButton(selected = controls == option, onClick = { values["accessibility.controls"] = option; validation = null })
                                    Text(option.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })
                                }
                            }
                            val sensitivity = (values["accessibility.sensitivity"] ?: "1.0").toFloatOrNull()?.coerceIn(0.1f, 5f) ?: 1f
                            Text("Input sensitivity: " + "%.2f".format(sensitivity))
                            Slider(value = sensitivity, onValueChange = { values["accessibility.sensitivity"] = it.toString(); validation = null }, valueRange = 0.1f..5f)
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text("Reduce motion and animation", Modifier.weight(1f))
                                Switch(checked = (values["accessibility.reduceMotion"] ?: "false").toBoolean(), onCheckedChange = { values["accessibility.reduceMotion"] = it.toString(); validation = null })
                            }
                            Text("Settings update the accessibility runtime on save. Visible text translation requires a locale catalog; missing keys use the base-language fallback.", style = MaterialTheme.typography.bodySmall)
                        } else if (section == "Privacy Settings") {
                            val privacyItems = listOf(
                                "privacy.analytics" to ("Analytics" to "Allow collection of usage analytics."),
                                "privacy.crashReports" to ("Crash reports" to "Allow sending crash reports."),
                                "privacy.diagnostics" to ("Diagnostics" to "Allow diagnostic and performance telemetry."),
                                "privacy.personalization" to ("Personalization" to "Allow personalization based on usage."),
                                "privacy.targetedAds" to ("Targeted advertising" to "Allow targeted advertising data use.")
                            )
                            privacyItems.forEach { (key, item) ->
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) { Text(item.first); Text(item.second, style = MaterialTheme.typography.bodySmall) }
                                    Switch(checked = (values[key] ?: "false").toBoolean(), onCheckedChange = { values[key] = it.toString(); validation = null })
                                }
                            }
                            Text("Optional purposes default to off. Saving records explicit consent or withdrawal in the local consent ledger. Collection code must consult the ledger before sending data.", style = MaterialTheme.typography.bodySmall)
                        } else if (section == "Physics Settings") {
                            fun physicsValue(key: String, fallback: String): Float =
                                (values[key] ?: fallback).toFloatOrNull()?.takeIf { it.isFinite() } ?: fallback.toFloat()
                            val gravityX = physicsValue("physics.gravityX", "0").coerceIn(-50f, 50f)
                            Text("Gravity X: ${"%.2f".format(gravityX)} m/s²")
                            Slider(value = gravityX, onValueChange = { values["physics.gravityX"] = it.toString(); validation = null }, valueRange = -50f..50f)
                            val gravityY = physicsValue("physics.gravityY", "-9.81").coerceIn(-50f, 50f)
                            Text("Gravity Y: ${"%.2f".format(gravityY)} m/s²")
                            Slider(value = gravityY, onValueChange = { values["physics.gravityY"] = it.toString(); validation = null }, valueRange = -50f..50f)
                            val gravityZ = physicsValue("physics.gravityZ", "0").coerceIn(-50f, 50f)
                            Text("Gravity Z: ${"%.2f".format(gravityZ)} m/s²")
                            Slider(value = gravityZ, onValueChange = { values["physics.gravityZ"] = it.toString(); validation = null }, valueRange = -50f..50f)
                            val fixedDelta = physicsValue("physics.fixedDelta", "0.02").coerceIn(0.001f, 0.1f)
                            Text("Fixed timestep: ${"%.3f".format(fixedDelta)} seconds (${"%.1f".format(1f / fixedDelta)} steps/sec)")
                            Slider(value = fixedDelta, onValueChange = { values["physics.fixedDelta"] = it.toString(); validation = null }, valueRange = 0.001f..0.1f)
                            val solverIterations = (values["physics.solverIterations"] ?: "8").toIntOrNull()?.coerceIn(1, 128) ?: 8
                            Text("Collision solver iterations: $solverIterations")
                            Slider(
                                value = solverIterations.toFloat(),
                                onValueChange = { values["physics.solverIterations"] = it.toInt().coerceIn(1, 128).toString(); validation = null },
                                valueRange = 1f..128f,
                                steps = 126
                            )
                            Text(
                                "These values are applied to the desktop scene simulation after saving: gravity accelerates rigid bodies on all three axes, fixed timestep controls simulation substeps, and solver iterations control repeated collision resolution.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else if (section == "Platform Settings") {
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Android target")
                                    Text("Enables Android APK/AAB builds and applies Android orientation and SDK settings.", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(
                                    checked = (values["platform.android"] ?: "true").toBoolean(),
                                    onCheckedChange = { values["platform.android"] = it.toString(); validation = null }
                                )
                            }
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Windows desktop target")
                                    Text("Enables Windows EXE/MSI packaging using the Compose Desktop packaging tasks.", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(
                                    checked = (values["platform.windows"] ?: "true").toBoolean(),
                                    onCheckedChange = { values["platform.windows"] = it.toString(); validation = null }
                                )
                            }
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Linux desktop target")
                                    Text("Enables Linux DEB/RPM packaging. A Linux build host is required.", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(
                                    checked = (values["platform.linux"] ?: "false").toBoolean(),
                                    onCheckedChange = { values["platform.linux"] = it.toString(); validation = null }
                                )
                            }
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Web browser target")
                                    Text("Exports a browser-ready WebGL scene viewer, all saved scene JSON files, project assets and a ZIP package. The current Web runtime supports primitive meshes and transforms.", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(
                                    checked = (values["platform.web"] ?: "true").toBoolean(),
                                    onCheckedChange = { values["platform.web"] = it.toString(); validation = null }
                                )
                            }
                            Text("Android orientation", style = MaterialTheme.typography.titleSmall)
                            listOf("portrait", "landscape").forEach { orientation ->
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = (values["platform.orientation"] ?: "portrait") == orientation,
                                        onClick = { values["platform.orientation"] = orientation; validation = null },
                                        enabled = (values["platform.android"] ?: "true").toBoolean()
                                    )
                                    Text(orientation.replaceFirstChar { it.uppercase() })
                                }
                            }
                            Text("Disabled platforms are blocked in Build Manager. Web exports a static browser project and does not require a separate compiler or paid hosting.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            projectSettingGroups[section].orEmpty().forEach { field ->
                                OutlinedTextField(
                                    value = values[field.key] ?: field.defaultValue,
                                    onValueChange = { values[field.key] = it; validation = null },
                                    label = { Text(field.label) },
                                    supportingText = { if (field.help.isNotBlank()) Text(field.help) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                            }
                        }
                    }
                    validation?.let { issues ->
                        Text(if (issues.isEmpty()) "Validation passed: no configuration or specification errors." else issues.joinToString("\n"), color = if (issues.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!info) {
                    TextButton(onClick = {
                        val errors = validateProjectConfiguration(projectDirectory, prompt, settingsToProperties(values))
                        validation = errors
                        onStatus(if (errors.isEmpty()) "Project validation passed." else "Project validation found ${errors.size} issue(s).")
                    }) { Text("Validate") }
                    Button(onClick = {
                        val errors = validateProjectConfiguration(projectDirectory, prompt, settingsToProperties(values))
                        validation = errors
                        if (errors.isEmpty()) {
                            try {
                                writeProjectSettings(projectDirectory, settingsToProperties(values))
                                applyProjectRuntimeSettings(projectDirectory)
                                DesktopPrivacyAccessibilitySettings.recordExplicitConsent("local-project", settingsToProperties(values))
                                onStatus("Project settings saved. Render quality preset is applied to desktop OpenGL preview shading, fog, dithering and perspective-correction state.")
                                onDismiss()
                            } catch (e: Exception) { onStatus("Could not save project settings: ${e.message}") }
                        } else onStatus("Settings were not saved: fix ${errors.size} validation issue(s) first.")
                    }) { Text("Save settings") }
                    OutlinedButton(onClick = { resetDefaults(); onStatus("Unsaved settings restored to defaults.") }) { Text("Reset defaults") }
                } else TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (!info) TextButton(onClick = { info = true; validation = null }) { Text("Project Information") }
            else TextButton(onClick = { info = false }) { Text("Back to settings") }
        }
    )
}
