package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.GameObjectSceneDocument
import java.io.File
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import javax.imageio.IIOImage
import javax.imageio.ImageWriteParam
import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.swing.JFileChooser
import java.util.Date
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.zip.ZipInputStream



private fun analyzeCrashReports(projectRoot: File, selectedFile: File? = null): String {
    val root = projectRoot.canonicalFile
    val candidates = if (selectedFile != null) {
        require(selectedFile.isFile) { "Selected crash report does not exist." }
        listOf(selectedFile.canonicalFile)
    } else root.walkTopDown()
        .onEnter { dir -> dir == root || dir.name !in setOf(".git", ".gradle", "build", ".devimpact-cache") }
        .filter { file -> file.isFile && (file.extension.lowercase() in setOf("log", "crash", "stacktrace", "dmp") ||
            (file.extension.equals("txt", true) && (file.name.contains("crash", true) || file.name.contains("error", true) || file.name.contains("fatal", true))) ||
            file.name.startsWith("hs_err_pid", true)) }.take(250).toList()
    data class Finding(val file: String, val line: Int, val signature: String, val cause: String, val frames: List<String>, val fatal: Boolean)
    val findings = mutableListOf<Finding>()
    val unreadable = mutableListOf<String>()
    var bytesScanned = 0L
    candidates.forEach { file ->
        runCatching {
            val bytes = file.inputStream().use { it.readNBytes(2 * 1024 * 1024 + 1) }
            bytesScanned += bytes.size
            val lines = String(bytes.take(2 * 1024 * 1024).toByteArray(), Charsets.UTF_8).lines()
            lines.forEachIndexed { index, line ->
                val match = Regex("""(?:Caused by:\s*)?([\w.$]+(?:Exception|Error|Throwable))(?::\s*(.*))?""").find(line)
                val androidFatal = line.contains("FATAL EXCEPTION", true)
                val nativeFatal = line.contains("A fatal error has been detected", true) || line.contains("EXCEPTION_ACCESS_VIOLATION", true) || line.contains("SIGSEGV", true) || line.contains("SIGABRT", true)
                val genericFatal = line.contains("fatal error", true) || line.contains("process crashed", true) || line.contains("application crashed", true)
                if (match != null || androidFatal || nativeFatal || genericFatal) {
                    val cause = if (match != null) match.groupValues[1] + if (match.groupValues[2].isBlank()) "" else ": " + match.groupValues[2] else line.trim()
                    val rootCause = lines.drop(index).take(80).lastOrNull { it.trimStart().startsWith("Caused by:", true) } ?: cause
                    val frames = lines.drop(index + 1).takeWhile { it.trimStart().startsWith("at ") || it.trimStart().startsWith("... ") || it.trimStart().startsWith("#") || it.contains("Native frames:", true) || it.contains("Java frames:", true) }.take(40)
                    val relative = runCatching { file.relativeTo(root).invariantSeparatorsPath }.getOrElse { file.absolutePath }
                    findings += Finding(relative, index + 1, rootCause.trim().replace(Regex("""0x[0-9a-fA-F]+"""), "0x…").take(240), cause.take(500), frames, androidFatal || nativeFatal || genericFatal)
                }
            }
        }.onFailure { unreadable += file.absolutePath + ": " + (it.message ?: it.javaClass.simpleName) }
    }
    val groups = findings.groupBy { it.signature }.entries.sortedByDescending { it.value.size }
    return buildString {
        appendLine("GPLATFORM CRASH ANALYSIS REPORT")
        appendLine("Project: " + root.absolutePath)
        appendLine("Generated: " + java.time.Instant.now())
        appendLine("Files discovered: " + candidates.size)
        appendLine("Data inspected: " + bytesScanned + " bytes (maximum 2 MiB per file)")
        appendLine("Crash / exception findings: " + findings.size)
        appendLine("Unique signatures: " + groups.size)
        appendLine("Unreadable files: " + unreadable.size)
        appendLine()
        appendLine("FREQUENT ROOT CAUSES")
        if (groups.isEmpty()) appendLine("No supported crash signatures were found in the scanned files.")
        groups.take(50).forEachIndexed { index, entry ->
            val samples = entry.value
            appendLine((index + 1).toString() + ". " + entry.key)
            appendLine("Occurrences: " + samples.size + " | Severity: " + if (samples.any { it.fatal }) "FATAL" else "ERROR")
            samples.take(10).forEach { appendLine("  " + it.file + ":" + it.line + " — " + it.cause) }
            val frames = samples.firstOrNull { it.frames.isNotEmpty() }?.frames.orEmpty()
            if (frames.isNotEmpty()) {
                appendLine("  Representative stack trace:")
                frames.take(20).forEach { appendLine("    " + it) }
            }
            val type = entry.key.substringBefore(":").substringAfterLast('.')
            val hint = when {
                type.contains("NullPointer", true) -> "Check object initialization and lifecycle state before dereferencing."
                type.contains("IndexOutOfBounds", true) -> "Validate collection indices and iteration bounds at the first application-owned frame."
                type.contains("IllegalState", true) -> "Check lifecycle/state transitions and operation preconditions."
                type.contains("OutOfMemory", true) -> "Inspect allocation growth, retained objects and large asset loads."
                type.contains("ClassNotFound", true) || type.contains("NoClassDef", true) -> "Check runtime classpath, packaging and dependency availability."
                type.contains("Security", true) || type.contains("Permission", true) -> "Check file, process and runtime permissions."
                entry.key.contains("SIGSEGV", true) || entry.key.contains("ACCESS_VIOLATION", true) -> "Inspect native library boundaries, graphics drivers and JVM fatal-error details."
                else -> "Inspect inputs and state at the first application-owned stack frame."
            }
            appendLine("  Diagnostic lead: " + hint)
            appendLine()
        }
        appendLine("ALL FINDINGS")
        findings.take(500).forEach { appendLine((if (it.fatal) "FATAL " else "ERROR ") + it.file + ":" + it.line + " " + it.cause) }
        if (unreadable.isNotEmpty()) {
            appendLine()
            appendLine("FILES THAT COULD NOT BE READ")
            unreadable.take(100).forEach { appendLine(it) }
        }
        appendLine()
        appendLine("Scope and limitations: scans text logs, crash reports, stacktrace files, crash/error text files and JVM hs_err_pid reports. Each file is capped at 2 MiB; at most 250 project files are inspected. Binary .dmp files are not decoded. Signature grouping and diagnostic leads are heuristic; this report does not prove root cause or automatically fix crashes.")
    }
}

private object EditorLogCapture {
    private val installed = mutableSetOf<String>()
    @Synchronized
    fun install(projectDirectory: File): File {
        val logFile = File(projectDirectory, ".devimpact/logs/editor.log").canonicalFile
        if (installed.add(logFile.absolutePath)) {
            logFile.parentFile.mkdirs()
            val handler = object : Handler() {
                override fun publish(record: LogRecord?) {
                    if (record == null || !isLoggable(record)) return
                    runCatching {
                        val entry = buildString {
                            append(Date(record.millis)); append(" ["); append(record.level.name); append("] ")
                            append(record.loggerName ?: "application"); append(" - "); append(record.message ?: "")
                            record.thrown?.let { append("\n"); append(it.stackTraceToString()) }
                        }
                        synchronized(logFile) { logFile.appendText(entry + "\n", Charsets.UTF_8) }
                    }
                }
                override fun flush() = Unit
                override fun close() = Unit
            }
            Logger.getLogger("").addHandler(handler)
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching { synchronized(logFile) { logFile.appendText(Date().toString() + " [SEVERE] uncaught:" + thread.name + " - " + error.stackTraceToString() + "\n", Charsets.UTF_8) } }
                if (previous != null) previous.uncaughtException(thread, error) else error.printStackTrace(System.err)
            }
            synchronized(logFile) { logFile.appendText(Date().toString() + " [INFO] Log Viewer - Live JVM log capture enabled\n", Charsets.UTF_8) }
        }
        return logFile
    }
}

private fun captureRenderDiagnosticsReport(): String {
    val snapshot = RenderDiagnosticsRuntime.latestSnapshot
        ?: return "RENDER DIAGNOSTICS: No rendered frame has been sampled yet. Open the 3D Preview and wait for at least one frame."
    return buildString {
        appendLine("RENDER DIAGNOSTICS REPORT")
        appendLine("Captured: " + snapshot.capturedAt)
        appendLine("Frame: " + snapshot.frameNumber)
        appendLine("Frame time: " + "%.3f".format(snapshot.frameTimeMillis) + " ms")
        appendLine("Smoothed FPS: " + "%.2f".format(snapshot.fps))
        appendLine("Viewport: " + snapshot.viewportWidth + " x " + snapshot.viewportHeight)
        appendLine()
        appendLine("OPENGL PIPELINE STATE")
        appendLine("Depth test enabled: " + snapshot.depthTestEnabled)
        appendLine("Lighting enabled: " + snapshot.lightingEnabled)
        appendLine("Fog enabled: " + snapshot.fogEnabled)
        appendLine("Blending enabled: " + snapshot.blendingEnabled)
        appendLine("Face culling enabled: " + snapshot.cullingEnabled)
        appendLine("2D texturing enabled: " + snapshot.texturingEnabled)
        appendLine()
        appendLine("SCENE COMPONENT COUNTS")
        appendLine("Objects: " + snapshot.sceneObjectCount)
        appendLine("Active objects: " + snapshot.activeObjectCount)
        appendLine("Mesh renderers: " + snapshot.meshRendererCount)
        appendLine("Objects with material: " + snapshot.materialCount)
        appendLine("Camera components: " + snapshot.cameraCount)
        appendLine("Light components: " + snapshot.lightCount)
        appendLine()
        appendLine("OPENGL ERRORS")
        appendLine("Errors in captured frame: " + snapshot.errorsThisFrame.sumOf { it.count })
        if (snapshot.errorsThisFrame.isEmpty()) appendLine("No OpenGL errors were observed in the captured frame.")
        snapshot.errorsThisFrame.forEach { appendLine(it.name + " (0x" + it.code.toString(16).uppercase() + "): " + it.count) }
        appendLine("Cumulative observed GL errors: " + snapshot.totalGlErrors)
        appendLine("Frames containing errors: " + snapshot.framesWithErrors)
        appendLine("Cumulative error breakdown:")
        if (snapshot.cumulativeErrors.isEmpty()) appendLine("No OpenGL errors have been observed since this preview process started.")
        snapshot.cumulativeErrors.forEach { appendLine(it.name + " (0x" + it.code.toString(16).uppercase() + "): " + it.count) }
        appendLine()
        appendLine("INTERPRETATION")
        if (snapshot.errorsThisFrame.isEmpty()) appendLine("The most recently sampled frame did not report an OpenGL error.")
        else appendLine("OpenGL reported errors in the most recently sampled frame. Use the error codes above to identify the failing API category.")
        if (snapshot.viewportWidth <= 0 || snapshot.viewportHeight <= 0) appendLine("WARNING: The preview viewport has a non-positive dimension.")
        if (snapshot.sceneObjectCount > 0 && snapshot.activeObjectCount == 0) appendLine("NOTE: The scene contains objects, but none are active.")
        appendLine("Error counts are collected by draining glGetError at the end of each rendered frame (up to 16 errors per frame).")
        appendLine("This report does not capture a GPU framebuffer image, shader compiler logs, draw-call timings or driver-internal diagnostics.")
    }
}

private fun captureCpuProfileReport(): String {
    val snapshot = CpuProfilerRuntime.latestSnapshot
        ?: return "CPU PROFILER: No preview CPU sample is available yet. Open the 3D Preview and let it render for several seconds, then capture again."
    fun percent(value: Double): String = if (value < 0.0) "N/A" else "%.2f%%".format(value)
    return buildString {
        appendLine("CPU PROFILER SNAPSHOT")
        appendLine("Captured: " + snapshot.capturedAt)
        appendLine("Sample interval: " + "%.1f".format(snapshot.sampledIntervalMillis) + " ms")
        appendLine()
        appendLine("PROCESS / SYSTEM CPU")
        appendLine("Application process CPU load: " + percent(snapshot.processCpuPercent))
        appendLine("System CPU load: " + percent(snapshot.systemCpuPercent))
        appendLine("Cumulative process CPU time: " + if (snapshot.processCpuTimeMillis >= 0L) snapshot.processCpuTimeMillis.toString() + " ms" else "N/A")
        appendLine("Available logical processors: " + snapshot.availableProcessors)
        appendLine()
        appendLine("JVM THREADS")
        appendLine("Live threads: " + snapshot.threadCount)
        appendLine("Peak live threads: " + snapshot.peakThreadCount)
        appendLine("Daemon threads: " + snapshot.daemonThreadCount)
        appendLine("Total threads started since JVM launch: " + snapshot.totalStartedThreadCount)
        appendLine("Per-thread CPU time supported: " + snapshot.threadCpuSupported)
        appendLine("Per-thread CPU time enabled: " + snapshot.threadCpuEnabled)
        appendLine()
        appendLine("TOP THREADS BY CPU TIME DURING LAST SAMPLE")
        if (snapshot.topThreads.isEmpty()) appendLine("No per-thread CPU deltas available for this sample.")
        snapshot.topThreads.forEach { thread ->
            appendLine("#" + thread.id + " " + thread.name + ": " + "%.3f".format(thread.cpuMillis) + " ms CPU, " + "%.2f".format(thread.cpuPercentOfOneCore) + "% of one logical core")
        }
        appendLine()
        appendLine("SCOPE AND LIMITS")
        appendLine("Samples are collected from the running desktop editor JVM during OpenGL preview frames.")
        appendLine("Per-thread values are CPU-time deltas between samples, not method-level call stacks or source-line profiles.")
        appendLine("System CPU load and process CPU load depend on operating-system MXBean support; unavailable values are shown as N/A.")
        appendLine("This is not a native profiler and does not attribute CPU time to individual functions, Kotlin source lines or GPU work.")
    }
}

private fun captureGpuProfileReport(): String {
    val snapshot = GpuProfilerRuntime.latestSnapshot
        ?: return "GPU PROFILER: No active OpenGL preview telemetry is available. Open the 3D Preview and let it render at least 10 frames, then capture again."
    return buildString {
        appendLine("GPU PROFILER SNAPSHOT")
        appendLine("Captured: ${snapshot.capturedAt}")
        appendLine()
        appendLine("GPU / OPENGL DEVICE")
        appendLine("Vendor: ${snapshot.vendor}")
        appendLine("Renderer: ${snapshot.renderer}")
        appendLine("OpenGL version: ${snapshot.version}")
        appendLine("GLSL version: ${snapshot.shadingLanguage}")
        appendLine()
        appendLine("HARDWARE / DRIVER LIMITS")
        appendLine("Maximum texture dimension: ${snapshot.maxTextureSize}")
        appendLine("Fixed-function light slots: ${snapshot.maxFixedFunctionLights}")
        appendLine("Fixed-function texture units: ${snapshot.maxTextureUnits}")
        appendLine("Vertex attributes: ${snapshot.maxVertexAttributes}")
        appendLine("Model-view stack depth: ${snapshot.maxModelViewStackDepth}")
        appendLine("Projection stack depth: ${snapshot.maxProjectionStackDepth}")
        appendLine("Reported OpenGL extensions: ${snapshot.extensionCount}")
        appendLine()
        appendLine("ACTIVE PREVIEW")
        appendLine("Viewport: ${snapshot.viewportWidth} x ${snapshot.viewportHeight}")
        appendLine("Configured MSAA samples: ${snapshot.msaaSamples}")
        appendLine("Frame interval: ${"%.3f".format(snapshot.frameIntervalMillis)} ms")
        appendLine("Smoothed frame rate: ${"%.2f".format(snapshot.fps)} FPS")
        appendLine()
        appendLine("FEATURE AVAILABILITY")
        appendLine("GPU timer-query extension advertised: ${snapshot.hasTimerQuery}")
        appendLine("OpenGL debug-output extension advertised: ${snapshot.hasDebugOutput}")
        appendLine()
        appendLine("MEASUREMENT LIMITS")
        appendLine("Frame interval is measured by the preview loop; it is not GPU execution time.")
        appendLine("This backend does not currently collect GPU utilization, VRAM usage, per-draw-call GPU timings or hardware performance counters.")
        appendLine("Extension availability is a capability check only; it does not mean GPU timer queries are currently being executed.")
    }
}

private fun captureSystemInformation(projectRoot: File): String {
    val runtime = Runtime.getRuntime()
    val os = ManagementFactory.getOperatingSystemMXBean()
    val memory = ManagementFactory.getMemoryMXBean()
    val classLoading = ManagementFactory.getClassLoadingMXBean()
    val threads = ManagementFactory.getThreadMXBean()
    val compilation = ManagementFactory.getCompilationMXBean()
    val gc = ManagementFactory.getGarbageCollectorMXBeans()
    val root = projectRoot.canonicalFile
    val extended = os as? com.sun.management.OperatingSystemMXBean
    fun mib(bytes: Long): String = if (bytes < 0L) "Unavailable" else "%.2f MiB".format(bytes / 1048576.0)
    fun percent(value: Double): String = if (!value.isFinite() || value < 0.0) "Unavailable" else "%.1f%%".format(value * 100.0)
    val projectFiles = if (root.isDirectory) root.walkTopDown()
        .onEnter { it == root || it.name !in setOf(".git", ".gradle", "build", ".devimpact-cache") }
        .filter { it.isFile }.toList() else emptyList()
    val projectBytes = projectFiles.sumOf { runCatching { it.length() }.getOrDefault(0L) }
    val projectDirectories = if (root.isDirectory) root.walkTopDown()
        .onEnter { it == root || it.name !in setOf(".git", ".gradle", "build", ".devimpact-cache") }
        .count { it.isDirectory } else 0
    val display = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.toList() }
        .getOrDefault(emptyList())
    val processName = runCatching { ManagementFactory.getRuntimeMXBean().name }.getOrDefault("Unavailable")
    return buildString {
        appendLine("GPLATFORM — SYSTEM INFORMATION")
        appendLine("Captured: " + java.time.Instant.now())
        appendLine("PROCESS & JVM")
        appendLine("Process identifier/name: " + processName)
        appendLine("Java runtime: " + System.getProperty("java.runtime.name") + " " + System.getProperty("java.runtime.version"))
        appendLine("Java vendor: " + System.getProperty("java.vendor"))
        appendLine("JVM: " + System.getProperty("java.vm.name") + " " + System.getProperty("java.vm.version"))
        appendLine("JVM uptime: " + ManagementFactory.getRuntimeMXBean().uptime + " ms")
        appendLine("JVM input arguments: " + ManagementFactory.getRuntimeMXBean().inputArguments.joinToString(" ").ifBlank { "None reported" })
        appendLine("Java home: " + System.getProperty("java.home"))
        appendLine("Java class version: " + System.getProperty("java.class.version"))
        appendLine()
        appendLine("OPERATING SYSTEM")
        appendLine("Name: " + os.name)
        appendLine("Version: " + os.version)
        appendLine("Architecture: " + os.arch)
        appendLine("Available processors: " + runtime.availableProcessors())
        appendLine("System load average (1 min): " + os.systemLoadAverage)
        appendLine("System CPU load: " + (extended?.cpuLoad?.let { percent(it) } ?: "Unavailable on this JVM/OS"))
        appendLine("Process CPU load: " + (extended?.processCpuLoad?.let { percent(it) } ?: "Unavailable on this JVM/OS"))
        appendLine("Physical memory total: " + (extended?.totalMemorySize?.let { mib(it) } ?: "Unavailable"))
        appendLine("Physical memory available: " + (extended?.freeMemorySize?.let { mib(it) } ?: "Unavailable"))
        appendLine("Swap total: " + (extended?.totalSwapSpaceSize?.let { mib(it) } ?: "Unavailable"))
        appendLine("Swap available: " + (extended?.freeSwapSpaceSize?.let { mib(it) } ?: "Unavailable"))
        appendLine()
        appendLine("JVM MEMORY")
        appendLine("Heap used: " + mib(memory.heapMemoryUsage.used))
        appendLine("Heap committed: " + mib(memory.heapMemoryUsage.committed))
        appendLine("Heap maximum: " + mib(memory.heapMemoryUsage.max))
        appendLine("Non-heap used: " + mib(memory.nonHeapMemoryUsage.used))
        appendLine("Non-heap committed: " + mib(memory.nonHeapMemoryUsage.committed))
        appendLine("Runtime free memory: " + mib(runtime.freeMemory()))
        appendLine("Runtime total memory: " + mib(runtime.totalMemory()))
        appendLine("Runtime maximum memory: " + mib(runtime.maxMemory()))
        appendLine()
        appendLine("JVM ACTIVITY")
        appendLine("Live threads: " + threads.threadCount)
        appendLine("Peak threads: " + threads.peakThreadCount)
        appendLine("Daemon threads: " + threads.daemonThreadCount)
        appendLine("Loaded classes: " + classLoading.loadedClassCount)
        appendLine("Total classes loaded: " + classLoading.totalLoadedClassCount)
        appendLine("Classes unloaded: " + classLoading.unloadedClassCount)
        appendLine("JIT compiler: " + (compilation?.name ?: "Unavailable"))
        appendLine("Garbage collectors:")
        if (gc.isEmpty()) appendLine("  No collector beans reported.")
        gc.forEach { appendLine("  " + it.name + ": " + it.collectionCount + " collections, " + it.collectionTime + " ms") }
        appendLine()
        appendLine("DISPLAY ENVIRONMENT")
        appendLine("Headless mode: " + java.awt.GraphicsEnvironment.isHeadless())
        appendLine("Detected displays: " + display.size)
        display.forEachIndexed { index, device ->
            val bounds = device.defaultConfiguration.bounds
            appendLine("  Display " + (index + 1) + ": " + bounds.width + " x " + bounds.height + " pixels")
        }
        appendLine()
        appendLine("PROJECT STORAGE")
        appendLine("Project path: " + root.absolutePath)
        appendLine("Project directory exists: " + root.isDirectory)
        appendLine("Project readable: " + root.canRead())
        appendLine("Project writable: " + root.canWrite())
        appendLine("Files scanned: " + projectFiles.size)
        appendLine("Directories scanned: " + projectDirectories)
        appendLine("Approximate project file size: " + mib(projectBytes))
        appendLine("Project filesystem usable space: " + mib(runCatching { root.usableSpace }.getOrDefault(-1L)))
        appendLine()
        appendLine("FILESYSTEM ROOTS")
        File.listRoots().orEmpty().forEach { drive ->
            appendLine("  " + drive.absolutePath + " | total=" + mib(drive.totalSpace) + " | free=" + mib(drive.freeSpace) + " | usable=" + mib(drive.usableSpace))
        }
        appendLine()
        appendLine("RUNTIME CONFIGURATION")
        appendLine("Default charset: " + java.nio.charset.Charset.defaultCharset())
        appendLine("File encoding: " + System.getProperty("file.encoding"))
        appendLine("User language: " + java.util.Locale.getDefault().toLanguageTag())
        appendLine("User timezone: " + java.util.TimeZone.getDefault().id)
        appendLine("Temporary directory: " + System.getProperty("java.io.tmpdir"))
        appendLine("Working directory: " + System.getProperty("user.dir"))
        appendLine()
        appendLine("NOTES")
        appendLine("Values are read from the current desktop editor process and operating-system/JVM management interfaces.")
        appendLine("Some CPU and physical-memory values require com.sun.management support and may be unavailable on other JVMs or operating systems.")
        appendLine("Project size is an approximate sum of readable file lengths; excluded build/cache/VCS folders are not counted.")
        appendLine("No system settings or project files are changed. Environment variables and user secrets are intentionally not enumerated.")
    }
}

