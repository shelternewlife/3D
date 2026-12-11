package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*

@Composable
internal fun LightingDialog(
    scene: GameObjectSceneDocument,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onSelectObject: (String) -> Unit,
    onFrameObject: (String) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val lights = scene.objects.filter { it.light != null }
    var selectedId by remember(scene.objects.map { it.id to it.light }) {
        mutableStateOf(lights.firstOrNull()?.id)
    }
    val selected = lights.firstOrNull { it.id == selectedId }
    val light = selected?.light

    fun edit(action: (GameObjectScene) -> Unit) {
        runCatching {
            val graph = GameObjectScene(scene)
            action(graph)
            onSceneChange(graph.document())
        }.onFailure { onStatus("Lighting change failed: ${it.message}") }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(min = 620.dp, max = 820.dp)
                .heightIn(min = 420.dp, max = 720.dp),
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                Modifier.fillMaxSize().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("LIGHTING", style = MaterialTheme.typography.titleLarge)
                        Text("Manage real light components that affect rendered scene surfaces.", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        runCatching {
                            val graph = GameObjectScene(scene)
                            val created = graph.create(GameObjectType.LIGHT)
                            onSceneChange(graph.document())
                            selectedId = created.id
                            onSelectObject(created.id)
                            onStatus("Created a new light in the active scene.")
                        }.onFailure { onStatus("Could not create light: ${it.message}") }
                    }) { Text("Add Light") }
                    OutlinedButton(
                        enabled = selected != null,
                        onClick = {
                            selected?.let {
                                onSelectObject(it.id)
                                onFrameObject(it.id)
                                onStatus("Selected and framed ${it.name}.")
                            }
                        }
                    ) { Text("Select & Frame") }
                }
                Divider()
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.weight(0.36f).fillMaxHeight()) {
                        Text("Scene Lights (${lights.size})", style = MaterialTheme.typography.titleSmall)
                        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                            lights.forEach { item ->
                                val currentLight = item.light!!
                                TextButton(
                                    onClick = { selectedId = item.id; onSelectObject(item.id) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text((if (selectedId == item.id) "● " else "") + item.name)
                                        Text(
                                            currentLight.kind + if (currentLight.enabled && item.active) " • ON" else " • OFF",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                            if (lights.isEmpty()) {
                                Text("No lights in this scene. Use Add Light to create a Directional, Point or Spot light.")
                            }
                        }
                    }
                    Divider(Modifier.fillMaxHeight().width(1.dp))
                    Column(
                        Modifier.weight(0.64f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (selected == null || light == null) {
                            Text("Select a light to edit its settings.")
                        } else {
                            Text(selected.name, style = MaterialTheme.typography.titleMedium)
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(
                                    checked = light.enabled && selected.active,
                                    onCheckedChange = { enabled ->
                                        edit { it.setLightEnabled(selected.id, enabled) }
                                        onStatus(if (enabled) "Light enabled in the scene renderer." else "Light disabled in the scene renderer.")
                                    }
                                )
                                Text("Enabled")
                            }
                            Text("Light Type", style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                listOf("DIRECTIONAL", "POINT", "SPOT").forEach { kind ->
                                    if (light.kind == kind) Button(onClick = {}, enabled = false) { Text(kind) }
                                    else OutlinedButton(onClick = {
                                        edit { it.setLight(selected.id, light.copy(kind = kind)) }
                                    }) { Text(kind) }
                                }
                            }
                            var intensity by remember(selected.id, light.intensity) { mutableStateOf(light.intensity.toString()) }
                            OutlinedTextField(
                                value = intensity,
                                onValueChange = { value ->
                                    intensity = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..16f }?.let { v ->
                                        edit { it.setLight(selected.id, light.copy(intensity = v)) }
                                    }
                                },
                                label = { Text("Intensity (0–16)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            var range by remember(selected.id, light.range) { mutableStateOf(light.range.toString()) }
                            OutlinedTextField(
                                value = range,
                                onValueChange = { value ->
                                    range = value
                                    value.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.1f..1000f }?.let { v ->
                                        edit { it.setLight(selected.id, light.copy(range = v)) }
                                    }
                                },
                                label = { Text("Range (0.1–1000 units)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (light.kind == "SPOT") {
                                var angle by remember(selected.id, light.spotAngleDegrees) { mutableStateOf(light.spotAngleDegrees.toString()) }
                                OutlinedTextField(
                                    value = angle,
                                    onValueChange = { value ->
                                        angle = value
                                        value.toFloatOrNull()?.takeIf { it.isFinite() && it in 1f..90f }?.let { v ->
                                            edit { it.setLight(selected.id, light.copy(spotAngleDegrees = v)) }
                                        }
                                    },
                                    label = { Text("Spot Cone Angle (1°–90°)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Text("Light Color (RGB 0–1)", style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("Red" to light.color.x, "Green" to light.color.y, "Blue" to light.color.z).forEachIndexed { index, pair ->
                                    var value by remember(selected.id, light.color) { mutableStateOf(pair.second.toString()) }
                                    OutlinedTextField(
                                        value = value,
                                        onValueChange = { input ->
                                            value = input
                                            input.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f }?.let { component ->
                                                val rgb = when (index) {
                                                    0 -> light.color.copy(x = component)
                                                    1 -> light.color.copy(y = component)
                                                    else -> light.color.copy(z = component)
                                                }
                                                edit { it.setLight(selected.id, light.copy(color = rgb)) }
                                            }
                                        },
                                        label = { Text(pair.first) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    edit { it.setLight(selected.id, LightComponent()) }
                                    onStatus("Light settings reset to defaults.")
                                }) { Text("Reset Light") }
                                OutlinedButton(onClick = {
                                    edit { it.removeComponent(selected.id, "LIGHT") }
                                    selectedId = null
                                    onStatus("Light component removed from ${selected.name}.")
                                }) { Text("Remove Light Component") }
                            }
                            Text(
                                when (light.kind) {
                                    "DIRECTIONAL" -> "Directional light illuminates the scene from this object's rotation."
                                    "POINT" -> "Point light emits in all directions from this object's position. Range controls its falloff."
                                    else -> "Spot light emits a cone along local -Z. Rotate the object to aim it; angle and range control the cone."
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                Text(
                    "Changes update the active scene immediately and are included in the normal scene save.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
