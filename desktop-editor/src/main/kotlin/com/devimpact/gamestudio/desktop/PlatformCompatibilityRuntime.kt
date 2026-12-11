package com.devimpact.gamestudio.desktop

import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.Properties

enum class RuntimePlatform { ANDROID, IOS, WINDOWS }

enum class DevicePerformanceTier { LOW, BALANCED, HIGH }
enum class ResponsiveLayoutClass { COMPACT, PHONE, TABLET, DESKTOP }

data class DeviceCapabilities(
    val platform: RuntimePlatform,
    val osVersion: Int,
    val memoryMb: Int,
    val cpuCores: Int,
    val screenWidthDp: Int,
    val screenHeightDp: Int,
    val gpuLevel: Int = 0
)

data class DevicePerformanceProfile(
    val tier: DevicePerformanceTier,
    val layout: ResponsiveLayoutClass,
    val targetFrameRate: Int,
    val shadowMapResolution: Int,
    val textureBudgetMb: Int,
    val renderScale: Float,
    val maxConcurrentEffects: Int
)

data class CompatibilityIssue(val code: String, val message: String, val blocking: Boolean)
data class CompatibilityReport(val platform: RuntimePlatform, val supported: Boolean, val issues: List<CompatibilityIssue>) {
    val blockers get() = issues.filter { it.blocking }
    val warnings get() = issues.filterNot { it.blocking }
}

object DevicePerformanceProfiles {
    fun classify(device: DeviceCapabilities): DevicePerformanceProfile {
        require(device.memoryMb > 0 && device.cpuCores > 0)
        val tier = when {
            device.memoryMb < 3000 || device.cpuCores <= 4 || device.gpuLevel in 1..2 -> DevicePerformanceTier.LOW
            device.memoryMb >= 7000 && device.cpuCores >= 8 && device.gpuLevel >= 4 -> DevicePerformanceTier.HIGH
            else -> DevicePerformanceTier.BALANCED
        }
        val layout = when {
            device.platform == RuntimePlatform.WINDOWS || device.screenWidthDp >= 900 -> ResponsiveLayoutClass.DESKTOP
            device.screenWidthDp >= 600 -> ResponsiveLayoutClass.TABLET
            device.screenWidthDp < 360 -> ResponsiveLayoutClass.COMPACT
            else -> ResponsiveLayoutClass.PHONE
        }
        return when (tier) {
            DevicePerformanceTier.LOW -> DevicePerformanceProfile(tier, layout, 30, 512, 256, 0.70f, 48)
            DevicePerformanceTier.BALANCED -> DevicePerformanceProfile(tier, layout, 60, 1024, 512, 0.85f, 96)
            DevicePerformanceTier.HIGH -> DevicePerformanceProfile(tier, layout, 60, 2048, 1024, 1f, 192)
        }
    }
}

object PlatformCompatibilityRuntime {
    fun assess(platform: RuntimePlatform, osVersion: Int, memoryMb: Int, cpuCores: Int, hostOs: String): CompatibilityReport {
        val issues = mutableListOf<CompatibilityIssue>()
        when (platform) {
            RuntimePlatform.ANDROID -> {
                if (osVersion < 26) issues += CompatibilityIssue("ANDROID_MIN_API", "Android API 26 or newer is required by the current game runtime.", true)
                if (memoryMb in 1..2047) issues += CompatibilityIssue("ANDROID_LOW_MEMORY", "Device reports less than 2 GB RAM; high-detail assets may exceed its practical memory budget.", false)
                if (cpuCores in 1..2) issues += CompatibilityIssue("ANDROID_CPU", "Only one or two CPU cores are available; use the low performance profile.", false)
            }
            RuntimePlatform.IOS -> {
                if (osVersion < 15) issues += CompatibilityIssue("IOS_MIN_VERSION", "The generated native iOS project requires iOS 15 or newer.", true)
                if (!hostOs.contains("mac", true)) issues += CompatibilityIssue("IOS_BUILD_HOST", "Xcode compilation, signing and IPA export require macOS; project generation can run elsewhere.", true)
            }
            RuntimePlatform.WINDOWS -> {
                if (!hostOs.contains("windows", true)) issues += CompatibilityIssue("WINDOWS_BUILD_HOST", "Windows EXE/MSI packaging and Authenticode signing require a Windows build host.", true)
                if (memoryMb in 1..2047) issues += CompatibilityIssue("WINDOWS_LOW_MEMORY", "Less than 2 GB RAM is available; native packaging may be memory constrained.", false)
            }
        }
        return CompatibilityReport(platform, issues.none { it.blocking }, issues)
    }
}

/** Versioned, idempotent project settings migrations. Writes only when a schema step changes data. */
object ProjectSettingsMigrations {
    const val CURRENT_SCHEMA = 2

