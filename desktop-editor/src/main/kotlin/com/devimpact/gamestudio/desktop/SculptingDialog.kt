package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.devimpact.gamestudio.core.Float3
import com.devimpact.gamestudio.core.MeshSculptBrush

/**
 * Numeric world-local sculpt stroke editor. Every Apply invokes MeshSculpting against the
 * selected object's EditableMesh; it does not merely change a preview parameter.
 */
@Composable
fun SculptingDialog(
    onDismiss: () -> Unit,
    onApply: (Float3, Float, Float, MeshSculptBrush, Boolean) -> Unit
) {
    var x by remember { mutableStateOf(0f) }
    var y by remember { mutableStateOf(0f) }
    var z by remember { mutableStateOf(0.8f) }
    var radius by remember { mutableStateOf(0.45f) }
    var strength by remember { mutableStateOf(0.35f) }
    var brushIndex by remember { mutableStateOf(0) }
    var dynamicTopology by remember { mutableStateOf(false) }
    val brushes = MeshSculptBrush.values()
    val brush = brushes[brushIndex]

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sculpt selected mesh") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text("Stroke center X: %.2f".format(x))
                Slider(value = x, onValueChange = { x = it }, valueRange = -1f..1f)
                Text("Stroke center Y: %.2f".format(y))
                Slider(value = y, onValueChange = { y = it }, valueRange = -1f..1f)
                Text("Stroke center Z: %.2f".format(z))
                Slider(value = z, onValueChange = { z = it }, valueRange = -1f..1f)
                Text("Brush radius: %.2f".format(radius))
                Slider(value = radius, onValueChange = { radius = it }, valueRange = 0.05f..2f)
                Text("Brush strength: %.2f".format(strength))
                Slider(value = strength, onValueChange = { strength = it }, valueRange = 0f..2f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { brushIndex = (brushIndex + 1) % brushes.size }) {
                        Text("Brush: $brush")
                    }
                    Row {
                        Checkbox(checked = dynamicTopology, onCheckedChange = { dynamicTopology = it })
                        Text("Dynamic topology")
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(Float3(x, y, z), radius, strength, brush, dynamicTopology) }) {
                Text("Apply real sculpt stroke")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