private fun captureMemoryProfile(): String {
    val runtime = Runtime.getRuntime()
    val memory = ManagementFactory.getMemoryMXBean()
    val heap = memory.heapMemoryUsage
    val nonHeap = memory.nonHeapMemoryUsage
    val classLoading = ManagementFactory.getClassLoadingMXBean()
    val pools = ManagementFactory.getMemoryPoolMXBeans()
    val collectors = ManagementFactory.getGarbageCollectorMXBeans()
    val buffers = ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean::class.java)
    fun mib(bytes: Long): String = if (bytes < 0L) "N/A" else "%.2f MiB".format(bytes / 1048576.0)
    fun percent(used: Long, max: Long): String = if (max <= 0L) "N/A" else "%.1f%%".format(used.toDouble() * 100.0 / max.toDouble())
    return buildString {
        appendLine("MEMORY PROFILER SNAPSHOT")
        appendLine("Captured: ${java.time.Instant.now()}")
        appendLine()
        appendLine("JVM HEAP")
        appendLine("Used: ${mib(heap.used)} (${percent(heap.used, heap.max)})")
        appendLine("Committed: ${mib(heap.committed)}")
        appendLine("Maximum: ${mib(heap.max)}")
        appendLine("Runtime free in committed heap: ${mib(runtime.freeMemory())}")
        appendLine("Runtime total committed: ${mib(runtime.totalMemory())}")
        appendLine("Runtime maximum: ${mib(runtime.maxMemory())}")
        appendLine()
        appendLine("NON-HEAP MEMORY")
        appendLine("Used: ${mib(nonHeap.used)}")
        appendLine("Committed: ${mib(nonHeap.committed)}")
        appendLine()
        appendLine("MEMORY POOLS")
        pools.forEach { pool ->
            val usage = pool.usage
            val peak = pool.peakUsage
            appendLine("${pool.name} [${pool.type}]")
            appendLine("  Current used: ${usage?.let { mib(it.used) } ?: "N/A"} / ${usage?.let { mib(it.max) } ?: "N/A"}")
            appendLine("  Peak used: ${peak?.let { mib(it.used) } ?: "N/A"}")
            appendLine("  Usage threshold supported: ${pool.isUsageThresholdSupported}")
        }
        appendLine()
        appendLine("GARBAGE COLLECTION")
        var totalCollections = 0L
        var totalCollectionMillis = 0L
        collectors.forEach { gc ->
            appendLine("${gc.name}: count=${gc.collectionCount}, time=${gc.collectionTime} ms")
            if (gc.collectionCount >= 0L) totalCollections += gc.collectionCount
            if (gc.collectionTime >= 0L) totalCollectionMillis += gc.collectionTime
        }
        appendLine("Total reported collections: $totalCollections")
        appendLine("Total reported GC time: $totalCollectionMillis ms")
        appendLine()
        appendLine("CLASS LOADING")
        appendLine("Currently loaded classes: ${classLoading.loadedClassCount}")
        appendLine("Total classes loaded since JVM start: ${classLoading.totalLoadedClassCount}")
        appendLine("Classes unloaded: ${classLoading.unloadedClassCount}")
        appendLine()
        appendLine("DIRECT / MAPPED BUFFER POOLS")
        buffers.forEach { pool ->
            appendLine("${pool.name}: count=${pool.count}, memory=${mib(pool.memoryUsed)}, capacity=${mib(pool.totalCapacity)}")
        }
        appendLine()
        appendLine("INTERPRETATION")
        appendLine("Heap and non-heap values are JVM management-bean snapshots. Buffer pools are reported separately and may overlap native-memory accounting.")
        appendLine("Native OpenGL/driver allocations, per-object retained sizes and a full heap-object histogram are not exposed by this profiler.")
    }
}

private fun compressRasterTexture(source: File, target: File, format: String, quality: Float): String {
    require(source.isFile && source.canRead()) { "Choose a readable raster texture." }
    require(format == "jpg" || format == "png") { "Supported output formats are JPEG and PNG." }
    require(quality in 0.1f..1.0f) { "JPEG quality must be between 0.10 and 1.00." }
    require(target.absoluteFile != source.absoluteFile) { "Output must not overwrite the original texture." }
    val decoded = ImageIO.read(source) ?: error("No installed ImageIO reader can decode this texture.")
    val image = if (format == "jpg") {
        BufferedImage(decoded.width, decoded.height, BufferedImage.TYPE_INT_RGB).also { rgb ->
            val g = rgb.createGraphics()
            try { g.color = java.awt.Color.WHITE; g.fillRect(0, 0, rgb.width, rgb.height); g.drawImage(decoded, 0, 0, null) } finally { g.dispose() }
        }
    } else decoded
    val writer = ImageIO.getImageWritersByFormatName(format).asSequence().firstOrNull()
        ?: error("No ImageIO $format encoder is installed in this runtime.")
    target.parentFile?.mkdirs()
    try {
        ImageIO.createImageOutputStream(target).use { stream ->
            requireNotNull(stream) { "Could not create output image stream." }
            writer.output = stream
            val params = writer.defaultWriteParam
            if (format == "jpg" && params.canWriteCompressed()) {
                params.compressionMode = ImageWriteParam.MODE_EXPLICIT
                params.compressionQuality = quality
            }
            writer.write(null, IIOImage(image, null, null), params)
            stream.flush()
        }
    } finally { writer.dispose() }
    val before = source.length(); val after = target.length()
    val saved = if (before > 0) (100.0 * (before - after) / before) else 0.0
    return buildString {
        appendLine("TEXTURE COMPRESSION REPORT")
        appendLine("Source: ${source.absolutePath}")
        appendLine("Output: ${target.absolutePath}")
        appendLine("Format: ${format.uppercase()}")
        appendLine("Dimensions: ${decoded.width} x ${decoded.height}")
        if (format == "jpg") appendLine("JPEG quality: ${"%.2f".format(quality)}") else appendLine("PNG: lossless re-encoding (compression settings are encoder-default)")
        appendLine("Original size: $before bytes")
        appendLine("Output size: $after bytes")
        appendLine("Size change: ${"%.2f".format(saved)}% ${if (saved >= 0) "smaller" else "larger"}")
        appendLine("Original preserved: true")
        appendLine("Note: JPEG is lossy and transparent pixels are composited onto white; PNG re-encoding is lossless and may not reduce size.")
    }
}

private data class UvPrimitiveData(val mesh: Int, val primitive: Int, val coords: List<Pair<Float, Float>>, val indices: List<Int>, val mode: Int)

private val toolsList = listOf("Tool Manager","Asset Pipeline","3D Model Inspector","Mesh Tools","UV Editor","Material Editor","Shader Editor","Texture Tools","Animation Tools","Rigging Tools","Skeletal Skinning Inspector","Physics Debugger","Collision Visualizer","Scene Profiler","Memory Profiler","GPU Profiler","CPU Profiler","Render Diagnostics","GLTF/GLB Inspector","KTX2/BasisU Inspector","Texture Compression","Model Optimization","Batch Asset Converter","Project Validator","Dependency Analyzer","Log Viewer","Crash Analyzer","System Information","Plugin Manager","Reset Editor Cache")

private fun editorCacheDirectory(projectRoot: File): File = File(projectRoot.canonicalFile, ".devimpact-cache")
private fun inspectEditorCache(projectRoot: File): String {
    val root = projectRoot.canonicalFile; val cache = editorCacheDirectory(root)
    if (!cache.exists()) return "EDITOR CACHE INSPECTION\nProject: " + root.absolutePath + "\nCache: " + cache.absolutePath + "\nStatus: No project editor cache exists.\nNothing needs to be reset."
    require(cache.canonicalFile.parentFile == root && cache.name == ".devimpact-cache") { "Cache path resolves outside the project root; refusing to inspect it." }
    require(cache.isDirectory) { "The editor cache path exists but is not a directory." }
    val files = cache.walkTopDown().filter { it.isFile }.toList()
    val unreadable = files.count { !it.canRead() }; val total = files.sumOf { runCatching { it.length() }.getOrDefault(0L) }
    return buildString { appendLine("EDITOR CACHE INSPECTION"); appendLine("Project: " + root.absolutePath); appendLine("Cache: " + cache.absolutePath); appendLine("Files: " + files.size); appendLine("Directories: " + cache.walkTopDown().count { it.isDirectory }); appendLine("Total size: " + total + " bytes"); appendLine("Unreadable files: " + unreadable); appendLine(); appendLine("Largest files:"); files.sortedByDescending { it.length() }.take(10).forEach { appendLine(it.relativeTo(cache).invariantSeparatorsPath + " — " + it.length() + " bytes") }; appendLine(); appendLine("Only this dedicated .devimpact-cache directory is eligible for reset. Project assets, source files, logs, plugins, Gradle caches and build outputs are not touched.") }
}
private fun resetEditorCache(projectRoot: File): String {
    val root = projectRoot.canonicalFile; val cache = editorCacheDirectory(root)
    if (!cache.exists()) return "EDITOR CACHE RESET\nNo .devimpact-cache directory exists. No files were changed."
    require(cache.canonicalFile.parentFile == root && cache.name == ".devimpact-cache") { "Cache path resolves outside the project root; refusing to delete it." }
    require(cache.isDirectory) { "Cache path is not a directory; refusing to remove it." }
    val filesBefore = cache.walkTopDown().filter { it.isFile }.toList(); val bytesBefore = filesBefore.sumOf { it.length() }
    require(cache.deleteRecursively()) { "Could not completely remove the editor cache." }
    require(!cache.exists()) { "Cache directory still exists after deletion." }
    require(cache.mkdirs() && cache.isDirectory) { "Cache was removed, but its empty directory could not be recreated." }
    return "EDITOR CACHE RESET COMPLETE\nRemoved files: " + filesBefore.size + "\nReclaimed bytes: " + bytesBefore + "\nCache directory recreated: " + cache.absolutePath + "\nProject assets, source files, logs, plugins and build outputs were preserved."
}

private data class ManagedProjectPlugin(val id: String, val name: String, val version: String, val description: String, val enabled: Boolean, val directory: File)
private fun pluginRoot(projectRoot: File) = File(projectRoot, "plugins").canonicalFile
private fun readManagedProjectPlugin(directory: File): ManagedProjectPlugin {
    val manifest = File(directory, "plugin.properties")
    require(manifest.isFile) { "Missing plugin.properties manifest." }
    val p = java.util.Properties(); manifest.inputStream().use { p.load(it) }
    val id = p.getProperty("id", "").trim()
    require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{1,79}").matches(id)) { "Invalid plugin id." }
    require(directory.name == id) { "Plugin directory must match manifest id." }
    val name = p.getProperty("name", "").trim(); val version = p.getProperty("version", "").trim()
    require(name.isNotBlank() && version.isNotBlank()) { "Plugin name and version are required." }
    return ManagedProjectPlugin(id, name, version, p.getProperty("description", ""), p.getProperty("enabled", "false").toBoolean(), directory.canonicalFile)
}
private fun listManagedProjectPlugins(projectRoot: File): List<ManagedProjectPlugin> {
    val root = pluginRoot(projectRoot); if (!root.exists()) return emptyList()
    require(root.isDirectory) { "Project plugins path is not a directory." }
    return root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.mapNotNull { runCatching { readManagedProjectPlugin(it) }.getOrNull() }.sortedBy { it.name.lowercase() }
}
private fun installManagedProjectPlugin(projectRoot: File, archive: File): ManagedProjectPlugin {
    require(archive.isFile && archive.canRead() && archive.extension.equals("zip", true)) { "Select a readable plugin ZIP file." }
    val root = pluginRoot(projectRoot); require(root.exists() || root.mkdirs()) { "Cannot create plugins directory." }
    val staging = File(root, ".install-" + java.util.UUID.randomUUID()).canonicalFile
    var total = 0L; var count = 0
    try {
        require(staging.mkdirs()) { "Cannot create staging directory." }
        java.util.zip.ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break; count++; require(count <= 2000) { "ZIP exceeds 2,000 entries." }
                val name = entry.name.replace('\\', '/')
                require(name.isNotBlank() && !name.startsWith("/") && !Regex("^[A-Za-z]:").containsMatchIn(name) && name.split('/').none { it == ".." || it == "." }) { "Unsafe ZIP entry path: " + entry.name }
                val target = File(staging, name).canonicalFile
                require(target == staging || target.path.startsWith(staging.path + File.separator)) { "ZIP entry escapes staging directory." }
                if (entry.isDirectory) { require(target.mkdirs() || target.isDirectory) { "Cannot create ZIP directory." } }
                else { require(target.parentFile.mkdirs() || target.parentFile.isDirectory) { "Cannot create ZIP subdirectory." }; target.outputStream().buffered().use { out ->
                    val buffer = ByteArray(8192); while (true) { val n = zip.read(buffer); if (n < 0) break; total += n; require(total <= 100L * 1024L * 1024L) { "Extracted plugin exceeds 100 MiB." }; out.write(buffer, 0, n) }
                } }
                zip.closeEntry()
            }
        }
        val manifest = File(staging, "plugin.properties"); require(manifest.isFile) { "ZIP root must contain plugin.properties." }
        val p = java.util.Properties(); manifest.inputStream().use { p.load(it) }
        val pluginId = p.getProperty("id", "").trim(); require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{1,79}").matches(pluginId)) { "Invalid manifest id." }
        require(p.getProperty("name", "").isNotBlank() && p.getProperty("version", "").isNotBlank()) { "Manifest requires name and version." }
        p.setProperty("enabled", "false"); manifest.outputStream().use { p.store(it, "GPlatform managed plugin") }
        val destination = File(root, pluginId).canonicalFile; require(destination.parentFile == root && !destination.exists()) { "Plugin already installed or invalid destination." }
        require(staging.renameTo(destination)) { "Could not finalize plugin installation." }; return readManagedProjectPlugin(destination)
    } catch (e: Throwable) { staging.deleteRecursively(); throw e }
}
private fun setManagedProjectPluginEnabled(plugin: ManagedProjectPlugin, enabled: Boolean): ManagedProjectPlugin {
    val manifest = File(plugin.directory, "plugin.properties"); val p = java.util.Properties(); manifest.inputStream().use { p.load(it) }
    p.setProperty("enabled", enabled.toString()); manifest.outputStream().use { p.store(it, "GPlatform managed plugin") }; return readManagedProjectPlugin(plugin.directory)
}
private fun uninstallManagedProjectPlugin(projectRoot: File, plugin: ManagedProjectPlugin) {
    val root = pluginRoot(projectRoot); val target = plugin.directory.canonicalFile
    require(target.parentFile == root && target.name == plugin.id && target.isDirectory) { "Refusing to remove a path outside the plugins directory." }
    require(target.deleteRecursively()) { "Could not completely remove plugin directory." }
}
private fun managedPluginReport(projectRoot: File, plugins: List<ManagedProjectPlugin>) = buildString {
    appendLine("GPLATFORM PLUGIN MANAGER"); appendLine("Directory: " + pluginRoot(projectRoot).absolutePath)
    appendLine("Installed: " + plugins.size + " | Enabled in registry: " + plugins.count { it.enabled } + " | Disabled: " + plugins.count { !it.enabled })
    plugins.forEach { appendLine(); appendLine(it.name + " (" + it.id + ")"); appendLine("Version: " + it.version); appendLine("State: " + if (it.enabled) "Enabled" else "Disabled"); appendLine("Description: " + it.description) }
    appendLine(); appendLine("ZIP format: plugin.properties at archive root; required id, name, version; optional description.")
    appendLine("Security: rejects ZIP traversal paths; limits extraction to 2,000 entries and 100 MiB.")
    appendLine("Runtime limitation: package install and registry state are implemented; third-party code is not loaded or executed because this engine build has no plugin runtime API.")
}

private fun batchConvertRasterFiles(sources: List<File>, outputDirectory: File, format: String, jpegQuality: Float): String {
    require(sources.isNotEmpty()) { "Select one or more raster files first." }
    require(format in setOf("png", "jpg", "bmp")) { "Output format must be PNG, JPEG or BMP." }
    if (format == "jpg") require(jpegQuality in 0.1f..1.0f) { "JPEG quality must be between 0.10 and 1.00." }
    require(outputDirectory.exists() || outputDirectory.mkdirs()) { "Could not create the output directory." }
    require(outputDirectory.isDirectory && outputDirectory.canWrite()) { "Output location is not a writable directory." }
    val supported = setOf("png", "jpg", "jpeg", "bmp", "gif")
    var converted = 0
    val failures = mutableListOf<String>()
    val results = mutableListOf<String>()
    sources.distinctBy { it.canonicalPath }.forEach { source ->
        try {
            require(source.isFile && source.canRead()) { "Not a readable file." }
            require(source.extension.lowercase() in supported) { "Unsupported input extension: .${source.extension}" }
            val decoded = ImageIO.read(source) ?: error("No installed ImageIO reader can decode this file.")
            val image = when (format) {
                "jpg", "bmp" -> BufferedImage(decoded.width, decoded.height, BufferedImage.TYPE_INT_RGB).also { rgb ->
                    val g = rgb.createGraphics()
                    try { g.color = java.awt.Color.WHITE; g.fillRect(0, 0, rgb.width, rgb.height); g.drawImage(decoded, 0, 0, null) } finally { g.dispose() }
                }
                else -> BufferedImage(decoded.width, decoded.height, BufferedImage.TYPE_INT_ARGB).also { argb ->
                    val g = argb.createGraphics()
                    try { g.drawImage(decoded, 0, 0, null) } finally { g.dispose() }
                }
            }
            val base = source.nameWithoutExtension + "-" + source.extension.lowercase() + "-converted"
            var target = File(outputDirectory, base + "." + format)
            var suffix = 2
            while (target.exists() || target.canonicalFile == source.canonicalFile) {
                target = File(outputDirectory, base + "-" + suffix + "." + format)
                suffix++
            }
            val writer = ImageIO.getImageWritersByFormatName(format).asSequence().firstOrNull() ?: error("No $format encoder is installed.")
            try {
                ImageIO.createImageOutputStream(target).use { stream ->
                    requireNotNull(stream) { "Could not create output stream." }
                    writer.output = stream
                    val params = writer.defaultWriteParam
                    if (format == "jpg" && params.canWriteCompressed()) {
                        params.compressionMode = ImageWriteParam.MODE_EXPLICIT
                        params.compressionQuality = jpegQuality
                    }
                    writer.write(null, IIOImage(image, null, null), params)
                    stream.flush()
                }
            } finally { writer.dispose() }
            converted++
            val delta = if (source.length() > 0L) 100.0 * (source.length() - target.length()) / source.length() else 0.0
            results += "${source.name} -> ${target.name} | ${decoded.width}x${decoded.height} | ${source.length()} -> ${target.length()} bytes | ${"%.2f".format(delta)}% size reduction"
        } catch (error: Exception) {
            failures += "${source.name}: ${error.message ?: error.javaClass.simpleName}"
        }
    }
    return buildString {
        appendLine("BATCH ASSET CONVERSION REPORT")
        appendLine("Input files: ${sources.distinctBy { it.absolutePath }.size}")
        appendLine("Converted: $converted")
        appendLine("Failed: ${failures.size}")
        appendLine("Output format: ${format.uppercase()}")
        appendLine("Output directory: ${outputDirectory.absolutePath}")
        if (format == "jpg") appendLine("JPEG quality: ${"%.2f".format(jpegQuality)}")
        appendLine()
        appendLine("CONVERTED FILES")
        if (results.isEmpty()) appendLine("No files were converted.") else results.forEach { appendLine(it) }
        if (failures.isNotEmpty()) { appendLine(); appendLine("FAILED FILES"); failures.forEach { appendLine(it) } }
        appendLine()
        appendLine("Original files are not modified. Animated GIF inputs are decoded as a single image frame by ImageIO.")
        appendLine("JPEG/BMP output composites transparent pixels onto white; PNG output retains alpha when available.")
    }
}

private fun optimizeGltfContainer(source: File, target: File): String {
    require(source.isFile && source.canRead()) { "Choose a readable .gltf or .glb model." }
    require(source.extension.equals("gltf", true) || source.extension.equals("glb", true)) { "Supported input formats are .gltf and .glb." }
    require(target.absoluteFile != source.absoluteFile) { "Output must not overwrite the original model." }
    val original = source.readBytes()
    require(original.isNotEmpty()) { "Model file is empty." }
    val compactJson: (ByteArray) -> ByteArray = { jsonBytes ->
        val parsed = kotlinx.serialization.json.Json.parseToJsonElement(jsonBytes.toString(Charsets.UTF_8).trimEnd(' ', '\u0000', '\r', '\n', '\t'))
        parsed.toString().toByteArray(Charsets.UTF_8)
    }
    val optimized = if (source.extension.equals("gltf", true)) {
        compactJson(original)
    } else {
        require(original.size >= 20) { "GLB file is truncated." }
        val header = ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN)
        require(header.int == 0x46546C67) { "Invalid GLB magic." }
        require(header.int == 2) { "Only GLB 2.0 is supported." }
        require(header.int == original.size) { "GLB declared length does not match file size." }
        data class Chunk(val type: Int, val bytes: ByteArray)
        val chunks = mutableListOf<Chunk>()
        var offset = 12
        var jsonSeen = false
        while (offset < original.size) {
            require(offset + 8 <= original.size) { "Truncated GLB chunk header." }
            val chunkHeader = ByteBuffer.wrap(original, offset, 8).order(ByteOrder.LITTLE_ENDIAN)
            val length = chunkHeader.int
            val type = chunkHeader.int
            require(length >= 0 && offset.toLong() + 8L + length <= original.size) { "Invalid GLB chunk length." }
            val payload = original.copyOfRange(offset + 8, offset + 8 + length)
            if (type == 0x4E4F534A) {
                require(!jsonSeen && chunks.isEmpty()) { "GLB JSON chunk must appear once and first." }
                jsonSeen = true
                var json = compactJson(payload)
                val paddedLength = (json.size + 3) and -4
                if (paddedLength != json.size) json = json + ByteArray(paddedLength - json.size) { 0x20 }
                chunks += Chunk(type, json)
            } else {
                require(jsonSeen) { "GLB JSON chunk is missing or not first." }
                chunks += Chunk(type, payload)
            }
            offset += 8 + length
        }
        require(jsonSeen) { "GLB JSON chunk not found." }
        val totalLength = 12L + chunks.sumOf { 8L + it.bytes.size }
        require(totalLength <= Int.MAX_VALUE) { "Optimized GLB exceeds the supported 2 GB container limit." }
        val buffer = ByteBuffer.allocate(totalLength.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(0x46546C67); buffer.putInt(2); buffer.putInt(totalLength.toInt())
        chunks.forEach { chunk -> buffer.putInt(chunk.bytes.size); buffer.putInt(chunk.type); buffer.put(chunk.bytes) }
        buffer.array()
    }
    target.parentFile?.mkdirs()
    target.writeBytes(optimized)
    val reduction = if (original.isNotEmpty()) 100.0 * (original.size - optimized.size) / original.size else 0.0
    return buildString {
        appendLine("MODEL OPTIMIZATION REPORT")
        appendLine("Input: ${source.absolutePath}")
        appendLine("Output: ${target.absolutePath}")
        appendLine("Format: ${source.extension.uppercase()}")
        appendLine("Original size: ${original.size} bytes")
        appendLine("Optimized size: ${optimized.size} bytes")
        appendLine("Size reduction: ${"%.2f".format(reduction)}%")
        appendLine("Original preserved: true")
        appendLine("Optimization performed: compacted glTF JSON by removing insignificant whitespace; GLB binary and non-JSON chunks were preserved.")
        appendLine("Geometry, textures, materials, animation data and external resources were not recompressed or altered.")
        if (reduction <= 0.0) appendLine("No size reduction was achieved for this input; the output is still a valid compact-JSON rewrite.")
    }
}

