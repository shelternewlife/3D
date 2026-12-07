package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.swing.JFileChooser
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.concurrent.atomic.AtomicBoolean

internal data class ConsoleEntry(
    val time: String,
    val level: String,
    val source: String,
    val message: String
) {
    fun format(): String = "$time [$level] [$source] $message"
}

internal object ConsoleLogStore {
    private val lock = Any()
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val mutableEntries = MutableStateFlow<List<ConsoleEntry>>(emptyList())
    val entries = mutableEntries

    fun log(level: String, source: String, message: String) {
        val cleanMessage = message.trimEnd()
        if (cleanMessage.isBlank()) return
        val entry = ConsoleEntry(LocalDateTime.now().format(formatter), level.uppercase(), source, cleanMessage)
        synchronized(lock) {
            mutableEntries.value = (mutableEntries.value + entry).takeLast(5000)
        }
    }

    fun info(source: String, message: String) = log("INFO", source, message)
    fun warning(source: String, message: String) = log("WARNING", source, message)
    fun error(source: String, message: String) = log("ERROR", source, message)
    fun debug(source: String, message: String) = log("DEBUG", source, message)

    fun clear() {
        synchronized(lock) { mutableEntries.value = emptyList() }
    }
}

internal object ConsoleLogCapture {
    private val installed = AtomicBoolean(false)
    private val handler = object : Handler() {
        override fun publish(record: LogRecord?) {
            if (record == null || !isLoggable(record)) return
            val level = when {
                record.level.intValue() >= Level.SEVERE.intValue() -> "ERROR"
                record.level.intValue() >= Level.WARNING.intValue() -> "WARNING"
                record.level.intValue() <= Level.FINE.intValue() -> "DEBUG"
                else -> "INFO"
            }
            val detail = buildString {
                append(record.message ?: "")
                record.thrown?.let {
                    if (isNotEmpty()) append('\n')
                    append(it.stackTraceToString())
                }
            }
            ConsoleLogStore.log(level, record.loggerName ?: "JVM", detail)
        }
        override fun flush() = Unit
        override fun close() = Unit
    }

    fun install() {
        if (!installed.compareAndSet(false, true)) return
        runCatching {
            handler.level = Level.ALL
            Logger.getLogger("").apply {
                level = Level.ALL
                addHandler(handler)
            }
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                ConsoleLogStore.error("UncaughtException", "Thread '${'$'}{thread.name}': ${'$'}{error.stackTraceToString()}")
                previous?.uncaughtException(thread, error)
            }
            ConsoleLogStore.info("Console", "Console capture attached to the JVM root logger and uncaught-exception handler.")
        }.onFailure {
            installed.set(false)
            ConsoleLogStore.error("Console", "Could not install log capture: ${'$'}{it.message}")
        }
    }
}
@Composable
internal fun ConsoleDialog() {
    LaunchedEffect(Unit) { ConsoleLogCapture.install() }
    val entries by ConsoleLogStore.entries.collectAsState()
    var filter by remember { mutableStateOf("ALL") }
    var query by remember { mutableStateOf("") }
    var autoScroll by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val visibleEntries = remember(entries, filter, query) {
        entries.filter { entry ->
            (filter == "ALL" || entry.level == filter) &&
                (query.isBlank() || entry.message.contains(query, true) ||
                    entry.source.contains(query, true) || entry.level.contains(query, true))
        }
    }

    LaunchedEffect(visibleEntries.size, autoScroll) {
        if (autoScroll && visibleEntries.isNotEmpty()) listState.animateScrollToItem(visibleEntries.lastIndex)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CONSOLE", style = MaterialTheme.typography.titleLarge)
                Text("${entries.size} / 5000 entries • ${entries.count { it.level == "ERROR" }} errors • ${entries.count { it.level == "WARNING" }} warnings", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { autoScroll = !autoScroll }) {
                    Text(if (autoScroll) "Auto-scroll: ON" else "Auto-scroll: OFF")
                }
                TextButton(onClick = {
                    val text = visibleEntries.joinToString("\n") { it.format() }
                    runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
                        .onFailure { ConsoleLogStore.error("Console", "Could not copy console output: ${it.message}") }
                }) { Text("Copy visible") }
                TextButton(onClick = {
                    val chooser = JFileChooser().apply {
                        dialogTitle = "Export console log"
                        selectedFile = File("devimpact-console.log")
                    }
                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                        runCatching { chooser.selectedFile.writeText(entries.joinToString("\n") { it.format() }, Charsets.UTF_8) }
                            .onSuccess { ConsoleLogStore.info("Console", "Exported console log to ${chooser.selectedFile.absolutePath}") }
                            .onFailure { ConsoleLogStore.error("Console", "Log export failed: ${it.message}") }
                    }
                }) { Text("Export") }
                TextButton(onClick = { ConsoleLogStore.clear() }) { Text("Clear") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("ALL", "INFO", "WARNING", "ERROR", "DEBUG").forEach { level ->
                    if (filter == level) Button(onClick = { filter = level }) { Text(level) }
                    else OutlinedButton(onClick = { filter = level }) { Text(level) }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("Search messages") }
                )
            }
            Text(
                "Live JVM log records, uncaught exceptions, and editor/runtime events. Latest 5,000 entries are retained for this application session.",
                style = MaterialTheme.typography.bodySmall
            )
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                items(visibleEntries) { entry ->
                    Text(
                        entry.format(),
                        color = when (entry.level) {
                            "ERROR" -> MaterialTheme.colorScheme.error
                            "WARNING" -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
