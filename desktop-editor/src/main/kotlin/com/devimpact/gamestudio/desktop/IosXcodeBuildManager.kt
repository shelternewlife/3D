package com.devimpact.gamestudio.desktop

import java.io.File
import java.util.Properties

enum class IosBuildKind { SIMULATOR, DEVICE, ARCHIVE, IPA }
data class IosBuildResult(val output: File, val message: String)

object IosXcodeBuildManager {
    fun execute(projectDirectory: File, kind: IosBuildKind, signing: AppleSigningProfile?, p12Password: String?, log: (String) -> Unit): IosBuildResult {
        val compatibility = PlatformCompatibilityRuntime.assess(
            RuntimePlatform.IOS,
            osVersion = 15,
            memoryMb = (Runtime.getRuntime().maxMemory() / (1024 * 1024)).toInt(),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            hostOs = System.getProperty("os.name")
        )
        require(compatibility.supported) {
            compatibility.blockers.joinToString(" ") { it.message } + " Generate the project on any supported desktop OS, then run Xcode actions on a Mac."
        }
        val project = projectDirectory.canonicalFile
        val settings = Properties().apply { File(project, ".devimpact/ios-export.properties").takeIf(File::isFile)?.inputStream()?.use(::load) }
        val bundleId = settings.getProperty("bundleIdentifier").orEmpty()
        require(bundleId.isNotBlank()) { "Generated bundle identifier is missing; regenerate the Xcode project." }
        val pbx = project.walkTopDown().maxDepth(5).firstOrNull { it.isFile && it.extension == "pbxproj" && runCatching { it.readText().contains("PRODUCT_BUNDLE_IDENTIFIER = " + bundleId + ";") }.getOrDefault(false) } ?: error("No generated .xcodeproj matches the current bundle identifier. Generate or regenerate the Xcode project first.")
        val xcodeProject = pbx.parentFile
        val appRoot = xcodeProject.parentFile
        val scheme = xcodeProject.name.removeSuffix(".xcodeproj")
        val derived = File(appRoot, "build/DerivedData").apply { mkdirs() }
        val archive = File(appRoot, "build/$scheme.xcarchive")
        val exportDir = File(appRoot, "build/IPA")
        run(listOf("xcodebuild", "-version"), appRoot, log)
        if (kind == IosBuildKind.SIMULATOR) {
            run(listOf("xcodebuild", "-project", xcodeProject.absolutePath, "-scheme", scheme, "-configuration", "Debug", "-destination", "generic/platform=iOS Simulator", "-derivedDataPath", derived.absolutePath, "CODE_SIGNING_ALLOWED=NO", "build"), appRoot, log)
            val app = File(derived, "Build/Products/Debug-iphonesimulator/$scheme.app")
            require(app.isDirectory) { "Simulator build succeeded but .app output is missing: " + app.absolutePath }
            return IosBuildResult(app, "Simulator build completed: " + app.absolutePath)
        }
        val profile = requireNotNull(signing) { "Select and verify Apple signing assets first." }
        val password = requireNotNull(p12Password).takeIf { it.isNotEmpty() } ?: error("Enter the .p12 password to import the signing identity.")
        val report = AppleSigningManager.verify(profile.copy(bundleId = bundleId), password)
        require(report.teamId == profile.teamId) { "Verified profile Team ID differs from configured Team ID." }
        require(report.profileUuid.isNotBlank()) { "The verified provisioning profile has no UUID and cannot be installed for Xcode." }
        val profileFile = File(profile.provisioningPath).canonicalFile
        val installedProfiles = File(System.getProperty("user.home"), "Library/MobileDevice/Provisioning Profiles").apply { mkdirs() }
        profileFile.copyTo(File(installedProfiles, report.profileUuid + ".mobileprovision"), overwrite = true)
        log("Installed verified provisioning profile " + report.profileUuid + " for the current macOS user.")
        val identity = if (report.distribution.contains("App Store") || report.distribution.contains("Ad Hoc") || report.distribution.contains("Enterprise")) "Apple Distribution" else "Apple Development"
        val keychain = File(System.getProperty("user.home"), "Library/Keychains/login.keychain-db")
        require(keychain.isFile) { "macOS login keychain not found: " + keychain.absolutePath }
        var identities = run(listOf("security", "find-identity", "-v", "-p", "codesigning", keychain.absolutePath), appRoot, log, true)
        if (!identities.contains(report.certificateFingerprint, ignoreCase = true)) {
            run(listOf("security", "import", File(profile.p12Path).canonicalPath, "-k", keychain.absolutePath, "-P", password, "-T", "/usr/bin/codesign", "-T", "/usr/bin/security"), appRoot, log)
            identities = run(listOf("security", "find-identity", "-v", "-p", "codesigning", keychain.absolutePath), appRoot, log)
        }
        require(identities.contains(report.certificateFingerprint, ignoreCase = true)) { "The selected P12 signing identity was not found as a valid code-signing identity in the macOS login keychain." }
        val common = listOf("xcodebuild", "-project", xcodeProject.absolutePath, "-scheme", scheme, "-configuration", "Release", "-destination", "generic/platform=iOS", "-derivedDataPath", derived.absolutePath, "CODE_SIGN_STYLE=Manual", "DEVELOPMENT_TEAM=" + report.teamId, "PROVISIONING_PROFILE_SPECIFIER=" + report.profileUuid, "CODE_SIGN_IDENTITY=" + identity, "PRODUCT_BUNDLE_IDENTIFIER=" + bundleId, "CODE_SIGNING_ALLOWED=YES")
        if (kind == IosBuildKind.DEVICE) {
            run(common + "build", appRoot, log)
            val app = File(derived, "Build/Products/Release-iphoneos/$scheme.app")
            verifySignedApp(app, bundleId, report.teamId, report.profileUuid, log)
            return IosBuildResult(app, "Signed device build verified: " + app.absolutePath)
        }
        archive.parentFile.mkdirs()
        if (archive.exists()) archive.deleteRecursively()
        run(common + listOf("-archivePath", archive.absolutePath, "archive"), appRoot, log)
        val archivedApp = File(archive, "Products/Applications/$scheme.app")
        require(archivedApp.isDirectory) { "Archive succeeded but archived .app is missing." }
        if (kind == IosBuildKind.ARCHIVE) {
            verifySignedApp(archivedApp, bundleId, report.teamId, report.profileUuid, log)
            return IosBuildResult(archive, "Signed Xcode archive verified: " + archive.absolutePath)
        }
        val method = when {
            report.distribution.contains("App Store") -> "app-store-connect"
            report.distribution.contains("Ad Hoc") -> "ad-hoc"
            report.distribution.contains("Enterprise") -> "enterprise"
            else -> "development"
        }
        exportDir.mkdirs()
        val options = File(appRoot, "build/ExportOptions.plist")
        options.writeText(exportOptions(method, report.teamId, report.profileUuid, bundleId, identity), Charsets.UTF_8)
        run(listOf("xcodebuild", "-exportArchive", "-archivePath", archive.absolutePath, "-exportPath", exportDir.absolutePath, "-exportOptionsPlist", options.absolutePath), appRoot, log)
        val ipa = exportDir.listFiles()?.filter { it.isFile && it.extension.equals("ipa", true) }?.maxByOrNull { it.lastModified() } ?: error("Xcode export finished without an IPA.")
        verifyIpa(ipa, bundleId, report.teamId, report.profileUuid, log)
        return IosBuildResult(ipa, "IPA exported and signature-verified: " + ipa.absolutePath)
    }

