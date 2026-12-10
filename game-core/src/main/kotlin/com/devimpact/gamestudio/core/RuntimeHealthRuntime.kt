package com.devimpact.gamestudio.core

import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Persistent event/crash logging, real JVM heap sampling, and bounded frame telemetry. */
class RuntimeHealthRuntime(
    private val logDirectory: File,
    private val logFileLimitBytes: Long = 5L * 1024L * 1024L,
    capacity: Int = 5000
) : AutoCloseable {
    val performance = RuntimePerformanceMonitor(600)
    private val closed = AtomicBoolean(false)
    private val foreground = AtomicBoolean(false)
    private val lastFrameAtMillis = AtomicLong(0L)
    private val stallReported = AtomicBoolean(false)
    private val scheduler = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "devimpact-runtime-watchdog").apply { isDaemon = true }
    }
    private var memoryWatch: ScheduledFuture<*>? = null
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private val installedHandler = Thread.UncaughtExceptionHandler { thread, throwable ->
        diagnostics.recordException(System.currentTimeMillis(), "uncaught:${thread.name}", throwable)
        val previous = previousHandler
        if (previous != null) previous.uncaughtException(thread, throwable) else throwable.printStackTrace()
    }
    val diagnostics = RuntimeDiagnostics(capacity, RuntimeLogSink(::persist))

    init {
        require(logFileLimitBytes in 64 * 1024L..100L * 1024L * 1024L)
        require(logDirectory.exists() || logDirectory.mkdirs()) { "Cannot create runtime diagnostics folder." }
    }

    @Synchronized fun installUncaughtExceptionHandler() {
        check(!closed.get())
        if (Thread.getDefaultUncaughtExceptionHandler() === installedHandler) return
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(installedHandler)
        log(RuntimeLogLevel.INFO, "lifecycle", "Crash handler installed.")
    }

    fun log(level: RuntimeLogLevel, category: String, message: String) {
        if (!closed.get()) diagnostics.log(RuntimeLogEntry(System.currentTimeMillis(), level, category, message))
    }

    fun setForeground(active: Boolean) {
        foreground.set(active)
        if (active) {
            lastFrameAtMillis.set(System.currentTimeMillis())
            stallReported.set(false)
        }
    }

    fun recordFrame(timestampNanos: Long, frameTimeNanos: Long) {
        if (closed.get()) return
        lastFrameAtMillis.set(System.currentTimeMillis())
        stallReported.set(false)
        val runtime = Runtime.getRuntime()
        val used = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        performance.record(RuntimeFrameSample(timestampNanos, frameTimeNanos, memoryBytes = used))
        if (frameTimeNanos > 50_000_000L) log(RuntimeLogLevel.WARNING, "performance", "Frame exceeded 50 ms: ${frameTimeNanos / 1_000_000.0} ms")
    }

    /** Detects a renderer that stops submitting frames while the app is foregrounded. */
    @Synchronized fun startFrameStallWatchdog(intervalMillis: Long = 3000L, stallAfterMillis: Long = 10000L) {
        require(intervalMillis in 1000L..30000L && stallAfterMillis >= intervalMillis * 2)
        scheduler.scheduleAtFixedRate({
            if (!closed.get() && foreground.get()) {
                val last = lastFrameAtMillis.get()
                val stalledFor = if (last == 0L) 0L else System.currentTimeMillis() - last
                if (last != 0L && stalledFor >= stallAfterMillis && stallReported.compareAndSet(false, true)) {
                    log(RuntimeLogLevel.ERROR, "renderer-watchdog", "No rendered frame received for $stalledFor ms while the app was foregrounded.")
                }
            }
        }, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS)
    }

    /** Samples actual process heap usage; CPU/GPU are intentionally not inferred when unavailable. */
    @Synchronized fun startMemoryWatchdog(intervalMillis: Long = 5000L, heapBudgetBytes: Long, onPressure: (Long, Long) -> Unit = { _, _ -> }) {
        require(intervalMillis in 1000L..60000L && heapBudgetBytes > 0L)
        memoryWatch?.cancel(false)
        memoryWatch = scheduler.scheduleAtFixedRate({
            if (!closed.get()) {
                val runtime = Runtime.getRuntime()
                val used = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
                if (used >= heapBudgetBytes * 0.85) {
                    log(RuntimeLogLevel.WARNING, "memory", "Heap pressure: $used / $heapBudgetBytes bytes.")
                    onPressure(used, heapBudgetBytes)
                }
            }
        }, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS)
    }

    fun exportDiagnostics(destination: File): File {
        require(!closed.get())
        require(destination.parentFile.exists() || destination.parentFile.mkdirs())
        val source = File(logDirectory, "runtime.log")
        require(source.isFile) { "No runtime log has been recorded yet." }
        source.copyTo(destination, overwrite = true)
        return destination
    }

    @Synchronized private fun persist(entry: RuntimeLogEntry) {
        if (!logDirectory.exists()) logDirectory.mkdirs()
        val file = File(logDirectory, "runtime.log")
        if (file.isFile && file.length() >= logFileLimitBytes) {
            val rotated = File(logDirectory, "runtime-${System.currentTimeMillis()}.log")
            if (!file.renameTo(rotated)) file.delete()
            logDirectory.listFiles()?.filter { it.name.startsWith("runtime-") && it.isFile }
                ?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }
        }
        val line = listOf(entry.timestampMillis.toString(), Instant.ofEpochMilli(entry.timestampMillis).toString(),
            entry.level.name, entry.category, entry.message, entry.throwableType.orEmpty(),
            entry.stackTrace.orEmpty()).joinToString("\t") { it.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n") } + "\n"
        FileOutputStream(file, true).bufferedWriter(Charsets.UTF_8).use { it.append(line) }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        memoryWatch?.cancel(true)
        scheduler.shutdownNow()
        if (Thread.getDefaultUncaughtExceptionHandler() === installedHandler) {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }
}

