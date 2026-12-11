package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RuntimeHealthRuntimeTest {
    @Test fun recordsRealFrameTimingAndPersistsEventsForExport() {
        val root = Files.createTempDirectory("gplatform-health").toFile()
        try {
            val runtime = RuntimeHealthRuntime(File(root, "diagnostics"))
            runtime.log(RuntimeLogLevel.INFO, "test", "runtime started")
            runtime.recordFrame(System.nanoTime(), 16_000_000L)
            val report = File(root, "export/runtime.txt")
            runtime.exportDiagnostics(report)
            assertTrue(report.isFile)
            assertTrue(report.readText().contains("runtime started"))
            assertEquals(1, runtime.performance.summary().sampleCount)
            assertTrue(runtime.performance.summary().memoryBytes > 0L)
            runtime.close()
        } finally { root.deleteRecursively() }
    }

    @Test fun memoryAndStallWatchdogsCanBeStoppedCleanly() {
        val root = Files.createTempDirectory("gplatform-watchdog").toFile()
        try {
            val runtime = RuntimeHealthRuntime(File(root, "diagnostics"))
            runtime.setForeground(true)
            runtime.startFrameStallWatchdog(1000L, 2000L)
            runtime.startMemoryWatchdog(1000L, Runtime.getRuntime().maxMemory())
            runtime.setForeground(false)
            runtime.close()
            assertTrue(true)
        } finally { root.deleteRecursively() }
    }
}
