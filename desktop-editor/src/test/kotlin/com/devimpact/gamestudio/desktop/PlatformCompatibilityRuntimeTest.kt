package com.devimpact.gamestudio.desktop

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Properties

class PlatformCompatibilityRuntimeTest {
    @Test fun lowMemoryPhoneGetsReducedRenderBudgetAndCompactLayout() {
        val profile = DevicePerformanceProfiles.classify(
            DeviceCapabilities(RuntimePlatform.ANDROID, 26, 2048, 4, 340, 720, 2)
        )
        assertEquals(DevicePerformanceTier.LOW, profile.tier)
        assertEquals(ResponsiveLayoutClass.COMPACT, profile.layout)
        assertEquals(512, profile.shadowMapResolution)
        assertEquals(30, profile.targetFrameRate)
        assertTrue(profile.renderScale < 1f)
    }

    @Test fun iosBuildRequiresMacHostAndIos15() {
        val host = PlatformCompatibilityRuntime.assess(RuntimePlatform.IOS, 14, 4096, 8, "Windows 11")
        assertFalse(host.supported)
        assertTrue(host.blockers.any { it.code == "IOS_MIN_VERSION" })
        assertTrue(host.blockers.any { it.code == "IOS_BUILD_HOST" })
    }

    @Test fun successfulMobileReleaseNumbersAreTrackedPerPlatform() {
        val project = Files.createTempDirectory("gplatform-releases").toFile()
        try {
            assertEquals(0, ProjectReleaseManager.lastReleasedVersionCode(project, "ANDROID"))
            ProjectReleaseManager.recordSuccessfulRelease(project, "ANDROID_RELEASE", "1.0.0", 1, emptyList())
            assertEquals(1, ProjectReleaseManager.lastReleasedVersionCode(project, "ANDROID"))
            ProjectReleaseManager.recordSuccessfulRelease(project, "IOS_RELEASE", "1.0.0", 7, emptyList())
            assertEquals(7, ProjectReleaseManager.lastReleasedVersionCode(project, "IOS"))
            assertEquals(1, ProjectReleaseManager.lastReleasedVersionCode(project, "ANDROID"))
        } finally {
            project.deleteRecursively()
        }
    }

    @Test fun projectSettingsMigrationIsPersistedAndIdempotent() {
        val project = Files.createTempDirectory("gplatform-migration").toFile()
        try {
            val settings = Properties()
            val first = ProjectSettingsMigrations.migrate(project, settings)
            assertEquals(2, settings.getProperty("project.schemaVersion").toInt())
            assertEquals("1", settings.getProperty("release.versionCode"))
            assertTrue(File(project, ".devimpact/settings.properties").isFile)
            val second = ProjectSettingsMigrations.migrate(project, settings)
            assertTrue(first.isNotEmpty())
            assertTrue(second.isEmpty())
        } finally {
            project.deleteRecursively()
        }
    }
}
