package com.devimpact.gamestudio.desktop

import java.io.File
import java.util.Properties
import java.util.concurrent.TimeUnit

internal data class CMakeInstallation(
    val packageId: String,
    val version: String,
    val executable: File
)

internal object CMakeStability {
    private val versionPattern = Regex("^\\d+\\.\\d+(?:\\.\\d+)?(?:[-+][A-Za-z0-9.-]+)?$")

    fun discover(sdkRoot: File): List<CMakeInstallation> {
        val cmakeRoot = File(sdkRoot, "cmake")
        return cmakeRoot.listFiles()?.filter { it.isDirectory }?.mapNotNull { directory ->
            val version = directory.name
            if (!versionPattern.matches(version)) return@mapNotNull null
            val executable = File(directory, "bin/cmake.exe")
            if (!executable.isFile) return@mapNotNull null
            CMakeInstallation("cmake;$version", version, executable)
        }?.sortedWith { left, right -> compareVersions(right.version, left.version) } ?: emptyList()
    }

    private fun compareVersions(left: String, right: String): Int {
        val leftParts = Regex("\\d+").findAll(left).map { it.value.toIntOrNull() ?: 0 }.toList()
        val rightParts = Regex("\\d+").findAll(right).map { it.value.toIntOrNull() ?: 0 }.toList()
        for (index in 0 until maxOf(leftParts.size, rightParts.size)) {
            val comparison = (leftParts.getOrElse(index) { 0 }).compareTo(rightParts.getOrElse(index) { 0 })
            if (comparison != 0) return comparison
        }
        return left.compareTo(right)
    }
    fun verify(installation: CMakeInstallation): String {
        require(installation.executable.isFile) { "CMake executable is missing: ${installation.executable}" }
        val output = runProcess(listOf(installation.executable.absolutePath, "--version"), 20)
        val reported = Regex("(?m)^cmake version ([^\\r\\n]+)").find(output)?.groupValues?.get(1)
            ?: error("CMake did not return a recognizable version. Output: $output")
        require(reported == installation.version) {
            "SDK package version ${installation.version} does not match executable version $reported."
        }
        val capabilities = runProcess(listOf(installation.executable.absolutePath, "-E", "capabilities"), 20)
        require(capabilities.contains("\"version\"")) {
            "CMake executable started, but its capabilities response is invalid."
        }
        return "CMake ${installation.version} verified. Executable: ${installation.executable.absolutePath}"
    }

    fun readProjectPin(projectDirectory: File?): String? {
        if (projectDirectory == null) return null
        val file = File(projectDirectory, ".devimpact/android-toolchain.properties")
        if (!file.isFile) return null
        val properties = Properties()
        file.inputStream().use(properties::load)
        return properties.getProperty("cmake.version")
    }
    fun saveProjectPin(projectDirectory: File, cmakeVersion: String, ndkVersion: String? = null): File {
        require(projectDirectory.isDirectory) { "Save the game project before assigning a CMake version." }
        require(versionPattern.matches(cmakeVersion)) { "Invalid CMake version: $cmakeVersion" }
        val settingsDirectory = File(projectDirectory, ".devimpact")
        require(settingsDirectory.isDirectory || settingsDirectory.mkdirs()) {
            "Could not create project toolchain settings folder."
        }
        val file = File(settingsDirectory, "android-toolchain.properties")
        val properties = Properties()
        if (file.isFile) file.inputStream().use(properties::load)
        properties.setProperty("cmake.version", cmakeVersion)
        properties.setProperty("cmake.package", "cmake;$cmakeVersion")
        properties.setProperty("cmake.source", "Android SDK Manager (Google repository)")
        if (!ndkVersion.isNullOrBlank()) properties.setProperty("ndk.version", ndkVersion)
        file.outputStream().use { properties.store(it, "DevImpact per-project Android native toolchain") }
        return file
    }

    fun gradleConfiguration(cmakeVersion: String, ndkVersion: String? = null): String = buildString {
        appendLine("android {")
        if (!ndkVersion.isNullOrBlank()) appendLine("    ndkVersion = \"$ndkVersion\"")
        appendLine("    externalNativeBuild {")
        appendLine("        cmake {")
        appendLine("            path = file(\"src/main/cpp/CMakeLists.txt\")")
        appendLine("            version = \"$cmakeVersion\"")
        appendLine("        }")
        appendLine("    }")
        append("}")
    }

    private fun runProcess(command: List<String>, timeoutSeconds: Long): String {
        val outputFile = File.createTempFile("devimpact-cmake-check-", ".log")
        try {
            val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(outputFile).start()
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroy()
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
                error("CMake verification timed out after $timeoutSeconds seconds.")
            }
            val output = outputFile.readText(Charsets.UTF_8)
            check(process.exitValue() == 0) { "CMake exited with code ${process.exitValue()}: $output" }
            return output
        } finally {
            outputFile.delete()
        }
    }
}
