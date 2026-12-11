package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import com.devimpact.gamestudio.core.MorphTargets

@Composable
fun MorphTargetsDialog(
    initial: Map<String, Float>,
    onDismiss: () -> Unit,
    onApply: (Map<String, Float>) -> Unit
) {
    var weights by remember(initial) { mutableStateOf(initial.toMutableMap()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Morph Targets / Blend Shapes") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text("Face and body groups deform their corresponding mesh regions. Use 0.01 weight increments; asymmetric left/right controls are independent.")
                MorphTargets.definitions.groupBy { it.category }.forEach { (category, targets) ->
                    Text(category + " controls")
                    targets.forEach { target ->
                        val value = weights[target.id] ?: 0f
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(target.label)
                            Text("%.2f".format(value))
                        }
                        Slider(
                            value = value,
                            onValueChange = { next -> weights = weights.toMutableMap().apply { put(target.id, next) } },
                            valueRange = 0f..1f,
                            steps = 99
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(weights) }) { Text("Apply to Character") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { weights = mutableMapOf() }) { Text("Reset All") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
