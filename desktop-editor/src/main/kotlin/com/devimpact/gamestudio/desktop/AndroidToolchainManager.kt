package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.io.File
import java.util.concurrent.TimeUnit
import java.awt.EventQueue

private data class AndroidSdkPackage(
    val id: String,
    val version: String,
    val description: String,
    val installed: Boolean
) {
    val label: String get() = "$id  •  $version"
}

private object AndroidSdkToolchain {
    fun sdkManager(): Pair<File, File>? {
        val roots = listOfNotNull(
            System.getenv("ANDROID_SDK_ROOT"),
            System.getenv("ANDROID_HOME"),
            System.getenv("LOCALAPPDATA")?.let { "$it\\Android\\Sdk" },
            System.getenv("USERPROFILE")?.let { "$it\\AppData\\Local\\Android\\Sdk" }
        ).distinct().map(::File)
        for (root in roots) {
            if (!root.isDirectory) continue
            val candidates = mutableListOf<File>()
            candidates += File(root, "cmdline-tools/latest/bin/sdkmanager.bat")
            File(root, "cmdline-tools").listFiles()?.filter { it.isDirectory }?.forEach {
                candidates += File(it, "bin/sdkmanager.bat")
            }
            candidates += File(root, "tools/bin/sdkmanager.bat")
            val executable = candidates.firstOrNull { it.isFile }
            if (executable != null) return executable to root
        }
        return null
    }

    fun listPackages(): Pair<File, List<AndroidSdkPackage>> {
        val located = sdkManager() ?: error(
            "Android SDK Command-line Tools were not found. Install the official Android SDK Command-line Tools from Android Studio, then reopen this manager."
        )
        val (executable, sdkRoot) = located
        val output = run(executable, sdkRoot, listOf("--list", "--channel=0"))
        val packages = mutableListOf<AndroidSdkPackage>()
        var section = ""
        val row = Regex("^\\s*([^\\s|]+)\\s*\\|\\s*([^|]*?)\\s*\\|\\s*(.*?)\\s*$")
        output.lineSequence().forEach { line ->
            when {
                line.contains("Installed Packages:") -> section = "installed"
                line.contains("Available Packages:") -> section = "available"
                else -> {
                    val match = row.matchEntire(line) ?: return@forEach
                    val id = match.groupValues[1].trim()
                    if (!(id.startsWith("platforms;") || id.startsWith("build-tools;") ||
                        id.startsWith("platform-tools") || id.startsWith("cmdline-tools;") ||
                        id.startsWith("emulator") || id.startsWith("ndk;") || id.startsWith("cmake;"))) return@forEach
                    val version = match.groupValues[2].trim().ifBlank { id.substringAfterLast(';', id) }
                    val description = match.groupValues[3].trim()
                    val installed = section == "installed"
                    val existing = packages.indexOfFirst { it.id == id }
                    if (existing >= 0) {
                        val old = packages[existing]
                        packages[existing] = old.copy(installed = old.installed || installed)
                    } else {
                        packages += AndroidSdkPackage(id, version, description, installed)
                    }
                }
            }
        }
        return sdkRoot to packages.sortedWith(compareBy<AndroidSdkPackage>({ categoryOrder(it.id) }, { it.id }))
    }

    private fun categoryOrder(id: String): Int = when {
        id.startsWith("platforms;") -> 0
        id.startsWith("build-tools;") -> 1
        id.startsWith("platform-tools") -> 2
        id.startsWith("cmdline-tools;") -> 3
        id.startsWith("ndk;") -> 4
        id.startsWith("cmake;") -> 5
        else -> 6
    }

    fun execute(arguments: List<String>, onOutput: (String) -> Unit) {
        val located = sdkManager() ?: error("Android SDK Command-line Tools were not found.")
        val (executable, sdkRoot) = located
        val output = run(executable, sdkRoot, arguments)
        onOutput(output)
    }

