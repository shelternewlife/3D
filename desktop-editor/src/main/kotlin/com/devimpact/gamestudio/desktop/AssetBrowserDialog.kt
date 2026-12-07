package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

@Composable
internal fun AssetBrowserDialog(projectDirectory: File, onDismiss: () -> Unit, onStatus: (String) -> Unit) {
    val root = remember(projectDirectory) { File(projectDirectory, "assets").canonicalFile }
    var folder by remember { mutableStateOf(root) }
    var selected by remember { mutableStateOf<File?>(null) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("Browse and manage real files in the project's assets directory.") }
    var rename by remember { mutableStateOf("") }
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf("NewFolder") }

    fun inside(file: File) = runCatching { file.canonicalFile.toPath().startsWith(root.toPath()) }.getOrDefault(false)
    fun status(value: String) { message = value; onStatus(value) }
    fun reload() { refresh++; selected = null }
    LaunchedEffect(root) { if (!root.exists()) root.mkdirs() }

    val entries = remember(folder, query, filter, refresh) {
        runCatching {
            folder.listFiles()?.filter { f ->
                val ext = f.extension.lowercase()
                val typeMatch = when (filter) {
                    "Folders" -> f.isDirectory
                    "Images" -> ext in setOf("png","jpg","jpeg","webp","bmp","gif")
                    "Models" -> ext in setOf("glb","gltf","obj","fbx","dae","blend")
                    "Audio" -> ext in setOf("wav","ogg","mp3")
                    "Scripts" -> ext in setOf("glsl","vert","frag","d3script","kt","java")
                    else -> true
                }
                typeMatch && f.name.contains(query, true)
            }?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }).orEmpty()
        }.getOrDefault(emptyList())
    }
    val preview = remember(selected, refresh) {
        val f = selected
        if (f == null || !f.isFile || !inside(f)) "" else when (f.extension.lowercase()) {
            "txt","md","json","xml","glsl","vert","frag","d3script","properties","gradle","kt","java","csv","yml","yaml" ->
                runCatching { f.bufferedReader().use { it.readText().take(20000) } }.getOrElse { "Preview failed: ${it.message}" }
            "png","jpg","jpeg","bmp","gif" -> runCatching {
                val image = javax.imageio.ImageIO.read(f)
                if (image == null) "Image preview unavailable." else "Image: ${image.width} × ${image.height} px\n${f.length()} bytes"
            }.getOrElse { "Image metadata unavailable: ${it.message}" }
            else -> "No built-in preview for this file type. Use Open to launch its associated desktop application."
        }
    }

    Dialog(onCloseRequest = onDismiss, title = "Asset Browser") {
        Surface {
            Column(Modifier.fillMaxWidth().widthIn(min = 780.dp, max = 1180.dp).heightIn(min = 570.dp, max = 820.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text("Asset Browser", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { folder = root; selected = null }) { Text("Asset Root") }
                    OutlinedButton(onClick = { if (folder != root) { folder = folder.parentFile ?: root; selected = null } }, enabled = folder != root) { Text("Up") }
                    OutlinedButton(onClick = { reload() }) { Text("Refresh") }
                    Button(onClick = {
                        val chooser = JFileChooser().apply { dialogTitle = "Import assets"; isMultiSelectionEnabled = true }
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val added = chooser.selectedFiles.map { src ->
                                var dst = File(folder, src.name); var n = 2
                                while (dst.exists()) dst = File(folder, "${src.nameWithoutExtension}-${n++}.${src.extension}")
                                src.copyTo(dst); dst.name
                            }
                            reload(); status("Imported ${added.size} file(s): ${added.joinToString()}")
                        }
                    }) { Text("Import") }
                    OutlinedButton(onClick = {
                        val dir = File(folder, newFolder.trim())
                        if (newFolder.isBlank() || dir.exists() || !inside(dir)) status("Enter a valid unused folder name.")
                        else if (dir.mkdir()) { reload(); status("Created folder ${dir.name}") } else status("Could not create folder.")
                    }) { Text("New Folder") }
                }
                Text("assets/" + folder.relativeTo(root).invariantSeparatorsPath.let { if (it == ".") "" else "$it/" }, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { query = it }, label = { Text("Search assets") }, singleLine = true, modifier = Modifier.weight(1f))
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { menu = true }) { Text(filter) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            listOf("All","Folders","Images","Models","Audio","Scripts").forEach { item ->
                                DropdownMenuItem(text = { Text(item) }, onClick = { filter = item; menu = false })
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1.1f)) {
                        Text("ASSET FILES • ${entries.size}", style = MaterialTheme.typography.labelMedium)
                        LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))) {
                            items(entries, key = { it.absolutePath }) { file ->
                                Row(Modifier.fillMaxWidth().background(if (selected == file) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                                    .clickable { if (file.isDirectory) { folder = file; selected = null } else { selected = file; rename = file.name } }
                                    .padding(9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(if (file.isDirectory) "📁" else "📄")
                                    Column {
                                        Text(file.name)
                                        Text(if (file.isDirectory) "Folder" else "${file.extension.ifBlank { "File" }} • ${file.length()} bytes", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                    Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("ASSET INSPECTOR", style = MaterialTheme.typography.labelMedium)
                        Text(selected?.name ?: "No asset selected", style = MaterialTheme.typography.titleMedium)
                        val file = selected
                        if (file != null && file.exists() && inside(file)) {
                            Text(file.relativeTo(root).invariantSeparatorsPath, style = MaterialTheme.typography.bodySmall)
                            Text("${file.length()} bytes • Modified ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(java.util.Date(file.lastModified()))}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Button(onClick = { runCatching {
                                    check(Desktop.isDesktopSupported()) { "Desktop integration unavailable." }
                                    Desktop.getDesktop().open(file); status("Opened ${file.name}")
                                }.onFailure { status("Open failed: ${it.message}") } }, enabled = file.isFile) { Text("Open") }
                                OutlinedButton(onClick = { rename = file.name; renameOpen = true }) { Text("Rename") }
                                OutlinedButton(onClick = { deleteOpen = true }) { Text("Delete") }
                            }
                            OutlinedTextField(preview, {}, readOnly = true, label = { Text("Preview / metadata") }, modifier = Modifier.fillMaxWidth().weight(1f), minLines = 8)
                        } else {
                            Text("Select a file to inspect it, or select a folder to navigate into it.")
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Text(message, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (renameOpen) AlertDialog(onDismissRequest = { renameOpen = false }, title = { Text("Rename asset") },
        text = { OutlinedTextField(rename, { rename = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = {
            val src = selected
            val dst = if (src == null) null else File(src.parentFile, rename.trim())
            if (src == null || rename.isBlank() || dst == null || !inside(dst) || dst.exists()) status("Invalid name or destination already exists.")
            else if (src.renameTo(dst)) { selected = dst; refresh++; status("Renamed to ${dst.name}") } else status("Rename failed.")
            renameOpen = false
        }) { Text("Rename") } },
        dismissButton = { TextButton(onClick = { renameOpen = false }) { Text("Cancel") } })

    if (deleteOpen) AlertDialog(onDismissRequest = { deleteOpen = false }, title = { Text("Delete asset?") },
        text = { Text("This permanently deletes the selected file or folder and its contents.") },
        confirmButton = { TextButton(onClick = {
            val target = selected
            if (target != null && target != root && inside(target)) {
                val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
                status(if (ok) "Deleted ${target.name}" else "Delete failed.")
                reload()
            }
            deleteOpen = false
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleteOpen = false }) { Text("Cancel") } })
}
