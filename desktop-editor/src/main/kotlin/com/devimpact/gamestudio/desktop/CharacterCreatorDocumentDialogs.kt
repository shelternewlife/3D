package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.devimpact.gamestudio.core.GameObjectSceneDocument
import java.text.DateFormat
import java.util.Date

@Composable
internal fun CharacterCreatorVersionHistoryDialog(
    store: CharacterCreatorDocumentStore,
    documentId: String,
    documentName: String,
    createdAtMillis: Long,
    currentScene: GameObjectSceneDocument,
    onRestore: (LoadedCharacterCreatorDocument) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var refresh by remember(documentId) { mutableIntStateOf(0) }
    val versions = remember(documentId, refresh) { store.listVersions(documentId) }
    var versionName by remember(documentId) { mutableStateOf("Revision ${versions.size + 1}") }
    var description by remember(documentId) { mutableStateOf("") }
    var comparisonMessage by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Character Document — Version History") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Versions are immutable scene snapshots. Restoring first creates a safety version of the current scene.")
                OutlinedTextField(
                    value = versionName,
                    onValueChange = { versionName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Version name") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Description") },
                    minLines = 2,
                    maxLines = 4
                )
                Button(
                    onClick = {
                        runCatching {
                            store.createVersion(documentId, documentName, currentScene, createdAtMillis, versionName, description)
                        }.onSuccess {
                            onStatus("Created version '${it.manifest.versionName}'.")
                            versionName = "Revision ${versions.size + 2}"
                            description = ""
                            refresh++
                        }.onFailure { onStatus("Version creation failed: ${it.message}") }
                    },
                    enabled = versionName.isNotBlank()
                ) { Text("Create Version") }

                Text("Saved versions: ${versions.size}", style = MaterialTheme.typography.titleSmall)
                if (versions.isEmpty()) Text("No named versions have been created.")
                versions.asReversed().forEach { version ->
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(version.manifest.versionName ?: "Untitled version", style = MaterialTheme.typography.titleSmall)
                            Text(DateFormat.getDateTimeInstance().format(Date(version.manifest.savedAtMillis)))
                            Text(version.manifest.description.orEmpty(), style = MaterialTheme.typography.bodySmall)
                            Text("SHA-256: ${version.manifest.sceneSha256.take(16)}…", style = MaterialTheme.typography.labelSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    runCatching {
                                        store.createVersion(documentId, documentName, currentScene, createdAtMillis,
                                            "Before restore", "Automatic safety snapshot before restoring a previous version.")
                                        store.loadVersion(version)
                                    }.onSuccess {
                                        onRestore(it)
                                        onStatus("Restored version '${version.manifest.versionName}'.")
                                    }.onFailure { onStatus("Version restore failed: ${it.message}") }
                                }) { Text("Restore") }
                                TextButton(onClick = {
                                    runCatching { store.deleteVersion(version) }
                                        .onSuccess { refresh++; onStatus("Deleted version '${version.manifest.versionName}'.") }
                                        .onFailure { onStatus("Version deletion failed: ${it.message}") }
                                }) { Text("Delete") }
                            }
                        }
                    }
                }
                if (versions.size >= 2) {
                    TextButton(onClick = {
                        runCatching { store.compare(versions[versions.lastIndex - 1], versions.last()) }
                            .onSuccess { result ->
                                comparisonMessage = if (result.identical) "The two latest versions are identical."
                                else "Latest-version comparison: ${result.changedObjectIds.size} changed/added/removed object(s), scene settings changed: ${result.changedSceneSettings}. Non-object scene data changed: ${result.changedOtherSceneData}. This is not a vertex-level topology diff."
                            }.onFailure { comparisonMessage = "Comparison failed: ${it.message}" }
                    }) { Text("Compare two latest versions") }
                }
                if (comparisonMessage.isNotBlank()) Text(comparisonMessage, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
internal fun CharacterCreatorRecoveryDialog(
    candidate: CharacterCreatorRecoveryCandidate,
    store: CharacterCreatorDocumentStore,
    onRestore: (LoadedCharacterCreatorDocument) -> Unit,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Character Creator Recovery Available") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(candidate.manifest.documentName, style = MaterialTheme.typography.titleMedium)
                Text("Last autosave: " + DateFormat.getDateTimeInstance().format(Date(candidate.manifest.savedAtMillis)))
                Text("Document ID: ${candidate.manifest.documentId}", style = MaterialTheme.typography.bodySmall)
                Text("The recovery checkpoint is checksum-verified and will not overwrite the original document file.")
            }
        },
        confirmButton = {
            Button(onClick = {
                runCatching { store.load(candidate.file) }
                    .onSuccess { onRestore(it); runCatching { store.clearRecoveries(candidate.manifest.documentId) }; onStatus("Recovered autosave from ${Date(candidate.manifest.savedAtMillis)}."); onDismiss() }
                    .onFailure { onStatus("Recovery failed: ${it.message}") }
            }) { Text("Restore Recovery") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    runCatching { store.discardRecovery(candidate) }
                        .onSuccess { onStatus("Recovery checkpoint discarded."); onDismiss() }
                        .onFailure { onStatus("Could not discard recovery: ${it.message}") }
                }) { Text("Discard") }
                TextButton(onClick = onDismiss) { Text("Later") }
            }
        }
    )
}
