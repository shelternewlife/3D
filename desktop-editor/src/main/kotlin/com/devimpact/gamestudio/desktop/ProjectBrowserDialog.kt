package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JOptionPane

@Composable
internal fun ProjectBrowserDialog(
    projectDirectory: File,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit
) {
    var currentDirectory by remember(projectDirectory) { mutableStateOf(projectDirectory) }
    var selectedFile by remember { mutableStateOf<File?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("") }
    var newFolderName by remember { mutableStateOf("New Folder") }
    var renameValue by remember(selectedFile) { mutableStateOf(selectedFile?.name ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember(selectedFile, refreshKey) {
        mutableStateOf(selectedFile?.let { file ->
            if (!file.isFile) "Folder — ${file.listFiles()?.size ?: 0} item(s)"
            else buildString {
                appendLine(file.name)
                appendLine("Size: ${file.length()} bytes")
                appendLine("Modified: ${java.util.Date(file.lastModified())}")
                appendLine("Type: ${file.extension.ifBlank { "unknown" }}")
                if (file.extension.lowercase() in setOf("txt", "md", "json", "xml", "kt", "kts", "java", "glsl", "vert", "frag", "d3script", "properties", "gradle")) {
                    appendLine()
                    append(file.readText(Charsets.UTF_8).take(16000))
                    if (file.length() > 16000) appendLine("\n… preview truncated at 16 KB")
                } else appendLine("\nBinary or unsupported preview format. Use Open to launch it with the system application.")
            }
        } ?: "Select a file or folder to inspect it.")
    }
    val entries = remember(currentDirectory, refreshKey, filter) {
        currentDirectory.listFiles()?.filter { file ->
            !file.name.startsWith(".git") && file.name != ".gradle" && file.name != "build" &&
                (filter.isBlank() || file.name.contains(filter, ignoreCase = true))
        }?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })) ?: emptyList()
    }
    fun refresh() { refreshKey++; selectedFile = selectedFile?.takeIf { it.exists() } }
    fun perform(action: () -> Unit) {
        try { action(); error = null; refresh() }
        catch (e: Exception) { error = e.message ?: "Project browser operation failed." }
    }
    fun importFiles() {
        val chooser = JFileChooser().apply { dialogTitle = "Import files into project"; isMultiSelectionEnabled = true }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) perform {
            val sources = chooser.selectedFiles.toList()
            require(sources.isNotEmpty()) { "Choose at least one file." }
            sources.forEach { source ->
                var destination = File(currentDirectory, source.name)
                var suffix = 2
                while (destination.exists()) {
                    destination = File(currentDirectory, "${source.nameWithoutExtension}-${suffix++}" +
                        if (source.extension.isBlank()) "" else ".${source.extension}")
                }
                require(source.isFile && source.canRead()) { "Cannot read ${source.name}" }
                source.copyTo(destination)
            }
            onStatus("Imported ${sources.size} file(s) into ${currentDirectory.relativeTo(projectDirectory).invariantSeparatorsPath.ifBlank { "." }}.")
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface {
            Column(
                Modifier.fillMaxWidth().widthIn(min = 760.dp, max = 1120.dp)
                    .heightIn(min = 560.dp, max = 820.dp).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Project Browser", style = MaterialTheme.typography.titleLarge)
                        Text(projectDirectory.absolutePath, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(enabled = currentDirectory != projectDirectory, onClick = {
                        currentDirectory.parentFile?.takeIf { it.canonicalFile.toPath().startsWith(projectDirectory.canonicalFile.toPath()) }?.let { currentDirectory = it; selectedFile = null }
                    }) { Text("Up") }
                    OutlinedButton(onClick = { currentDirectory = projectDirectory; selectedFile = null }) { Text("Project Root") }
                    OutlinedButton(onClick = { refresh() }) { Text("Refresh") }
                    OutlinedButton(onClick = { importFiles() }) { Text("Import Files") }
                    OutlinedButton(onClick = {
                        val chooser = JFileChooser(currentDirectory).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = "Choose project folder" }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val chosen = chooser.selectedFile.canonicalFile
                            if (chosen.toPath().startsWith(projectDirectory.canonicalFile.toPath())) { currentDirectory = chosen; selectedFile = null }
                            else error = "You can only browse folders inside the current project."
                        }
                    }) { Text("Locate Folder") }
                }
                Text("Location: ${currentDirectory.relativeTo(projectDirectory).invariantSeparatorsPath.ifBlank { "/" }}", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(filter, { filter = it }, label = { Text("Search this folder") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(0.52f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${entries.size} item(s)", style = MaterialTheme.typography.titleSmall)
                        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                            items(entries, key = { it.absolutePath }) { file ->
                                val selected = selectedFile?.canonicalFile == file.canonicalFile
                                TextButton(
                                    onClick = {
                                        if (file.isDirectory && selected) { currentDirectory = file; selectedFile = null }
                                        else selectedFile = file
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text((if (selected) "● " else "") + (if (file.isDirectory) "▸ " else "  ") + file.name + if (file.isDirectory) "/" else "", maxLines = 1)
                                }
                            }
                        }
                        OutlinedTextField(newFolderName, { newFolderName = it }, label = { Text("New folder name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { perform {
                            val name = newFolderName.trim()
                            require(name.isNotBlank() && name !in setOf(".", "..") && !name.contains('/') && !name.contains('\\')) { "Enter a valid folder name." }
                            val folder = File(currentDirectory, name)
                            require(folder.mkdirs()) { "Folder already exists or could not be created." }
                            selectedFile = folder
                            onStatus("Created folder: ${folder.relativeTo(projectDirectory).invariantSeparatorsPath}")
                        } }) { Text("Create Folder") }
                    }
                    Divider(Modifier.fillMaxHeight().width(1.dp))
                    Column(Modifier.weight(0.48f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Selection & Preview", style = MaterialTheme.typography.titleSmall)
                        Text(selectedFile?.name ?: "Nothing selected", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(
                            value = preview ?: "",
                            onValueChange = {},
                            readOnly = true,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            label = { Text("File preview / details") }
                        )
                        OutlinedTextField(renameValue, { renameValue = it }, label = { Text("Rename selected item") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = selectedFile != null)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(enabled = selectedFile?.isFile == true, onClick = {
                                val file = selectedFile ?: return@Button
                                perform { require(Desktop.isDesktopSupported()) { "Desktop file opening is unavailable on this system." }; Desktop.getDesktop().open(file); onStatus("Opened ${file.name} with the system application.") }
                            }) { Text("Open") }
                            OutlinedButton(enabled = selectedFile != null, onClick = {
                                val file = selectedFile ?: return@OutlinedButton
                                perform {
                                    val name = renameValue.trim()
                                    require(name.isNotBlank() && name != "." && name != ".." && !name.contains('/') && !name.contains('\\')) { "Enter a valid name." }
                                    val target = File(file.parentFile, name)
                                    require(!target.exists()) { "An item with that name already exists." }
                                    require(file.renameTo(target)) { "Could not rename the selected item." }
                                    selectedFile = target
                                    onStatus("Renamed to ${target.name}.")
                                }
                            }) { Text("Rename") }
                            OutlinedButton(enabled = selectedFile != null, onClick = {
                                val file = selectedFile ?: return@OutlinedButton
                                if (JOptionPane.showConfirmDialog(null, "Permanently delete ${file.name} and its contents?", "Delete Project Item", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) perform {
                                    require(file.canonicalFile != projectDirectory.canonicalFile) { "The project root cannot be deleted." }
                                    file.deleteRecursively()
                                    selectedFile = null
                                    onStatus("Deleted ${file.name}.")
                                }
                            }) { Text("Delete") }
                        }
                    }
                }
                if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