    fun migrate(project: File, settings: Properties): List<String> {
        require(project.isDirectory) { "Cannot migrate settings outside a valid project directory." }
        var schema = settings.getProperty("project.schemaVersion", "0").toIntOrNull() ?: 0
        val originalSchema = schema
        require(schema in 0..CURRENT_SCHEMA) { "Project settings schema $schema is newer than this editor supports ($CURRENT_SCHEMA)." }
        val changes = mutableListOf<String>()
        while (schema < CURRENT_SCHEMA) {
            when (schema) {
                0 -> {
                    if (settings.getProperty("release.versionCode").isNullOrBlank()) settings.setProperty("release.versionCode", "1")
                    if (settings.getProperty("project.version").isNullOrBlank()) settings.setProperty("project.version", "1.0.0")
                    if (settings.getProperty("platform.ios.minimumVersion").isNullOrBlank()) settings.setProperty("platform.ios.minimumVersion", "15.0")
                    settings.setProperty("project.schemaVersion", "1")
                    changes += "Initialized release metadata and iOS deployment compatibility."
                }
                1 -> {
                    if (settings.getProperty("performance.profile").isNullOrBlank()) settings.setProperty("performance.profile", "AUTO")
                    if (settings.getProperty("responsive.layoutMode").isNullOrBlank()) settings.setProperty("responsive.layoutMode", "AUTO")
                    settings.setProperty("project.schemaVersion", "2")
                    changes += "Added automatic device performance and responsive-layout policies."
                }
            }
            schema++
        }
        if (changes.isNotEmpty()) {
            val secureFiles = SecureProjectFiles(project)
            val settingsPath = ".devimpact/settings.properties"
            if (File(project, settingsPath).isFile) {
                val backupPath = ".devimpact/migrations/settings-schema-$originalSchema.properties"
                if (!File(project, backupPath).exists()) secureFiles.write(backupPath, secureFiles.read(settingsPath))
            }
            val output = java.io.ByteArrayOutputStream()
            settings.store(output, "GPlatform project settings; schema $CURRENT_SCHEMA")
            secureFiles.write(settingsPath, output.toByteArray())
        }
        return changes
    }
}

data class ReleaseRecord(
    val platform: String,
    val version: String,
    val versionCode: Int,
    val artifactName: String,
    val artifactSha256: String,
    val createdAt: String
)

/** Monotonic Android build numbers plus an immutable local release manifest. */
object ProjectReleaseManager {
    fun lastReleasedVersionCode(project: File, platformPrefix: String): Int {
        val manifest = File(project, ".devimpact/releases/releases.properties")
        if (!manifest.isFile) return 0
        val properties = Properties().apply { manifest.inputStream().use(::load) }
        val count = properties.getProperty("count", "0").toIntOrNull() ?: 0
        return (1..count).filter { index ->
            properties.getProperty("$index.platform", "").startsWith(platformPrefix) &&
                properties.getProperty("$index.release", "false").toBoolean()
        }.maxOfOrNull { properties.getProperty("$it.versionCode", "0").toIntOrNull() ?: 0 } ?: 0
    }

    fun nextVersionCode(project: File): Int {
        val settings = readProjectSettings(project)
        return (settings.getProperty("release.versionCode", "1").toIntOrNull() ?: 1).coerceAtLeast(1)
    }

    fun saveVersionCode(project: File, versionCode: Int) {
        require(versionCode >= 1) { "Release build number must be at least 1." }
        val settings = readProjectSettings(project)
        settings.setProperty("release.versionCode", versionCode.toString())
        val output = java.io.ByteArrayOutputStream()
        settings.store(output, "GPlatform release metadata")
        SecureProjectFiles(project).write(".devimpact/settings.properties", output.toByteArray())
    }

    fun recordSuccessfulRelease(project: File, platform: String, version: String, versionCode: Int, artifacts: List<File>, isRelease: Boolean = true) {
        require(versionCode >= 1)
        val directory = File(project, ".devimpact/releases")
        require(directory.exists() || directory.mkdirs()) { "Could not create release history." }
        val manifest = File(directory, "releases.properties")
        val properties = Properties().apply { if (manifest.isFile) manifest.inputStream().use(::load) }
        val index = (properties.getProperty("count", "0").toIntOrNull() ?: 0) + 1
        val artifact = artifacts.firstOrNull { it.isFile }
        val hash = artifact?.let { file ->
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.orEmpty()
        properties.setProperty("count", index.toString())
        properties.setProperty("$index.platform", platform)
        properties.setProperty("$index.version", version)
        properties.setProperty("$index.versionCode", versionCode.toString())
        properties.setProperty("$index.release", isRelease.toString())
        properties.setProperty("$index.artifact", artifact?.name.orEmpty())
        properties.setProperty("$index.sha256", hash)
        properties.setProperty("$index.artifact.count", artifacts.count { it.isFile }.toString())
        artifacts.filter { it.isFile }.forEachIndexed { artifactIndex, file ->
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            properties.setProperty("$index.artifact.$artifactIndex.name", file.name)
            properties.setProperty("$index.artifact.$artifactIndex.size", file.length().toString())
            properties.setProperty("$index.artifact.$artifactIndex.sha256", digest.digest().joinToString("") { "%02x".format(it) })
        }
        properties.setProperty("$index.createdAt", Instant.now().toString())
        val bytes = java.io.ByteArrayOutputStream().also { properties.store(it, "Successful project releases") }.toByteArray()
        SecureProjectFiles(project).write(".devimpact/releases/releases.properties", bytes)
    }
}
