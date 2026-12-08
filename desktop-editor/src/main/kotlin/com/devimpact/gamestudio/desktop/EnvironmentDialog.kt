package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*

@Composable
internal fun EnvironmentDialog(
    document: GameObjectSceneDocument,
    onDocumentChange: (GameObjectSceneDocument) -> Unit,
    onStatus: (String) -> Unit,
    onOpenAssetEditor: () -> Unit,
    onDismiss: () -> Unit
) {
    val settings = document.settings
    fun update(next: SceneSettings) {
        onDocumentChange(document.copy(settings = next))
        onStatus("Environment settings applied to the active scene.")
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxWidth().widthIn(min = 440.dp, max = 620.dp).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Environment", style = MaterialTheme.typography.titleLarge)
                        Text("Control the scene background and ambient illumination.", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Divider()
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.environmentEnabled,
                        onCheckedChange = { update(settings.copy(environmentEnabled = it)) }
                    )
                    Column {
                        Text("Enable Environment")
                        Text("When disabled, the environment background is not rendered.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("Ambient Lighting", style = MaterialTheme.typography.titleMedium)
                Text("Ambient intensity controls the scene's base illumination.", style = MaterialTheme.typography.bodySmall)
                var ambient by remember(settings.ambientIntensity) { mutableStateOf(settings.ambientIntensity.toString()) }
                OutlinedTextField(
                    value = ambient,
                    onValueChange = { value ->
                        ambient = value
                        value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f }?.let {
                            update(settings.copy(ambientIntensity = it))
                        }
                    },
                    label = { Text("Ambient Intensity (0–1)") },
                    supportingText = { Text("0 = no ambient contribution, 1 = maximum ambient contribution") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Divider()
                Text("Environment Background Color", style = MaterialTheme.typography.titleMedium)
                Text("RGB values are normalized from 0 to 1 and update the scene viewport background.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Red" to settings.environmentColor.x, "Green" to settings.environmentColor.y, "Blue" to settings.environmentColor.z)
                        .forEachIndexed { index, pair ->
                            var value by remember(settings.environmentColor) { mutableStateOf(pair.second.toString()) }
                            OutlinedTextField(
                                value = value,
                                onValueChange = { input ->
                                    value = input
                                    input.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f }?.let { component ->
                                        val color = when (index) {
                                            0 -> settings.environmentColor.copy(x = component)
                                            1 -> settings.environmentColor.copy(y = component)
                                            else -> settings.environmentColor.copy(z = component)
                                        }
                                        update(settings.copy(environmentColor = color))
                                    }
                                },
                                label = { Text(pair.first) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOpenAssetEditor) { Text("Open Environment Asset Editor") }
                    OutlinedButton(onClick = {
                        update(settings.copy(
                            environmentEnabled = true,
                            environmentColor = Float3(0.12f, 0.16f, 0.22f),
                            ambientIntensity = 0.25f
                        ))
                        onStatus("Environment reset to the default dark studio background.")
                    }) { Text("Reset Environment") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onDismiss) { Text("Done") }
                }
                Text(
                    "Changes are applied to the active scene immediately and are saved with the scene.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
