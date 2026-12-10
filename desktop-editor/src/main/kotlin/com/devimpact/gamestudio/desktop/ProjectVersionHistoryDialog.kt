package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ProjectVersionHistoryDialog(projectDirectory:File,onStatus:(String)->Unit,onDismiss:()->Unit) {
    val control=remember(projectDirectory.canonicalPath) { ProjectVersionControl(projectDirectory) }
    var refresh by remember { mutableIntStateOf(0) }
    val versions=remember(projectDirectory,refresh) { control.listVersions() }
    var selectedId by remember(versions) { mutableStateOf(versions.lastOrNull()?.id) }
    var compareId by remember(versions) { mutableStateOf(versions.getOrNull(versions.lastIndex-1)?.id) }
    var label by remember { mutableStateOf("Revision") }
    var changes by remember { mutableStateOf<List<ProjectFileChange>>(emptyList()) }
    var diffText by remember { mutableStateOf("") }
    var diffAgainstWorking by remember { mutableStateOf(true) }
    var restorePlan by remember { mutableStateOf<ProjectRestorePlan?>(null) }
    var message by remember { mutableStateOf("Immutable file snapshots, SHA-256 comparison and conflict-aware restoration.") }

    fun refreshHistory() { refresh++; changes=emptyList(); restorePlan=null }
    fun restore(resolution:ConflictResolution) {
        val plan=restorePlan?:return
        runCatching { control.restore(plan.version.id,resolution) }.onSuccess { result ->
            message="Restored ${result.restoredFiles} file(s), deleted ${result.deletedFiles}; preserved ${result.preservedConflicts.size} conflict(s). Backup: ${result.backupVersion.id}"
            onStatus(message); refreshHistory()
        }.onFailure { message="Restore failed: ${it.message}" }
    }

    AlertDialog(onDismissRequest=onDismiss,modifier=Modifier.fillMaxWidth(0.96f),
        title={ Text("Project Version History & Conflicts") },
        text={
            Column(Modifier.fillMaxWidth().heightIn(max=740.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    OutlinedTextField(label,{label=it},Modifier.weight(1f),label={Text("Revision name")},singleLine=true)
                    Button(onClick={
                        runCatching { control.createSnapshot(label) }.onSuccess {
                            message="Saved revision '${it.name}' with ${it.fileCount} files."; refreshHistory()
                        }.onFailure { message="Snapshot failed: ${it.message}" }
                    }) { Text("Save version") }
                }
                Text("Saved revisions: ${versions.size}",style=MaterialTheme.typography.titleMedium)
                if(versions.isEmpty()) Text("No revisions exist yet.")
                versions.asReversed().forEach { version ->
                    Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(
                        containerColor=if(version.id==selectedId) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    )) {
                        Column(Modifier.fillMaxWidth().padding(8.dp)) {
                            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                                RadioButton(selectedId==version.id,onClick={selectedId=version.id;restorePlan=null})
                                Column(Modifier.weight(1f)) {
                                    Text(version.name,style=MaterialTheme.typography.titleSmall)
                                    Text(DateFormat.getDateTimeInstance().format(Date(version.createdAtMillis)))
                                }
                            }
                            Text("${version.fileCount} files • ${version.totalBytes} bytes • ${version.id}")
                        }
                    }
                }
                Text("Compare file contents",style=MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Button(enabled=selectedId!=null,onClick={ selectedId?.let { changes=control.compareWithWorkingTree(it); diffAgainstWorking=true; diffText="" } }) { Text("Compare with current files") }
                    OutlinedButton(enabled=selectedId!=null && compareId!=null,onClick={
                        val a=compareId; val b=selectedId
                        if(a!=null && b!=null) { changes=control.compare(a,b); diffAgainstWorking=false; diffText="" }
                    }) { Text("Compare revisions") }
                }
                versions.filter { it.id!=selectedId }.forEach { version ->
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(compareId==version.id,onClick={compareId=version.id})
                        Text("Compare against ${version.name}")
                    }
                }
                if(changes.isNotEmpty()) {
                    Text("Detected file changes: ${changes.size}",style=MaterialTheme.typography.titleSmall)
                    changes.take(250).forEach { item ->
                        TextButton(onClick={
                            diffText=runCatching {
                                if(diffAgainstWorking) control.textDiffWithWorkingTree(selectedId!!,item.path)
                                else control.textDiff(compareId!!,selectedId!!,item.path)
                            }.getOrElse { "Could not compare file: ${it.message}" }
                        }) { Text("${item.kind}: ${item.path} (${item.beforeBytes?: "—"} → ${item.afterBytes?: "—"} bytes)") }
                    }
                    if(diffText.isNotBlank()) {
                        Text("Selected file content diff",style=MaterialTheme.typography.titleSmall)
                        Surface(Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surfaceVariant) {
                            Text(diffText,Modifier.padding(8.dp),style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Divider()
                Text("Restore selected revision",style=MaterialTheme.typography.titleMedium)
                Button(enabled=selectedId!=null,onClick={
                    runCatching { control.analyzeRestore(selectedId!!) }.onSuccess { plan ->
                        if(plan.conflicts.isEmpty()) {
                            runCatching { control.restore(plan.version.id,ConflictResolution.RESTORE_VERSION) }.onSuccess { result ->
                                message="Restored ${result.restoredFiles} file(s) and removed ${result.deletedFiles}. Backup: ${result.backupVersion.id}"
                                onStatus(message); refreshHistory()
                            }.onFailure { message="Restore failed: ${it.message}" }
                        } else {
                            restorePlan=plan
                            message="Restore paused: ${plan.conflicts.size} file conflict(s) need a resolution."
                        }
                    }.onFailure { message="Restore analysis failed: ${it.message}" }
                }) { Text("Analyze and restore") }
                restorePlan?.takeIf { it.conflicts.isNotEmpty() }?.let { plan ->
                    Text("Conflicting files (${plan.conflicts.size})",color=MaterialTheme.colorScheme.error)
                    plan.conflicts.take(100).forEach { Text("• $it") }
                    Text("Choose how to resolve all listed conflicts:")
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick={restore(ConflictResolution.KEEP_CURRENT)}) { Text("Keep current") }
                        OutlinedButton(onClick={restore(ConflictResolution.RESTORE_VERSION)}) { Text("Use revision") }
                        Button(onClick={restore(ConflictResolution.KEEP_BOTH)}) { Text("Keep both") }
                    }
                }
                Text(message,style=MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton={TextButton(onClick=onDismiss){Text("Close")}}
    )
}
