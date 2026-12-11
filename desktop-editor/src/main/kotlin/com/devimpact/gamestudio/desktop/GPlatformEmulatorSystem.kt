package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import com.devimpact.gamestudio.core.GameSpec
import com.devimpact.gamestudio.core.GameObjectSceneDocument
import java.awt.EventQueue
import java.io.File
import java.util.concurrent.TimeUnit
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.concurrent.thread

internal enum class GPlatformRuntimeTarget(val label: String) { ANDROID("Android"), IOS("iOS"), WINDOWS("Windows") }

/** Executes exported artifacts on real platform runtimes; never falls back to the editor preview. */
internal object GPlatformEmulatorSystem {
    private data class AndroidSdk(val root: File, val adb: File, val emulator: File)
    @Volatile private var windowsProcess: Process? = null

    fun run(target: GPlatformRuntimeTarget, artifact: File, packageId: String, avdName: String, log: (String) -> Unit) {
        require(artifact.exists()) { "Select an exported build artifact first." }
        when (target) {
            GPlatformRuntimeTarget.ANDROID -> runAndroid(artifact, packageId, avdName, log)
            GPlatformRuntimeTarget.IOS -> runIos(artifact, log)
            GPlatformRuntimeTarget.WINDOWS -> runWindows(artifact, log)
        }
    }

    fun stop(target: GPlatformRuntimeTarget, packageId: String, app: File?, log: (String) -> Unit) {
        when (target) {
            GPlatformRuntimeTarget.ANDROID -> {
                val sdk = androidSdk()
                require(validPackage(packageId)) { "Enter the Android application ID." }
                command(listOf(sdk.adb.absolutePath, "shell", "am", "force-stop", packageId), 30, log)
                log("Android package force-stopped.")
            }
            GPlatformRuntimeTarget.IOS -> {
                require(isMac()) { "iOS Simulator control requires macOS with Xcode." }
                val bundle = bundleIdentifier(requireNotNull(app) { "Select the iOS .app again to read its bundle ID." })
                command(listOf("xcrun", "simctl", "terminate", "booted", bundle), 30, log)
                log("iOS app terminated.")
            }
            GPlatformRuntimeTarget.WINDOWS -> {
                val process = windowsProcess
                if (process != null && process.isAlive) {
                    process.destroy()
                    if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly()
                    log("Windows game process stopped.")
                } else log("No tracked Windows game process is running.")
            }
        }
    }