    private fun run(executable: File, sdkRoot: File, arguments: List<String>): String {
        val commandLine = "\"${executable.absolutePath}\" --sdk_root=\"${sdkRoot.absolutePath}\" ${arguments.joinToString(" ") { "\"$it\"" }}"
        val outputFile = File.createTempFile("devimpact-sdkmanager-", ".log")
        val process = ProcessBuilder("cmd.exe", "/d", "/s", "/c", commandLine).redirectErrorStream(true).redirectOutput(outputFile).start()
        if ("--licenses" in arguments) {
            process.outputStream.bufferedWriter(Charsets.UTF_8).use {
                repeat(100) { _ -> it.write("y\n") }
            }
        } else {
            process.outputStream.close()
        }
        val output = try {
            // Output is redirected before process start to avoid pipe deadlocks.
            if (!process.waitFor(30, TimeUnit.MINUTES)) {
                process.destroy()
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
                error("sdkmanager timed out after 30 minutes.")
            }
            outputFile.readText(Charsets.UTF_8)
        } finally {
            outputFile.delete()
        }
        check(process.exitValue() == 0) {
            "sdkmanager failed with exit code ${process.exitValue()}.\n$output"
        }
        return output
    }
}

@Composable
internal fun AndroidToolchainManagerDialog(projectDirectory: File?, onDismiss: () -> Unit) {
    var sdkRoot by remember { mutableStateOf("") }
    var packages by remember { mutableStateOf<List<AndroidSdkPackage>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var log by remember { mutableStateOf("Choose Refresh to read stable packages from Google's official Android SDK repository.") }
    var busy by remember { mutableStateOf(false) }
    var confirmInstall by remember { mutableStateOf(false) }
    var confirmLicenses by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("All") }
    var cmakeInstallations by remember { mutableStateOf<List<CMakeInstallation>>(emptyList()) }
    var selectedCmakeVersion by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        busy = true
        log = "Reading official stable package catalog (sdkmanager --channel=0)…"
        Thread {
            try {
                val result = AndroidSdkToolchain.listPackages()
                val cmake = CMakeStability.discover(result.first)
                EventQueue.invokeLater {
                    sdkRoot = result.first.absolutePath
                    packages = result.second
                    cmakeInstallations = cmake
                    val pinnedVersion = CMakeStability.readProjectPin(projectDirectory)
                    selectedCmakeVersion = cmake.firstOrNull { it.version == pinnedVersion }?.version ?: cmake.firstOrNull()?.version
                    selected = emptySet()
                    log = "Loaded ${result.second.size} official package entries and ${cmake.size} CMake candidate(s). SDK root: ${result.first.absolutePath}"
                    busy = false
                }
            } catch (e: Exception) {
                EventQueue.invokeLater { log = "Catalog error: ${e.message}"; busy = false }
            }
        }.start()
    }

    fun runAction(arguments: List<String>, successLabel: String) {
        busy = true
        log = "$successLabel…"
        Thread {
            try {
                AndroidSdkToolchain.execute(arguments) { output ->
                    EventQueue.invokeLater { log = "$successLabel completed.\n$output"; busy = false }
                }
            } catch (e: Exception) {
                EventQueue.invokeLater { log = "$successLabel failed: ${e.message}"; busy = false }
            }
        }.start()
    }

    val visiblePackages = packages.filter {
        when (filter) {
            "SDK" -> it.id.startsWith("platforms;") || it.id.startsWith("build-tools;") ||
                it.id.startsWith("platform-tools") || it.id.startsWith("cmdline-tools;") || it.id.startsWith("emulator")
            "NDK" -> it.id.startsWith("ndk;")
            "CMake" -> it.id.startsWith("cmake;")
            else -> true
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Android Toolchain Manager", style = MaterialTheme.typography.titleLarge)
                        Text("Official stable SDK • NDK • CMake packages", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Text("SDK location: ${sdkRoot.ifBlank { "Not detected yet" }}", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { refresh() }, enabled = !busy) { Text("Refresh official catalog") }
                    OutlinedButton(onClick = { confirmLicenses = true }, enabled = !busy) { Text("Accept SDK licenses") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("All", "SDK", "NDK", "CMake").forEach { item ->
                        FilterChip(
                            selected = filter == item,
                            onClick = { filter = item },
                            label = { Text(item) }
                        )
                    }
                }
                if (filter == "CMake" || filter == "All") {
                    HorizontalDivider()
                    Text("CMake stability and project isolation", style = MaterialTheme.typography.titleMedium)
                    Text("Select an SDK-managed CMake version, verify its executable, then pin it to this game. This does not modify global PATH or replace other versions.", style = MaterialTheme.typography.bodySmall)
                    if (cmakeInstallations.isEmpty()) {
                        Text("No installed CMake version detected. Install a cmake;VERSION package and refresh.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        cmakeInstallations.forEach { installation ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RadioButton(selected = selectedCmakeVersion == installation.version, onClick = { selectedCmakeVersion = installation.version }, enabled = !busy)
                                Column(Modifier.weight(1f)) {
                                    Text("CMake " + installation.version)
                                    Text(installation.executable.absolutePath, style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(enabled = !busy, onClick = {
                                    busy = true
                                    Thread {
                                        val message = runCatching { CMakeStability.verify(installation) }.getOrElse { "CMake verification failed: " + it.message }
                                        EventQueue.invokeLater { log = message; busy = false }
                                    }.start()
                                }) { Text("Verify") }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy && selectedCmakeVersion != null && projectDirectory?.isDirectory == true, onClick = {
                            val version = selectedCmakeVersion
                            val project = projectDirectory
                            val installation = cmakeInstallations.firstOrNull { it.version == version }
                            if (version != null && project != null && installation != null) {
                                busy = true
                                Thread {
                                    val result = runCatching {
                                        val verified = CMakeStability.verify(installation)
                                        val settings = CMakeStability.saveProjectPin(project, version)
                                        verified + "\\nPinned for this game: " + settings.absolutePath
                                    }.getOrElse { "Could not pin CMake: " + it.message }
                                    EventQueue.invokeLater { log = result; busy = false }
                                }.start()
                            }
                        }) { Text("Verify and use for this game") }
                        OutlinedButton(enabled = selectedCmakeVersion != null, onClick = {
                            selectedCmakeVersion?.let { log = CMakeStability.gradleConfiguration(it) }
                        }) { Text("Show Gradle configuration") }
                    }
                    if (projectDirectory == null) Text("Open or save a game project to pin CMake to that project.", style = MaterialTheme.typography.bodySmall)
                }
                Text("Select versions to install. Installed versions are retained; installs are side-by-side.", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(visiblePackages, key = { it.id }) { pkg ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Checkbox(
                                checked = pkg.id in selected,
                                onCheckedChange = { checked ->
                                    selected = if (checked) selected + pkg.id else selected - pkg.id
                                },
                                enabled = !pkg.installed && !busy
                            )
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text(pkg.label, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    (if (pkg.installed) "Installed • " else "Available • ") + pkg.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { confirmInstall = true }, enabled = selected.isNotEmpty() && !busy) {
                        Text("Install selected (${selected.size})")
                    }
                    OutlinedButton(onClick = { selected = emptySet() }, enabled = selected.isNotEmpty() && !busy) { Text("Clear selection") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(log, style = MaterialTheme.typography.bodySmall, maxLines = 5)
            }
        }
    }

    if (confirmInstall) {
        AlertDialog(
            onDismissRequest = { confirmInstall = false },
            title = { Text("Install selected official packages?") },
            text = { Text("The selected packages will be downloaded using Google's official sdkmanager from the configured SDK repository. Existing versions will not be removed. Any unaccepted license may cause installation to stop; use Accept SDK licenses after reviewing Google's terms.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmInstall = false
                    runAction(listOf("--channel=0", "--install") + selected.toList(), "Installing selected packages")
                }) { Text("Install") }
            },
            dismissButton = { TextButton(onClick = { confirmInstall = false }) { Text("Cancel") } }
        )
    }

    if (confirmLicenses) {
        AlertDialog(
            onDismissRequest = { confirmLicenses = false },
            title = { Text("Accept official Android SDK licenses") },
            text = { Text("This runs sdkmanager --licenses and automatically answers yes to the license prompts. Continue only if you have reviewed and agree to the applicable Google Android SDK license terms.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLicenses = false
                    runAction(listOf("--licenses"), "Accepting Android SDK licenses")
                }) { Text("I agree — accept licenses") }
            },
            dismissButton = { TextButton(onClick = { confirmLicenses = false }) { Text("Cancel") } }
        )
    }
}
