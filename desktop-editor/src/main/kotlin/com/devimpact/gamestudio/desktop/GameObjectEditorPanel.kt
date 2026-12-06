package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*

@Composable
internal fun GameObjectEditorPanel(
    scene: GameObjectSceneDocument,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onCharacterCommand: (String, String) -> Unit,
    onClose: () -> Unit
) {
    val graph = remember(scene) { GameObjectScene(scene) }
    val selected = selectedId?.let(graph::find)
    fun mutate(action: (GameObjectScene) -> Unit) {
        val next = GameObjectScene(scene)
        action(next)
        onSceneChange(next.document())
    }
    Dialog(onCloseRequest = onClose, title = "GameObject Hierarchy and Inspector") {
        Surface {
            Row(Modifier.fillMaxWidth().heightIn(min = 480.dp, max = 760.dp).widthIn(min = 760.dp).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(0.42f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SCENE HIERARCHY", style = MaterialTheme.typography.titleMedium)
                    Text("${scene.objects.size} GameObject(s)", style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(scene.objects, key = { it.id }) { item ->
                            val depth = generateSequence(item.parentId) { parent -> graph.find(parent)?.parentId }.count()
                            TextButton(onClick = { onSelect(item.id) }, modifier = Modifier.fillMaxWidth()) {
                                Text((if (depth > 0) "   ".repeat(depth.coerceAtMost(5)) + "↳ " else "") + item.name + if (!item.active) " (inactive)" else "", maxLines = 1)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(enabled = selected != null, onClick = { mutate { it.duplicate(selected!!.id).also { copy -> onSelect(copy.id) } } }) { Text("Duplicate") }
                        OutlinedButton(enabled = selected != null, onClick = { mutate { it.remove(selected!!.id) }; onSelect("") }) { Text("Delete") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(enabled = selected != null, onClick = { mutate { it.setParent(selected!!.id, null) } }) { Text("Unparent") }
                        OutlinedButton(enabled = selected?.parentId != null, onClick = { selected?.parentId?.let(onSelect) }) { Text("Select Parent") }
                    }
                }
                Divider(Modifier.fillMaxHeight().width(1.dp))
                Column(Modifier.weight(0.58f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("INSPECTOR", style = MaterialTheme.typography.titleMedium)
                    if (selected == null) {
                        Text("Select a GameObject to inspect and edit its components.")
                    } else {
                        var name by remember(selected.id, selected.name) { mutableStateOf(selected.name) }
                        OutlinedTextField(name, { name = it; mutate { graph -> graph.find(selected.id)?.name = it } }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(selected.type.name)
                            Checkbox(checked = selected.active, onCheckedChange = { enabled -> mutate { it.find(selected.id)?.active = enabled } })
                            Text("Active")
                        }
                        Text("Transform", style = MaterialTheme.typography.titleSmall)
                        VectorEditor("Position", selected.transform.position.x, selected.transform.position.y, selected.transform.position.z) { x,y,z ->
                            mutate { it.find(selected.id)?.transform = selected.transform.copy(position = Float3(x,y,z)) }
                        }
                        VectorEditor("Rotation °", selected.transform.rotationDegrees.x, selected.transform.rotationDegrees.y, selected.transform.rotationDegrees.z) { x,y,z ->
                            mutate { it.find(selected.id)?.transform = selected.transform.copy(rotationDegrees = Float3(x,y,z)) }
                        }
                        VectorEditor("Scale", selected.transform.scale.x, selected.transform.scale.y, selected.transform.scale.z) { x,y,z ->
                            if (x > 0f && y > 0f && z > 0f) mutate { it.find(selected.id)?.transform = selected.transform.copy(scale = Float3(x,y,z)) }
                        }
                        when (selected.type) {
                            GameObjectType.CAMERA -> {
                                val c = selected.camera!!
                                var fov by remember(selected.id, c.fieldOfViewDegrees) { mutableStateOf(c.fieldOfViewDegrees.toString()) }
                                OutlinedTextField(fov, { fov = it; it.toFloatOrNull()?.takeIf { v -> v in 25f..110f }?.let { v -> mutate { it.find(selected.id)?.camera = c.copy(fieldOfViewDegrees = v) } } }, label = { Text("Field of view") })
                                Row { Checkbox(c.primary, { value -> mutate { it.find(selected.id)?.camera = c.copy(primary = value) } }); Text("Primary camera") }
                            }
                            GameObjectType.LIGHT -> {
                                val l = selected.light!!
                                var intensity by remember(selected.id, l.intensity) { mutableStateOf(l.intensity.toString()) }
                                OutlinedTextField(intensity, { intensity = it; it.toFloatOrNull()?.takeIf { v -> v in 0f..16f }?.let { v -> mutate { it.find(selected.id)?.light = l.copy(intensity = v) } } }, label = { Text("Intensity (0–16)") })
                                var range by remember(selected.id, l.range) { mutableStateOf(l.range.toString()) }
                                OutlinedTextField(range, { range = it; it.toFloatOrNull()?.takeIf { v -> v > 0f }?.let { v -> mutate { it.find(selected.id)?.light = l.copy(range = v) } } }, label = { Text("Range") })
                                var kind by remember(selected.id, l.kind) { mutableStateOf(l.kind) }
                                OutlinedTextField(kind, { kind = it; val normalized = it.uppercase(); if (normalized in setOf("DIRECTIONAL", "POINT", "SPOT")) mutate { it.find(selected.id)?.light = l.copy(kind = normalized) } }, label = { Text("Type: DIRECTIONAL / POINT / SPOT") })
                            }
                            GameObjectType.TERRAIN -> {
                                val t = selected.terrain!!
                                var resolution by remember(selected.id, t.resolution) { mutableStateOf(t.resolution.toString()) }
                                OutlinedTextField(resolution, { resolution = it; it.toIntOrNull()?.takeIf { v -> v in 2..256 }?.let { v -> mutate { it.find(selected.id)?.terrain = t.copy(resolution = v) } } }, label = { Text("Terrain resolution (2–256)") })
                            }
                            GameObjectType.CHARACTER -> {
                                val c = selected.character!!
                                var speed by remember(selected.id, c.moveSpeed) { mutableStateOf(c.moveSpeed.toString()) }
                                OutlinedTextField(speed, { speed = it; it.toFloatOrNull()?.takeIf { v -> v >= 0f }?.let { v -> mutate { it.find(selected.id)?.character = c.copy(moveSpeed = v) } } }, label = { Text("Movement speed") })
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "LEFT") }) { Text("← Move") }
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "RIGHT") }) { Text("Move →") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "FORWARD") }) { Text("Forward") }
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "BACK") }) { Text("Back") }
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "JUMP") }) { Text("Jump") }
                                    OutlinedButton(onClick = { onCharacterCommand(selected.id, "RESET") }) { Text("Reset") }
                                }
                            }
                            GameObjectType.PARTICLE_SYSTEM -> {
                                val p = selected.particleSystem!!
                                var capacity by remember(selected.id, p.capacity) { mutableStateOf(p.capacity.toString()) }
                                OutlinedTextField(capacity, { capacity = it; it.toIntOrNull()?.takeIf { v -> v in 1..100000 }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(capacity = v) } } }, label = { Text("Particle capacity (1–4096)") })
                                var rate by remember(selected.id, p.emissionRate) { mutableStateOf(p.emissionRate.toString()) }
                                OutlinedTextField(rate, { rate = it; it.toFloatOrNull()?.takeIf { v -> v >= 0f }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(emissionRate = v) } } }, label = { Text("Emission rate / second") })
                                var lifetime by remember(selected.id, p.lifetimeSeconds) { mutableStateOf(p.lifetimeSeconds.toString()) }
                                OutlinedTextField(lifetime, { lifetime = it; it.toFloatOrNull()?.takeIf { v -> v > 0f }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(lifetimeSeconds = v) } } }, label = { Text("Particle lifetime (seconds)") })
                                var speed by remember(selected.id, p.startSpeed) { mutableStateOf(p.startSpeed.toString()) }
                                OutlinedTextField(speed, { speed = it; it.toFloatOrNull()?.takeIf { v -> v >= 0f }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(startSpeed = v) } } }, label = { Text("Start speed") })
                                var gravity by remember(selected.id, p.gravity) { mutableStateOf(p.gravity.toString()) }
                                OutlinedTextField(gravity, { gravity = it; it.toFloatOrNull()?.takeIf { v -> v >= 0f }?.let { v -> mutate { it.find(selected.id)?.particleSystem = p.copy(gravity = v) } } }, label = { Text("Gravity") })
                            }
                            else -> selected.mesh?.let { Text("Mesh primitive: ${it.primitive}") }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onClose) { Text("Close") }
                    }
                }
            }
        }
    }
}

@Composable
private fun VectorEditor(label: String, x: Float, y: Float, z: Float, onChange: (Float, Float, Float) -> Unit) {
    var sx by remember(label, x) { mutableStateOf(x.toString()) }
    var sy by remember(label, y) { mutableStateOf(y.toString()) }
    var sz by remember(label, z) { mutableStateOf(z.toString()) }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            OutlinedTextField(sx, { sx = it; val a=it.toFloatOrNull(); val b=sy.toFloatOrNull(); val c=sz.toFloatOrNull(); if(a!=null&&b!=null&&c!=null) onChange(a,b,c) }, label = { Text("X") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(sy, { sy = it; val a=sx.toFloatOrNull(); val b=it.toFloatOrNull(); val c=sz.toFloatOrNull(); if(a!=null&&b!=null&&c!=null) onChange(a,b,c) }, label = { Text("Y") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(sz, { sz = it; val a=sx.toFloatOrNull(); val b=sy.toFloatOrNull(); val c=it.toFloatOrNull(); if(a!=null&&b!=null&&c!=null) onChange(a,b,c) }, label = { Text("Z") }, singleLine = true, modifier = Modifier.weight(1f))
        }
    }
}