    private fun runAndroid(apk: File, packageId: String, avdName: String, log: (String) -> Unit) {
        require(apk.isFile && apk.extension.equals("apk", true)) { "Android needs an exported .apk. An .aab cannot be installed directly with adb." }
        require(validPackage(packageId)) { "Enter a valid Android application ID." }
        val sdk = androidSdk()
        log("Android SDK: " + sdk.root.absolutePath)
        var serial = connectedEmulator(sdk.adb)
        if (serial == null) {
            val avds = command(listOf(sdk.emulator.absolutePath, "-list-avds"), 30, log)
                .lineSequence().map(String::trim).filter(String::isNotBlank).toList()
            require(avds.isNotEmpty()) { "No Android Virtual Device exists. Create an AVD in Android Studio Device Manager first." }
            val selected = avdName.trim().ifBlank { avds.first() }
            require(selected in avds) { "AVD not found: " + selected + ". Available: " + avds.joinToString() }
            val emulatorLog = File(System.getProperty("java.io.tmpdir"), "gplatform-android-emulator.log")
            log("Starting official Android Emulator AVD: " + selected + ". Log: " + emulatorLog.absolutePath)
            ProcessBuilder(sdk.emulator.absolutePath, "-avd", selected, "-no-snapshot-save")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(emulatorLog)).start()
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
            while (System.nanoTime() < deadline && serial == null) {
                Thread.sleep(2000)
                serial = connectedEmulator(sdk.adb)
            }
            require(serial != null) { "Android Emulator did not become ready within 3 minutes. Inspect " + emulatorLog.absolutePath }
        }
        log("Installing exported APK on Android Emulator " + serial)
        command(listOf(sdk.adb.absolutePath, "-s", serial!!, "wait-for-device"), 120, log)
        val bootDeadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
        var booted = false
        while (System.nanoTime() < bootDeadline && !booted) {
            booted = command(listOf(sdk.adb.absolutePath, "-s", serial!!, "shell", "getprop", "sys.boot_completed"), 20) {}.trim() == "1"
            if (!booted) Thread.sleep(2000)
        }
        require(booted) { "Android Emulator connected but Android OS did not finish booting within 3 minutes." }
        command(listOf(sdk.adb.absolutePath, "-s", serial!!, "install", "-r", apk.absolutePath), 180, log)
        command(listOf(sdk.adb.absolutePath, "-s", serial!!, "shell", "monkey", "-p", packageId, "-c", "android.intent.category.LAUNCHER", "1"), 60, log)
        log("SUCCESS: exported APK installed and launched on Android Emulator.")
    }

    private fun connectedEmulator(adb: File): String? {
        val output = command(listOf(adb.absolutePath, "devices"), 20) {}
        return output.lineSequence().map(String::trim)
            .firstOrNull { it.startsWith("emulator-") && it.endsWith("\tdevice") }?.substringBefore('\t')
    }

    private fun androidSdk(): AndroidSdk {
        val windows = System.getProperty("os.name").startsWith("Windows", true)
        val roots = listOfNotNull(
            System.getenv("ANDROID_SDK_ROOT"), System.getenv("ANDROID_HOME"),
            System.getenv("LOCALAPPDATA")?.let { it + "\\Android\\Sdk" },
            System.getenv("USERPROFILE")?.let { it + "\\AppData\\Local\\Android\\Sdk" },
            File(System.getProperty("user.home"), "Android/Sdk").absolutePath
        ).distinct().map(::File)
        for (root in roots) {
            val adb = File(root, "platform-tools/adb" + if (windows) ".exe" else "")
            val emulator = File(root, "emulator/emulator" + if (windows) ".exe" else "")
            if (adb.isFile && emulator.isFile) return AndroidSdk(root, adb, emulator)
        }
        error("Complete Android SDK not found. Install Platform-Tools and Android Emulator, then set ANDROID_SDK_ROOT or ANDROID_HOME.")
    }

    private fun runIos(app: File, log: (String) -> Unit) {
        require(isMac()) { "Real iOS execution requires macOS with Xcode. Windows cannot run Apple's iOS Simulator." }
        require(app.isDirectory && app.extension.equals("app", true)) { "Select the exported iOS Simulator .app bundle, not an IPA or Xcode project." }
        val listing = command(listOf("xcrun", "simctl", "list", "devices", "available"), 30, log)
        val device = listing.lineSequence().mapNotNull { line ->
            val match = Regex("^\\s*(iPhone[^()]*)\\s+\\(([0-9A-Fa-f-]{36})\\)\\s+\\((Booted|Shutdown)\\)").find(line)
            if (match == null) null else Triple(match.groupValues[1].trim(), match.groupValues[2], match.groupValues[3])
        }.firstOrNull() ?: error("No available iPhone Simulator. Install an iOS Simulator runtime in Xcode Settings > Platforms.")
        log("Selected Xcode Simulator: " + device.first + " (" + device.second + ")")
        if (device.third != "Booted") command(listOf("xcrun", "simctl", "boot", device.second), 60, log)
        command(listOf("xcrun", "simctl", "bootstatus", device.second, "-b"), 240, log)
        val bundle = bundleIdentifier(app)
        command(listOf("xcrun", "simctl", "install", device.second, app.absolutePath), 180, log)
        command(listOf("xcrun", "simctl", "launch", device.second, bundle), 60, log)
        log("SUCCESS: exported iOS app installed and launched in Xcode Simulator.")
    }

    private fun bundleIdentifier(app: File): String {
        val plist = File(app, "Info.plist")
        require(plist.isFile) { "Selected .app has no Info.plist." }
        return command(listOf("/usr/libexec/PlistBuddy", "-c", "Print CFBundleIdentifier", plist.absolutePath), 15) {}
            .trim().also { require(it.isNotBlank()) { "Could not read CFBundleIdentifier from Info.plist." } }
    }

    private fun runWindows(exe: File, log: (String) -> Unit) {
        require(System.getProperty("os.name").startsWith("Windows", true)) { "Windows executable testing requires a Windows host; editor rendering is not a substitute." }
        require(exe.isFile && exe.extension.equals("exe", true)) { "Select the exported Windows .exe launcher." }
        val process = ProcessBuilder(exe.absolutePath).directory(exe.parentFile).start()
        windowsProcess = process
        log("SUCCESS: launched exported Windows game process. PID=" + process.pid())
        log(exe.absolutePath)
    }

    private fun validPackage(value: String) = value.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))
    private fun isMac() = System.getProperty("os.name").contains("Mac", true)

    private fun command(args: List<String>, timeoutSeconds: Long, log: (String) -> Unit): String {
        log("$ " + args.joinToString(" "))
        val process = ProcessBuilder(args).redirectErrorStream(true).start()
        val output = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line -> output.append(line).append('\n'); log(line) }
            }
        }.apply { isDaemon = true; start() }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroy()
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            reader.join(2000)
            error("Command timed out after " + timeoutSeconds + " seconds: " + args.first())
        }
        reader.join(5000)
        val result = output.toString()
        check(process.exitValue() == 0) { "Command failed (exit " + process.exitValue() + "): " + args.first() + "\n" + result }
        return result
    }
}

