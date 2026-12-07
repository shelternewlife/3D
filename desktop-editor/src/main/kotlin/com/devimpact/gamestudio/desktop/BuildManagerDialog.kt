package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.concurrent.thread

@Composable
internal fun BuildManagerDialog(
    projectDirectory: File?,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit
) {
    var configuration by remember(projectDirectory) { mutableStateOf(BuildManager.loadConfiguration(projectDirectory)) }
    var running by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("Choose a target and start a build. Build reports are saved under build-reports/ in the current game project.") }
    var resultFile by remember { mutableStateOf<File?>(null) }
    val targets = BuildTarget.values()

    fun runBuild(action: String) {
        if (running) return
        running = true
        log = "Starting $action…\n"
        thread(name = "devimpact-build-$action", isDaemon = true) {
            val result = BuildManager.execute(projectDirectory, configuration, action) { line ->
                log += line + "\n"
            }
            log += "\n${if (result.success) "SUCCESS" else "FAILED"}: ${result.message}\n"
            resultFile = result.reportFile
            running = false
            onStatus(result.message + (result.reportFile?.let { " Report: ${it.absolutePath}" } ?: ""))
        }
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Build Manager") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Build target")
                targets.forEach { target ->
                    Row {
                        RadioButton(
                            selected = configuration.target == target,
                            onClick = { configuration = configuration.copy(target = target) },
                            enabled = !running
                        )
                        Column(Modifier.padding(top = 10.dp)) {
                            Text(target.name)
                            Text(
                                when (target) {
                                    BuildTarget.WINDOWS -> "Windows EXE / MSI desktop installers"
                                    BuildTarget.ANDROID -> "Debug APK and release AAB (unsigned unless signing is configured)"
                                    BuildTarget.LINUX -> "Linux DEB / RPM packages (requires Linux build host)"
                                    BuildTarget.WEB -> "Not available: no Web runtime target is configured"
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = configuration.version,
                    onValueChange = { configuration = configuration.copy(version = it) },
                    label = { Text("Build version") },
                    singleLine = true,
                    enabled = !running
                )
                OutlinedTextField(
                    value = configuration.outputDirectory,
                    onValueChange = { configuration = configuration.copy(outputDirectory = it) },
                    label = { Text("Output folder name") },
                    singleLine = true,
                    enabled = !running
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        try {
                            BuildManager.saveConfiguration(projectDirectory, configuration)
                            onStatus("Build configuration saved to .devimpact-build.properties.")
                        } catch (e: Exception) { onStatus("Could not save Build Configuration: ${e.message}") }
                    }, enabled = !running && projectDirectory != null) { Text("Save Configuration") }
                    OutlinedButton(onClick = {
                        val root = BuildManager.locateSourceRoot()
                        onStatus(root?.let { "Build source: ${it.absolutePath}" } ?: "Build source not found. Set DEVIMPACT_3D_SOURCE.")
                    }, enabled = !running) { Text("Locate Source") }
                }
                Text("Build operations", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { runBuild("Build Game") }, enabled = !running) { Text("Build Game") }
                    OutlinedButton(onClick = { runBuild("Rebuild Project") }, enabled = !running) { Text("Rebuild") }
                    OutlinedButton(onClick = { runBuild("Clean Build") }, enabled = !running) { Text("Clean") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { runBuild("Build for Windows") }, enabled = !running) { Text("Windows") }
                    OutlinedButton(onClick = { runBuild("Build for Android") }, enabled = !running) { Text("Android") }
                    OutlinedButton(onClick = { runBuild("Build for Linux") }, enabled = !running) { Text("Linux") }
                    OutlinedButton(onClick = { runBuild("Build for Web") }, enabled = !running) { Text("Web") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        try { onStatus("APK exported to ${BuildManager.exportAndroidArtifact(projectDirectory, configuration, "APK")}") }
                        catch (e: Exception) { onStatus("APK export failed: ${e.message}") }
                    }, enabled = !running) { Text("Export APK") }
                    OutlinedButton(onClick = {
                        try { onStatus("AAB exported to ${BuildManager.exportAndroidArtifact(projectDirectory, configuration, "AAB")}") }
                        catch (e: Exception) { onStatus("AAB export failed: ${e.message}") }
                    }, enabled = !running) { Text("Export AAB") }
                }
                Text("Build Report", style = MaterialTheme.typography.titleSmall)
                Text(log, style = MaterialTheme.typography.bodySmall)
                resultFile?.let { Text("Report saved: ${it.absolutePath}", style = MaterialTheme.typography.bodySmall) }
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "Web builds are explicitly blocked until a real Kotlin/JS or WebAssembly runtime and browser renderer are added. Linux packages must be built on Linux. APK debug and AAB release are produced by the Android Gradle module.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !running) { Text("Close") }
        }
    )
}