    private fun verifySignedApp(app: File, bundleId: String, teamId: String, profileUuid: String, log: (String) -> Unit) {
        require(app.isDirectory) { "Signed .app bundle missing: " + app.absolutePath }
        run(listOf("codesign", "--verify", "--deep", "--strict", "--verbose=2", app.absolutePath), app.parentFile, log)
        val details = run(listOf("codesign", "-dv", "--verbose=4", app.absolutePath), app.parentFile, log, true)
        require(details.contains("Identifier=" + bundleId)) { "Signed app identifier does not match " + bundleId }
        require(details.contains("TeamIdentifier=" + teamId)) { "Signed app TeamIdentifier does not match " + teamId }
        val embedded = File(app, "embedded.mobileprovision")
        require(embedded.isFile) { "Signed app has no embedded.mobileprovision." }
        val embeddedProfile = run(listOf("security", "cms", "-D", "-i", embedded.absolutePath), app.parentFile, log)
        require(embeddedProfile.contains(profileUuid)) { "Embedded provisioning profile UUID does not match selected profile " + profileUuid }
        require(embeddedProfile.contains(teamId)) { "Embedded provisioning profile Team ID does not match " + teamId }
        log("codesign verification passed; app identifier, TeamIdentifier and embedded profile UUID match.")
    }

    private fun verifyIpa(ipa: File, bundleId: String, teamId: String, profileUuid: String, log: (String) -> Unit) {
        val temp = kotlin.io.path.createTempDirectory("devimpact-ipa-verify").toFile()
        try {
            run(listOf("ditto", "-x", "-k", ipa.absolutePath, temp.absolutePath), temp, log)
            val apps = File(temp, "Payload").listFiles()?.filter { it.isDirectory && it.extension == "app" }.orEmpty()
            require(apps.size == 1) { "IPA must contain exactly one top-level Payload/*.app; found " + apps.size }
            verifySignedApp(apps.single(), bundleId, teamId, profileUuid, log)
            log("IPA extracted; embedded app signature verified.")
        } finally { temp.deleteRecursively() }
    }

    private fun exportOptions(method: String, team: String, uuid: String, bundle: String, identity: String) = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>method</key><string>$method</string><key>teamID</key><string>$team</string>
<key>signingStyle</key><string>manual</string><key>signingCertificate</key><string>$identity</string>
<key>provisioningProfiles</key><dict><key>$bundle</key><string>$uuid</string></dict>
<key>stripSwiftSymbols</key><true/><key>destination</key><string>export</string>
</dict></plist>
"""

    private fun run(command: List<String>, directory: File, log: (String) -> Unit, allowNonZero: Boolean = false): String {
        val safeCommand = command.mapIndexed { index, arg -> if (arg == "-P" || (index > 0 && command[index - 1] == "-P")) "********" else arg }
        log("$ " + safeCommand.joinToString(" "))
        val process = ProcessBuilder(command).directory(directory).redirectErrorStream(true).start()
        val output = StringBuilder()
        process.inputStream.bufferedReader().useLines { lines -> lines.forEach { line -> output.appendLine(line); log(line) } }
        val exit = process.waitFor()
        if (exit != 0 && !allowNonZero) error("Command failed (exit $exit): " + safeCommand.first() + " " + safeCommand.drop(1).joinToString(" "))
        return output.toString()
    }
}