@Composable
internal fun GPlatformEmulatorSystemDialog(projectDirectory: File?, spec: GameSpec?, gameObjectScene: GameObjectSceneDocument, onDismiss: () -> Unit, onStatus: (String) -> Unit) {
    var target by remember { mutableStateOf(GPlatformRuntimeTarget.ANDROID) }
    var artifact by remember { mutableStateOf<File?>(null) }
    var packageId by remember(projectDirectory) { mutableStateOf(BuildManager.loadConfiguration(projectDirectory).applicationId) }
    var avdName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showWindowsIosSimulator by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("Select an exported artifact. Android and Windows run exported binaries; iOS also offers a Windows device-profile simulation that is not Apple iOS.") }

    fun chooseArtifact() {
        val chooser = JFileChooser(projectDirectory).apply {
            dialogTitle = when (target) {
                GPlatformRuntimeTarget.ANDROID -> "Select exported Android APK"
                GPlatformRuntimeTarget.IOS -> "Select exported iOS Simulator .app"
                GPlatformRuntimeTarget.WINDOWS -> "Select exported Windows EXE"
            }
            isMultiSelectionEnabled = false
            when (target) {
                GPlatformRuntimeTarget.ANDROID -> { fileSelectionMode = JFileChooser.FILES_ONLY; fileFilter = FileNameExtensionFilter("Android APK (*.apk)", "apk") }
                GPlatformRuntimeTarget.IOS -> fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                GPlatformRuntimeTarget.WINDOWS -> { fileSelectionMode = JFileChooser.FILES_ONLY; fileFilter = FileNameExtensionFilter("Windows executable (*.exe)", "exe") }
            }
        }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            artifact = chooser.selectedFile.canonicalFile
            log = "Selected: " + artifact!!.absolutePath
        }
    }

    fun execute(stop: Boolean) {
        val selectedArtifact = artifact
        if (!stop && selectedArtifact == null) { log = "Choose an exported build artifact first."; return }
        busy = true
        log = if (stop) "Stopping platform runtime..." else "Starting platform runtime and launching exported game..."
        val selectedTarget = target
        val selectedPackage = packageId
        val selectedAvd = avdName
        thread(isDaemon = true) {
            val messages = StringBuilder()
            val result = runCatching {
                val sink: (String) -> Unit = { line ->
                    messages.append(line).append('\n')
                    EventQueue.invokeLater { log = messages.toString().takeLast(12000) }
                }
                if (stop) GPlatformEmulatorSystem.stop(selectedTarget, selectedPackage, selectedArtifact, sink)
                else GPlatformEmulatorSystem.run(selectedTarget, selectedArtifact!!, selectedPackage, selectedAvd, sink)
            }
            EventQueue.invokeLater {
                log = messages.toString().takeLast(12000) + if (result.isSuccess) "\nCompleted." else "\nFAILED: " + result.exceptionOrNull()?.message
                busy = false
                onStatus(if (result.isSuccess) "GPlatform Emulator System completed for " + selectedTarget.label else "GPlatform Emulator System failed: " + result.exceptionOrNull()?.message)
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("GPlatform Emulator System") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("REAL EXPORTED-BUILD EXECUTION", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GPlatformRuntimeTarget.values().forEach { item ->
                        FilterChip(selected = target == item, onClick = { if (!busy) { target = item; artifact = null } }, label = { Text(item.label) }, enabled = !busy)
                    }
                }
                Text(when (target) {
                    GPlatformRuntimeTarget.ANDROID -> "Android: adb installs the APK on an official Android Emulator AVD. Create an AVD in Android Studio first."
                    GPlatformRuntimeTarget.IOS -> "iOS: on Windows, launch the built-in iPhone/iPad device simulation using the project runtime. This is not Apple iOS and does not execute IPA files. Native Apple Simulator still requires macOS + Xcode."
                    GPlatformRuntimeTarget.WINDOWS -> "Windows: starts the exported .exe as a separate native process on Windows."
                }, style = MaterialTheme.typography.bodySmall)
                if (target == GPlatformRuntimeTarget.ANDROID) {
                    OutlinedTextField(value = packageId, onValueChange = { packageId = it }, label = { Text("Android application ID") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                    OutlinedTextField(value = avdName, onValueChange = { avdName = it }, label = { Text("AVD name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                }
                OutlinedButton(onClick = { chooseArtifact() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(artifact?.name ?: when (target) {
                        GPlatformRuntimeTarget.ANDROID -> "Choose exported APK"
                        GPlatformRuntimeTarget.IOS -> "Choose iOS Simulator .app"
                        GPlatformRuntimeTarget.WINDOWS -> "Choose Windows EXE"
                    })
                }
                if (target == GPlatformRuntimeTarget.IOS) {
                    OutlinedButton(
                        onClick = { showWindowsIosSimulator = true },
                        enabled = !busy && projectDirectory?.isDirectory == true,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Open Windows iOS Device Simulation") }
                    Text(
                        "Runs the current GPlatform scene in its desktop engine runtime inside an iPhone/iPad viewport profile. It tests scene execution and responsive layout, not native iOS APIs, signing, IPA installation or Apple compatibility.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                artifact?.let { Text(it.absolutePath, style = MaterialTheme.typography.labelSmall) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { execute(false) }, enabled = !busy && artifact != null, modifier = Modifier.weight(1f)) { Text("Install & Run") }
                    OutlinedButton(onClick = { execute(true) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Stop") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Execution log", style = MaterialTheme.typography.labelLarge)
                Surface(Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 220.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text(log, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Close") } }
    )
    if (showWindowsIosSimulator) {
        GPlatformIosWindowsSimulatorDialog(spec, gameObjectScene) { showWindowsIosSimulator = false }
    }
}

private data class GPlatformIosDeviceProfile(
    val name: String,
    val widthPoints: Int,
    val heightPoints: Int,
    val safeTop: Int,
    val safeBottom: Int,
    val scaleFactor: Int,
    val pixelWidth: Int,
    val pixelHeight: Int
)

@Composable
internal fun GPlatformIosWindowsSimulatorDialog(
    spec: GameSpec?,
    gameObjectScene: GameObjectSceneDocument,
    onDismiss: () -> Unit
) {
    val profiles = listOf(
        GPlatformIosDeviceProfile("iPhone SE", 375, 667, 20, 0, 2, 750, 1334),
        GPlatformIosDeviceProfile("iPhone 16", 393, 852, 59, 34, 3, 1179, 2556),
        GPlatformIosDeviceProfile("iPhone 16 Pro Max", 440, 956, 62, 34, 3, 1320, 2868),
        GPlatformIosDeviceProfile("iPad 11-inch", 820, 1180, 24, 20, 2, 1640, 2360)
    )
    var selectedProfile by remember { mutableStateOf(profiles[1]) }
    var landscape by remember { mutableStateOf(false) }
    var commandSequence by remember { mutableStateOf(1L) }
    var runCommand by remember { mutableStateOf(Triple("PLAY", null as String?, 1L)) }
    var metrics by remember { mutableStateOf(RuntimeMetrics()) }
    var activeTouches by remember { mutableStateOf(setOf<String>()) }
    var lifecycleStatus by remember { mutableStateOf("Foreground • Active") }
    val ratio = if (landscape) selectedProfile.heightPoints.toFloat() / selectedProfile.widthPoints else selectedProfile.widthPoints.toFloat() / selectedProfile.heightPoints
    val frameWidth = if (landscape) 520.dp else 520.dp * ratio
    val frameHeight = if (landscape) 520.dp * ratio else 520.dp
    val logicalWidth = if (landscape) selectedProfile.heightPoints else selectedProfile.widthPoints
    val logicalHeight = if (landscape) selectedProfile.widthPoints else selectedProfile.heightPoints
    val backingWidth = if (landscape) selectedProfile.pixelHeight else selectedProfile.pixelWidth
    val backingHeight = if (landscape) selectedProfile.pixelWidth else selectedProfile.pixelHeight

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.widthIn(max = 760.dp).heightIn(max = 900.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 8.dp
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("GPlatform iOS Device Simulation — Windows", style = MaterialTheme.typography.titleLarge)
                Text(
                    "SIMULATION ONLY — This runs the current scene with GPlatform's desktop engine in an Apple-device viewport profile. It is not iOS, does not run IPA files, and cannot validate native iOS APIs or Apple-only behavior.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    profiles.forEach { profile ->
                        FilterChip(selected = selectedProfile.name == profile.name, onClick = { selectedProfile = profile }, label = { Text(profile.name) })
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !landscape, onClick = { landscape = false }, label = { Text("Portrait") })
                    FilterChip(selected = landscape, onClick = { landscape = true }, label = { Text("Landscape") })
                    Spacer(Modifier.weight(1f))
                    Text("$logicalWidth × $logicalHeight pt • ${selectedProfile.scaleFactor}× • $backingWidth × $backingHeight px", style = MaterialTheme.typography.labelMedium)
                }
                Box(Modifier.fillMaxWidth().height(570.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Surface(
                        modifier = Modifier.width(frameWidth).height(frameHeight),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(34.dp),
                        color = androidx.compose.ui.graphics.Color(0xFF090B10),
                        tonalElevation = 6.dp
                    ) {
                        Box(Modifier.fillMaxSize().padding(10.dp).background(
                            androidx.compose.ui.graphics.Color(0xFF111722),
                            androidx.compose.foundation.shape.RoundedCornerShape(26.dp)
                        )) {
                            EmbeddedPreview(
                                spec = spec,
                                gameObjectScene = gameObjectScene,
                                characterCommand = null,
                                audioCommand = null,
                                viewportCommand = null,
                                runCommand = runCommand,
                                onRuntimeMetrics = { metrics = it },
                                showDebugOverlay = false,
                                sceneOnly = false,
                                editorCameraControls = false,
                                touchControls = activeTouches,
                                enableMultiTouchInput = true
                            )
                            Surface(
                                modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter)
                                    .width(if (landscape) 92.dp else 108.dp).height(20.dp),
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp),
                                color = androidx.compose.ui.graphics.Color.Black
                            ) {}
                            Text(
                                "SAFE AREA +${selectedProfile.safeTop} pt",
                                modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 22.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.72f)
                            )
                            Surface(
                                modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter)
                                    .fillMaxWidth().height(frameHeight * (selectedProfile.safeTop.toFloat() / logicalHeight)),
                                color = androidx.compose.ui.graphics.Color(0x553B82F6)
                            ) {}
                            Surface(
                                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
                                    .fillMaxWidth().height(frameHeight * (selectedProfile.safeBottom.toFloat() / logicalHeight)),
                                color = androidx.compose.ui.graphics.Color(0x553B82F6)
                            ) {}
                            Surface(
                                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
                                    .padding(bottom = 5.dp).width(if (landscape) 76.dp else 110.dp).height(4.dp),
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f)
                            ) {}
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { commandSequence++; runCommand = Triple("PLAY", null, commandSequence); lifecycleStatus = "Foreground • Active" }) { Text("Run") }
                    OutlinedButton(onClick = { commandSequence++; runCommand = Triple("PAUSE", null, commandSequence); lifecycleStatus = "Foreground • Paused" }) { Text("Pause") }
                    OutlinedButton(onClick = { commandSequence++; runCommand = Triple("RESTART", null, commandSequence); lifecycleStatus = "Foreground • Restarted" }) { Text("Restart") }
                    OutlinedButton(onClick = { commandSequence++; runCommand = Triple("STOP", null, commandSequence); activeTouches = emptySet(); lifecycleStatus = "Stopped" }) { Text("Stop") }
                    Spacer(Modifier.weight(1f))
                    Text("FPS ${"%.0f".format(metrics.fps)}", style = MaterialTheme.typography.labelMedium)
                }
                Text("Multi-touch contact pad • select several contacts simultaneously", style = MaterialTheme.typography.labelLarge)
                Text("Real pointer input: drag left/right to change lanes, swipe up to jump, swipe down to slide. Each active pointer is tracked by its own ID and position; the chips below remain an alternate virtual control.", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("LEFT", "RIGHT", "JUMP", "SLIDE").forEach { control ->
                        FilterChip(
                            selected = control in activeTouches,
                            onClick = { activeTouches = if (control in activeTouches) activeTouches - control else activeTouches + control },
                            label = { Text(control) }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text("${activeTouches.size} active", style = MaterialTheme.typography.labelSmall)
                }
                Text("Lifecycle / interruption simulation • $lifecycleStatus", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { commandSequence++; runCommand = Triple("BACKGROUND", null, commandSequence); lifecycleStatus = "Background" }) { Text("Background") }
                    OutlinedButton(onClick = { commandSequence++; runCommand = Triple("FOREGROUND", null, commandSequence); lifecycleStatus = "Foreground" }) { Text("Foreground") }
                    OutlinedButton(onClick = { commandSequence++; runCommand = Triple("INTERRUPT_BEGIN", null, commandSequence); lifecycleStatus = "Interrupted" }) { Text("Incoming call") }
                    OutlinedButton(onClick = { commandSequence++; runCommand = Triple("INTERRUPT_END", null, commandSequence); lifecycleStatus = "Interruption ended" }) { Text("Resume") }
                }
                Text(
                    "Density/resolution values are device-profile metadata mapped to points and pixels; the OpenGL backing surface still uses the Windows host display resolution. Safe-area bands are visual guides. UIKit lifecycle, native iOS services, Metal, signing, sensors and IPA execution are not emulated.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Close Simulation") }
                }
            }
        }
    }
}
