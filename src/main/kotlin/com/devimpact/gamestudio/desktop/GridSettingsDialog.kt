package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*
import kotlin.math.round

@Composable
internal fun GridSettingsDialog(
    document: GameObjectSceneDocument,
    onDocumentChange: (GameObjectSceneDocument) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val settings = document.settings
    fun update(next: SceneSettings, message: String = "Grid settings applied to the active scene.") {
        onDocumentChange(document.copy(settings = next))
        onStatus(message)
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxWidth().widthIn(min = 460.dp, max = 640.dp).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Grid Settings", style = MaterialTheme.typography.titleLarge)
                        Text("Configure the editor grid and transform snapping.", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Divider()
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.gridVisible,
                        onCheckedChange = { update(settings.copy(gridVisible = it), if (it) "Scene grid displayed." else "Scene grid hidden.") }
                    )
                    Column {
                        Text("Show Grid")
                        Text("Controls the grid drawn in the 3D scene viewport.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.snapToGrid,
                        onCheckedChange = { update(settings.copy(snapToGrid = it), if (it) "Snap to Grid enabled for future transform edits." else "Snap to Grid disabled.") }
                    )
                    Column {
                        Text("Snap to Grid")
                        Text("New position changes are rounded to the configured cell size.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                var cellSize by remember(settings.gridSize) { mutableStateOf(settings.gridSize.toString()) }
                OutlinedTextField(
                    value = cellSize,
                    onValueChange = { value ->
                        cellSize = value
                        value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.1f..100f }?.let {
                            update(settings.copy(gridSize = it))
                        }
                    },
                    label = { Text("Grid Cell Size (0.1–100 units)") },
                    supportingText = { Text("Distance between adjacent grid lines and snap increments.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                var extent by remember(settings.gridExtent) { mutableStateOf(settings.gridExtent.toString()) }
                OutlinedTextField(
                    value = extent,
                    onValueChange = { value ->
                        extent = value
                        value.toIntOrNull()?.takeIf { it in 1..200 }?.let {
                            update(settings.copy(gridExtent = it))
                        }
                    },
                    label = { Text("Grid Half Extent (1–200 cells)") },
                    supportingText = { Text("Number of cells extending from the origin in each direction.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Divider()
                Text("Apply Snap to All", style = MaterialTheme.typography.titleMedium)
                Text("Immediately moves every scene object's position to the nearest grid intersection using the current cell size.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = {
                    val step = settings.gridSize
                    val snapped = document.objects.map { obj ->
                        val p = obj.transform.position
                        obj.copy(transform = obj.transform.copy(position = Float3(
                            round(p.x / step) * step,
                            round(p.y / step) * step,
                            round(p.z / step) * step
                        )))
                    }
                    onDocumentChange(document.copy(objects = snapped, settings = settings))
                    onStatus("Applied ${step}-unit grid snapping to ${snapped.size} scene objects.")
                }, modifier = Modifier.fillMaxWidth()) {
                    Text("Snap All Scene Objects")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        update(settings.copy(gridVisible = true, snapToGrid = false, gridSize = 1f, gridExtent = 20))
                        cellSize = "1.0"
                        extent = "20"
                        onStatus("Grid settings reset to visible, 1-unit cells and 20-cell extent.")
                    }) { Text("Reset Grid") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onDismiss) { Text("Done") }
                }
            }
        }
    }
}