/** Explicit versioned conversion hooks for older asset encodings. */
data class AssetFormatMigration(
    val format: String,
    val fromVersion: Int,
    val toVersion: Int,
    val id: String,
    val transform: (ByteArray) -> ByteArray
) {
    init { require(format.matches(Regex("[a-z0-9._-]{1,40}")) && fromVersion >= 0 && toVersion == fromVersion + 1 && id.isNotBlank()) }
}

data class AssetMigrationResult(val bytes: ByteArray, val migratedFrom: Int, val migratedTo: Int, val steps: List<String>)

class AssetFormatCompatibilityRuntime(migrations: List<AssetFormatMigration>) {
    private val migrations = migrations.groupBy { it.format }.mapValues { (_, list) -> list.associateBy { it.fromVersion } }
    fun migrateFile(file: File, fromVersion: Int, targetVersion: Int, backupDirectory: File): File {
        require(file.isFile && file.length() <= 512L * 1024L * 1024L) { "Asset file is missing or exceeds the 512 MB migration limit." }
        require(backupDirectory.exists() || backupDirectory.mkdirs()) { "Cannot create asset migration backup directory." }
        val source = file.readBytes()
        val result = migrate(file.extension.lowercase(), fromVersion, targetVersion, source)
        require(result.bytes.isNotEmpty() || source.isEmpty()) { "Asset migration produced an empty file." }
        val backup = File(backupDirectory, "${file.name}.${System.currentTimeMillis()}.v$fromVersion.bak")
        java.nio.file.Files.copy(file.toPath(), backup.toPath(), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        require(digest.digest(source).contentEquals(digest.digest(backup.readBytes()))) { "Asset migration backup verification failed." }
        val temp = File(file.parentFile, ".${file.name}.${java.util.UUID.randomUUID()}.migration")
        try {
            temp.writeBytes(result.bytes)
            val verify = java.security.MessageDigest.getInstance("SHA-256")
            require(verify.digest(temp.readBytes()).contentEquals(verify.digest(result.bytes))) { "Migrated asset verification failed." }
            try { java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            catch (_: java.nio.file.AtomicMoveNotSupportedException) { java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        } finally { temp.delete() }
        return backup
    }

    fun migrate(format: String, fromVersion: Int, targetVersion: Int, source: ByteArray): AssetMigrationResult {
        require(fromVersion >= 0 && targetVersion >= fromVersion)
        var version = fromVersion
        var bytes = source.copyOf()
        val steps = mutableListOf<String>()
        while (version < targetVersion) {
            val step = migrations[format]?.get(version) ?: error("No $format asset migration registered from version $version.")
            bytes = step.transform(bytes)
            version = step.toVersion
            steps += step.id
        }
        return AssetMigrationResult(bytes, fromVersion, version, steps)
    }
}