@Composable
internal fun ToolsWorkbenchDialog(projectDirectory: File?, scene: GameObjectSceneDocument, initialTool: String, onDismiss: () -> Unit, onStatus: (String) -> Unit) {
    var tool by remember(initialTool) { mutableStateOf(initialTool) }
    var output by remember { mutableStateOf("Select a tool and press Run / Inspect.") }
    var input by remember { mutableStateOf<File?>(null) }
    var toolSearch by remember { mutableStateOf("") }
    var materialIndex by remember { mutableStateOf("0") }
    var materialRed by remember { mutableStateOf("1.0") }
    var materialGreen by remember { mutableStateOf("1.0") }
    var materialBlue by remember { mutableStateOf("1.0") }
    var materialAlpha by remember { mutableStateOf("1.0") }
    var materialMetallic by remember { mutableStateOf("0.0") }
    var materialRoughness by remember { mutableStateOf("1.0") }
    var shaderSource by remember { mutableStateOf("") }
    var shaderStatus by remember { mutableStateOf("No shader loaded.") }
    var textureWidth by remember { mutableStateOf("512") }
    var textureHeight by remember { mutableStateOf("512") }
    var textureStatus by remember { mutableStateOf("No image texture loaded.") }
    var textureCompressionQuality by remember { mutableStateOf("0.82") }
    var modelOptimizationStatus by remember { mutableStateOf("No model selected.") }
    var batchFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var batchOutputDirectory by remember { mutableStateOf<File?>(null) }
    var batchOutputFormat by remember { mutableStateOf("png") }
    var batchJpegQuality by remember { mutableStateOf("0.85") }
    var animationIndex by remember { mutableStateOf("0") }
    var animationName by remember { mutableStateOf("") }
    var animationStatus by remember { mutableStateOf("No glTF animation file loaded.") }
    var rigNodeIndex by remember { mutableStateOf("0") }
    var rigNodeName by remember { mutableStateOf("") }
    var riggingStatus by remember { mutableStateOf("No glTF rig loaded.") }
    var logSearch by remember { mutableStateOf("") }
    var logLevel by remember { mutableStateOf("ALL") }
    var logContent by remember { mutableStateOf("") }
    var logFilePath by remember { mutableStateOf<File?>(null) }
    var managedPlugins by remember { mutableStateOf<List<ManagedProjectPlugin>>(emptyList()) }
    var selectedPluginId by remember { mutableStateOf<String?>(null) }

    fun chooseFile(): File? {
        val c = JFileChooser().apply { dialogTitle = "Select tool input"; isMultiSelectionEnabled = false }
        return if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
    }
    fun project(): File = requireNotNull(projectDirectory) { "Open a project first." }
    fun refreshManagedProjectPlugins() { runCatching { listManagedProjectPlugins(project()) }.onSuccess { managedPlugins = it; if (selectedPluginId == null || it.none { p -> p.id == selectedPluginId }) selectedPluginId = it.firstOrNull()?.id }.onFailure { output = "Plugin scan failed: " + (it.message ?: it.javaClass.simpleName) } }
    LaunchedEffect(tool) { if (tool == "Plugin Manager") refreshManagedProjectPlugins() }
    fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun inspectModel(f: File): String {
        val b = f.readBytes()
        if (f.extension.equals("glb", true)) {
            require(b.size >= 20) { "Truncated GLB." }
            val h = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            require(h.int == 0x46546C67) { "Invalid GLB magic." }
            val version = h.int
            require(h.int == b.size) { "GLB length mismatch." }
            val jsonLength = h.int
            require(h.int == 0x4E4F534A && jsonLength >= 0 && jsonLength <= b.size - 20) { "Invalid GLB JSON chunk." }
            val json = String(b, 20, jsonLength, Charsets.UTF_8)
            return "GLB v" + version + "\nBytes: " + b.size + "\nJSON chunk: " + jsonLength + "\n" + countFields(json)
        }
        if (f.extension.equals("gltf", true)) {
            val json = b.toString(Charsets.UTF_8)
            require(json.trimStart().startsWith("{")) { "Invalid glTF JSON." }
            return "glTF JSON\nBytes: " + b.size + "\n" + countFields(json)
        }
        return "File: " + f.name + "\nBytes: " + b.size + "\nSHA-256: " + digest(b)
    }
    fun inspectGltfModel(file: File): String {
        require(file.isFile && file.canRead()) { "Select a readable glTF/GLB file." }
        val bytes = file.readBytes()
        require(bytes.isNotEmpty()) { "Model file is empty." }
        val jsonText = if (file.extension.equals("glb", true)) {
            require(bytes.size >= 20) { "GLB file is truncated." }
            val h = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(h.int == 0x46546C67) { "Invalid GLB magic." }
            val version = h.int
            require(version == 2) { "Only GLB version 2 is supported; found $version." }
            require(h.int == bytes.size) { "GLB declared length does not match file size." }
            var json: String? = null
            var offset = 12
            while (offset + 8 <= bytes.size) {
                val chunk = ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN)
                val length = chunk.int
                val type = chunk.int
                require(length >= 0 && offset.toLong() + 8L + length <= bytes.size) { "Invalid GLB chunk length." }
                if (type == 0x4E4F534A && json == null) json = String(bytes, offset + 8, length, Charsets.UTF_8).trimEnd()
                offset += 8 + length
            }
            require(offset == bytes.size) { "Incomplete GLB chunk." }
            requireNotNull(json) { "GLB JSON chunk not found." }
        } else {
            require(file.extension.equals("gltf", true)) { "Supported formats are glTF 2.0 (.gltf) and GLB 2.0 (.glb)." }
            bytes.toString(Charsets.UTF_8)
        }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(jsonText) as? kotlinx.serialization.json.JsonObject ?: error("Invalid glTF JSON root.")
        fun arr(key: String) = root[key] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        fun obj(value: kotlinx.serialization.json.JsonElement?) = value as? kotlinx.serialization.json.JsonObject
        fun value(element: kotlinx.serialization.json.JsonElement?, fallback: String = "n/a") = (element as? kotlinx.serialization.json.JsonPrimitive)?.content ?: fallback
        val meshes = arr("meshes"); val nodes = arr("nodes"); val accessors = arr("accessors")
        val materials = arr("materials"); val textures = arr("textures"); val images = arr("images")
        val buffers = arr("buffers"); val animations = arr("animations"); val skins = arr("skins"); val scenes = arr("scenes")
        val primitiveCount = meshes.sumOf { (obj(it)?.get("primitives") as? kotlinx.serialization.json.JsonArray)?.size ?: 0 }
        val warnings = mutableListOf<String>()
        if (value(obj(root["asset"])?.get("version")) != "2.0") warnings += "Asset version is not glTF 2.0."
        val base = file.canonicalFile.parentFile
        fun checkUri(uri: String, label: String) {
            if (uri.startsWith("data:", true)) return
            val target = runCatching { File(base, java.net.URI(uri).path ?: uri).canonicalFile }.getOrNull()
            if (target == null || !target.toPath().startsWith(base.canonicalFile.toPath()) || !target.isFile) warnings += "$label missing or outside model folder: $uri"
        }
        buffers.forEachIndexed { i, item -> value(obj(item)?.get("uri"), "").takeIf { it.isNotBlank() }?.let { checkUri(it, "Buffer #$i") } }
        images.forEachIndexed { i, item -> value(obj(item)?.get("uri"), "").takeIf { it.isNotBlank() }?.let { checkUri(it, "Image #$i") } }
        fun indexOf(element: kotlinx.serialization.json.JsonElement?): Int? =
            (element as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
        fun validateRef(index: Int?, size: Int, label: String) {
            if (index == null || index !in 0 until size) warnings += "Invalid reference: $label = $index (valid range: 0..${size - 1})."
        }
        val cameras = arr("cameras")
        val samplers = arr("samplers")
        val bufferViews = arr("bufferViews")
        nodes.forEachIndexed { i, item ->
            val n = obj(item)
            indexOf(n?.get("mesh"))?.let { validateRef(it, meshes.size, "nodes[$i].mesh") }
            indexOf(n?.get("skin"))?.let { validateRef(it, skins.size, "nodes[$i].skin") }
            indexOf(n?.get("camera"))?.let { validateRef(it, cameras.size, "nodes[$i].camera") }
            (n?.get("children") as? kotlinx.serialization.json.JsonArray)?.forEach { validateRef(indexOf(it), nodes.size, "nodes[$i].children") }
        }
        meshes.forEachIndexed { mi, item ->
            (obj(item)?.get("primitives") as? kotlinx.serialization.json.JsonArray).orEmpty().forEachIndexed { pi, primitiveElement ->
                val primitive = obj(primitiveElement)
                obj(primitive?.get("attributes"))?.forEach { (semantic, accessor) -> validateRef(indexOf(accessor), accessors.size, "meshes[$mi].primitives[$pi].attributes.$semantic") }
                primitive?.get("indices")?.let { validateRef(indexOf(it), accessors.size, "meshes[$mi].primitives[$pi].indices") }
                primitive?.get("material")?.let { validateRef(indexOf(it), materials.size, "meshes[$mi].primitives[$pi].material") }
                (primitive?.get("targets") as? kotlinx.serialization.json.JsonArray)?.forEachIndexed { ti, target ->
                    obj(target)?.forEach { (semantic, accessor) -> validateRef(indexOf(accessor), accessors.size, "meshes[$mi].primitives[$pi].targets[$ti].$semantic") }
                }
            }
        }
        accessors.forEachIndexed { i, item -> indexOf(obj(item)?.get("bufferView"))?.let { validateRef(it, bufferViews.size, "accessors[$i].bufferView") } }
        bufferViews.forEachIndexed { i, item -> validateRef(indexOf(obj(item)?.get("buffer")), buffers.size, "bufferViews[$i].buffer") }
        root["scene"]?.let { validateRef(indexOf(it), scenes.size, "scene") }
        scenes.forEachIndexed { i, item -> (obj(item)?.get("nodes") as? kotlinx.serialization.json.JsonArray)?.forEach { validateRef(indexOf(it), nodes.size, "scenes[$i].nodes") } }
        (root["textures"] as? kotlinx.serialization.json.JsonArray)?.forEachIndexed { i, item ->
            val texture = obj(item)
            indexOf(texture?.get("source"))?.let { validateRef(it, images.size, "textures[$i].source") }
            indexOf(texture?.get("sampler"))?.let { validateRef(it, samplers.size, "textures[$i].sampler") }
        }
        images.forEachIndexed { i, item -> indexOf(obj(item)?.get("bufferView"))?.let { validateRef(it, bufferViews.size, "images[$i].bufferView") } }
        skins.forEachIndexed { i, item ->
            val skin = obj(item)
            (skin?.get("joints") as? kotlinx.serialization.json.JsonArray)?.forEach { validateRef(indexOf(it), nodes.size, "skins[$i].joints") }
            indexOf(skin?.get("skeleton"))?.let { validateRef(it, nodes.size, "skins[$i].skeleton") }
            indexOf(skin?.get("inverseBindMatrices"))?.let { validateRef(it, accessors.size, "skins[$i].inverseBindMatrices") }
        }
        animations.forEachIndexed { i, item ->
            val animation = obj(item)
            val animationSamplers = animation?.get("samplers") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
            val channels = animation?.get("channels") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
            channels.forEachIndexed { ci, channel ->
                val ch = obj(channel)
                validateRef(indexOf(ch?.get("sampler")), animationSamplers.size, "animations[$i].channels[$ci].sampler")
                indexOf(obj(ch?.get("target"))?.get("node"))?.let { validateRef(it, nodes.size, "animations[$i].channels[$ci].target.node") }
            }
            animationSamplers.forEachIndexed { si, sampler ->
                validateRef(indexOf(obj(sampler)?.get("input")), accessors.size, "animations[$i].samplers[$si].input")
                validateRef(indexOf(obj(sampler)?.get("output")), accessors.size, "animations[$i].samplers[$si].output")
            }
        }
        val requiredExtensions = arr("extensionsRequired").map { value(it, "") }
        val usedExtensions = arr("extensionsUsed").map { value(it, "") }
        val unlistedRequired = requiredExtensions.filterNot { it in usedExtensions }
        if (unlistedRequired.isNotEmpty()) warnings += "extensionsRequired entries missing from extensionsUsed: ${unlistedRequired.joinToString()}."
        val glbBinaryNote = if (file.extension.equals("glb", true) && buffers.any { obj(it)?.get("uri") == null }) {
            "GLB embedded buffer declarations: " + buffers.mapIndexed { i, b -> "[$i]=${value(obj(b)?.get("byteLength"))}" }.joinToString()
        } else "Buffers with URI declarations: " + buffers.count { obj(it)?.get("uri") != null }
        return buildString {
            appendLine("3D MODEL INSPECTION & STRUCTURAL VALIDATION")
            appendLine("File: ${file.name} | ${bytes.size} bytes | SHA-256: ${digest(bytes)}")
            appendLine("glTF version: ${value(obj(root["asset"])?.get("version"))}; generator: ${value(obj(root["asset"])?.get("generator"))}")
            appendLine("Meshes: ${meshes.size} | primitives: $primitiveCount | nodes: ${nodes.size} | scenes: ${scenes.size}")
            appendLine("Accessors: ${accessors.size} | materials: ${materials.size} | textures: ${textures.size} | images: ${images.size}")
            appendLine("Buffers: ${buffers.size} | bufferViews: ${bufferViews.size} | skins: ${skins.size} | animations: ${animations.size}")
            appendLine("Cameras: ${cameras.size} | samplers: ${samplers.size}")
            appendLine("Extensions used: ${usedExtensions.size} | required: ${requiredExtensions.size}")
            appendLine(glbBinaryNote)
            appendLine("MESHES")
            meshes.forEachIndexed { i, item -> val m = obj(item); appendLine("[$i] ${value(m?.get("name"), "Mesh #$i")} — primitives: ${(m?.get("primitives") as? kotlinx.serialization.json.JsonArray)?.size ?: 0}") }
            appendLine("NODES")
            nodes.forEachIndexed { i, item -> val n = obj(item); appendLine("[$i] ${value(n?.get("name"), "Node #$i")} — mesh: ${value(n?.get("mesh"))}, children: ${n?.get("children") ?: "none"}") }
            appendLine("ACCESSORS")
            accessors.forEachIndexed { i, item -> val a = obj(item); appendLine("[$i] type=${value(a?.get("type"))}, count=${value(a?.get("count"))}, componentType=${value(a?.get("componentType"))}") }
            appendLine("MATERIALS / ANIMATIONS")
            materials.forEachIndexed { i, item -> appendLine("Material [$i]: ${value(obj(item)?.get("name"), "Material #$i")}") }
            animations.forEachIndexed { i, item -> appendLine("Animation [$i]: ${value(obj(item)?.get("name"), "Animation #$i")}") }
            appendLine("STRUCTURAL VALIDATION / RESOURCE CHECK")
            val uniqueWarnings = warnings.distinct()
            appendLine("Issues found: ${uniqueWarnings.size}")
            if (uniqueWarnings.isEmpty()) appendLine("No missing/out-of-folder external resources or invalid checked references found.")
            else uniqueWarnings.forEach { appendLine("WARNING: $it") }
            appendLine("Validation scope: JSON structure and checked index references, GLB container framing, and external buffer/image file presence. This does not decode all binary accessor data, validate every extension schema, or render the asset.")
        }
    }

    fun inspectMeshTools(file: File): String {
        require(file.isFile && file.canRead()) { "Select a readable glTF/GLB model." }
        val bytes = file.readBytes()
        val json = if (file.extension.equals("glb", true)) {
            require(bytes.size >= 20) { "Truncated GLB file." }
            val h = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(h.int == 0x46546C67) { "Invalid GLB signature." }
            require(h.int == 2) { "Only GLB 2.0 is supported." }
            require(h.int == bytes.size) { "GLB length mismatch." }
            var offset = 12
            var jsonChunk: String? = null
            while (offset + 8 <= bytes.size) {
                val chunk = ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN)
                val length = chunk.int
                val type = chunk.int
                require(length >= 0 && offset.toLong() + 8L + length <= bytes.size) { "Invalid GLB chunk bounds." }
                if (type == 0x4E4F534A && jsonChunk == null) jsonChunk = String(bytes, offset + 8, length, Charsets.UTF_8).trimEnd()
                offset += 8 + length
            }
            require(offset == bytes.size) { "Incomplete GLB chunk." }
            requireNotNull(jsonChunk) { "GLB JSON chunk missing." }
        } else {
            require(file.extension.equals("gltf", true)) { "Mesh Tools supports glTF 2.0 and GLB 2.0." }
            bytes.toString(Charsets.UTF_8)
        }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(json) as? kotlinx.serialization.json.JsonObject ?: error("Invalid glTF JSON.")
        fun arr(key: String) = root[key] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        fun obj(e: kotlinx.serialization.json.JsonElement?) = e as? kotlinx.serialization.json.JsonObject
        fun int(e: kotlinx.serialization.json.JsonElement?): Int? = (e as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
        fun str(e: kotlinx.serialization.json.JsonElement?, fallback: String = "n/a") = (e as? kotlinx.serialization.json.JsonPrimitive)?.content ?: fallback
        val meshes = arr("meshes")
        val accessors = arr("accessors")
        val materials = arr("materials")
        val nodes = arr("nodes")
        val issues = mutableListOf<String>()
        var primitiveCount = 0
        var vertexCountTotal = 0L
        var triangleCountTotal = 0L
        fun checkRef(index: Int?, size: Int, label: String, mesh: Int, primitive: Int) {
            if (index == null || index !in 0 until size) issues += "ERROR Mesh[$mesh] primitive[$primitive]: $label reference $index is out of range (count=$size)."
        }
        val report = buildString {
            appendLine("MESH TOOLS — GEOMETRY ANALYSIS & VALIDATION")
            appendLine("File: ${file.name} | ${bytes.size} bytes | SHA-256: ${digest(bytes)}")
            appendLine("Meshes: ${meshes.size} | Accessors: ${accessors.size} | Materials: ${materials.size}")
            meshes.forEachIndexed { mi, meshElement ->
                val mesh = obj(meshElement)
                val primitives = mesh?.get("primitives") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
                appendLine()
                appendLine("MESH [$mi] ${str(mesh?.get("name"), "Mesh #$mi")} — ${primitives.size} primitive(s)")
                if (primitives.isEmpty()) issues += "WARNING Mesh[$mi] has no primitives."
                primitives.forEachIndexed { pi, primitiveElement ->
                    primitiveCount++
                    val primitive = obj(primitiveElement)
                    val attributes = obj(primitive?.get("attributes"))
                    val position = int(attributes?.get("POSITION"))
                    val normal = int(attributes?.get("NORMAL"))
                    val uv = int(attributes?.get("TEXCOORD_0"))
                    val indices = int(primitive?.get("indices"))
                    val material = int(primitive?.get("material"))
                    checkRef(position, accessors.size, "POSITION accessor", mi, pi)
                    if (normal != null) checkRef(normal, accessors.size, "NORMAL accessor", mi, pi)
                    if (uv != null) checkRef(uv, accessors.size, "TEXCOORD_0 accessor", mi, pi)
                    if (indices != null) checkRef(indices, accessors.size, "indices accessor", mi, pi)
                    if (material != null) checkRef(material, materials.size, "material", mi, pi)
                    val posAccessor = position?.let { accessors.getOrNull(it) }?.let { obj(it) }
                    val vertices = int(posAccessor?.get("count")) ?: 0
                    val indexAccessor = indices?.let { accessors.getOrNull(it) }?.let { obj(it) }
                    val elements = int(indexAccessor?.get("count")) ?: vertices
                    val mode = int(primitive?.get("mode")) ?: 4
                    val triangles = when (mode) { 4 -> elements / 3; 5, 6 -> maxOf(0, elements - 2); else -> 0 }
                    vertexCountTotal += vertices
                    triangleCountTotal += triangles
                    if (position == null) issues += "ERROR Mesh[$mi] primitive[$pi] has no POSITION attribute."
                    if (vertices == 0) issues += "WARNING Mesh[$mi] primitive[$pi] has no usable vertex count."
                    val topology = when (mode) { 0 -> "POINTS"; 1 -> "LINES"; 2 -> "LINE_LOOP"; 3 -> "LINE_STRIP"; 4 -> "TRIANGLES"; 5 -> "TRIANGLE_STRIP"; 6 -> "TRIANGLE_FAN"; else -> "UNKNOWN($mode)" }
                    appendLine("  Primitive [$pi]: $topology | vertices=$vertices | elements=$elements | estimated triangles=$triangles")
                    appendLine("    POSITION=$position NORMAL=${normal ?: "none"} UV0=${uv ?: "none"} INDICES=${indices ?: "non-indexed"} MATERIAL=${material ?: "default"}")
                    if (posAccessor != null) appendLine("    Bounds: min=${posAccessor["min"] ?: "not stored"} max=${posAccessor["max"] ?: "not stored"}")
                }
            }
            appendLine()
            appendLine("NODE → MESH REFERENCES")
            nodes.forEachIndexed { ni, nodeElement ->
                val node = obj(nodeElement)
                val meshRef = int(node?.get("mesh"))
                if (meshRef != null) {
                    if (meshRef !in meshes.indices) issues += "ERROR Node[$ni] references missing mesh $meshRef."
                    appendLine("Node[$ni] ${str(node?.get("name"), "Node #$ni")} → mesh $meshRef")
                }
            }
            appendLine()
            appendLine("TOTALS: primitives=$primitiveCount | summed vertices=$vertexCountTotal | estimated triangles=$triangleCountTotal")
            appendLine("VALIDATION: ${issues.count { it.startsWith("ERROR") }} error(s), ${issues.count { it.startsWith("WARNING") }} warning(s)")
            if (issues.isEmpty()) appendLine("No mesh/accessor/material/node reference issues detected.")
            else issues.distinct().forEach { appendLine(it) }
            appendLine()
            appendLine("Triangle and vertex totals are estimates from accessor counts; shared accessors can be counted more than once. Mesh payload data is not modified.")
        }
        return report
    }

    fun runUvEditor(file: File): String {
        require(file.isFile && file.canRead()) { "Select a readable glTF/GLB model." }
        val fileBytes = file.readBytes()
        var glbBin: ByteArray? = null
        val jsonText = if (file.extension.equals("glb", true)) {
            require(fileBytes.size >= 20) { "Truncated GLB file." }
            val h = ByteBuffer.wrap(fileBytes).order(ByteOrder.LITTLE_ENDIAN)
            require(h.int == 0x46546C67 && h.int == 2) { "Invalid or unsupported GLB; expected version 2." }
            require(h.int == fileBytes.size) { "GLB length mismatch." }
            var offset = 12
            var json: String? = null
            while (offset + 8 <= fileBytes.size) {
                val chunk = ByteBuffer.wrap(fileBytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN)
                val length = chunk.int
                val type = chunk.int
                require(length >= 0 && offset.toLong() + 8L + length <= fileBytes.size) { "Invalid GLB chunk bounds." }
                if (type == 0x4E4F534A && json == null) json = String(fileBytes, offset + 8, length, Charsets.UTF_8).trimEnd()
                if (type == 0x004E4942 && glbBin == null) glbBin = fileBytes.copyOfRange(offset + 8, offset + 8 + length)
                offset += 8 + length
            }
            require(offset == fileBytes.size) { "Incomplete GLB chunk." }
            requireNotNull(json) { "GLB JSON chunk missing." }
        } else {
            require(file.extension.equals("gltf", true)) { "UV Editor supports glTF 2.0 and GLB 2.0." }
            fileBytes.toString(Charsets.UTF_8)
        }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(jsonText) as? kotlinx.serialization.json.JsonObject ?: error("Invalid glTF JSON.")
        fun arr(e: kotlinx.serialization.json.JsonElement?) = e as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        fun obj(e: kotlinx.serialization.json.JsonElement?) = e as? kotlinx.serialization.json.JsonObject
        fun num(e: kotlinx.serialization.json.JsonElement?, default: Int = 0) = (e as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: default
        fun str(e: kotlinx.serialization.json.JsonElement?) = (e as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
        val buffers = arr(root["buffers"])
        val views = arr(root["bufferViews"])
        val accessors = arr(root["accessors"])
        val meshes = arr(root["meshes"])
        val loadedBuffers = buffers.mapIndexed { index, element ->
            val uri = str(obj(element)?.get("uri"))
            when {
                uri.isBlank() && index == 0 && glbBin != null -> glbBin!!
                uri.startsWith("data:", true) -> {
                    val comma = uri.indexOf(',')
                    require(comma >= 0 && uri.substring(0, comma).contains(";base64")) { "Only base64 data-URI buffers are supported." }
                    java.util.Base64.getDecoder().decode(uri.substring(comma + 1))
                }
                uri.isNotBlank() -> {
                    val target = File(file.canonicalFile.parentFile, java.net.URI(uri).path ?: uri).canonicalFile
                    require(target.toPath().startsWith(file.canonicalFile.parentFile.toPath()) && target.isFile) { "Missing or unsafe buffer URI: $uri" }
                    target.readBytes()
                }
                else -> error("Buffer[$index] has no URI and no GLB BIN chunk.")
            }
        }
        fun readAccessor(index: Int): List<Pair<Float, Float>> {
            val a = obj(accessors.getOrNull(index)) ?: error("UV accessor $index does not exist.")
            require(str(a["type"]) == "VEC2" && num(a["componentType"]) == 5126) { "UV accessor $index must be FLOAT VEC2." }
            require(a["sparse"] == null) { "Sparse UV accessors are not supported yet (accessor $index)." }
            val viewIndex = num(a["bufferView"], -1)
            val view = obj(views.getOrNull(viewIndex)) ?: error("UV accessor $index has no valid bufferView.")
            val bufferIndex = num(view["buffer"], -1)
            val data = loadedBuffers.getOrNull(bufferIndex) ?: error("UV accessor $index references missing buffer.")
            val count = num(a["count"], -1)
            require(count in 1..2_000_000) { "UV accessor $index has invalid or excessive count: $count." }
            val stride = num(view["byteStride"], 8)
            require(stride >= 8) { "Invalid UV byteStride in accessor $index." }
            val start = num(view["byteOffset"]) + num(a["byteOffset"])
            require(start >= 0 && start.toLong() + (count - 1L) * stride + 8L <= data.size) { "UV accessor $index exceeds its buffer." }
            val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            return List(count) { i ->
                val offset = start + i * stride
                b.position(offset)
                b.float to b.float
            }
        }
        fun readIndices(accessorIndex: Int, vertexCount: Int): List<Int> {
            val a = obj(accessors.getOrNull(accessorIndex)) ?: error("Index accessor $accessorIndex missing.")
            require(str(a["type"]) == "SCALAR") { "Index accessor must be SCALAR." }
            val component = num(a["componentType"])
            require(component in setOf(5121, 5123, 5125)) { "Unsupported index component type: $component." }
            val view = obj(views.getOrNull(num(a["bufferView"], -1))) ?: error("Index bufferView missing.")
            val data = loadedBuffers.getOrNull(num(view["buffer"], -1)) ?: error("Index buffer missing.")
            val count = num(a["count"], -1)
            require(count in 1..6_000_000) { "Invalid index count." }
            val bytesPer = when (component) { 5121 -> 1; 5123 -> 2; else -> 4 }
            val start = num(view["byteOffset"]) + num(a["byteOffset"])
            require(start >= 0 && start.toLong() + count.toLong() * bytesPer <= data.size) { "Index accessor exceeds its buffer." }
            val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            return List(count) { i ->
                val off = start + i * bytesPer
                when (component) { 5121 -> data[off].toInt() and 255; 5123 -> b.getShort(off).toInt() and 65535; else -> b.getInt(off) }
            }.also { values -> require(values.all { it in 0 until vertexCount }) { "Index accessor contains out-of-range vertex references." } }
        }
        val primitives = mutableListOf<UvPrimitiveData>()
        val report = StringBuilder()
        var minU = Float.POSITIVE_INFINITY; var minV = Float.POSITIVE_INFINITY
        var maxU = Float.NEGATIVE_INFINITY; var maxV = Float.NEGATIVE_INFINITY
        var outside = 0
        meshes.forEachIndexed { mi, meshElement ->
            val mesh = obj(meshElement)
            arr(mesh?.get("primitives")).forEachIndexed { pi, primitiveElement ->
                val primitive = obj(primitiveElement)
                val attributes = obj(primitive?.get("attributes"))
                val uvAccessor = num(attributes?.get("TEXCOORD_0"), -1)
                if (uvAccessor >= 0) {
                    val coords = readAccessor(uvAccessor)
                    val indexAccessor = num(primitive?.get("indices"), -1)
                    val indices = if (indexAccessor >= 0) readIndices(indexAccessor, coords.size) else coords.indices.toList()
                    val mode = num(primitive?.get("mode"), 4)
                    primitives += UvPrimitiveData(mi, pi, coords, indices, mode)
                    coords.forEach { (u, v) ->
                        minU = minOf(minU, u); minV = minOf(minV, v); maxU = maxOf(maxU, u); maxV = maxOf(maxV, v)
                        if (u < 0f || u > 1f || v < 0f || v > 1f) outside++
                    }
                    report.appendLine("Mesh[$mi] primitive[$pi]: accessor=$uvAccessor, UV vertices=${coords.size}, topology=$mode")
                }
            }
        }
        require(primitives.isNotEmpty()) { "No FLOAT VEC2 TEXCOORD_0 UV sets were found in this model." }
        val allCount = primitives.sumOf { it.coords.size }
        val svg = buildString {
            appendLine("""<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">""")
            appendLine("""<rect width="1024" height="1024" fill="#17191f"/>""")
            for (i in 0..10) {
                val p = 80 + i * 86
                appendLine("""<path d="M $p 80 V 940 M 80 $p H 940" stroke="#343943" stroke-width="1"/>""")
            }
            appendLine("""<rect x="80" y="80" width="860" height="860" fill="none" stroke="#d9dde7" stroke-width="2"/>""")
            primitives.forEach { primitive ->
                if (primitive.mode == 4) {
                    primitive.indices.chunked(3).filter { it.size == 3 }.forEach { tri ->
                        val pts = tri.joinToString(" ") { index ->
                            val (u, v) = primitive.coords[index]
                            "${80 + u * 860f},${940 - v * 860f}"
                        }
                        appendLine("""<polygon points="$pts" fill="#4b9bd8" fill-opacity="0.10" stroke="#67c5ff" stroke-width="1"/>""")
                    }
                }
                primitive.coords.forEach { (u, v) ->
                    val x = 80 + u * 860f; val y = 940 - v * 860f
                    appendLine("""<circle cx="$x" cy="$y" r="2.5" fill="#ffcc66"/>""")
                }
            }
            appendLine("""<text x="80" y="48" fill="#ffffff" font-size="22">UV Layout — TEXCOORD_0</text>""")
            appendLine("</svg>")
        }
        val svgFile = File(file.parentFile, file.nameWithoutExtension + "-uv-layout.svg")
        svgFile.writeText(svg, Charsets.UTF_8)
        return buildString {
            appendLine("UV EDITOR — UV LAYOUT ANALYSIS")
            appendLine("Source: ${file.name}")
            appendLine("UV sets: TEXCOORD_0")
            appendLine("Primitives with UV data: ${primitives.size}")
            appendLine("Total UV coordinates: $allCount")
            appendLine("U range: $minU .. $maxU")
            appendLine("V range: $minV .. $maxV")
            appendLine("Coordinates outside 0..1: $outside")
            appendLine()
            append(report)
            appendLine()
            appendLine("UV layout exported: ${svgFile.absolutePath}")
            appendLine("The SVG contains the UV triangle layout and coordinate points. The source model was not modified.")
            appendLine("Supported UV data: FLOAT VEC2, non-sparse accessors. Additional UV channels and compressed/sparse accessor decoding are not included.")
        }
    }

    fun inspectMaterialFile(file: File): String {
        require(file.isFile && file.canRead() && file.extension.equals("gltf", true)) { "Material Editor currently supports editable glTF 2.0 JSON (.gltf) files." }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(file.readText()) as? kotlinx.serialization.json.JsonObject ?: error("Invalid glTF JSON.")
        val materials = root["materials"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        require(materials.isNotEmpty()) { "This glTF file has no materials to edit." }
        return buildString {
            appendLine("MATERIAL EDITOR — glTF PBR MATERIALS")
            appendLine("File: ${file.name}")
            appendLine("Materials found: ${materials.size}")
            materials.forEachIndexed { index, element ->
                val material = element as? kotlinx.serialization.json.JsonObject
                val pbr = material?.get("pbrMetallicRoughness") as? kotlinx.serialization.json.JsonObject
                appendLine()
                appendLine("[$index] ${(material?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Material $index"}")
                appendLine("  baseColorFactor: ${pbr?.get("baseColorFactor") ?: "[1, 1, 1, 1]"}")
                appendLine("  metallicFactor: ${pbr?.get("metallicFactor") ?: "1.0"}")
                appendLine("  roughnessFactor: ${pbr?.get("roughnessFactor") ?: "1.0"}")
                appendLine("  emissiveFactor: ${material?.get("emissiveFactor") ?: "[0, 0, 0]"}")
                appendLine("  alphaMode: ${material?.get("alphaMode") ?: "\"OPAQUE\""}")
            }
            appendLine()
            appendLine("Edit the material index and PBR values in the controls, then choose Apply Material Changes to write a new glTF file.")
        }
    }

    fun applyGltfMaterial(file: File, index: Int, red: Float, green: Float, blue: Float, alpha: Float, metallic: Float, roughness: Float): File {
        require(file.isFile && file.canRead() && file.extension.equals("gltf", true)) { "Select an editable .gltf file." }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(file.readText()) as? kotlinx.serialization.json.JsonObject ?: error("Invalid glTF JSON.")
        val materials = root["materials"] as? kotlinx.serialization.json.JsonArray ?: error("No materials array exists.")
        require(index in materials.indices) { "Material index $index is out of range (0..${materials.lastIndex})." }
        val values = listOf(red, green, blue, alpha, metallic, roughness)
        require(values.all { it.isFinite() && it in 0f..1f }) { "RGBA, metallic and roughness values must all be between 0 and 1." }
        val originalMaterial = materials[index] as? kotlinx.serialization.json.JsonObject ?: error("Material[$index] is not an object.")
        val originalPbr = originalMaterial["pbrMetallicRoughness"] as? kotlinx.serialization.json.JsonObject ?: kotlinx.serialization.json.JsonObject(emptyMap())
        val updatedPbr = kotlinx.serialization.json.JsonObject(originalPbr.toMutableMap().apply {
            put("baseColorFactor", kotlinx.serialization.json.JsonArray(listOf(red, green, blue, alpha).map { kotlinx.serialization.json.JsonPrimitive(it.toDouble()) }))
            put("metallicFactor", kotlinx.serialization.json.JsonPrimitive(metallic.toDouble()))
            put("roughnessFactor", kotlinx.serialization.json.JsonPrimitive(roughness.toDouble()))
        })
        val updatedMaterial = kotlinx.serialization.json.JsonObject(originalMaterial.toMutableMap().apply { put("pbrMetallicRoughness", updatedPbr) })
        val updatedMaterials = kotlinx.serialization.json.JsonArray(materials.mapIndexed { i, item -> if (i == index) updatedMaterial else item })
        val updatedRoot = kotlinx.serialization.json.JsonObject(root.toMutableMap().apply { put("materials", updatedMaterials) })
        val outputFile = File(file.parentFile, file.nameWithoutExtension + "-materials-edited.gltf")
        require(outputFile.canonicalFile != file.canonicalFile) { "Output must not overwrite the source file." }
        outputFile.writeText(updatedRoot.toString(), Charsets.UTF_8)
        return outputFile
    }


    fun parseAnimationDocument(file: File): kotlinx.serialization.json.JsonObject {
        require(file.isFile && file.canRead()) { "Select a readable .gltf JSON file." }
        require(file.extension.equals("gltf", true)) { "Animation editing currently supports glTF 2.0 JSON (.gltf); GLB binary rewriting is not enabled." }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as? kotlinx.serialization.json.JsonObject
            ?: error("Invalid glTF JSON root.")
        val asset = root["asset"] as? kotlinx.serialization.json.JsonObject
        require((asset?.get("version") as? kotlinx.serialization.json.JsonPrimitive)?.content == "2.0") { "Expected glTF 2.0 asset." }
        return root
    }

    fun inspectGltfSkinning(file: File): String {
        val root = parseAnimationDocument(file)
        val nodes = root["nodes"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val skins = root["skins"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val meshes = root["meshes"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val accessors = root["accessors"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val issues = mutableListOf<String>()
        var skinnedNodes = 0
        var inspectedPrimitives = 0
        var weightedPrimitives = 0
        fun intField(obj: kotlinx.serialization.json.JsonObject?, key: String): Int? =
            (obj?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
        fun accessorDescription(index: Int?, label: String): String {
            if (index == null || index !in accessors.indices) {
                issues += "$label references an invalid accessor."
                return "$label: INVALID accessor $index"
            }
            val accessor = accessors[index] as? kotlinx.serialization.json.JsonObject
            val component = intField(accessor, "componentType")
            val type = (accessor?.get("type") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "?"
            val count = intField(accessor, "count")
            val normalized = (accessor?.get("normalized") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "false"
            return "$label accessor[$index]: componentType=$component type=$type count=$count normalized=$normalized"
        }
        return buildString {
            appendLine("GLTF SKELETAL SKINNING INSPECTION")
            appendLine("File: ${file.name}")
            appendLine("Nodes=${nodes.size} | Skins=${skins.size} | Meshes=${meshes.size} | Accessors=${accessors.size}")
            nodes.forEachIndexed { nodeIndex, element ->
                val node = element as? kotlinx.serialization.json.JsonObject
                val skinIndex = intField(node, "skin")
                val meshIndex = intField(node, "mesh")
                if (skinIndex != null || meshIndex != null) {
                    val nodeName = (node?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Node $nodeIndex"
                    appendLine()
                    appendLine("Node[$nodeIndex] $nodeName mesh=$meshIndex skin=$skinIndex")
                    if (skinIndex != null) {
                        skinnedNodes++
                        if (skinIndex !in skins.indices) issues += "Node[$nodeIndex] references missing skin $skinIndex."
                        else if (meshIndex == null) issues += "Node[$nodeIndex] has a skin but no mesh."
                    }
                    if (meshIndex != null && meshIndex !in meshes.indices) issues += "Node[$nodeIndex] references missing mesh $meshIndex."
                    if (meshIndex != null && meshIndex in meshes.indices) {
                        val primitives = (meshes[meshIndex] as? kotlinx.serialization.json.JsonObject)?.get("primitives") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
                        primitives.forEachIndexed { primitiveIndex, primitiveElement ->
                            inspectedPrimitives++
                            val primitive = primitiveElement as? kotlinx.serialization.json.JsonObject
                            val attrs = primitive?.get("attributes") as? kotlinx.serialization.json.JsonObject
                            val joints0 = intField(attrs, "JOINTS_0")
                            val weights0 = intField(attrs, "WEIGHTS_0")
                            val joints1 = intField(attrs, "JOINTS_1")
                            val weights1 = intField(attrs, "WEIGHTS_1")
                            appendLine("  Primitive[$primitiveIndex]")
                            if (joints0 != null || weights0 != null) {
                                weightedPrimitives++
                                appendLine("    " + accessorDescription(joints0, "JOINTS_0"))
                                appendLine("    " + accessorDescription(weights0, "WEIGHTS_0"))
                                if (joints0 == null || weights0 == null) issues += "Mesh[$meshIndex] primitive[$primitiveIndex] must provide JOINTS_0 and WEIGHTS_0 together."
                                if (joints0 != null && joints0 in accessors.indices && weights0 != null && weights0 in accessors.indices) {
                                    val ja = accessors[joints0] as? kotlinx.serialization.json.JsonObject
                                    val wa = accessors[weights0] as? kotlinx.serialization.json.JsonObject
                                    if ((ja?.get("type") as? kotlinx.serialization.json.JsonPrimitive)?.content != "VEC4") issues += "JOINTS_0 accessor must be VEC4."
                                    if ((wa?.get("type") as? kotlinx.serialization.json.JsonPrimitive)?.content != "VEC4") issues += "WEIGHTS_0 accessor must be VEC4."
                                    if (intField(ja, "count") != intField(wa, "count")) issues += "JOINTS_0 and WEIGHTS_0 accessor counts differ."
                                    val jointComponent = intField(ja, "componentType")
                                    if (jointComponent == null || jointComponent !in setOf(5121, 5123)) issues += "JOINTS_0 componentType must be UNSIGNED_BYTE (5121) or UNSIGNED_SHORT (5123)."
                                    val weightComponent = intField(wa, "componentType")
                                    val weightNormalized = (wa?.get("normalized") as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
                                    if (weightComponent == null || (weightComponent != 5126 && !(weightComponent in setOf(5121,5123) && weightNormalized))) issues += "WEIGHTS_0 must use FLOAT or normalized unsigned integer components."
                                }
                            } else if (skinIndex != null) {
                                issues += "Skinned node[$nodeIndex] mesh primitive[$primitiveIndex] has no JOINTS_0 / WEIGHTS_0 attributes."
                                appendLine("    No skinning vertex attributes found.")
                            } else appendLine("    No skinning attributes on this primitive.")
                            if (joints1 != null || weights1 != null) {
                                appendLine("    " + accessorDescription(joints1, "JOINTS_1"))
                                appendLine("    " + accessorDescription(weights1, "WEIGHTS_1"))
                                if (joints1 == null || weights1 == null) issues += "JOINTS_1 and WEIGHTS_1 must be provided together."
                            }
                        }
                    }
                }
            }
            skins.forEachIndexed { skinIndex, element ->
                val skin = element as? kotlinx.serialization.json.JsonObject
                val joints = skin?.get("joints") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
                appendLine()
                appendLine("Skin[$skinIndex] joint count=${joints.size}")
                joints.forEachIndexed { jointSlot, value ->
                    val nodeIndex = (value as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                    if (nodeIndex == null || nodeIndex !in nodes.indices) issues += "Skin[$skinIndex] joint slot[$jointSlot] references an invalid node."
                }
            }
            appendLine()
            appendLine("Skinned mesh nodes: $skinnedNodes")
            appendLine("Inspected mesh primitives: $inspectedPrimitives")
            appendLine("Primitives containing JOINTS_0 / WEIGHTS_0: $weightedPrimitives")
            appendLine("Detected issues: ${issues.size}")
            if (issues.isEmpty()) appendLine("No structural skinning accessor or node/skin linkage issues detected.")
            else issues.distinct().forEach { appendLine("ISSUE: $it") }
            appendLine("This inspector validates glTF skinning structure and accessor metadata. It does not decode vertex weights or calculate deformed vertex positions.")
        }
    }

    fun inspectGltfRig(file: File): String {
        val root = parseAnimationDocument(file)
        val nodes = root["nodes"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val skins = root["skins"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val meshes = root["meshes"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val accessors = root["accessors"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val issues = mutableListOf<String>()
        val jointNodeIds = mutableSetOf<Int>()
        return buildString {
            appendLine("GLTF RIGGING / SKELETON REPORT")
            appendLine("File: ${file.name}")
            appendLine("Nodes: ${nodes.size} | Skins: ${skins.size} | Meshes: ${meshes.size}")
            skins.forEachIndexed { skinIndex, element ->
                val skin = element as? kotlinx.serialization.json.JsonObject
                val name = (skin?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Skin #$skinIndex"
                val joints = skin?.get("joints") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
                val skeleton = (skin?.get("skeleton") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                val ibm = (skin?.get("inverseBindMatrices") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                appendLine()
                appendLine("[$skinIndex] $name | joints=${joints.size} | skeleton=$skeleton | inverseBindMatrices=$ibm")
                if (joints.isEmpty()) issues += "Skin[$skinIndex] has no joints."
                if (skeleton != null && skeleton !in nodes.indices) issues += "Skin[$skinIndex] references missing skeleton node $skeleton."
                if (ibm != null && ibm !in accessors.indices) issues += "Skin[$skinIndex] references missing inverseBindMatrices accessor $ibm."
                if (ibm == null) issues += "Skin[$skinIndex] has no inverseBindMatrices accessor."
                joints.forEachIndexed { jointIndex, joint ->
                    val node = (joint as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                    if (node == null || node !in nodes.indices) {
                        issues += "Skin[$skinIndex] joint[$jointIndex] references an invalid node."
                    } else {
                        jointNodeIds += node
                        val obj = nodes[node] as? kotlinx.serialization.json.JsonObject
                        val nodeName = (obj?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Node $node"
                        appendLine("  Joint[$jointIndex]: node=$node ($nodeName)")
                    }
                }
            }
            var weightedPrimitives = 0
            meshes.forEachIndexed { meshIndex, meshElement ->
                val primitives = (meshElement as? kotlinx.serialization.json.JsonObject)?.get("primitives") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
                primitives.forEachIndexed { primitiveIndex, primitiveElement ->
                    val attrs = (primitiveElement as? kotlinx.serialization.json.JsonObject)?.get("attributes") as? kotlinx.serialization.json.JsonObject
                    val jointsAttr = attrs?.get("JOINTS_0")
                    val weightsAttr = attrs?.get("WEIGHTS_0")
                    if (jointsAttr != null || weightsAttr != null) {
                        weightedPrimitives++
                        if (jointsAttr == null || weightsAttr == null) issues += "Mesh[$meshIndex] primitive[$primitiveIndex] must provide both JOINTS_0 and WEIGHTS_0."
                        if (jointsAttr != null && weightsAttr != null) appendLine("Skin attributes: mesh[$meshIndex] primitive[$primitiveIndex] JOINTS_0 + WEIGHTS_0 present.")
                    }
                }
            }
            appendLine()
            appendLine("Unique referenced joint nodes: ${jointNodeIds.size}")
            appendLine("Primitives with skin attributes: $weightedPrimitives")
            appendLine("Validation issues: ${issues.size}")
            if (issues.isEmpty()) appendLine("No missing skin/joint/accessor references detected.")
            else issues.forEach { appendLine("ERROR: $it") }
            appendLine("This checks glTF skin metadata and vertex attribute presence; it does not deform or animate the mesh.")
        }
    }

    fun renameGltfJoint(file: File, nodeIndex: Int, newName: String): File {
        require(newName.isNotBlank()) { "Bone name cannot be empty." }
        val root = parseAnimationDocument(file)
        val nodes = root["nodes"] as? kotlinx.serialization.json.JsonArray ?: error("The glTF file contains no nodes array.")
        require(nodeIndex in nodes.indices) { "Node index is outside the nodes array." }
        val node = nodes[nodeIndex] as? kotlinx.serialization.json.JsonObject ?: error("Selected node is invalid.")
        val skins = root["skins"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val isJoint = skins.any { skinElement ->
            val joints = (skinElement as? kotlinx.serialization.json.JsonObject)?.get("joints") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
            joints.any { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() == nodeIndex }
        }
        require(isJoint) { "Selected node is not referenced as a joint by any skin." }
        val renamedNode = kotlinx.serialization.json.JsonObject(node.toMutableMap().apply { put("name", kotlinx.serialization.json.JsonPrimitive(newName.trim())) })
        val updatedNodes = kotlinx.serialization.json.JsonArray(nodes.mapIndexed { i, item -> if (i == nodeIndex) renamedNode else item })
        val updatedRoot = kotlinx.serialization.json.JsonObject(root.toMutableMap().apply { put("nodes", updatedNodes) })
        val out = File(file.parentFile, file.nameWithoutExtension + "-rigging-edited.gltf")
        require(out.canonicalFile != file.canonicalFile) { "Output must not overwrite the source file." }
        out.writeText(updatedRoot.toString(), Charsets.UTF_8)
        return out
    }

    fun inspectGltfAnimations(file: File): String {
        val root = parseAnimationDocument(file)
        val animations = root["animations"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val accessors = root["accessors"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val nodes = root["nodes"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        val issues = mutableListOf<String>()
        return buildString {
            appendLine("GLTF ANIMATION ANALYSIS")
            appendLine("File: ${file.name}")
            appendLine("Animation clips: ${animations.size}")
            appendLine("Nodes: ${nodes.size} | Accessors: ${accessors.size}")
            animations.forEachIndexed { index, element ->
                val clip = element as? kotlinx.serialization.json.JsonObject
                val name = (clip?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Animation #$index"
                val samplers = clip?.get("samplers") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
                val channels = clip?.get("channels") as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
                appendLine()
                appendLine("[$index] $name | samplers=${samplers.size} | channels=${channels.size}")
                channels.forEachIndexed { channelIndex, channelElement ->
                    val channel = channelElement as? kotlinx.serialization.json.JsonObject
                    val sampler = (channel?.get("sampler") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                    val target = channel?.get("target") as? kotlinx.serialization.json.JsonObject
                    val node = (target?.get("node") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                    val path = (target?.get("path") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "unknown"
                    if (sampler == null || sampler !in samplers.indices) issues += "Animation[$index] channel[$channelIndex] has invalid sampler reference."
                    if (node != null && node !in nodes.indices) issues += "Animation[$index] channel[$channelIndex] targets missing node $node."
                    val samplerObject = sampler?.let { samplers.getOrNull(it) as? kotlinx.serialization.json.JsonObject }
                    val inputAccessor = (samplerObject?.get("input") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                    val outputAccessor = (samplerObject?.get("output") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                    if (inputAccessor == null || inputAccessor !in accessors.indices) issues += "Animation[$index] channel[$channelIndex] has invalid input accessor."
                    if (outputAccessor == null || outputAccessor !in accessors.indices) issues += "Animation[$index] channel[$channelIndex] has invalid output accessor."
                    val interpolation = (samplerObject?.get("interpolation") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "LINEAR"
                    val nodeName = node?.let { n -> ((nodes.getOrNull(n) as? kotlinx.serialization.json.JsonObject)?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: "node $node"
                    appendLine("  Channel[$channelIndex]: target=$nodeName ($node), path=$path, sampler=$sampler, interpolation=$interpolation")
                }
            }
            appendLine()
            appendLine("Validation: ${issues.size} issue(s)")
            if (issues.isEmpty()) appendLine("No invalid animation channel, sampler, node or accessor references detected.")
            else issues.forEach { appendLine("ERROR: $it") }
            appendLine("This is glTF animation metadata validation; keyframe payloads are not decoded or played back.")
        }
    }

    fun renameGltfAnimation(file: File, index: Int, newName: String): File {
        require(newName.isNotBlank()) { "Animation name cannot be empty." }
        val root = parseAnimationDocument(file)
        val animations = root["animations"] as? kotlinx.serialization.json.JsonArray ?: error("The glTF file contains no animations array.")
        require(index in animations.indices) { "Animation index $index is out of range (0..${animations.lastIndex})." }
        val clip = animations[index] as? kotlinx.serialization.json.JsonObject ?: error("Selected animation entry is invalid.")
        val renamed = kotlinx.serialization.json.JsonObject(clip.toMutableMap().apply { put("name", kotlinx.serialization.json.JsonPrimitive(newName.trim())) })
        val updated = kotlinx.serialization.json.JsonArray(animations.mapIndexed { i, item -> if (i == index) renamed else item })
        val result = kotlinx.serialization.json.JsonObject(root.toMutableMap().apply { put("animations", updated) })
        val out = File(file.parentFile, file.nameWithoutExtension + "-animations-edited.gltf")
        require(out.canonicalFile != file.canonicalFile) { "Output must not overwrite the source file." }
        out.writeText(result.toString(), Charsets.UTF_8)
        return out
    }

    fun inspectShaderSource(source: String): String {
        require(source.isNotBlank()) { "Shader source is empty." }
        val lines = source.lines()
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (!Regex("""#version\s+\d+""").containsMatchIn(source)) warnings += "No #version directive found."
        if (!Regex("""\bvoid\s+main\s*\(""").containsMatchIn(source)) errors += "Missing void main() entry point."
        val opens = source.count { it == '{' }; val closes = source.count { it == '}' }
        if (opens != closes) errors += "Unbalanced braces: $opens opening and $closes closing."
        val parenOpen = source.count { it == '(' }; val parenClose = source.count { it == ')' }
        if (parenOpen != parenClose) errors += "Unbalanced parentheses: $parenOpen opening and $parenClose closing."
        if (Regex("""\bTODO\b|\bFIXME\b""").containsMatchIn(source)) warnings += "TODO/FIXME markers remain."
        val deprecated = listOf("texture2D", "gl_FragColor", "attribute", "varying")
        deprecated.filter { Regex("""\b$it\b""").containsMatchIn(source) }.forEach { warnings += "Legacy GLSL token: $it." }
        return buildString {
            appendLine("GLSL SHADER SOURCE CHECK")
            appendLine("Lines: ${lines.size}")
            appendLine("Characters: ${source.length}")
            appendLine("Main entry point: ${if (Regex("""\bvoid\s+main\s*\(""").containsMatchIn(source)) "found" else "missing"}")
            appendLine("Brace balance: ${opens - closes}")
            appendLine("Errors: ${errors.size}")
            errors.forEach { appendLine("ERROR: $it") }
            appendLine("Warnings: ${warnings.size}")
            warnings.forEach { appendLine("WARNING: $it") }
            appendLine()
            appendLine("This is a source-level validation, not a GPU compiler or runtime shader test.")
        }
    }

    fun saveShaderSource(file: File, source: String): File {
        require(source.isNotBlank()) { "Shader source is empty." }
        val extension = file.extension.lowercase()
        require(extension in setOf("vert", "frag", "glsl")) { "Use .vert, .frag or .glsl shader files." }
        val outputFile = File(file.parentFile, file.nameWithoutExtension + "-edited." + extension)
        require(outputFile.canonicalFile != file.canonicalFile) { "Output must not overwrite the original shader." }
        outputFile.writeText(source, Charsets.UTF_8)
        return outputFile
    }


    fun readRasterTexture(file: File): BufferedImage {
        require(file.isFile && file.canRead()) { "Texture file is not readable." }
        val image = ImageIO.read(file) ?: error("Unsupported raster image. Supported formats depend on installed ImageIO codecs (PNG/JPEG/BMP/GIF are commonly available).")
        require(image.width > 0 && image.height > 0) { "Invalid image dimensions." }
        return image
    }

    fun inspectRasterTexture(file: File): String {
        val image = readRasterTexture(file)
        val alpha = image.colorModel.hasAlpha()
        val sample = image.getRGB(0, 0)
        val format = file.extension.lowercase()
        return buildString {
            appendLine("RASTER TEXTURE REPORT")
            appendLine("File: ${file.name}")
            appendLine("Format extension: ${format.ifBlank { "unknown" }}")
            appendLine("Dimensions: ${image.width} x ${image.height}")
            appendLine("Pixels: ${image.width.toLong() * image.height}")
            appendLine("Color model: ${image.colorModel}")
            appendLine("Color components: ${image.colorModel.numColorComponents}")
            appendLine("Alpha channel: ${if (alpha) "yes" else "no"}")
            appendLine("Transparency: ${image.colorModel.transparency}")
            appendLine("File size: ${file.length()} bytes")
            appendLine("SHA-256: ${digest(file.readBytes())}")
            appendLine("Top-left pixel ARGB: 0x" + sample.toUInt().toString(16).uppercase())
        }
    }

    fun saveGrayscaleTexture(source: File): File {
        val image = readRasterTexture(source)
        val result = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val argb = image.getRGB(x, y)
            val a = (argb ushr 24) and 255
            val r = (argb ushr 16) and 255
            val g = (argb ushr 8) and 255
            val b = argb and 255
            val gray = (0.2126 * r + 0.7152 * g + 0.0722 * b).toInt().coerceIn(0, 255)
            result.setRGB(x, y, (a shl 24) or (gray shl 16) or (gray shl 8) or gray)
        }
        val out = File(source.parentFile, source.nameWithoutExtension + "-grayscale.png")
        require(ImageIO.write(result, "png", out)) { "PNG writer is unavailable." }
        return out
    }

    fun resizeRasterTexture(source: File, width: Int, height: Int): File {
        require(width in 1..8192 && height in 1..8192) { "Dimensions must be between 1 and 8192 pixels." }
        val image = readRasterTexture(source)
        val result = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = result.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.drawImage(image, 0, 0, width, height, null)
        } finally { graphics.dispose() }
        val out = File(source.parentFile, source.nameWithoutExtension + "-resized.png")
        require(ImageIO.write(result, "png", out)) { "PNG writer is unavailable." }
        return out
    }

    fun runPhysicsDebugger(document: GameObjectSceneDocument): String {
        val colliders = document.objects.filter { it.active && it.collider?.enabled == true }
        val bodies = document.objects.filter { it.active && it.rigidBody != null && !it.rigidBody!!.isKinematic }
        fun extents(obj: com.devimpact.gamestudio.core.GameObject): Triple<Float,Float,Float> {
            val c = requireNotNull(obj.collider); val t = obj.transform
            return when (c.shape) {
                com.devimpact.gamestudio.core.ColliderShape.BOX -> Triple(.5f*t.scale.x,.5f*t.scale.y,.5f*t.scale.z)
                com.devimpact.gamestudio.core.ColliderShape.SPHERE -> Triple(c.radius*t.scale.x,c.radius*t.scale.y,c.radius*t.scale.z)
                com.devimpact.gamestudio.core.ColliderShape.CAPSULE -> Triple(c.radius*t.scale.x,c.height*.5f*t.scale.y,c.radius*t.scale.z)
            }
        }
        val overlaps = mutableListOf<String>()
        for (i in colliders.indices) for (j in i+1 until colliders.size) {
            val a=colliders[i]; val b=colliders[j]; val ea=extents(a); val eb=extents(b)
            val dx=kotlin.math.abs(a.transform.position.x-b.transform.position.x)
            val dy=kotlin.math.abs(a.transform.position.y-b.transform.position.y)
            val dz=kotlin.math.abs(a.transform.position.z-b.transform.position.z)
            if(dx<ea.first+eb.first && dy<ea.second+eb.second && dz<ea.third+eb.third)
                overlaps += "${a.name} <-> ${b.name}: " + if(a.collider!!.isTrigger || b.collider!!.isTrigger) "TRIGGER OVERLAP" else "SOLID AABB OVERLAP CANDIDATE"
        }
        val simulator=com.devimpact.gamestudio.core.GameObjectRuntime3D()
        var simulated=document
        repeat(120) { simulated=simulator.update(simulated,1f/60f) }
        val finalObjects=simulated.objects.associateBy { it.id }
        return buildString {
            appendLine("PHYSICS DEBUGGER REPORT")
            appendLine("Scene objects: ${document.objects.size} | Enabled colliders: ${colliders.size} | Dynamic bodies: ${bodies.size}")
            appendLine("Isolated simulation: 120 fixed steps at 1/60 s (2 seconds)")
            appendLine("The editor scene document is not modified.")
            appendLine()
            appendLine("COLLIDER INVENTORY")
            colliders.forEach { appendLine("${it.name} [${it.id}] shape=${it.collider!!.shape} trigger=${it.collider!!.isTrigger} radius=${it.collider!!.radius} height=${it.collider!!.height}") }
            appendLine()
            appendLine("INITIAL OVERLAPS: ${overlaps.size}")
            if(overlaps.isEmpty()) appendLine("No enabled collider AABB overlaps detected.") else overlaps.forEach { appendLine(it) }
            appendLine()
            appendLine("RIGID BODY SIMULATION")
            if(bodies.isEmpty()) appendLine("No active non-kinematic Rigidbody components found.")
            bodies.forEach { body ->
                val after=finalObjects[body.id]
                val p=after?.transform?.position
                appendLine("${body.name}: mass=${body.rigidBody!!.mass}, gravity=${body.rigidBody!!.useGravity}, initialVelocity=${body.rigidBody!!.linearVelocity}")
                if(p!=null) appendLine("  simulated final position=(${p.x}, ${p.y}, ${p.z})")
            }
            val moved=document.objects.count { before ->
                val after=finalObjects[before.id] ?: return@count false
                val a=before.transform.position; val b=after.transform.position
                kotlin.math.abs(a.x-b.x)+kotlin.math.abs(a.y-b.y)+kotlin.math.abs(a.z-b.z)>0.0001f
            }
            appendLine("Objects moved during isolated simulation: $moved")
            appendLine("Uses the existing fixed-step axis-aligned solver. Rotated SAT, continuous collision detection and live viewport contact overlays are not implemented.")
        }
    }

    fun exportCollisionVisualization(document: GameObjectSceneDocument, target: File): String {
        require(target.extension.equals("png", true)) { "Choose a .png output file." }
        val colliders = document.objects.filter { it.active && it.collider?.enabled == true }
        require(colliders.isNotEmpty()) { "The current scene has no active enabled colliders to visualize." }
        data class Shape(val obj: com.devimpact.gamestudio.core.GameObject, val hx: Float, val hz: Float)
        val shapes = colliders.map { obj ->
            val c = requireNotNull(obj.collider); val t = obj.transform
            val extents = when (c.shape) {
                com.devimpact.gamestudio.core.ColliderShape.BOX -> Pair(.5f*t.scale.x,.5f*t.scale.z)
                com.devimpact.gamestudio.core.ColliderShape.SPHERE -> Pair(c.radius*t.scale.x,c.radius*t.scale.z)
                com.devimpact.gamestudio.core.ColliderShape.CAPSULE -> Pair(c.radius*t.scale.x,c.radius*t.scale.z)
            }
            Shape(obj, extents.first.coerceAtLeast(.01f), extents.second.coerceAtLeast(.01f))
        }
        val overlaps = mutableSetOf<String>()
        for(i in shapes.indices) for(j in i+1 until shapes.size) {
            val a=shapes[i]; val b=shapes[j]
            val dx=kotlin.math.abs(a.obj.transform.position.x-b.obj.transform.position.x)
            val dz=kotlin.math.abs(a.obj.transform.position.z-b.obj.transform.position.z)
            val dy=kotlin.math.abs(a.obj.transform.position.y-b.obj.transform.position.y)
            fun halfY(obj: com.devimpact.gamestudio.core.GameObject): Float {
                val c=obj.collider!!
                return when(c.shape) {
                    com.devimpact.gamestudio.core.ColliderShape.BOX -> .5f*obj.transform.scale.y
                    com.devimpact.gamestudio.core.ColliderShape.SPHERE -> c.radius*obj.transform.scale.y
                    com.devimpact.gamestudio.core.ColliderShape.CAPSULE -> c.height*.5f*obj.transform.scale.y
                }
            }
            val ay=halfY(a.obj); val by=halfY(b.obj)
            if(dx<a.hx+b.hx && dz<a.hz+b.hz && dy<ay+by) overlaps += listOf(a.obj.id,b.obj.id).sorted().joinToString("|")
        }
        val minX=shapes.minOf { it.obj.transform.position.x-it.hx }; val maxX=shapes.maxOf { it.obj.transform.position.x+it.hx }
        val minZ=shapes.minOf { it.obj.transform.position.z-it.hz }; val maxZ=shapes.maxOf { it.obj.transform.position.z+it.hz }
        val image=BufferedImage(1200,800,BufferedImage.TYPE_INT_ARGB)
        val g=image.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON)
            g.color=java.awt.Color(250,250,252); g.fillRect(0,0,1200,800)
            g.color=java.awt.Color(35,39,48); g.font=java.awt.Font("SansSerif",java.awt.Font.BOLD,24)
            g.drawString("COLLISION VISUALIZER — TOP VIEW (X/Z)",32,42)
            g.font=java.awt.Font("SansSerif",java.awt.Font.PLAIN,14)
            g.drawString("Enabled colliders: ${shapes.size} | 3D overlap candidates: ${overlaps.size} | Red = overlap",32,68)
            val left=80.0; val top=110.0; val width=1040.0; val height=600.0
            val spanX=(maxX-minX).toDouble().coerceAtLeast(1.0); val spanZ=(maxZ-minZ).toDouble().coerceAtLeast(1.0)
            val scale=minOf(width/spanX,height/spanZ)
            fun px(x:Float)= (left+width/2.0+(x-(minX+maxX)/2f)*scale).toInt()
            fun py(z:Float)= (top+height/2.0+(z-(minZ+maxZ)/2f)*scale).toInt()
            g.color=java.awt.Color(225,228,234); g.stroke=java.awt.BasicStroke(1f)
            for(k in 0..10) { val x=(left+k*width/10).toInt(); val y=(top+k*height/10).toInt(); g.drawLine(x,top.toInt(),x,(top+height).toInt()); g.drawLine(left.toInt(),y,(left+width).toInt(),y) }
            g.color=java.awt.Color(100,105,115); g.drawRect(left.toInt(),top.toInt(),width.toInt(),height.toInt())
            shapes.forEach { shape ->
                val o=shape.obj; val c=o.collider!!
                val x1=px(o.transform.position.x-shape.hx); val x2=px(o.transform.position.x+shape.hx)
                val y1=py(o.transform.position.z-shape.hz); val y2=py(o.transform.position.z+shape.hz)
                val x=minOf(x1,x2); val y=minOf(y1,y2); val w=kotlin.math.abs(x2-x1).coerceAtLeast(4); val h=kotlin.math.abs(y2-y1).coerceAtLeast(4)
                val key=shapes.filter { it.obj.id!=o.id }.any { other ->
                    val dx=kotlin.math.abs(o.transform.position.x-other.obj.transform.position.x)
                    val dz=kotlin.math.abs(o.transform.position.z-other.obj.transform.position.z)
                    val dy=kotlin.math.abs(o.transform.position.y-other.obj.transform.position.y)
                    fun halfY(obj: com.devimpact.gamestudio.core.GameObject): Float {
                        val component=obj.collider!!
                        return when(component.shape) {
                            com.devimpact.gamestudio.core.ColliderShape.BOX -> .5f*obj.transform.scale.y
                            com.devimpact.gamestudio.core.ColliderShape.SPHERE -> component.radius*obj.transform.scale.y
                            com.devimpact.gamestudio.core.ColliderShape.CAPSULE -> component.height*.5f*obj.transform.scale.y
                        }
                    }
                    val oy=halfY(other.obj)
                    val thisY=halfY(o)
                    dx<shape.hx+other.hx && dz<shape.hz+other.hz && dy<thisY+oy
                }
                g.color=when { key -> java.awt.Color(210,55,55,65); c.isTrigger -> java.awt.Color(35,130,210,45); else -> java.awt.Color(35,155,95,45) }
                g.fillRect(x,y,w,h)
                g.color=when { key -> java.awt.Color(190,35,35); c.isTrigger -> java.awt.Color(25,105,190); else -> java.awt.Color(25,125,75) }
                g.stroke=java.awt.BasicStroke(2f,java.awt.BasicStroke.CAP_BUTT,java.awt.BasicStroke.JOIN_MITER,10f,if(c.isTrigger) floatArrayOf(7f,5f) else null,0f)
                g.drawRect(x,y,w,h)
                g.font=java.awt.Font("SansSerif",java.awt.Font.PLAIN,12)
                g.drawString(o.name.take(28),x,y-5)
            }
            g.color=java.awt.Color(55,60,70); g.font=java.awt.Font("SansSerif",java.awt.Font.PLAIN,13)
            g.drawString("Green: solid collider    Blue dashed: trigger    Red: 3D overlap candidate",32,755)
            g.drawString("Top-down projection. Shapes are represented by their axis-aligned X/Z bounds.",32,777)
        } finally { g.dispose() }
        require(ImageIO.write(image,"png",target)) { "PNG encoder is unavailable." }
        return "COLLISION VISUALIZATION EXPORTED\nFile: ${target.absolutePath}\nEnabled colliders: ${shapes.size}\n3D overlap candidates: ${overlaps.size}\nThe image shows top-down X/Z bounds; red outlines identify colliders participating in a 3D AABB overlap. Original scene data was not modified."
    }

    fun profileScene(document: GameObjectSceneDocument): String {
        val objects = document.objects
        val ids = objects.map { it.id }.toSet()
        val active = objects.filter { it.active }
        val componentCounts = listOf(
            "Meshes" to objects.count { it.mesh != null },
            "Mesh filters" to objects.count { it.meshFilter != null },
            "Mesh renderers" to objects.count { it.meshRenderer != null },
            "Materials" to objects.count { it.material != null },
            "Cameras" to objects.count { it.camera != null },
            "Lights" to objects.count { it.light != null },
            "Terrains" to objects.count { it.terrain != null },
            "Colliders" to objects.count { it.collider != null },
            "Rigid bodies" to objects.count { it.rigidBody != null },
            "Animators" to objects.count { it.animator != null },
            "Scripts" to objects.count { it.script != null },
            "Audio sources" to objects.count { it.audioSource != null },
            "Particle systems" to objects.count { it.particleSystem != null },
            "Character controllers" to objects.count { it.character != null }
        )
        val dangling = objects.filter { it.parentId != null && it.parentId !in ids }
        val duplicateNames = objects.groupBy { it.name }.filterValues { it.size > 1 }
        fun depthOf(obj: com.devimpact.gamestudio.core.GameObject): Int {
            var parent = obj.parentId
            var depth = 0
            val visited = mutableSetOf(obj.id)
            while (parent != null && parent in ids && visited.add(parent) && depth <= objects.size) {
                depth++
                parent = objects.firstOrNull { it.id == parent }?.parentId
            }
            return depth
        }
        val depths = objects.map { depthOf(it) }
        val activeRenderables = active.count { (it.mesh != null || it.meshFilter != null) && it.meshRenderer?.enabled != false }
        val particleCapacity = active.sumOf { it.particleSystem?.capacity ?: 0 }
        val emissionRate = active.sumOf { (it.particleSystem?.emissionRate ?: 0f).toDouble() }
        val keyframes = objects.sumOf { it.animator?.keyframes?.size ?: 0 }
        val disabledRenderers = objects.count { it.meshRenderer?.enabled == false }
        val nonUnitScale = active.count {
            kotlin.math.abs(it.transform.scale.x-1f)>0.001f ||
            kotlin.math.abs(it.transform.scale.y-1f)>0.001f ||
            kotlin.math.abs(it.transform.scale.z-1f)>0.001f
        }
        val typeCounts = objects.groupingBy { it.type.name }.eachCount().toSortedMap()
        val minX = active.minOfOrNull { it.transform.position.x }
        val maxX = active.maxOfOrNull { it.transform.position.x }
        val minY = active.minOfOrNull { it.transform.position.y }
        val maxY = active.maxOfOrNull { it.transform.position.y }
        val minZ = active.minOfOrNull { it.transform.position.z }
        val maxZ = active.maxOfOrNull { it.transform.position.z }
        return buildString {
            appendLine("SCENE PROFILER REPORT")
            appendLine("Scene format version: ${document.formatVersion}")
            appendLine("Total objects: ${objects.size} | Active: ${active.size} | Inactive: ${objects.size-active.size}")
            appendLine("Estimated active renderable objects: $activeRenderables")
            appendLine()
            appendLine("OBJECT TYPE DISTRIBUTION")
            if(typeCounts.isEmpty()) appendLine("No objects in scene.") else typeCounts.forEach { (name,n) -> appendLine("$name: $n") }
            appendLine()
            appendLine("COMPONENT INVENTORY")
            componentCounts.forEach { (name,n) -> appendLine("$name: $n") }
            appendLine()
            appendLine("SCENE COMPLEXITY INDICATORS")
            appendLine("Configured active particle capacity: $particleCapacity")
            appendLine("Configured active particle emission/sec: ${"%.2f".format(emissionRate)}")
            appendLine("Animator keyframes: $keyframes")
            appendLine("Active objects with non-unit scale: $nonUnitScale")
            appendLine("Disabled mesh renderers: $disabledRenderers")
            appendLine()
            appendLine("HIERARCHY")
            appendLine("Root objects: ${objects.count { it.parentId == null }}")
            appendLine("Maximum parent depth: ${depths.maxOrNull() ?: 0}")
            appendLine("Missing parent references: ${dangling.size}")
            dangling.forEach { appendLine("MISSING PARENT: ${it.name} -> ${it.parentId}") }
            appendLine("Duplicate names: ${duplicateNames.size}")
            duplicateNames.forEach { (name,items) -> appendLine("DUPLICATE NAME: $name (${items.size} objects)") }
            appendLine()
            appendLine("ACTIVE OBJECT POSITION BOUNDS")
            if(minX == null) appendLine("No active objects.") else {
                appendLine("X: ${"%.3f".format(minX)} .. ${"%.3f".format(maxX)}")
                appendLine("Y: ${"%.3f".format(minY)} .. ${"%.3f".format(maxY)}")
                appendLine("Z: ${"%.3f".format(minZ)} .. ${"%.3f".format(maxZ)}")
            }
            appendLine()
            appendLine("These are scene-document metrics and workload indicators, not live FPS, CPU samples, GPU timings or VRAM measurements.")
        }
    }

    fun inspectKtx2(file: File): String {
        require(file.isFile && file.canRead()) { "Select a readable KTX2 file." }
        require(file.extension.equals("ktx2", true)) { "KTX2 Inspector accepts .ktx2 files only." }
        val bytes = file.readBytes()
        require(bytes.size >= 80) { "KTX2 file is shorter than the 80-byte header." }
        val id = byteArrayOf(0xAB.toByte(), 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, 0xBB.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)
        require(id.indices.all { bytes[it] == id[it] }) { "Invalid KTX2 file identifier." }
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun u32(offset: Int): Long = b.getInt(offset).toLong() and 0xffffffffL
        fun range(offset: Long, length: Long, label: String) { require(offset >= 0 && length >= 0 && offset <= bytes.size.toLong() && length <= bytes.size.toLong() - offset) { "$label range exceeds file bounds." } }
        val vk = u32(12); val type = u32(16); val w = u32(20); val h = u32(24); val d = u32(28)
        val layers = u32(32); val faces = u32(36); val levels = u32(40); val scheme = u32(44)
        val dfdOffset = u32(48); val dfdLength = u32(52); val kvdOffset = u32(56); val kvdLength = u32(60)
        val sgdOffset = b.getLong(64); val sgdLength = b.getLong(72)
        require(w > 0 && faces in setOf(1L, 6L) && levels in 1L..32L) { "Invalid KTX2 dimensions, face count or mip count." }
        require(type in setOf(1L, 2L, 4L) && scheme in 0L..3L) { "Invalid typeSize or unknown supercompression scheme." }
        require(80L + levels * 24L <= bytes.size.toLong()) { "Truncated KTX2 level index." }
        range(dfdOffset, dfdLength, "DFD"); if (kvdLength > 0) range(kvdOffset, kvdLength, "KVD"); if (sgdLength > 0) range(sgdOffset, sgdLength, "SGD")
        require(dfdLength >= 16) { "KTX2 Data Format Descriptor is missing or too short." }
        val dfdTotal = u32(dfdOffset.toInt()); require(dfdTotal in 16L..dfdLength) { "DFD totalSize is inconsistent." }
        val colorModel = bytes[dfdOffset.toInt() + 12].toInt() and 255
        val model = when (colorModel) { 163 -> "Basis Universal ETC1S"; 166 -> "Basis Universal UASTC"; else -> "DFD model $colorModel" }
        val schemeName = when (scheme) { 0L -> "None"; 1L -> "BasisLZ"; 2L -> "Zstandard"; 3L -> "ZLIB"; else -> "Unknown" }
        val warnings = mutableListOf<String>()
        if (vk == 0L && scheme == 0L) warnings += "Undefined VkFormat without supercompression."
        if (scheme == 1L && sgdLength == 0L) warnings += "BasisLZ stream has no declared SGD."
        val levelLines = mutableListOf<String>(); var total = 0L; var rawTotal = 0L
        for (i in 0 until levels.toInt()) {
            val pos = 80 + i * 24; val off = b.getLong(pos); val len = b.getLong(pos + 8); val raw = b.getLong(pos + 16)
            range(off, len, "Mip level $i"); require(len > 0 && raw >= 0) { "Invalid mip level lengths at index $i." }
            total += len; rawTotal += raw; levelLines += "Level $i: offset=$off, bytes=$len, uncompressed=$raw"
        }
        return buildString {
            appendLine("KTX2 / BASIS UNIVERSAL INSPECTION")
            appendLine("File: ${file.name} | Bytes: ${bytes.size} | SHA-256: ${digest(bytes)}")
            appendLine("Dimensions: ${w} x ${h} x ${d} | layers=$layers | faces=$faces | mip levels=$levels")
            appendLine("VkFormat: $vk | typeSize=$type | supercompression=$schemeName ($scheme)")
            appendLine("DFD: offset=$dfdOffset length=$dfdLength totalSize=$dfdTotal | color model=$model")
            appendLine("KVD: offset=$kvdOffset length=$kvdLength | SGD: offset=$sgdOffset length=$sgdLength")
            appendLine("Mip payload bytes=$total | declared uncompressed bytes=$rawTotal")
            levelLines.forEach { appendLine(it) }
            appendLine("Issues: ${warnings.size}"); warnings.forEach { appendLine("WARNING: $it") }
            appendLine("Scope: validates KTX2 identifier, header, DFD and declared metadata/mip ranges. It does not decode/transcode Basis payloads or fully validate KVD/SGD internals.")
        }
    }
    fun run(): String { return when (tool) {
        "Tool Manager" -> "TOOL MANAGER\nRegistered tools: " + toolsList.size + "\nProject: " + (projectDirectory?.name ?: "Not open") + "\nScene objects: " + scene.objects.size + "\nChoose a tool from the searchable catalog to open its workspace."
        "System Information" -> captureSystemInformation(project())
        "Memory Profiler" -> captureMemoryProfile()
        "CPU Profiler" -> captureCpuProfileReport()
        "GPU Profiler" -> captureGpuProfileReport()
        "Scene Profiler" -> profileScene(scene)
        "Physics Debugger" -> runPhysicsDebugger(scene)
        "Collision Visualizer" -> "Collision Visualizer workspace: use Export Collision Map to generate a PNG image of enabled scene colliders and overlap candidates."
        "Render Diagnostics" -> captureRenderDiagnosticsReport()
        "Asset Pipeline" -> {
            val d = project().canonicalFile
            val root = ProjectAssetPipeline.root(d).canonicalFile
            val files = root.walkTopDown().filter { it.isFile && it.canRead() }.filter {
                !it.name.endsWith(".asset.json") && !it.name.endsWith(".texture.json") && !it.name.endsWith(".audio.json")
            }.toList()
            val manifests = files.count { File(it.parentFile, it.name + ".asset.json").isFile }
            val empty = files.filter { it.length() == 0L }
            val large = files.filter { it.length() >= 10L * 1024 * 1024 }
            buildString {
                appendLine("ASSET PIPELINE SCAN")
                appendLine("Project: " + d.name)
                appendLine("Asset root: " + root.absolutePath)
                appendLine("Assets: " + files.size)
                appendLine("Total size: " + files.sumOf { it.length() } + " bytes")
                appendLine("Manifest coverage: $manifests / " + files.size)
                appendLine("Empty files: " + empty.size)
                empty.forEach { appendLine("EMPTY: " + it.relativeTo(d).invariantSeparatorsPath) }
                appendLine("Large files (>= 10 MiB): " + large.size)
                large.forEach { appendLine("LARGE: " + it.relativeTo(d).invariantSeparatorsPath + " (" + it.length() + " bytes)") }
                appendLine()
                appendLine("BY TYPE")
                files.groupBy { it.extension.lowercase().ifBlank { "[no extension]" } }.toSortedMap()
                    .forEach { (ext, group) -> appendLine("$ext: " + group.size + " files, " + group.sumOf { it.length() } + " bytes") }
                appendLine()
                appendLine("Available actions: Import Assets, Reimport All, Dependencies, Optimize.")
            }
        }
        "Project Validator" -> {
            val d = project().canonicalFile
            data class Finding(val severity: String, val path: String, val message: String)
            val findings = mutableListOf<Finding>()
            fun add(severity: String, file: File?, message: String) {
                val path = file?.let { runCatching { it.canonicalFile.relativeTo(d).invariantSeparatorsPath }.getOrDefault(it.path) } ?: "."
                findings += Finding(severity, path, message)
            }
            if (!d.isDirectory) error("The selected project directory does not exist.")
            if (!File(d, ".devimpact-game-project").isFile) add("ERROR", null, "Missing .devimpact-game-project marker.")
            val marker = File(d, ".devimpact-game-project")
            if (marker.isFile && runCatching { marker.readText(Charsets.UTF_8).isBlank() }.getOrDefault(true)) add("WARNING", marker, "Project marker is empty.")
            val workingSpec = File(d, "specifications/working-copy.txt")
            if (!workingSpec.isFile) add("ERROR", workingSpec, "Missing working specification file.")
            else if (runCatching { workingSpec.readText(Charsets.UTF_8).isBlank() }.getOrDefault(true)) add("WARNING", workingSpec, "Working specification is empty.")
            val settings = File(d, ".devimpact/settings.properties")
            if (settings.exists()) {
                if (!settings.isFile) add("ERROR", settings, "Project settings path is not a regular file.")
                else runCatching { java.util.Properties().apply { settings.inputStream().use(::load) } }
                    .onFailure { add("ERROR", settings, "Cannot parse project settings: " + (it.message ?: it.javaClass.simpleName)) }
            }
            val scenesRoot = File(d, "scenes")
            val sceneFiles = if (scenesRoot.isDirectory) scenesRoot.walkTopDown().filter { it.isFile && it.extension.equals("json", true) }.toList() else emptyList()
            if (!scenesRoot.isDirectory) add("WARNING", scenesRoot, "No scenes directory exists; create or save a scene before building a playable project.")
            else if (sceneFiles.isEmpty()) add("WARNING", scenesRoot, "No JSON scene files were found.")
            sceneFiles.forEach { file ->
                try {
                    val document = com.devimpact.gamestudio.core.GameObjectSceneStore.readDocument(file)
                    val ids = document.objects.groupingBy { it.id }.eachCount()
                    ids.filterValues { it > 1 }.keys.forEach { objectId -> add("ERROR", file, "Duplicate GameObject id: $objectId") }
                    val byId = document.objects.associateBy { it.id }
                    document.objects.filter { it.parentId != null && it.parentId !in byId }
                        .forEach { obj -> add("ERROR", file, "Object '" + obj.name + "' references missing parent '" + obj.parentId + "'.") }
                    document.objects.forEach { obj ->
                        val visited = mutableSetOf<String>()
                        var cursor: String? = obj.id
                        while (cursor != null && cursor in byId) {
                            if (!visited.add(cursor)) {
                                add("ERROR", file, "Hierarchy cycle detected from object '" + obj.name + "' (id " + obj.id + ").")
                                break
                            }
                            cursor = byId[cursor]?.parentId
                        }
                        if (obj.rigidBody != null && obj.collider == null) add("ERROR", file, "Object '" + obj.name + "' has a Rigidbody without a Collider.")
                        if (obj.type in setOf(com.devimpact.gamestudio.core.GameObjectType.CUBE, com.devimpact.gamestudio.core.GameObjectType.SPHERE, com.devimpact.gamestudio.core.GameObjectType.PLANE, com.devimpact.gamestudio.core.GameObjectType.CYLINDER, com.devimpact.gamestudio.core.GameObjectType.CAPSULE, com.devimpact.gamestudio.core.GameObjectType.CHARACTER, com.devimpact.gamestudio.core.GameObjectType.TERRAIN) && obj.mesh == null) add("ERROR", file, "Mesh object '" + obj.name + "' has no Mesh component.")
                        if (obj.type == com.devimpact.gamestudio.core.GameObjectType.CAMERA && obj.camera == null) add("ERROR", file, "Camera object '" + obj.name + "' has no Camera component.")
                        if (obj.type == com.devimpact.gamestudio.core.GameObjectType.LIGHT && obj.light == null) add("ERROR", file, "Light object '" + obj.name + "' has no Light component.")
                        if (obj.type == com.devimpact.gamestudio.core.GameObjectType.TERRAIN && obj.terrain == null) add("ERROR", file, "Terrain object '" + obj.name + "' has no Terrain component.")
                        if (obj.type == com.devimpact.gamestudio.core.GameObjectType.PARTICLE_SYSTEM && obj.particleSystem == null) add("ERROR", file, "Particle System '" + obj.name + "' has no Particle System component.")
                        val audioPath = obj.audioSource?.filePath?.trim().orEmpty()
                        if (audioPath.isNotEmpty()) {
                            val audioFile = File(d, audioPath).canonicalFile
                            if (!audioFile.toPath().startsWith(d.toPath())) add("ERROR", file, "Audio Source '" + obj.name + "' references a path outside the project.")
                            else if (!audioFile.isFile) add("WARNING", file, "Audio Source '" + obj.name + "' references missing file '" + audioPath + "'.")
                        }
                    }
                    val cameras = document.objects.count { it.active && it.camera?.primary == true }
                    if (cameras == 0) add("WARNING", file, "No active primary camera is configured for this scene.")
                    if (cameras > 1) add("WARNING", file, "Multiple active primary cameras are configured (" + cameras + ").")
                } catch (e: Exception) {
                    add("ERROR", file, "Scene could not be decoded or validated: " + (e.message ?: e.javaClass.simpleName))
                }
            }
            val assetRoot = File(d, "assets")
            if (assetRoot.exists() && !assetRoot.isDirectory) add("ERROR", assetRoot, "Assets path exists but is not a directory.")
            else if (assetRoot.isDirectory) {
                assetRoot.walkTopDown().filter { it.isFile }.forEach { asset ->
                    if (asset.length() == 0L) add("WARNING", asset, "Asset file is empty (0 bytes).")
                    if (!asset.canRead()) add("ERROR", asset, "Asset file cannot be read.")
                }
            }
            val projectFiles = d.walkTopDown().onEnter { it.name !in setOf(".git", ".gradle", "build", ".devimpact-cache") }.filter { it.isFile }.toList()
            val modelFiles = projectFiles.filter { it.extension.lowercase() in setOf("gltf", "glb") }
            modelFiles.forEach { model ->
                runCatching { inspectModel(model) }.onFailure { error ->
                    add("ERROR", model, "glTF/GLB model validation failed: " + (error.message ?: error.javaClass.simpleName))
                }
            }
            val scriptFiles = projectFiles.filter { it.extension.equals("d3script", true) }
            scriptFiles.forEach { script ->
                runCatching {
                    require(script.canRead()) { "Script file cannot be read." }
                    require(script.readText(Charsets.UTF_8).isNotBlank()) { "Script file is empty." }
                }.onFailure { error -> add("ERROR", script, "Script validation failed: " + (error.message ?: error.javaClass.simpleName)) }
            }
            val shaderFiles = projectFiles.filter { it.extension.lowercase() in setOf("glsl", "vert", "frag") }
            shaderFiles.forEach { shader ->
                runCatching {
                    val source = shader.readText(Charsets.UTF_8)
                    require(source.isNotBlank()) { "Shader source is empty." }
                    var depth = 0
                    source.forEach { char -> if (char == '{') depth++ else if (char == '}') { depth--; require(depth >= 0) { "Unexpected closing brace." } } }
                    require(depth == 0) { "Unbalanced shader braces." }
                    require(Regex("\\bvoid\\s+main\\s*\\(").containsMatchIn(source)) { "Shader has no void main() entry point." }
                }.onFailure { error -> add("ERROR", shader, "Shader source validation failed: " + (error.message ?: error.javaClass.simpleName)) }
            }
            projectFiles.forEach { file ->
                runCatching {
                    val canonical = file.canonicalFile.toPath()
                    require(canonical.startsWith(d.toPath())) { "File resolves outside the project directory (possible symbolic-link escape)." }
                }.onFailure { error -> add("ERROR", file, "Project boundary check failed: " + (error.message ?: error.javaClass.simpleName)) }
            }
                        val errors = findings.count { it.severity == "ERROR" }
            val warnings = findings.count { it.severity == "WARNING" }
            buildString {
                appendLine("PROJECT VALIDATION REPORT")
                appendLine("Project: " + d.absolutePath)
                appendLine("Scanned scenes: " + sceneFiles.size)
                appendLine("Scanned glTF/GLB models: " + modelFiles.size)
                appendLine("Scanned scripts: " + scriptFiles.size)
                appendLine("Scanned shaders: " + shaderFiles.size)
                appendLine("Project files checked for path escapes: " + projectFiles.size)
                appendLine("Errors: " + errors)
                appendLine("Warnings: " + warnings)
                appendLine("Result: " + if (errors == 0) "PASS (no blocking structural errors)" else "FAIL (fix errors before building)")
                appendLine()
                if (findings.isEmpty()) appendLine("No structural issues found.")
                else findings.forEach { appendLine("[" + it.severity + "] " + it.path + ": " + it.message) }
                appendLine()
                appendLine("Checks performed: project marker, working specification, settings syntax, scene JSON decoding, duplicate object IDs, parent references and hierarchy cycles, required object components, primary cameras, Audio Source file paths, asset readability/empty files, glTF/GLB model parsing, non-empty D3 scripts, shader entry points and brace balance, and canonical project-boundary checks.")
            }
        }
        "Dependency Analyzer" -> {
            val root = project().canonicalFile
            data class Edge(val source: File, val raw: String, val target: File, val line: Int, val kind: String)
            val ignored = setOf(".git", ".gradle", "build", ".devimpact-cache")
            val files = root.walkTopDown().onEnter { it == root || it.name !in ignored }.filter { it.isFile }.toList()
            val known = files.map { it.canonicalFile }.toSet()
            val edges = mutableListOf<Edge>()
            val outside = mutableListOf<String>()
            val patterns = listOf(
                "SHADER_INCLUDE" to Regex("""(?m)^\s*#\s*include\s*[<"]([^>"]+)[>"]"""),
                "SCRIPT_IMPORT" to Regex("""(?im)^\s*(?:import|include|load|require)\s*\(?\s*["']([^"']+)["']"""),
                "ASSET_REFERENCE" to Regex("""(?i)["'](?:uri|file|filepath|path|source|asset|shader)["']\s*:\s*["']([^"']+)["']""")
            )
            files.filter { it.extension.lowercase() in setOf("gltf", "json", "glsl", "vert", "frag", "d3script", "txt") && it.length() <= 8L * 1024 * 1024 }.forEach { source ->
                val text = runCatching { source.readText(Charsets.UTF_8) }.getOrNull() ?: return@forEach
                val candidates = mutableListOf<Triple<String, Int, String>>()
                patterns.forEach { (kind, regex) -> regex.findAll(text).forEach { m ->
                    candidates += Triple(m.groupValues[1], text.substring(0, m.range.first).count { it == '\n' } + 1, kind)
                } }
                if (source.extension.equals("gltf", true)) runCatching {
                    fun collect(e: kotlinx.serialization.json.JsonElement) {
                        when (e) {
                            is kotlinx.serialization.json.JsonObject -> e.forEach { (k, v) ->
                                if (k == "uri" && v is kotlinx.serialization.json.JsonPrimitive && v.isString) candidates += Triple(v.content, 1, "GLTF_URI")
                                else collect(v)
                            }
                            is kotlinx.serialization.json.JsonArray -> e.forEach { collect(it) }
                            else -> Unit
                        }
                    }
                    collect(kotlinx.serialization.json.Json.parseToJsonElement(text))
                }
                candidates.distinct().forEach candidate@{ (raw, line, kind) ->
                    val value = raw.trim()
                    if (value.isBlank() || value.startsWith("data:", true) || value.startsWith("http://", true) || value.startsWith("https://", true) || value.startsWith("//") || value.startsWith("#")) return@candidate
                    val relative = runCatching { java.net.URLDecoder.decode(value.substringBefore('?').substringBefore('#'), "UTF-8") }.getOrDefault(value)
                    val target = runCatching { File(source.parentFile, relative).canonicalFile }.getOrNull()
                    if (target == null || !target.toPath().startsWith(root.toPath())) outside += "${source.relativeTo(root).invariantSeparatorsPath}:$line -> $value [OUTSIDE PROJECT]"
                    else edges += Edge(source, value, target, line, kind)
                }
            }
            val missing = edges.filter { it.target !in known }
            val resolved = edges.filter { it.target in known }
            val incoming = resolved.groupBy { it.target }
            val orphans = files.filter { it.extension.lowercase() in setOf("gltf", "glb", "png", "jpg", "jpeg", "webp", "ktx2", "wav", "ogg", "mp3", "glsl", "vert", "frag", "d3script") && it.canonicalFile !in incoming.keys }
            val adjacency = resolved.groupBy { it.source.canonicalFile }.mapValues { it.value.map { edge -> edge.target }.filter { it in known } }
            val visited = mutableSetOf<File>(); val active = mutableSetOf<File>(); val cycles = mutableListOf<List<File>>()
            fun visit(node: File, stack: MutableList<File>) {
                if (node in active) { val index = stack.indexOf(node); if (index >= 0) cycles += stack.drop(index) + node; return }
                if (!visited.add(node)) return
                active += node; stack += node
                adjacency[node].orEmpty().forEach { visit(it, stack) }
                stack.removeAt(stack.lastIndex); active -= node
            }
            files.forEach { visit(it.canonicalFile, mutableListOf()) }
            buildString {
                appendLine("PROJECT DEPENDENCY ANALYSIS")
                appendLine("Project: ${root.absolutePath}")
                appendLine("Files indexed: ${files.size}")
                appendLine("References discovered: ${edges.size}")
                appendLine("Resolved references: ${resolved.size}")
                appendLine("Missing references: ${missing.size}")
                appendLine("Outside-project references: ${outside.size}")
                appendLine("Potential unreferenced assets: ${orphans.size}")
                appendLine("Dependency cycles: ${cycles.size}")
                appendLine()
                appendLine("MISSING DEPENDENCIES")
                if (missing.isEmpty()) appendLine("None") else missing.forEach { appendLine("${it.source.relativeTo(root).invariantSeparatorsPath}:${it.line} -> ${it.raw} [MISSING]") }
                appendLine()
                appendLine("RESOLVED DEPENDENCIES")
                if (resolved.isEmpty()) appendLine("No supported dependency references were recognized.") else resolved.forEach { appendLine("${it.source.relativeTo(root).invariantSeparatorsPath}:${it.line} -> ${it.target.relativeTo(root).invariantSeparatorsPath} [${it.kind}]") }
                appendLine()
                appendLine("MOST-REFERENCED FILES")
                if (incoming.isEmpty()) appendLine("None") else incoming.entries.sortedByDescending { it.value.size }.take(30).forEach { (file, refs) -> appendLine("${file.relativeTo(root).invariantSeparatorsPath} <- ${refs.size} reference(s)") }
                appendLine()
                appendLine("POTENTIAL UNREFERENCED ASSETS (heuristic; not proof of unused)")
                if (orphans.isEmpty()) appendLine("None") else orphans.take(100).forEach { appendLine(it.relativeTo(root).invariantSeparatorsPath) }
                appendLine()
                appendLine("DEPENDENCY CYCLES")
                if (cycles.isEmpty()) appendLine("None detected") else cycles.distinctBy { it.joinToString("|") }.take(50).forEach { appendLine(it.joinToString(" -> ") { f -> f.relativeTo(root).invariantSeparatorsPath }) }
                if (outside.isNotEmpty()) { appendLine(); appendLine("REFERENCES OUTSIDE PROJECT"); outside.forEach { appendLine(it) } }
                appendLine()
                appendLine("Discovery: glTF JSON uri fields, JSON path/file/source/asset/shader fields, GLSL #include and common D3 script import/include/load/require statements.")
                appendLine("Limitations: dynamic/code-generated references, arbitrary plugin conventions and binary formats may be missed. Unreferenced classification is heuristic. No files are modified.")
            }
        }
        "Plugin Manager" -> managedPluginReport(project(), listManagedProjectPlugins(project()))
        "Reset Editor Cache" -> inspectEditorCache(project())
        "Log Viewer" -> {
            val file = EditorLogCapture.install(project())
            logFilePath = file
            logContent = if (file.exists()) file.readText(Charsets.UTF_8) else ""
            "LIVE EDITOR LOG\nLog file: ${file.absolutePath}\nLines: ${logContent.lineSequence().count()}\n\n" + logContent.ifBlank { "No log entries yet. JVM logging and uncaught exceptions will appear here after capture starts." }
        }
        "Crash Analyzer" -> analyzeCrashReports(project(), input)
        "3D Model Inspector", "GLTF/GLB Inspector" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No model selected."
            inspectGltfModel(f)
        }
        "Mesh Tools" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No model selected."
            inspectMeshTools(f)
        }
        "UV Editor" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No model selected."
            runUvEditor(f)
        }
        "Animation Tools" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No glTF animation file selected."
            inspectGltfAnimations(f)
        }
        "Rigging Tools" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No glTF rig file selected."
            inspectGltfRig(f)
        }
        "Skeletal Skinning Inspector" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No glTF skinning file selected."
            inspectGltfSkinning(f)
        }
        "Model Optimization" -> "Open the Model Optimization workspace, select a glTF/GLB file and export a compact-JSON copy."
        "KTX2/BasisU Inspector" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No KTX2 file selected."
            inspectKtx2(f)
        }
        "Texture Compression" -> "Open the Texture Compression workspace and choose JPEG or PNG output to create a compressed copy."
        "Texture Tools" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No texture selected."
            inspectRasterTexture(f)
        }
        "Material Editor" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No material file selected."
            inspectMaterialFile(f)
        }
        "Shader Editor" -> {
            val f = input ?: chooseFile()?.also { input = it } ?: return "No shader file selected."
            require(f.isFile) { "Shader file not found." }
            shaderSource = f.readText(Charsets.UTF_8)
            shaderStatus = "Loaded: " + f.name
            inspectShaderSource(shaderSource)
        }
        "Batch Asset Converter" -> "Use the Batch Asset Converter workspace to select multiple raster files, choose an output folder and convert them together."
        else -> "This tool has no destructive action enabled. Select an input file or inspect the current scene/project."
    }

    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(.9f), color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxSize().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.width(230.dp).fillMaxHeight()) {
                    Text("TOOLS", style = MaterialTheme.typography.titleMedium)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        toolsList.forEach { name -> TextButton(onClick = { tool=name; input=null; output="Selected: " + name }, modifier=Modifier.fillMaxWidth()) { Text(name) } }
                    }
                    TextButton(onClick=onDismiss) { Text("Close") }
                }
                VerticalDivider()
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if (tool == "Tool Manager") {
                        Text("TOOL MANAGER", style = MaterialTheme.typography.titleLarge)
                        Text("Browse, search and launch the editor's registered tools.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = toolSearch, onValueChange = { toolSearch = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search tools") }, placeholder = { Text("e.g. Scene Profiler, GLTF, Validator") })
                        Text("${toolsList.size} registered tools • ${toolsList.count { it.contains(toolSearch, true) }} matching", style = MaterialTheme.typography.labelMedium)
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            toolsList.filter { it.contains(toolSearch, true) }.forEach { name ->
                                Card(Modifier.fillMaxWidth()) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Column(Modifier.weight(1f)) {
                                            Text(name, style = MaterialTheme.typography.titleSmall)
                                            Text(when (name) {
                                                "Project Validator" -> "Check project files, scenes and component consistency"
                                                "Scene Profiler" -> "Inspect scene object and component counts"
                                                "Memory Profiler", "CPU Profiler", "System Information" -> "Inspect JVM and system metrics"
                                                "GPU Profiler" -> "Report graphics metrics exposed by the active backend"
                                                "Reset Editor Cache" -> "Remove the project's generated editor cache"
                                                else -> "Inspect supported project, scene or asset data"
                                            }, style = MaterialTheme.typography.bodySmall)
                                        }
                                        Button(onClick = { tool = name; input = null; output = "Opened $name. Press Run / Inspect to execute it." }) { Text("Open") }
                                    }
                                }
                            }
                            if (toolsList.none { it.contains(toolSearch, true) }) Text("No tools match this search.", style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                    Text(tool, style=MaterialTheme.typography.titleLarge)
                    Text(projectDirectory?.absolutePath ?: "No project open", style=MaterialTheme.typography.bodySmall)
                    if (tool == "Asset Pipeline") {
                        Text("Import, refresh metadata, inspect references and create optimized image copies. Original assets remain untouched.", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = {
                                runCatching {
                                    val chooser = JFileChooser().apply { dialogTitle = "Import project assets"; isMultiSelectionEnabled = true }
                                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        val imported = ProjectAssetPipeline.importFiles(project(), chooser.selectedFiles.toList())
                                        output = "ASSET IMPORT REPORT\nImported: ${imported.size}\n" + imported.joinToString("\n") { it.relativeTo(project()).invariantSeparatorsPath }
                                        onStatus("Asset Pipeline imported ${imported.size} file(s).")
                                    } else output = "Import cancelled."
                                }.onFailure { output = "Import failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Import Assets") }
                            OutlinedButton(onClick = {
                                output = runCatching {
                                    val report = ProjectAssetPipeline.reimportAll(project())
                                    report.details.joinToString("\n")
                                }.getOrElse { "Reimport failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Reimport All") }
                            OutlinedButton(onClick = {
                                output = runCatching {
                                    ProjectAssetPipeline.dependencies(project()).joinToString("\n").ifBlank { "No asset dependencies found." }
                                }.getOrElse { "Dependency scan failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Dependencies") }
                            OutlinedButton(onClick = {
                                output = runCatching { ProjectAssetPipeline.optimize(project()) }
                                    .getOrElse { "Optimization failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Optimize") }
                        }
                    }
                    if (tool == "Shader Editor") {
                        Text("GLSL SOURCE EDITOR", style=MaterialTheme.typography.titleSmall)
                        OutlinedTextField(value=shaderSource, onValueChange={ shaderSource=it; shaderStatus="Unsaved changes" }, label={ Text("Vertex / Fragment Shader Source") }, modifier=Modifier.fillMaxWidth().height(260.dp), minLines=10)
                        Text(shaderStatus, style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Open GLSL Shader"
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("GLSL shaders", "vert", "frag", "glsl")
                                }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    input = chooser.selectedFile
                                    shaderSource = input!!.readText(Charsets.UTF_8)
                                    shaderStatus = "Loaded: " + input!!.name
                                    output = inspectShaderSource(shaderSource)
                                }.onFailure { output = "Shader open failed: " + it.message }
                            }) { Text("Open Shader") }
                            OutlinedButton(onClick={ output = runCatching { inspectShaderSource(shaderSource) }.getOrElse { "Validation failed: " + it.message } }) { Text("Validate GLSL") }
                            Button(onClick={
                                output = runCatching {
                                    val sourceFile = input ?: error("Open a .vert, .frag or .glsl file first.")
                                    val saved = saveShaderSource(sourceFile, shaderSource)
                                    shaderStatus = "Saved: " + saved.name
                                    "Shader saved to: " + saved.absolutePath
                                }.getOrElse { "Shader save failed: " + it.message }
                            }) { Text("Save Edited Shader") }
                        }
                    }
                    if (tool == "Batch Asset Converter") {
                        Text("BATCH RASTER ASSET CONVERTER", style=MaterialTheme.typography.titleSmall)
                        Text("Select multiple PNG, JPEG, BMP or GIF images, convert them in one operation, and save all outputs into a separate folder. Each file is processed independently; failures do not stop the remaining batch.", style=MaterialTheme.typography.bodySmall)
                        Text("Selected files: ${batchFiles.size}", style=MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick={
                            val chooser = JFileChooser().apply {
                                dialogTitle = "Select Raster Assets for Batch Conversion"
                                isMultiSelectionEnabled = true
                                fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Raster images", "png", "jpg", "jpeg", "bmp", "gif")
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                batchFiles = chooser.selectedFiles.toList().ifEmpty { listOfNotNull(chooser.selectedFile) }
                                output = "Selected ${batchFiles.size} raster file(s). Choose an output folder and conversion format."
                            }
                        }) { Text("Choose Multiple Assets") }
                        Text("Output folder: ${batchOutputDirectory?.absolutePath ?: "Not selected"}", style=MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick={
                            val chooser = JFileChooser().apply { dialogTitle = "Choose Batch Output Folder"; fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; isAcceptAllFileFilterUsed = false }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) batchOutputDirectory = chooser.selectedFile
                        }) { Text("Choose Output Folder") }
                        Text("Output format", style=MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            listOf("png", "jpg", "bmp").forEach { format ->
                                FilterChip(selected=batchOutputFormat == format, onClick={ batchOutputFormat=format }, label={ Text(format.uppercase()) })
                            }
                        }
                        if (batchOutputFormat == "jpg") {
                            OutlinedTextField(value=batchJpegQuality, onValueChange={ batchJpegQuality=it }, label={ Text("JPEG quality (0.10–1.00)") }, singleLine=true, modifier=Modifier.fillMaxWidth())
                        }
                        Button(onClick={
                            output = runCatching {
                                val destination = batchOutputDirectory ?: error("Choose an output folder first.")
                                val quality = batchJpegQuality.toFloatOrNull() ?: error("Enter a numeric JPEG quality between 0.10 and 1.00.")
                                batchConvertRasterFiles(batchFiles, destination, batchOutputFormat, quality)
                            }.getOrElse { "Batch conversion failed: " + (it.message ?: it.javaClass.simpleName) }
                        }, enabled=batchFiles.isNotEmpty() && batchOutputDirectory != null) { Text("Convert All Selected Assets") }
                        Text("Supported inputs: PNG, JPEG, BMP and GIF. Outputs: PNG, JPEG and BMP. GIF animation is not retained (ImageIO decodes one frame). JPEG/BMP flatten transparency onto white. This converter does not batch-convert 3D models, audio or video.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Model Optimization") {
                        Text("GLTF / GLB MODEL OPTIMIZATION", style=MaterialTheme.typography.titleSmall)
                        Text("Create a smaller, separate model file by compacting glTF JSON. GLB binary payloads and other chunks are retained byte-for-byte. The source model is never overwritten.", style=MaterialTheme.typography.bodySmall)
                        Text(modelOptimizationStatus, style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply { dialogTitle = "Open glTF / GLB Model"; fileFilter = javax.swing.filechooser.FileNameExtensionFilter("glTF 2.0 / GLB 2.0", "gltf", "glb") }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                    input = chooser.selectedFile
                                    modelOptimizationStatus = "Selected: " + chooser.selectedFile.name
                                    output = runCatching { inspectGltfModel(chooser.selectedFile) }.getOrElse { "Model validation failed: " + (it.message ?: it.javaClass.simpleName) }
                                }
                            }) { Text("Open Model") }
                            Button(onClick={
                                output = runCatching {
                                    val source = input ?: error("Open a .gltf or .glb model first.")
                                    require(source.extension.equals("gltf", true) || source.extension.equals("glb", true)) { "Only .gltf and .glb are supported." }
                                    val suffix = if (source.extension.equals("glb", true)) "glb" else "gltf"
                                    val chooser = JFileChooser().apply { dialogTitle = "Export Optimized Model"; selectedFile = File(source.parentFile, source.nameWithoutExtension + "-optimized." + suffix); fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Optimized $suffix model", suffix) }
                                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        var target = chooser.selectedFile
                                        if (!target.name.endsWith("." + suffix, true)) target = File(target.parentFile, target.name + "." + suffix)
                                        val report = optimizeGltfContainer(source, target)
                                        modelOptimizationStatus = "Optimized copy created: " + target.name
                                        report
                                    } else "Optimization cancelled."
                                }.getOrElse { "Model optimization failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=input?.extension?.lowercase() in setOf("gltf", "glb")) { Text("Optimize & Export Copy") }
                        }
                        Text("This operation performs container-level JSON compaction only. It does not simplify meshes, merge draw calls, quantize vertices, compress textures, or transcode KTX2/Basis. External .bin and image files are not modified.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Texture Compression") {
                        Text("RASTER TEXTURE COMPRESSION", style=MaterialTheme.typography.titleSmall)
                        Text("Create a separate JPEG (lossy, adjustable quality) or PNG (lossless re-encode) copy. The source file is never overwritten. Actual before/after sizes are reported.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Select Raster Texture to Compress"
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Raster images", "png", "jpg", "jpeg", "bmp", "gif")
                                }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) { input = chooser.selectedFile; textureStatus = "Selected: " + chooser.selectedFile.name; output = "Ready to compress: " + chooser.selectedFile.absolutePath }
                            }) { Text("Choose Texture") }
                            Text(textureStatus, style=MaterialTheme.typography.bodySmall)
                        }
                        OutlinedTextField(value=textureCompressionQuality, onValueChange={ textureCompressionQuality=it }, label={ Text("JPEG quality (0.10–1.00)") }, singleLine=true, modifier=Modifier.fillMaxWidth())
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={
                                output = runCatching {
                                    val source = input ?: error("Choose a source texture first.")
                                    val quality = textureCompressionQuality.toFloatOrNull() ?: error("Enter a numeric JPEG quality from 0.10 to 1.00.")
                                    require(quality in 0.1f..1.0f) { "JPEG quality must be from 0.10 to 1.00." }
                                    val base = source.nameWithoutExtension + "-compressed.jpg"
                                    val chooser = JFileChooser().apply { dialogTitle = "Save Compressed JPEG"; selectedFile = File(source.parentFile, base); fileFilter = javax.swing.filechooser.FileNameExtensionFilter("JPEG image", "jpg") }
                                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        var target = chooser.selectedFile; if (!target.name.endsWith(".jpg", true) && !target.name.endsWith(".jpeg", true)) target = File(target.parentFile, target.name + ".jpg")
                                        compressRasterTexture(source, target, "jpg", quality)
                                    } else "Compression cancelled."
                                }.getOrElse { "JPEG compression failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Compress to JPEG") }
                            OutlinedButton(onClick={
                                output = runCatching {
                                    val source = input ?: error("Choose a source texture first.")
                                    val base = source.nameWithoutExtension + "-optimized.png"
                                    val chooser = JFileChooser().apply { dialogTitle = "Save Lossless PNG"; selectedFile = File(source.parentFile, base); fileFilter = javax.swing.filechooser.FileNameExtensionFilter("PNG image", "png") }
                                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        var target = chooser.selectedFile; if (!target.name.endsWith(".png", true)) target = File(target.parentFile, target.name + ".png")
                                        compressRasterTexture(source, target, "png", 1.0f)
                                    } else "Compression cancelled."
                                }.getOrElse { "PNG re-encoding failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Re-encode PNG (Lossless)") }
                        }
                        Text("JPEG reduces file size through lossy compression and flattens transparency onto white. PNG preserves decoded pixels but re-encoding is not guaranteed to make the file smaller. KTX2/Basis GPU texture encoding is not implemented here.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Texture Tools") {
                        Text("RASTER TEXTURE WORKSPACE", style=MaterialTheme.typography.titleSmall)
                        Text(textureStatus, style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Open Raster Texture"
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Raster images", "png", "jpg", "jpeg", "bmp", "gif")
                                }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    input = chooser.selectedFile
                                    textureStatus = "Loaded: " + input!!.name
                                    output = inspectRasterTexture(input!!)
                                }.onFailure { output = "Texture open failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Open Texture") }
                            OutlinedButton(onClick={
                                output = runCatching { inspectRasterTexture(input ?: error("Open a raster texture first.")) }
                                    .getOrElse { "Texture inspection failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Inspect") }
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value=textureWidth, onValueChange={ textureWidth=it }, label={ Text("Width") }, singleLine=true, modifier=Modifier.weight(1f))
                            OutlinedTextField(value=textureHeight, onValueChange={ textureHeight=it }, label={ Text("Height") }, singleLine=true, modifier=Modifier.weight(1f))
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={
                                output = runCatching {
                                    val source = input ?: error("Open a raster texture first.")
                                    val saved = saveGrayscaleTexture(source)
                                    textureStatus = "Created: " + saved.name
                                    "Grayscale texture created: " + saved.absolutePath + "\\nOriginal preserved: " + source.absolutePath
                                }.getOrElse { "Grayscale conversion failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Create Grayscale") }
                            Button(onClick={
                                output = runCatching {
                                    val source = input ?: error("Open a raster texture first.")
                                    val saved = resizeRasterTexture(source, textureWidth.toInt(), textureHeight.toInt())
                                    textureStatus = "Created: " + saved.name
                                    "Resized texture created: " + saved.absolutePath + "\\nOriginal preserved: " + source.absolutePath
                                }.getOrElse { "Resize failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Resize and Export PNG") }
                        }
                        Text("Supported: PNG, JPEG, BMP and GIF when an ImageIO reader is available. KTX2 remains available in KTX2/BasisU Inspector; this workspace does not encode GPU texture formats.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Animation Tools") {
                        Text("GLTF ANIMATION CLIP WORKSPACE", style=MaterialTheme.typography.titleSmall)
                        Text(animationStatus, style=MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value=animationIndex, onValueChange={ animationIndex=it }, label={ Text("Animation clip index") }, singleLine=true, modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(value=animationName, onValueChange={ animationName=it }, label={ Text("New animation clip name") }, singleLine=true, modifier=Modifier.fillMaxWidth())
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Open glTF Animation Document"
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("glTF 2.0 JSON", "gltf")
                                }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    input = chooser.selectedFile
                                    animationStatus = "Loaded: " + input!!.name
                                    output = inspectGltfAnimations(input!!)
                                }.onFailure { output = "Animation file open failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Open Animation File") }
                            OutlinedButton(onClick={
                                output = runCatching { inspectGltfAnimations(input ?: error("Open a .gltf file first.")) }
                                    .getOrElse { "Animation inspection failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Inspect Clips") }
                        }
                        Button(onClick={
                            output = runCatching {
                                val source = input ?: error("Open a .gltf file first.")
                                val saved = renameGltfAnimation(source, animationIndex.toInt(), animationName)
                                animationStatus = "Saved edited document: " + saved.name
                                "ANIMATION CLIP RENAME SAVED\\nFile: ${saved.absolutePath}\\nOriginal preserved: ${source.absolutePath}\\n" + inspectGltfAnimations(saved)
                            }.getOrElse { "Animation rename failed: " + (it.message ?: it.javaClass.simpleName) }
                        }) { Text("Rename Clip and Export") }
                        Text("Supported: glTF 2.0 .gltf. This workspace validates animation channel references and renames clip metadata without altering keyframe data. GLB rewriting, keyframe editing and playback are not included.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Rigging Tools") {
                        Text("GLTF SKELETON / RIGGING WORKSPACE", style=MaterialTheme.typography.titleSmall)
                        Text(riggingStatus, style=MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value=rigNodeIndex, onValueChange={ rigNodeIndex=it }, label={ Text("Joint node index") }, singleLine=true, modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(value=rigNodeName, onValueChange={ rigNodeName=it }, label={ Text("New bone / joint name") }, singleLine=true, modifier=Modifier.fillMaxWidth())
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Open glTF Rig Document"
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("glTF 2.0 JSON", "gltf")
                                }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    input = chooser.selectedFile
                                    riggingStatus = "Loaded: " + input!!.name
                                    output = inspectGltfRig(input!!)
                                }.onFailure { output = "Rig file open failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Open Rig File") }
                            OutlinedButton(onClick={
                                output = runCatching { inspectGltfRig(input ?: error("Open a .gltf file first.")) }
                                    .getOrElse { "Rig inspection failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Inspect Skeleton") }
                        }
                        Button(onClick={
                            output = runCatching {
                                val source = input ?: error("Open a .gltf file first.")
                                val saved = renameGltfJoint(source, rigNodeIndex.toInt(), rigNodeName)
                                riggingStatus = "Saved edited rig: " + saved.name
                                "BONE RENAMING EXPORTED\\nFile: ${saved.absolutePath}\\nOriginal preserved: ${source.absolutePath}\\n" + inspectGltfRig(saved)
                            }.getOrElse { "Bone rename failed: " + (it.message ?: it.javaClass.simpleName) }
                        }) { Text("Rename Bone and Export") }
                        Text("Supported: glTF 2.0 .gltf. Inspects skins, joint node references, inverse bind-matrix accessor references and JOINTS_0 / WEIGHTS_0 attributes. Bone renaming writes a separate file. GLB rewriting, weight painting, bind-pose editing and live mesh deformation are not included.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Render Diagnostics") {
                        Text("LIVE OPENGL RENDER DIAGNOSTICS", style=MaterialTheme.typography.titleSmall)
                        Text("Inspects actual OpenGL errors from rendered frames, current pipeline enable states, viewport dimensions, frame timing and scene render-component counts.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={
                                output = runCatching { captureRenderDiagnosticsReport() }
                                    .getOrElse { "Render diagnostics failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Capture Render Diagnostics") }
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Export Render Diagnostics"
                                    selectedFile = File(projectDirectory ?: File("."), "render-diagnostics.txt")
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Text report", "txt")
                                }
                                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    var target = chooser.selectedFile
                                    if (!target.name.endsWith(".txt", true)) target = File(target.parentFile, target.name + ".txt")
                                    target.writeText(output, Charsets.UTF_8)
                                    onStatus("Render diagnostics exported: " + target.absolutePath)
                                }.onFailure { output += "\nExport failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=output.startsWith("RENDER DIAGNOSTICS REPORT")) { Text("Export Report") }
                        }
                        Text("Open the 3D Preview first. GL errors are sampled at the end of each rendered frame. A clean sample means no GL error was observed; it does not prove visual correctness or shader quality.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "CPU Profiler") {
                        Text("LIVE CPU PROFILER", style=MaterialTheme.typography.titleSmall)
                        Text("Samples application process CPU, system CPU when supported, cumulative process CPU time, JVM thread counts and per-thread CPU-time deltas from the active desktop preview.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={
                                output = runCatching { captureCpuProfileReport() }
                                    .getOrElse { "CPU profiling failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Capture CPU Snapshot") }
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Export CPU Profile"
                                    selectedFile = File(projectDirectory ?: File("."), "cpu-profile.txt")
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Text report", "txt")
                                }
                                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    var target = chooser.selectedFile
                                    if (!target.name.endsWith(".txt", true)) target = File(target.parentFile, target.name + ".txt")
                                    target.writeText(output, Charsets.UTF_8)
                                    onStatus("CPU profile exported: " + target.absolutePath)
                                }.onFailure { output += "\nExport failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=output.startsWith("CPU PROFILER SNAPSHOT")) { Text("Export Report") }
                        }
                        Text("Open the 3D Preview and allow it to render for several seconds before capturing. Thread-level readings are sampled CPU-time deltas, not function call stacks or line-by-line profiling.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "GPU Profiler") {
                        Text("LIVE OPENGL GPU PROFILE", style=MaterialTheme.typography.titleSmall)
                        Text("Reads hardware identity, OpenGL/GLSL versions, device limits, extension support and live preview frame metrics published by the active OpenGL context.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={
                                output = runCatching { captureGpuProfileReport() }
                                    .getOrElse { "GPU profiling failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Capture GPU Snapshot") }
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Export GPU Profile"
                                    selectedFile = File(projectDirectory ?: File("."), "gpu-profile.txt")
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Text report", "txt")
                                }
                                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    var target = chooser.selectedFile
                                    if (!target.name.endsWith(".txt", true)) target = File(target.parentFile, target.name + ".txt")
                                    target.writeText(output, Charsets.UTF_8)
                                    onStatus("GPU profile exported: " + target.absolutePath)
                                }.onFailure { output += "\nExport failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=output.startsWith("GPU PROFILER SNAPSHOT")) { Text("Export Report") }
                        }
                        Text("Open the 3D Preview first and allow it to render at least 10 frames. The current OpenGL 2.1 renderer does not expose GPU utilization, VRAM usage or GPU execution timings; extension support is reported without claiming those measurements.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Memory Profiler") {
                        Text("JVM MEMORY PROFILER", style=MaterialTheme.typography.titleSmall)
                        Text("Capture live heap and non-heap usage, memory-pool breakdown, garbage-collector counters, loaded classes and direct/mapped buffer-pool usage.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={
                                output = runCatching { captureMemoryProfile() }
                                    .getOrElse { "Memory profiling failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Capture Memory Snapshot") }
                            OutlinedButton(onClick={
                                System.gc()
                                output = runCatching { captureMemoryProfile() }
                                    .getOrElse { "Memory snapshot failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Request GC + Refresh") }
                        }
                        OutlinedButton(onClick={
                            val chooser = JFileChooser().apply {
                                dialogTitle = "Export Memory Profile"
                                selectedFile = File(projectDirectory ?: File("."), "memory-profile.txt")
                                fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Text report", "txt")
                            }
                            if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                var target = chooser.selectedFile
                                if (!target.name.endsWith(".txt", true)) target = File(target.parentFile, target.name + ".txt")
                                target.writeText(output, Charsets.UTF_8)
                                onStatus("Memory profile exported: " + target.absolutePath)
                            }.onFailure { output += "\\nExport failed: " + (it.message ?: it.javaClass.simpleName) }
                        }, enabled=output.startsWith("MEMORY PROFILER SNAPSHOT")) { Text("Export Memory Report") }
                        Text("GC is a request, not a guarantee. This tool does not claim native GPU-driver memory, per-object retained sizes or full heap dumps.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Scene Profiler") {
                        Text("SCENE PERFORMANCE PROFILE", style=MaterialTheme.typography.titleSmall)
                        Text("Analyze the current scene: object and component distribution, renderable workload indicators, particle and animation configuration, hierarchy integrity and active-object position bounds.", style=MaterialTheme.typography.bodySmall)
                        Button(onClick={
                            output = runCatching { profileScene(scene) }
                                .getOrElse { "Scene profiling failed: " + (it.message ?: it.javaClass.simpleName) }
                        }) { Text("Analyze Current Scene") }
                        Text("Reports scene-document measurements and workload indicators. Live FPS, CPU sampling, GPU timing and VRAM measurement are not claimed.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Collision Visualizer") {
                        Text("COLLISION MAP WORKSPACE", style=MaterialTheme.typography.titleSmall)
                        Text("Generate a real top-down collision map from the current scene. Solid colliders, triggers and 3D AABB overlap candidates are drawn with separate visual styles.", style=MaterialTheme.typography.bodySmall)
                        Button(onClick={
                            val chooser = JFileChooser().apply {
                                dialogTitle = "Export Collision Visualization"
                                selectedFile = File(projectDirectory ?: File("."), "collision-visualization.png")
                                fileFilter = javax.swing.filechooser.FileNameExtensionFilter("PNG image", "png")
                            }
                            if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                var target = chooser.selectedFile
                                if (!target.name.endsWith(".png", true)) target = File(target.parentFile, target.name + ".png")
                                output = exportCollisionVisualization(scene, target)
                            }.onFailure { output = "Collision visualization failed: " + (it.message ?: it.javaClass.simpleName) }
                        }) { Text("Export Collision Map (PNG)") }
                        Text("Exports a standalone image without modifying the scene. Projection: X/Z top view. Overlap classification uses the engine's current axis-aligned approximation; this is not a live viewport overlay or rotated-shape SAT.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Physics Debugger") {
                        Text("PHYSICS SIMULATION DEBUGGER", style=MaterialTheme.typography.titleSmall)
                        Text("Analyze enabled colliders, detect initial AABB overlap candidates, and run a two-second isolated simulation using the scene's fixed-step physics solver.", style=MaterialTheme.typography.bodySmall)
                        Button(onClick={
                            output = runCatching { runPhysicsDebugger(scene) }
                                .getOrElse { "Physics debugger failed: " + (it.message ?: it.javaClass.simpleName) }
                        }) { Text("Run Physics Analysis") }
                        Text("Runs against an isolated scene copy; the editor scene is not modified. Limitations: axis-aligned solver only, no rotated SAT, no continuous collision detection, and no live viewport contact overlay.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "KTX2/BasisU Inspector") {
                        Text("KTX2 / BASIS UNIVERSAL INSPECTOR", style=MaterialTheme.typography.titleSmall)
                        Text("Open KTX2 files and inspect container metadata, Basis Universal DFD color model, supercompression, metadata ranges and mip-level payload index.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Open KTX2 Texture"
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("KTX2 textures", "ktx2")
                                }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                    input = chooser.selectedFile
                                    output = runCatching { inspectKtx2(chooser.selectedFile) }
                                        .getOrElse { "KTX2 inspection failed: " + (it.message ?: it.javaClass.simpleName) }
                                }
                            }) { Text("Open & Inspect KTX2") }
                            OutlinedButton(onClick={
                                output = runCatching { inspectKtx2(input ?: error("Open a .ktx2 file first.")) }
                                    .getOrElse { "KTX2 inspection failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=input?.extension.equals("ktx2", true)) { Text("Re-inspect") }
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Export KTX2 Inspection Report"
                                    selectedFile = File(projectDirectory ?: File("."), "ktx2-inspection.txt")
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Text report", "txt")
                                }
                                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    var target = chooser.selectedFile
                                    if (!target.name.endsWith(".txt", true)) target = File(target.parentFile, target.name + ".txt")
                                    target.writeText(output, Charsets.UTF_8)
                                    onStatus("KTX2 inspection report exported: " + target.absolutePath)
                                }.onFailure { output = "Report export failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=output.startsWith("KTX2 / BASIS UNIVERSAL INSPECTION")) { Text("Export Report") }
                        }
                        Text("This is a structural inspector, not a Basis transcoder or texture compressor. It checks declared file ranges but does not decode pixel payloads or verify GPU upload.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "GLTF/GLB Inspector") {
                        Text("GLTF / GLB STRUCTURAL INSPECTOR", style=MaterialTheme.typography.titleSmall)
                        Text("Open a glTF 2.0 JSON or GLB 2.0 file, inspect its inventory, validate references between nodes, meshes, accessors, buffers, textures, skins and animation channels, and check external resource paths.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Open glTF / GLB Asset"
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("glTF 2.0 / GLB 2.0", "gltf", "glb")
                                }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                    input = chooser.selectedFile
                                    output = runCatching { inspectGltfModel(chooser.selectedFile) }
                                        .getOrElse { "GLTF/GLB inspection failed: " + (it.message ?: it.javaClass.simpleName) }
                                }
                            }) { Text("Open & Inspect") }
                            OutlinedButton(onClick={
                                output = runCatching { inspectGltfModel(input ?: error("Open a .gltf or .glb file first.")) }
                                    .getOrElse { "GLTF/GLB inspection failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=input != null) { Text("Re-inspect") }
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Export glTF / GLB Inspection Report"
                                    selectedFile = File(projectDirectory ?: File("."), "gltf-glb-inspection.txt")
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Text report", "txt")
                                }
                                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    var target = chooser.selectedFile
                                    if (!target.name.endsWith(".txt", true)) target = File(target.parentFile, target.name + ".txt")
                                    target.writeText(output, Charsets.UTF_8)
                                    onStatus("glTF/GLB inspection report exported: " + target.absolutePath)
                                }.onFailure { output = "Report export failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=output.startsWith("3D MODEL INSPECTION")) { Text("Export Report") }
                        }
                        Text("Supports .gltf and .glb, glTF 2.0. Reports structure and selected reference/resource issues; it is not a complete Khronos conformance validator, binary accessor decoder, or model renderer.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Skeletal Skinning Inspector") {
                        Text("SKELETAL SKINNING VALIDATION WORKSPACE", style=MaterialTheme.typography.titleSmall)
                        Text("Inspect node-to-skin assignments, skinned mesh primitives, vertex attribute accessors and component formats.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Open glTF Skinning Document"
                                    fileFilter = javax.swing.filechooser.FileNameExtensionFilter("glTF 2.0 JSON", "gltf")
                                }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                    input = chooser.selectedFile
                                    output = inspectGltfSkinning(input!!)
                                }.onFailure { output = "Skinning file open failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Open Skinning File") }
                            OutlinedButton(onClick={
                                output = runCatching { inspectGltfSkinning(input ?: error("Open a .gltf file first.")) }
                                    .getOrElse { "Skinning inspection failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Inspect Skinning") }
                        }
                        Text("Supported: glTF 2.0 .gltf. Checks skin assignments, joint references, mesh primitives, JOINTS_0 / WEIGHTS_0 and optional JOINTS_1 / WEIGHTS_1 accessor metadata, VEC4 layout, counts and component formats. It does not yet decode binary weight values, normalize weights, paint influences, or deform the mesh; GLB rewriting is not enabled.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Material Editor") {
                        Text("glTF PBR MATERIAL PROPERTIES", style=MaterialTheme.typography.titleSmall)
                        OutlinedTextField(value=materialIndex, onValueChange={ materialIndex=it }, label={ Text("Material index") }, singleLine=true, modifier=Modifier.fillMaxWidth())
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(value=materialRed, onValueChange={ materialRed=it }, label={ Text("Red") }, singleLine=true, modifier=Modifier.weight(1f))
                            OutlinedTextField(value=materialGreen, onValueChange={ materialGreen=it }, label={ Text("Green") }, singleLine=true, modifier=Modifier.weight(1f))
                            OutlinedTextField(value=materialBlue, onValueChange={ materialBlue=it }, label={ Text("Blue") }, singleLine=true, modifier=Modifier.weight(1f))
                            OutlinedTextField(value=materialAlpha, onValueChange={ materialAlpha=it }, label={ Text("Alpha") }, singleLine=true, modifier=Modifier.weight(1f))
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(value=materialMetallic, onValueChange={ materialMetallic=it }, label={ Text("Metallic (0–1)") }, singleLine=true, modifier=Modifier.weight(1f))
                            OutlinedTextField(value=materialRoughness, onValueChange={ materialRoughness=it }, label={ Text("Roughness (0–1)") }, singleLine=true, modifier=Modifier.weight(1f))
                        }
                        Button(onClick={
                            output = runCatching {
                                val source = input ?: error("Select a .gltf file first.")
                                val saved = applyGltfMaterial(source, materialIndex.toInt(), materialRed.toFloat(), materialGreen.toFloat(), materialBlue.toFloat(), materialAlpha.toFloat(), materialMetallic.toFloat(), materialRoughness.toFloat())
                                "MATERIAL UPDATE SAVED\\nFile: ${saved.absolutePath}\\nSource preserved: ${source.absolutePath}\\n" + inspectMaterialFile(saved)
                            }.getOrElse { "Material update failed: " + (it.message ?: it.javaClass.simpleName) }
                        }) { Text("Apply Material Changes") }
                    }
                    if (tool == "System Information") {
                        Text("LIVE SYSTEM & RUNTIME INVENTORY", style=MaterialTheme.typography.titleSmall)
                        Text("Collects operating-system, JVM, CPU/memory, thread/GC, display, filesystem and current-project storage details from the running editor. Values are captured on demand and can be exported.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            Button(onClick={
                                output = runCatching { captureSystemInformation(project()) }
                                    .getOrElse { "System information collection failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Refresh System Information") }
                            OutlinedButton(onClick={
                                runCatching {
                                    val chooser = JFileChooser().apply {
                                        dialogTitle = "Export System Information"
                                        selectedFile = File("gplatform-system-information.txt")
                                        fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Text report", "txt")
                                    }
                                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        var target = chooser.selectedFile
                                        if (!target.name.endsWith(".txt", true)) target = File(target.parentFile, target.name + ".txt")
                                        target.writeText(output, Charsets.UTF_8)
                                        onStatus("System information report exported: " + target.absolutePath)
                                    }
                                }.onFailure { output += "\\nExport failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=output.startsWith("GPLATFORM — SYSTEM INFORMATION")) { Text("Export Report") }
                        }
                        Text("Read-only snapshot. Unsupported hardware/OS metrics are clearly marked Unavailable; secrets and environment variables are not collected.", style=MaterialTheme.typography.labelSmall)
                    }
                    if (tool == "Crash Analyzer") {
                        Text("CRASH FORENSICS & ROOT-CAUSE TRIAGE", style=MaterialTheme.typography.titleSmall)
                        Text("Scan project crash logs, JVM fatal-error reports and stack traces. Group repeated signatures, inspect representative stack frames, review diagnostic leads and export the full report. Use Select File to analyze one specific report instead of scanning the project.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick={
                                input = null
                                output = runCatching { analyzeCrashReports(project()) }.getOrElse { "Crash analysis failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Scan Project Crashes") }
                            OutlinedButton(onClick={
                                output = runCatching { analyzeCrashReports(project(), input ?: error("Select a crash/log file first.")) }.getOrElse { "Crash analysis failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=input?.isFile == true) { Text("Analyze Selected File") }
                            OutlinedButton(onClick={
                                runCatching {
                                    val chooser = JFileChooser().apply { dialogTitle = "Export Crash Analysis Report"; selectedFile = File("crash-analysis-report.txt") }
                                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        var target = chooser.selectedFile
                                        if (!target.name.endsWith(".txt", true)) target = File(target.parentFile, target.name + ".txt")
                                        target.writeText(output, Charsets.UTF_8)
                                        onStatus("Crash analysis report exported: " + target.absolutePath)
                                    }
                                }.onFailure { output += "\nExport failed: " + (it.message ?: it.javaClass.simpleName) }
                            }, enabled=output.startsWith("GPLATFORM CRASH ANALYSIS REPORT")) { Text("Export Crash Report") }
                        }
                        Text("Read-only analysis. Source logs are never modified. Binary minidumps are not decoded.", style=MaterialTheme.typography.labelSmall)
                    }
                    if (tool == "Reset Editor Cache") {
                        Text("EDITOR CACHE MAINTENANCE", style=MaterialTheme.typography.titleSmall)
                        Text("Inspect the dedicated project cache before clearing it. Reset requires explicit confirmation and recreates an empty cache directory afterward.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={ output = runCatching { inspectEditorCache(project()) }.getOrElse { "Cache inspection failed: " + (it.message ?: it.javaClass.simpleName) } }) { Text("Inspect Cache") }
                            OutlinedButton(onClick={
                                val cache = editorCacheDirectory(project())
                                if (!cache.exists()) output = "No editor cache exists. Nothing to reset."
                                else if (javax.swing.JOptionPane.showConfirmDialog(null, "Permanently delete the contents of the project .devimpact-cache directory? Project assets, source files, logs, plugins and build outputs will be preserved.", "Confirm Editor Cache Reset", javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE) == javax.swing.JOptionPane.YES_OPTION) {
                                    output = runCatching { resetEditorCache(project()).also { onStatus("Editor cache reset completed.") } }.getOrElse { "Cache reset failed: " + (it.message ?: it.javaClass.simpleName) }
                                }
                            }) { Text("Reset Cache…") }
                        }
                        Text("Safety scope: project/.devimpact-cache only. This operation does not clear Gradle, operating-system caches, application logs, plugin packages or source assets.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Plugin Manager") {
                        Text("PROJECT PLUGIN PACKAGE MANAGER", style=MaterialTheme.typography.titleSmall)
                        Text("Install validated ZIP packages, inspect manifests, enable or disable their managed registry state, and uninstall packages. This build does not execute third-party plugin code.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            Button(onClick={ runCatching {
                                val chooser = JFileChooser().apply { dialogTitle = "Install GPlatform Plugin ZIP"; fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Plugin ZIP", "zip") }
                                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) { val p = installManagedProjectPlugin(project(), chooser.selectedFile); refreshManagedProjectPlugins(); selectedPluginId = p.id; output = "PLUGIN INSTALLED\n" + p.name + "\nID: " + p.id + "\nVersion: " + p.version + "\n" + p.directory.absolutePath; onStatus("Plugin package installed: " + p.name) }
                            }.onFailure { output = "Plugin installation failed: " + (it.message ?: it.javaClass.simpleName) } }) { Text("Install ZIP") }
                            OutlinedButton(onClick={ refreshManagedProjectPlugins(); output = managedPluginReport(project(), managedPlugins) }) { Text("Refresh List") }
                            OutlinedButton(onClick={ val p = managedPlugins.firstOrNull { it.id == selectedPluginId }; if (p == null) output = "Select a plugin first." else runCatching { val changed = setManagedProjectPluginEnabled(p, !p.enabled); refreshManagedProjectPlugins(); selectedPluginId = changed.id; output = "PLUGIN REGISTRY STATE UPDATED\n" + changed.name + "\nEnabled: " + changed.enabled; onStatus("Plugin registry state updated: " + changed.name) }.onFailure { output = "State update failed: " + (it.message ?: it.javaClass.simpleName) } }, enabled=managedPlugins.any { it.id == selectedPluginId }) { Text(if (managedPlugins.firstOrNull { it.id == selectedPluginId }?.enabled == true) "Disable Selected" else "Enable Selected") }
                            OutlinedButton(onClick={ val p = managedPlugins.firstOrNull { it.id == selectedPluginId }; if (p == null) output = "Select a plugin first." else if (javax.swing.JOptionPane.showConfirmDialog(null, "Uninstall " + p.name + " and delete its plugin folder?", "Confirm Uninstall", javax.swing.JOptionPane.YES_NO_OPTION) == javax.swing.JOptionPane.YES_OPTION) runCatching { uninstallManagedProjectPlugin(project(), p); selectedPluginId = null; refreshManagedProjectPlugins(); output = "PLUGIN UNINSTALLED\n" + p.name; onStatus("Plugin uninstalled: " + p.name) }.onFailure { output = "Uninstall failed: " + (it.message ?: it.javaClass.simpleName) } }, enabled=managedPlugins.any { it.id == selectedPluginId }) { Text("Uninstall") }
                        }
                        Text("Installed packages (" + managedPlugins.size + ")", style=MaterialTheme.typography.titleSmall)
                        if (managedPlugins.isEmpty()) Text("No valid plugins installed. Use Install ZIP to add a package.", style=MaterialTheme.typography.bodySmall)
                        else Column(modifier=Modifier.weight(0.7f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(4.dp)) { managedPlugins.forEach { p -> OutlinedButton(onClick={ selectedPluginId = p.id; output = managedPluginReport(project(), managedPlugins) }, modifier=Modifier.fillMaxWidth()) { Text((if (selectedPluginId == p.id) "▶ " else "") + p.name + " v" + p.version + " [" + (if (p.enabled) "ENABLED" else "DISABLED") + "]") } } }
                        Text("ZIP manifest example: plugin.properties at ZIP root with id=sample.tools, name=Sample Tools, version=1.0.0 and optional description=Summary.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Log Viewer") {
                        Text("LIVE EDITOR LOG", style=MaterialTheme.typography.titleSmall)
                        Text("Captures java.util.logging records and uncaught JVM exceptions into the current project's .devimpact/logs/editor.log. Capture starts when this viewer is opened.", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            Button(onClick={
                                runCatching {
                                    val file = EditorLogCapture.install(project())
                                    logFilePath = file
                                    logContent = if (file.exists()) file.readText(Charsets.UTF_8) else ""
                                    output = "LIVE EDITOR LOG\nLog file: ${file.absolutePath}\nLines: ${logContent.lineSequence().count()}"
                                }.onFailure { output = "Log refresh failed: " + (it.message ?: it.javaClass.simpleName) }
                            }) { Text("Refresh") }
                            OutlinedButton(onClick={
                                runCatching {
                                    val file = EditorLogCapture.install(project())
                                    file.writeText("", Charsets.UTF_8)
                                    logFilePath = file
                                    logContent = ""
                                    output = "Log file cleared: " + file.absolutePath
                                }.onFailure { output = "Could not clear log: " + it.message }
                            }) { Text("Clear Log") }
                            OutlinedButton(onClick={
                                runCatching {
                                    val chooser = JFileChooser().apply { dialogTitle = "Export Editor Log"; selectedFile = File("editor.log") }
                                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        chooser.selectedFile.writeText(logContent, Charsets.UTF_8)
                                        onStatus("Editor log exported: " + chooser.selectedFile.absolutePath)
                                    }
                                }.onFailure { output = "Log export failed: " + it.message }
                            }, enabled=logContent.isNotBlank()) { Text("Export Log") }
                        }
                        Text(logFilePath?.absolutePath ?: "Log capture not started", style=MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(value=logSearch, onValueChange={ logSearch=it }, modifier=Modifier.weight(1f), singleLine=true, label={ Text("Search log") })
                            OutlinedTextField(value=logLevel, onValueChange={ logLevel=it.uppercase().take(10) }, modifier=Modifier.width(110.dp), singleLine=true, label={ Text("Level (ALL)") })
                        }
                    }
                    if (tool == "Dependency Analyzer") {
                        Text("PROJECT DEPENDENCY GRAPH", style=MaterialTheme.typography.titleSmall)
                        Text("Read-only dependency inventory: resolved and missing references, likely orphan assets, highly referenced files, dependency cycles and paths outside the project root.", style=MaterialTheme.typography.bodySmall)
                    }
                    if (tool == "Project Validator") {
                        Text("PROJECT INTEGRITY VALIDATION", style=MaterialTheme.typography.titleSmall)
                        Text("Validate the currently open project without modifying it. The scan checks project structure, scene hierarchy and required components, audio references, asset files, glTF/GLB models, D3 script files, shader source structure and files that resolve outside the project directory.", style=MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Button(onClick={ output=runCatching { run() }.fold({it},{ "Operation failed: " + it.message }) }) { Text(when (tool) { "Asset Pipeline" -> "Scan Assets"; "Project Validator" -> "Validate Project"; "Dependency Analyzer" -> "Analyze Dependencies"; "Crash Analyzer" -> "Analyze Crashes"; else -> "Run / Inspect" }) }
                        OutlinedButton(onClick={
                            val chooser = JFileChooser().apply {
                                dialogTitle = if (tool == "3D Model Inspector" || tool == "GLTF/GLB Inspector") "Select glTF / GLB model" else "Select tool input"
                                isMultiSelectionEnabled = false
                                if (tool == "3D Model Inspector" || tool == "GLTF/GLB Inspector" || tool == "Mesh Tools" || tool == "UV Editor") fileFilter = javax.swing.filechooser.FileNameExtensionFilter("glTF / GLB models", "gltf", "glb")
                                if (tool == "Material Editor") fileFilter = javax.swing.filechooser.FileNameExtensionFilter("glTF JSON materials", "gltf")
                            }
                            input = if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
                            output = input?.absolutePath ?: "No file selected."
                        }) { Text("Select File") }
                        OutlinedButton(onClick={ output="" }) { Text("Clear") }
                        OutlinedButton(onClick={
                            val chooser = JFileChooser().apply { dialogTitle = "Export Mesh Analysis Report"; selectedFile = File("mesh-analysis-report.txt") }
                            if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                chooser.selectedFile.writeText(output, Charsets.UTF_8)
                                onStatus("Mesh report exported: " + chooser.selectedFile.absolutePath)
                            }.onFailure { output += "\nExport failed: " + it.message }
                        }, enabled = tool == "Mesh Tools" && output.startsWith("MESH TOOLS")) { Text("Export Report") }
                        OutlinedButton(onClick={
                            val chooser = JFileChooser().apply { dialogTitle = "Export Dependency Analysis"; selectedFile = File("dependency-analysis.txt") }
                            if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) runCatching {
                                chooser.selectedFile.writeText(output, Charsets.UTF_8)
                                onStatus("Dependency report exported: " + chooser.selectedFile.absolutePath)
                            }.onFailure { output += "\nExport failed: " + it.message }
                        }, enabled = tool == "Dependency Analyzer" && output.startsWith("PROJECT DEPENDENCY ANALYSIS")) { Text("Export Dependency Report") }
                        OutlinedButton(
                            onClick = {
                                val chooser = JFileChooser().apply {
                                    dialogTitle = "Save Project Validation Report"
                                    selectedFile = File("project-validation-report.txt")
                                }
                                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                    runCatching {
                                        chooser.selectedFile.writeText(output, Charsets.UTF_8)
                                        onStatus("Project validation report saved: " + chooser.selectedFile.absolutePath)
                                    }.onFailure { output += "\nReport export failed: " + it.message }
                                }
                            },
                            enabled = tool == "Project Validator" && output.startsWith("PROJECT VALIDATION REPORT")
                        ) { Text("Save Report") }
                    }
                    if (tool == "Log Viewer") {
                        val visibleLines = logContent.lineSequence().filter { line ->
                            (logSearch.isBlank() || line.contains(logSearch, true)) &&
                                (logLevel == "ALL" || line.contains("[$logLevel]", true) || line.contains(logLevel, true))
                        }.toList()
                        Text("Showing ${visibleLines.size} / ${logContent.lineSequence().count()} lines", style=MaterialTheme.typography.labelSmall)
                        Text(visibleLines.joinToString("\n").ifBlank { "No entries match the current filters." }, Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), style=MaterialTheme.typography.bodySmall)
                    } else {
                        Text(output, Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), style=MaterialTheme.typography.bodySmall)
                    }
                    Text("Only measurements exposed by the current runtime are reported.", style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

private fun countFields(json: String): String {
    fun count(key: String) = Regex("\"" + key + "\"\\s*:").findAll(json).count()
    return "Meshes: " + count("meshes") + "\nNodes: " + count("nodes") + "\nSkins: " + count("skins") +
        "\nAnimations: " + count("animations") + "\nImages: " + count("images") + "\nBuffers: " + count("buffers")
}
