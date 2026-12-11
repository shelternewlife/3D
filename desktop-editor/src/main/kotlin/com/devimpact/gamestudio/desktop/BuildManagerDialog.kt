package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import javax.swing.SwingUtilities
import javax.swing.JFileChooser
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlin.concurrent.thread

@Composable
internal fun BuildManagerDialog(
    projectDirectory: File?,
    initialAction: String? = null,
    onInitialActionConsumed: () -> Unit = {},
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit
) {
    var configuration by remember(projectDirectory) { mutableStateOf(BuildManager.loadConfiguration(projectDirectory)) }
    var running by remember { mutableStateOf(false) }
    var confirmClean by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("Choose a build target, save its settings, then run the corresponding platform export.") }
    var resultFile by remember { mutableStateOf<File?>(null) }
    var compileSdkText by remember(projectDirectory) { mutableStateOf(configuration.compileSdk.toString()) }
    var minSdkText by remember(projectDirectory) { mutableStateOf(configuration.minSdk.toString()) }
    var targetSdkText by remember(projectDirectory) { mutableStateOf(configuration.targetSdk.toString()) }
    var inputSensitivityText by remember(projectDirectory) { mutableStateOf(configuration.inputSensitivity.toString()) }
    var inputDeadZoneText by remember(projectDirectory) { mutableStateOf(configuration.inputDeadZone.toString()) }
    var signingProfile by remember(projectDirectory) { mutableStateOf(BuildManager.loadSigningProfile(projectDirectory)) }
    var signingStorePassword by remember(projectDirectory) { mutableStateOf("") }
    var signingKeyPassword by remember(projectDirectory) { mutableStateOf("") }
    var creatingKeystore by remember { mutableStateOf(false) }
    var signingStatus by remember { mutableStateOf("Passwords remain in memory only; they are not saved in project settings.") }
    var windowsSigningProfile by remember(projectDirectory) { mutableStateOf(WindowsReleaseSigning.loadProfile(projectDirectory)) }
    var windowsSigningPassword by remember(projectDirectory) { mutableStateOf("") }
    var creatingWindowsCertificate by remember { mutableStateOf(false) }
    var windowsSigningStatus by remember { mutableStateOf("PFX/P12 passwords remain in memory only; they are never saved.") }
    val iosSaved = remember(projectDirectory) { IosXcodeProjectGenerator.loadSettings(projectDirectory) }
    val defaultIosBundleIdentifier = remember(projectDirectory) {
        val slug = (projectDirectory?.name ?: "game").lowercase().replace(Regex("[^a-z0-9]+"), "").ifBlank { "game" }
        "com.devimpact.game." + if (slug.first().isLetter()) slug else "game" + slug
    }
    var iosBundleIdentifier by remember(projectDirectory) { mutableStateOf(iosSaved.getProperty("bundleIdentifier", defaultIosBundleIdentifier)) }
    var iosDisplayName by remember(projectDirectory) { mutableStateOf(iosSaved.getProperty("displayName", projectDirectory?.name ?: "MyGame")) }
    var iosOrientation by remember(projectDirectory) { mutableStateOf(iosSaved.getProperty("orientation", "all")) }
    var iosIconPath by remember(projectDirectory) { mutableStateOf(iosSaved.getProperty("iconSource", "")) }
    var iosExportStatus by remember(projectDirectory) { mutableStateOf("Creates a separate native Xcode project for this game. Xcode builds require macOS.") }
    var appleSigning by remember(projectDirectory) { mutableStateOf(AppleSigningManager.load(projectDirectory)) }
    var appleSigningPassword by remember { mutableStateOf("") }
    var appleSigningBusy by remember { mutableStateOf(false) }
    var appleSigningStatus by remember(projectDirectory) { mutableStateOf("Select your Apple Development/Distribution .p12 and matching provisioning profile. Passwords are memory-only.") }
    var iosBuildStatus by remember(projectDirectory) { mutableStateOf("Simulator/device/archive/IPA actions run xcodebuild on macOS and verify signed outputs.") }
    var iosBuildBusy by remember { mutableStateOf(false) }
    var iosBuildOutput by remember { mutableStateOf<File?>(null) }
    var iosBuildLog by remember { mutableStateOf("") }
    val targets = BuildTarget.values()
    val canBuild = !running && projectDirectory != null
    fun targetEnabled(target: BuildTarget): Boolean = when (target) {
        BuildTarget.ANDROID -> configuration.androidEnabled
        BuildTarget.WINDOWS -> configuration.windowsEnabled
        BuildTarget.LINUX -> configuration.linuxEnabled
        BuildTarget.WEB -> configuration.webEnabled
    }

    fun saveConfiguration(targetOverride: BuildTarget? = null): Boolean {
        val effectiveTarget = targetOverride ?: configuration.target
        val compile = if (effectiveTarget == BuildTarget.ANDROID) compileSdkText.toIntOrNull() else configuration.compileSdk
        val min = if (effectiveTarget == BuildTarget.ANDROID) minSdkText.toIntOrNull() else configuration.minSdk
        val target = if (effectiveTarget == BuildTarget.ANDROID) targetSdkText.toIntOrNull() else configuration.targetSdk
        val sensitivity = inputSensitivityText.toDoubleOrNull()
        val deadZone = inputDeadZoneText.toDoubleOrNull()
        if (compile == null || min == null || target == null) {
            onStatus("Compile SDK, Minimum SDK and Target SDK must be valid integers.")
            return false
        }
        if (sensitivity == null || deadZone == null || !sensitivity.isFinite() || !deadZone.isFinite()) {
            onStatus("Input sensitivity and gamepad dead zone must be valid numbers.")
            return false
        }
        val updatedConfiguration = configuration.copy(
            compileSdk = compile,
            minSdk = min,
            targetSdk = target,
            inputSensitivity = sensitivity,
            inputDeadZone = deadZone,
            target = effectiveTarget
        )
        configuration = updatedConfiguration
        return try {
            BuildManager.saveConfiguration(projectDirectory, updatedConfiguration)
            onStatus("Build settings saved to .devimpact/settings.properties and .devimpact-build.properties.")
            true
        } catch (e: Exception) {
            onStatus("Could not save Build Settings: ${e.message}")
            false
        }
    }

    fun runBuild(action: String) {
        if (running || projectDirectory == null) return
        val requestedTarget = when (action) {
            "Build for Windows" -> BuildTarget.WINDOWS
            "Build for Android", "Export APK", "Export AAB" -> BuildTarget.ANDROID
            "Build for Linux" -> BuildTarget.LINUX
            "Build for Web" -> BuildTarget.WEB
            else -> null
        }
        if (action == "Build for Web") configuration = configuration.copy(webEnabled = true)
        val effectiveTarget = requestedTarget ?: configuration.target
        val windowsReleaseBuild = effectiveTarget == BuildTarget.WINDOWS && action !in setOf("Clean Build", "Build Report")
        if (windowsReleaseBuild) {
            if (windowsSigningPassword.isBlank()) { onStatus("Enter the Windows PFX/P12 password before building Windows Release packages."); return }
            try { WindowsReleaseSigning.saveProfile(projectDirectory, windowsSigningProfile) }
            catch (e: Exception) { onStatus("Windows Signing settings are invalid: ${e.message}"); return }
        }
        val releaseBuild = effectiveTarget == BuildTarget.ANDROID &&
            (action == "Export APK" || action == "Export AAB" || configuration.variant == "release")
        if (releaseBuild) {
            if (signingStorePassword.isBlank() || signingKeyPassword.isBlank()) {
                onStatus("Enter both keystore and private-key passwords before a Release build.")
                return
            }
            try { BuildManager.saveSigningProfile(projectDirectory, signingProfile) }
            catch (e: Exception) { onStatus("Android Signing settings are invalid: ${e.message}"); return }
        }
        if (action !in setOf("Clean Build", "Build Report") && !saveConfiguration(requestedTarget)) return
        val selectedConfiguration = configuration.copy(target = requestedTarget ?: configuration.target)
        val signingCredentials = if (releaseBuild) AndroidSigningCredentials(signingProfile, signingStorePassword, signingKeyPassword) else null
        val windowsSigningCredentials = if (windowsReleaseBuild) WindowsSigningCredentials(windowsSigningProfile, windowsSigningPassword) else null
        running = true
        log = "Starting $action…\n"
        thread(name = "devimpact-build-$action", isDaemon = true) {
            val result = BuildManager.execute(projectDirectory, selectedConfiguration, action, { line ->
                SwingUtilities.invokeLater { log += line + "\n" }
            }, signingCredentials, windowsSigningCredentials)
            SwingUtilities.invokeLater {
                log += "\n${if (result.success) "SUCCESS" else "FAILED"}: ${result.message}\n"
                resultFile = result.reportFile
                running = false
                val reportLocation = result.reportFile?.let { " Report: ${it.absolutePath}" } ?: ""
                onStatus(if (action == "Build Report") {
                    if (result.success) "Latest build report loaded.$reportLocation" else result.message
                } else result.message + reportLocation)
            }
        }
    }

    fun generateIosProject() {
        val selectedProject = projectDirectory ?: return
        if (running) return
        running = true
        iosExportStatus = "Generating Xcode project and iPhone/iPad icon catalog…"
        val bundle = iosBundleIdentifier.trim()
        val display = iosDisplayName.trim()
        val orientation = iosOrientation
        val icon = iosIconPath.trim().takeIf { it.isNotEmpty() }?.let(::File)
        val version = configuration.version
        thread(name = "devimpact-ios-xcode-generator", isDaemon = true) {
            val result = runCatching {
                IosXcodeProjectGenerator.generate(selectedProject, File(selectedProject, "build/ios"), bundle, display, version, orientation, icon)
            }
            SwingUtilities.invokeLater {
                running = false
                iosExportStatus = result.fold(
                    { generated ->
                        "Xcode project: ${generated.projectFile.absolutePath}\nApp icon: ${generated.iconFile.absolutePath}\nCopied files: ${generated.copiedFiles}. " +
                            if (generated.hasSceneManifest) "Native scene manifest included." else "No native scene manifest found; app starts with a default SceneKit scene."
                    },
                    { "Xcode generation failed: ${it.message}" }
                )
            }
        }
    }

    fun runIosBuild(kind: IosBuildKind) {
        val selectedProject = projectDirectory ?: return
        if (running || iosBuildBusy) return
        val signing = if (kind == IosBuildKind.SIMULATOR) null else appleSigning?.copy(bundleId = iosBundleIdentifier.trim())
        if (kind != IosBuildKind.SIMULATOR) {
            val profile = signing ?: run { iosBuildStatus = "Load an Apple signing profile before a device build."; return }
            if (profile.p12Path.isBlank() || profile.provisioningPath.isBlank() || profile.teamId.isBlank() || appleSigningPassword.isBlank()) {
                iosBuildStatus = "Device, Archive and IPA require a certificate, password, provisioning profile and Team ID."
                return
            }
        }
        if (kind == IosBuildKind.ARCHIVE || kind == IosBuildKind.IPA) {
            if (configuration.versionCode < 1) {
                iosBuildStatus = "iOS build number must be at least 1."
                return
            }
            runCatching { ProjectReleaseManager.saveVersionCode(selectedProject, configuration.versionCode) }
                .onFailure { iosBuildStatus = "Could not save iOS build number: ${it.message}"; return }
            val lastReleased = ProjectReleaseManager.lastReleasedVersionCode(selectedProject, "IOS")
            if (configuration.versionCode <= lastReleased) {
                iosBuildStatus = "iOS CURRENT_PROJECT_VERSION ${configuration.versionCode} must be greater than the last successful iOS release number $lastReleased."
                return
            }
        }
        runCatching { ProjectVersionControl(selectedProject).createSnapshot("Before iOS ${kind.name} ${configuration.version} build") }
            .onFailure { iosBuildLog += "Warning: could not create pre-build snapshot: ${it.message}\n" }
        iosBuildBusy = true
        running = true
        iosBuildOutput = null
        iosBuildLog = ""
        iosBuildStatus = "Starting " + kind.name + " build. Xcode commands run locally on this Mac."
        val password = appleSigningPassword.takeIf { kind != IosBuildKind.SIMULATOR }
        thread(name = "devimpact-ios-" + kind.name.lowercase(), isDaemon = true) {
            val result = runCatching {
                IosXcodeBuildManager.execute(selectedProject, kind, signing, password) { line ->
                    SwingUtilities.invokeLater { iosBuildLog += line + "\n" }
                }
            }
            SwingUtilities.invokeLater {
                iosBuildBusy = false
                running = false
                if (kind != IosBuildKind.SIMULATOR) appleSigningPassword = ""
                result.fold(
                    { built ->
                        iosBuildOutput = built.output
                        iosBuildStatus = built.message
                        if (kind == IosBuildKind.ARCHIVE || kind == IosBuildKind.IPA) {
                            runCatching {
                                ProjectVersionControl(selectedProject).createSnapshot("After successful iOS ${kind.name} ${configuration.version} build")
                                ProjectReleaseManager.recordSuccessfulRelease(selectedProject, "IOS_RELEASE", configuration.version, configuration.versionCode, listOf(built.output), true)
                            }.onFailure { iosBuildStatus += "\\nRelease history warning: ${it.message}" }
                        }
                    },
                    { error -> iosBuildStatus = "FAILED: " + (error.message ?: error.javaClass.simpleName) }
                )
            }
        }
    }

    fun verifyAppleSigning() {
        if (appleSigningBusy || projectDirectory == null) return
        if (appleSigningPassword.isBlank()) { appleSigningStatus = "Enter the .p12 password before verification."; return }
        appleSigningBusy = true
        appleSigningStatus = "Verifying PKCS#12 private key, certificate validity, Apple CMS profile signature, Team ID, App ID and certificate/profile match…"
        val selected = appleSigning
        val password = appleSigningPassword
        thread(name = "devimpact-verify-apple-signing", isDaemon = true) {
            val result = runCatching { AppleSigningManager.verify(selected, password) }
            SwingUtilities.invokeLater {
                appleSigningBusy = false
                appleSigningStatus = result.fold(
                    { report -> "VERIFIED: ${report.profileName} (${report.profileUuid})\nCertificate: ${report.certificateSubject}\nCertificate expires: ${report.certificateExpiry}\nSHA-1: ${report.certificateFingerprint}\nTeam: ${report.teamId}\nApp ID: ${report.applicationIdentifier}\nProfile expires: ${report.profileExpiry}\nType: ${report.distribution}\nRegistered devices: ${report.deviceCount}\nCMS signature and embedded certificate match: valid." },
                    { "APPLE SIGNING VERIFICATION FAILED: ${it.message}" }
                )
            }
        }
    }

    fun saveAppleSigning() {
        val selected = appleSigning.copy(bundleId = iosBundleIdentifier.trim())
        val result = runCatching { AppleSigningManager.save(projectDirectory, selected) }
        appleSigningStatus = result.fold({ "Apple signing file paths, Team ID and Bundle ID saved in .devimpact/settings.properties. No passwords or private keys were saved." }, { "Could not save Apple signing settings: ${it.message}" })
        if (result.isSuccess) appleSigning = selected
    }

    fun createWindowsCertificate() {
        if (creatingWindowsCertificate || running || projectDirectory == null) return
        if (windowsSigningPassword.length < 8) { windowsSigningStatus = "PFX password must contain at least 8 characters."; return }
        try { WindowsReleaseSigning.saveProfile(projectDirectory, windowsSigningProfile) }
        catch (e: Exception) { windowsSigningStatus = "Windows profile invalid: ${e.message}"; return }
        creatingWindowsCertificate = true
        windowsSigningStatus = "Creating Windows Code Signing certificate…"
        val profile = windowsSigningProfile; val password = windowsSigningPassword
        thread(name = "devimpact-create-windows-certificate", isDaemon = true) {
            val result = runCatching { WindowsReleaseSigning.createSelfSigned(profile, password) }
            SwingUtilities.invokeLater {
                creatingWindowsCertificate = false
                windowsSigningStatus = result.fold({ "Self-signed PFX created and verified: $it. It is not publicly trusted by default." }, { "Certificate creation failed: ${it.message}" })
            }
        }
    }

    fun verifyWindowsCertificate() {
        if (windowsSigningPassword.isBlank()) { windowsSigningStatus = "Enter the certificate password first."; return }
        val result = runCatching { WindowsReleaseSigning.verifyPfx(WindowsSigningCredentials(windowsSigningProfile, windowsSigningPassword)) }
        windowsSigningStatus = result.fold({ "Verified Code Signing certificate: ${it.subjectX500Principal.name}; expires ${it.notAfter}." }, { "Certificate verification failed: ${it.message}" })
    }

    fun createKeystore() {
        if (creatingKeystore || running || projectDirectory == null) return
        if (signingStorePassword.length < 6 || signingKeyPassword.length < 6) {
            signingStatus = "Both passwords must contain at least 6 characters."
            return
        }
        try { BuildManager.saveSigningProfile(projectDirectory, signingProfile) }
        catch (e: Exception) { signingStatus = "Signing profile is invalid: ${e.message}"; return }
        creatingKeystore = true
        signingStatus = "Creating JKS keystore…"
        val profile = signingProfile
        val storePassword = signingStorePassword
        val keyPassword = signingKeyPassword
        thread(name = "devimpact-create-keystore", isDaemon = true) {
            val result = runCatching { BuildManager.createAndroidKeystore(profile, storePassword, keyPassword) }
            SwingUtilities.invokeLater {
                creatingKeystore = false
                signingStatus = result.fold(
                    { "JKS keystore created and verified: $it" },
                    { "Keystore creation failed: ${it.message}" }
                )
            }
        }
    }

    LaunchedEffect(initialAction, projectDirectory) {
        val action = initialAction
        if (action != null && projectDirectory != null) {
            onInitialActionConsumed()
            if (action == "Clean Build") confirmClean = true else runBuild(action)
        }
    }

    if (confirmClean) {
        AlertDialog(
            onDismissRequest = { if (!running) confirmClean = false },
            title = { Text("Confirm Clean Build") },
            text = {
                Text("This removes Gradle module build directories and recognized generated exports (Web output, APK, AAB, EXE, MSI, DEB and RPM) from this project's configured output folder. Scenes, assets, source files, project settings and build reports are preserved. Continue?")
            },
            confirmButton = {
                Button(onClick = { confirmClean = false; runBuild("Clean Build") }, enabled = canBuild) { Text("Clean generated files") }
            },
            dismissButton = { TextButton(onClick = { confirmClean = false }) { Text("Cancel") } }
        )
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Build Settings & Build Manager") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 650.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("iOS / iPadOS — independent Xcode project", style = MaterialTheme.typography.titleSmall)
                Text("Creates a separate native Xcode application, copies this game's assets/scenes and native SceneKit runtime, and generates iPhone/iPad app icon sizes. Generation works on Windows/Linux/macOS; compiling and signing require macOS and Xcode.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = iosDisplayName, onValueChange = { iosDisplayName = it }, label = { Text("iOS app display name") }, supportingText = { Text("1–30 characters; used as the Xcode project and app name.") }, singleLine = true, enabled = !running, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = iosBundleIdentifier, onValueChange = { iosBundleIdentifier = it }, label = { Text("iOS bundle identifier") }, supportingText = { Text("Unique reverse-DNS identifier, e.g. com.company.mygame.") }, singleLine = true, enabled = !running, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Orientation:")
                    listOf("portrait", "landscape", "all").forEach { value ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            RadioButton(selected = iosOrientation == value, onClick = { iosOrientation = value }, enabled = !running)
                            Text(value.replaceFirstChar { it.uppercase() })
                        }
                    }
                }
                OutlinedTextField(value = iosIconPath, onValueChange = { iosIconPath = it }, label = { Text("Optional source app icon (PNG/JPEG)") }, supportingText = { Text("Leave blank to create a branded initials icon from the game name. All iPhone/iPad resolutions are generated.") }, singleLine = true, enabled = !running, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val chooser = JFileChooser(projectDirectory)
                        chooser.dialogTitle = "Choose source app icon"
                        chooser.fileFilter = javax.swing.filechooser.FileNameExtensionFilter("PNG or JPEG image", "png", "jpg", "jpeg")
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) iosIconPath = chooser.selectedFile.absolutePath
                    }, enabled = !running && projectDirectory != null) { Text("Choose icon…") }
                    Button(onClick = { generateIosProject() }, enabled = !running && projectDirectory != null) { Text("Generate Xcode Project") }
                }
                Text(iosExportStatus, style = MaterialTheme.typography.bodySmall)
                Divider()
                Text("Apple signing assets — certificates & provisioning", style = MaterialTheme.typography.titleSmall)
                Text("The verifier checks the PKCS#12 private key and certificate dates/EKU, verifies the provisioning profile CMS signature with OpenSSL, checks profile expiry, Team ID, bundle App ID and that the exact certificate is embedded in the profile. This does not create Apple credentials or contact Apple Developer services.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = appleSigning.p12Path, onValueChange = { appleSigning = appleSigning.copy(p12Path = it) }, label = { Text("Apple signing certificate (.p12/.pfx)") }, singleLine = true, enabled = !appleSigningBusy, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = {
                    val chooser = JFileChooser(projectDirectory)
                    chooser.dialogTitle = "Select Apple PKCS#12 signing certificate"
                    chooser.fileFilter = javax.swing.filechooser.FileNameExtensionFilter("PKCS#12 certificate", "p12", "pfx")
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) appleSigning = appleSigning.copy(p12Path = chooser.selectedFile.absolutePath)
                }, enabled = !appleSigningBusy && projectDirectory != null) { Text("Choose certificate…") }
                OutlinedTextField(value = appleSigningPassword, onValueChange = { appleSigningPassword = it }, label = { Text("Certificate password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !appleSigningBusy, supportingText = { Text("Used only for in-memory verification; never written to disk.") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = appleSigning.provisioningPath, onValueChange = { appleSigning = appleSigning.copy(provisioningPath = it) }, label = { Text("Provisioning profile (.mobileprovision)") }, singleLine = true, enabled = !appleSigningBusy, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = {
                    val chooser = JFileChooser(projectDirectory)
                    chooser.dialogTitle = "Select Apple provisioning profile"
                    chooser.fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Apple provisioning profile", "mobileprovision")
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) appleSigning = appleSigning.copy(provisioningPath = chooser.selectedFile.absolutePath)
                }, enabled = !appleSigningBusy && projectDirectory != null) { Text("Choose provisioning profile…") }
                OutlinedTextField(value = appleSigning.teamId, onValueChange = { appleSigning = appleSigning.copy(teamId = it.trim().uppercase()) }, label = { Text("Apple Developer Team ID (10 characters)") }, singleLine = true, enabled = !appleSigningBusy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = iosBundleIdentifier, onValueChange = { iosBundleIdentifier = it; appleSigning = appleSigning.copy(bundleId = it.trim()) }, label = { Text("Bundle ID to verify against") }, singleLine = true, enabled = !appleSigningBusy, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { verifyAppleSigning() }, enabled = !appleSigningBusy && projectDirectory != null) { Text(if (appleSigningBusy) "Verifying…" else "Verify Apple signing") }
                    OutlinedButton(onClick = { saveAppleSigning() }, enabled = !appleSigningBusy && projectDirectory != null) { Text("Save signing settings") }
                }
                Text(appleSigningStatus, style = MaterialTheme.typography.bodySmall)
                Divider()
                Text("iOS build, signing, Archive & IPA", style = MaterialTheme.typography.titleSmall)
                Text("Simulator builds do not need signing. Device, Archive and IPA builds verify and install the selected provisioning profile, import the P12 identity into the current macOS login keychain, run xcodebuild with manual signing, then verify the resulting codesign identity and embedded profile. Requires macOS + Xcode.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { runIosBuild(IosBuildKind.SIMULATOR) }, enabled = !running && !iosBuildBusy && projectDirectory != null) { Text("Build Simulator") }
                    Button(onClick = { runIosBuild(IosBuildKind.DEVICE) }, enabled = !running && !iosBuildBusy && projectDirectory != null) { Text("Build Device") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { runIosBuild(IosBuildKind.ARCHIVE) }, enabled = !running && !iosBuildBusy && projectDirectory != null) { Text("Create Archive") }
                    Button(onClick = { runIosBuild(IosBuildKind.IPA) }, enabled = !running && !iosBuildBusy && projectDirectory != null) { Text("Export IPA") }
                }
                Text(iosBuildStatus, style = MaterialTheme.typography.bodySmall)
                iosBuildOutput?.let { output ->
                    Text("Output: " + output.absolutePath, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { runCatching { java.awt.Desktop.getDesktop().open(output.parentFile) } }) { Text("Open output folder") }
                }
                if (iosBuildLog.isNotBlank()) {
                    Text("Xcode build log", style = MaterialTheme.typography.labelMedium)
                    Text(iosBuildLog.takeLast(12000), style = MaterialTheme.typography.bodySmall)
                }
                Text("Output: build/ios/<GameName>/<GameName>.xcodeproj. Each game gets its own bundle ID, Info.plist, shared Xcode scheme, runtime, copied assets and AppIcon.appiconset. Build Manager can run Simulator, signed Device, Archive and IPA export actions on macOS.", style = MaterialTheme.typography.bodySmall)
                Divider()
                Text("Project build target", style = MaterialTheme.typography.titleSmall)
                targets.forEach { target ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(
                            selected = configuration.target == target,
                            onClick = { configuration = configuration.copy(target = target) },
                            enabled = !running && targetEnabled(target)
                        )
                        Column(Modifier.padding(top = 5.dp)) {
                            Text(target.name)
                            Text(
                                when (target) {
                                    BuildTarget.WINDOWS -> "Build Windows EXE / MSI desktop packages"
                                    BuildTarget.ANDROID -> "Build Android APK / AAB using the configured variant"
                                    BuildTarget.LINUX -> "Build Linux DEB / RPM packages (requires Linux host)"
                                    BuildTarget.WEB -> "Export a browser-ready WebGL scene viewer, scene files, assets and ZIP package"
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                Text(
                    "Platform availability is controlled in Project Settings → Platform Settings. Disabled targets cannot be selected or built.",
                    style = MaterialTheme.typography.bodySmall
                )
                Divider()
                Text("Android build configuration", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = configuration.applicationId,
                    onValueChange = { configuration = configuration.copy(applicationId = it) },
                    label = { Text("Application ID") },
                    supportingText = { Text("Used as the Android applicationId in the Gradle module") },
                    singleLine = true, enabled = !running, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = compileSdkText,
                        onValueChange = { compileSdkText = it },
                        label = { Text("Compile SDK") }, singleLine = true, enabled = !running, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = minSdkText,
                        onValueChange = { minSdkText = it },
                        label = { Text("Minimum SDK") }, singleLine = true, enabled = !running, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = targetSdkText,
                        onValueChange = { targetSdkText = it },
                        label = { Text("Target SDK") }, singleLine = true, enabled = !running, modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = configuration.variant,
                        onValueChange = { configuration = configuration.copy(variant = it.trim().lowercase()) },
                        label = { Text("Build variant") },
                        supportingText = { Text("debug or release") },
                        singleLine = true, enabled = !running, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = configuration.orientation,
                        onValueChange = { configuration = configuration.copy(orientation = it.trim().lowercase()) },
                        label = { Text("Orientation") },
                        supportingText = { Text("portrait or landscape") },
                        singleLine = true, enabled = !running, modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = configuration.inputScheme,
                        onValueChange = { configuration = configuration.copy(inputScheme = it.trim().lowercase()) },
                        label = { Text("Input scheme") },
                        supportingText = { Text("touch, keyboard or gamepad") },
                        singleLine = true, enabled = !running, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = inputSensitivityText,
                        onValueChange = { inputSensitivityText = it },
                        label = { Text("Input sensitivity") },
                        supportingText = { Text("0.01–10.0") },
                        singleLine = true, enabled = !running, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = inputDeadZoneText,
                        onValueChange = { inputDeadZoneText = it },
                        label = { Text("Gamepad dead zone") },
                        supportingText = { Text("0.0–0.9") },
                        singleLine = true, enabled = !running, modifier = Modifier.weight(1f)
                    )
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(
                        checked = configuration.inputInvertY,
                        onCheckedChange = { configuration = configuration.copy(inputInvertY = it) },
                        enabled = !running
                    )
                    Text("Invert vertical input axis")
                }
                Divider()
                Text("Android Release Signing (.jks)", style = MaterialTheme.typography.titleSmall)
                Text("Create a Java KeyStore like Android Studio. The private key signs the actual Release APK/AAB. Keep a secure backup: losing this key can prevent updates to apps signed with it.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = signingProfile.storeFile, onValueChange = { signingProfile = signingProfile.copy(storeFile = it) }, label = { Text("Keystore file (.jks)") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val activeProject = projectDirectory ?: return@OutlinedButton
                        val chooser = JFileChooser(activeProject)
                        chooser.dialogTitle = "Choose Android signing keystore (.jks)"
                        chooser.dialogType = JFileChooser.SAVE_DIALOG
                        chooser.selectedFile = File(activeProject, ".devimpact/keys/${activeProject.name}-release.jks")
                        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val selected = chooser.selectedFile
                            signingProfile = signingProfile.copy(storeFile = if (selected.name.endsWith(".jks", true)) selected.absolutePath else selected.absolutePath + ".jks")
                        }
                    }, enabled = !running && !creatingKeystore) { Text("Choose file") }
                    OutlinedTextField(value = signingProfile.keyAlias, onValueChange = { signingProfile = signingProfile.copy(keyAlias = it) }, label = { Text("Key alias") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = signingStorePassword, onValueChange = { signingStorePassword = it }, label = { Text("Keystore password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = signingKeyPassword, onValueChange = { signingKeyPassword = it }, label = { Text("Private key password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = signingProfile.developerName, onValueChange = { signingProfile = signingProfile.copy(developerName = it) }, label = { Text("Developer / certificate owner name (CN)") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = signingProfile.organizationalUnit, onValueChange = { signingProfile = signingProfile.copy(organizationalUnit = it) }, label = { Text("Department / OU") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = signingProfile.organization, onValueChange = { signingProfile = signingProfile.copy(organization = it) }, label = { Text("Organization / O") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = signingProfile.city, onValueChange = { signingProfile = signingProfile.copy(city = it) }, label = { Text("City / Locality") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = signingProfile.state, onValueChange = { signingProfile = signingProfile.copy(state = it) }, label = { Text("State / Province") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = signingProfile.countryCode, onValueChange = { signingProfile = signingProfile.copy(countryCode = it.uppercase().take(2)) }, label = { Text("Country (2-letter code)") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = signingProfile.validityYears.toString(), onValueChange = { signingProfile = signingProfile.copy(validityYears = it.toIntOrNull() ?: 0) }, label = { Text("Certificate validity (years)") }, supportingText = { Text("25–100 years. This is certificate validity, not an expiry date for the game.") }, singleLine = true, enabled = !running && !creatingKeystore, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { createKeystore() }, enabled = !running && !creatingKeystore && projectDirectory != null) { Text(if (creatingKeystore) "Creating…" else "Create .jks keystore") }
                    OutlinedButton(onClick = {
                        try {
                            BuildManager.saveSigningProfile(projectDirectory, signingProfile)
                            signingStatus = "Signing profile saved. Passwords were not saved."
                        } catch (e: Exception) { signingStatus = "Could not save signing profile: ${e.message}" }
                    }, enabled = !running && !creatingKeystore && projectDirectory != null) { Text("Save signing profile") }
                }
                Text(signingStatus, style = MaterialTheme.typography.bodySmall)
                Divider()
                Divider()
                Text("Windows Release Signing (.pfx / .p12)", style = MaterialTheme.typography.titleSmall)
                Text("Import an existing Authenticode Code Signing certificate or create a self-signed certificate. EXE/MSI packages are signed after packaging and verified with signtool verify. Self-signed certificates are not trusted on other PCs by default; public distribution normally needs a CA-issued certificate.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = windowsSigningProfile.pfxFile, onValueChange = { windowsSigningProfile = windowsSigningProfile.copy(pfxFile = it) }, label = { Text("Certificate file (.pfx / .p12)") }, singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val chooser = JFileChooser(projectDirectory)
                        chooser.dialogTitle = "Import Windows Code Signing certificate"
                        chooser.fileFilter = javax.swing.filechooser.FileNameExtensionFilter("PKCS#12 certificates (*.pfx, *.p12)", "pfx", "p12")
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) windowsSigningProfile = windowsSigningProfile.copy(pfxFile = chooser.selectedFile.absolutePath)
                    }, enabled = !running && !creatingWindowsCertificate) { Text("Import PFX / P12") }
                    OutlinedButton(onClick = {
                        val activeProject = projectDirectory ?: return@OutlinedButton
                        val chooser = JFileChooser(activeProject)
                        chooser.dialogTitle = "Choose destination for new Windows certificate"
                        chooser.dialogType = JFileChooser.SAVE_DIALOG
                        chooser.selectedFile = File(activeProject, ".devimpact/keys/${activeProject.name}-windows-code-signing.pfx")
                        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val selected = chooser.selectedFile
                            val path = if (selected.name.endsWith(".pfx", true) || selected.name.endsWith(".p12", true)) selected.absolutePath else selected.absolutePath + ".pfx"
                            windowsSigningProfile = windowsSigningProfile.copy(pfxFile = path)
                        }
                    }, enabled = !running && !creatingWindowsCertificate) { Text("Choose new PFX path") }
                    OutlinedButton(onClick = { verifyWindowsCertificate() }, enabled = !running && !creatingWindowsCertificate && windowsSigningProfile.pfxFile.isNotBlank()) { Text("Verify certificate") }
                }
                OutlinedTextField(value = windowsSigningPassword, onValueChange = { windowsSigningPassword = it }, label = { Text("PFX / P12 password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = windowsSigningProfile.publisherName, onValueChange = { windowsSigningProfile = windowsSigningProfile.copy(publisherName = it) }, label = { Text("Publisher / Subject CN") }, singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = windowsSigningProfile.organizationalUnit, onValueChange = { windowsSigningProfile = windowsSigningProfile.copy(organizationalUnit = it) }, label = { Text("Department / OU") }, singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = windowsSigningProfile.organization, onValueChange = { windowsSigningProfile = windowsSigningProfile.copy(organization = it) }, label = { Text("Organization / O") }, singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = windowsSigningProfile.city, onValueChange = { windowsSigningProfile = windowsSigningProfile.copy(city = it) }, label = { Text("City") }, singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = windowsSigningProfile.state, onValueChange = { windowsSigningProfile = windowsSigningProfile.copy(state = it) }, label = { Text("State / Province") }, singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = windowsSigningProfile.countryCode, onValueChange = { windowsSigningProfile = windowsSigningProfile.copy(countryCode = it.uppercase().take(2)) }, label = { Text("Country code") }, singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = windowsSigningProfile.validityYears.toString(), onValueChange = { windowsSigningProfile = windowsSigningProfile.copy(validityYears = it.toIntOrNull() ?: 0) }, label = { Text("Certificate validity (1–10 years)") }, singleLine = true, enabled = !running && !creatingWindowsCertificate, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { createWindowsCertificate() }, enabled = !running && !creatingWindowsCertificate && projectDirectory != null) { Text(if (creatingWindowsCertificate) "Creating…" else "Create self-signed PFX") }
                    OutlinedButton(onClick = {
                        try { WindowsReleaseSigning.saveProfile(projectDirectory, windowsSigningProfile); windowsSigningStatus = "Windows profile saved. Password was not saved." }
                        catch (e: Exception) { windowsSigningStatus = "Could not save Windows profile: ${e.message}" }
                    }, enabled = !running && !creatingWindowsCertificate && projectDirectory != null) { Text("Save Windows profile") }
                }
                Text(windowsSigningStatus, style = MaterialTheme.typography.bodySmall)
                Text("Enabled build platforms", style = MaterialTheme.typography.titleSmall)
                listOf(
                    BuildTarget.ANDROID to configuration.androidEnabled,
                    BuildTarget.WINDOWS to configuration.windowsEnabled,
                    BuildTarget.LINUX to configuration.linuxEnabled,
                    BuildTarget.WEB to configuration.webEnabled
                ).forEach { (platform, enabled) ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(
                            checked = enabled,
                            onCheckedChange = { checked ->
                                configuration = when (platform) {
                                    BuildTarget.ANDROID -> configuration.copy(androidEnabled = checked)
                                    BuildTarget.WINDOWS -> configuration.copy(windowsEnabled = checked)
                                    BuildTarget.LINUX -> configuration.copy(linuxEnabled = checked)
                                    BuildTarget.WEB -> configuration.copy(webEnabled = checked)
                                }
                            },
                            enabled = !running
                        )
                        Text(platform.name)
                    }
                }
                Text(
                    "These values are saved in the project settings and consumed by the matching build/export pipeline.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = configuration.version,
                    onValueChange = { configuration = configuration.copy(version = it) },
                    label = { Text("Project / build version") },
                    supportingText = { Text("Applied to Android versionName and desktop package version") },
                    singleLine = true, enabled = !running, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = configuration.versionCode.toString(),
                    onValueChange = { configuration = configuration.copy(versionCode = it.toIntOrNull() ?: -1) },
                    label = { Text("Release build number (Android versionCode / iOS CURRENT_PROJECT_VERSION)") },
                    supportingText = { Text("Must be >= 1 and strictly increase for each store update. Current saved value: ${configuration.versionCode}") },
                    singleLine = true, enabled = !running, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = configuration.outputDirectory,
                    onValueChange = { configuration = configuration.copy(outputDirectory = it) },
                    label = { Text("Output directory (inside this game project)") },
                    singleLine = true, enabled = !running, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { saveConfiguration() }, enabled = !running && projectDirectory != null) { Text("Save Build Settings") }
                    OutlinedButton(onClick = {
                        val root = BuildManager.locateSourceRoot()
                        onStatus(root?.let { "Build source located: ${it.absolutePath}" } ?: "Build source not found. Set DEVIMPACT_3D_SOURCE.")
                    }, enabled = !running) { Text("Locate Source") }
                }
                Divider()
                Text("Build operations", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { runBuild("Build Game") }, enabled = canBuild && targetEnabled(configuration.target)) { Text("Build Game") }
                    OutlinedButton(onClick = { runBuild("Rebuild Project") }, enabled = canBuild && targetEnabled(configuration.target)) { Text("Rebuild") }
                    OutlinedButton(onClick = { confirmClean = true }, enabled = canBuild) { Text("Clean Build") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { runBuild("Build for Windows") }, enabled = canBuild && targetEnabled(BuildTarget.WINDOWS)) { Text("Windows") }
                    OutlinedButton(onClick = { runBuild("Build for Android") }, enabled = canBuild && targetEnabled(BuildTarget.ANDROID)) { Text("Android") }
                    OutlinedButton(onClick = { runBuild("Build for Linux") }, enabled = canBuild && targetEnabled(BuildTarget.LINUX)) { Text("Linux") }
                    OutlinedButton(onClick = { runBuild("Build for Web") }, enabled = canBuild && targetEnabled(BuildTarget.WEB)) { Text("Build Web") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { runBuild("Export APK") }, enabled = canBuild && targetEnabled(BuildTarget.ANDROID)) { Text("Build + Export APK") }
                    OutlinedButton(onClick = { runBuild("Export AAB") }, enabled = canBuild && targetEnabled(BuildTarget.ANDROID)) { Text("Build + Export AAB") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Build report", style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { runBuild("Build Report") }, enabled = canBuild) { Text("View Latest Report") }
                }
                Text(log, style = MaterialTheme.typography.bodySmall)
                resultFile?.let { Text("Report saved: ${it.absolutePath}", style = MaterialTheme.typography.bodySmall) }
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (projectDirectory == null) {
                    Text("Open a game project before saving settings or running a build.", color = MaterialTheme.colorScheme.error)
                }
                Text(
                    "Android settings are passed to Gradle. Web exports a static browser project with a WebGL primitive-scene viewer, copied scene JSON/assets and a ZIP archive. Run it from a local web server (see exported README). Linux packages require a Linux build host.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !running) { Text("Close") } }
    )
}
