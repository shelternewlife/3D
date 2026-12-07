package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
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

@Composable
internal fun ConsoleDialog() {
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
                Text("${entries.size} / 5000 entries", style = MaterialTheme.typography.bodySmall)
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
                "Live editor events, runtime state changes and uncaught application errors. Latest 5,000 entries are retained.",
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
