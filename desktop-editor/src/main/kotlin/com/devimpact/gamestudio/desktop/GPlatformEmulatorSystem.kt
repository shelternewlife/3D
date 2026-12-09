package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
internal fun GPlatformEmulatorSystemDialog(projectDirectory: File?, onDismiss: () -> Unit, onStatus: (String) -> Unit) {
    var target by remember { mutableStateOf(GPlatformRuntimeTarget.ANDROID) }
    var artifact by remember { mutableStateOf<File?>(null) }
    var packageId by remember(projectDirectory) { mutableStateOf(BuildManager.loadConfiguration(projectDirectory).applicationId) }
    var avdName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("Select an exported artifact. The selected build is installed/launched on the platform runtime; no preview fallback is used.") }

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
                    GPlatformRuntimeTarget.IOS -> "iOS: xcrun simctl boots an iPhone in Xcode Simulator, installs the .app and launches its bundle ID. Requires macOS + Xcode."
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
}
