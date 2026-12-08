package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import com.devimpact.gamestudio.core.*

@Composable
internal fun VehicleEditorDialog(
    scene: GameObjectSceneDocument,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var document by remember { mutableStateOf(scene) }
    var kind by remember { mutableStateOf(VehicleKind.SEDAN) }
    var expanded by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf(document.objects.firstOrNull { it.vehicle != null }?.id) }
    var throttle by remember { mutableFloatStateOf(0.65f) }
    var steering by remember { mutableFloatStateOf(0f) }
    var brake by remember { mutableFloatStateOf(0f) }
    var vertical by remember { mutableFloatStateOf(0f) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val vehicles = document.objects.filter { it.vehicle != null }
    val selected = vehicles.firstOrNull { it.id == selectedId }

    fun chooseVehicleModel(interior: Boolean) {
        val target = selected ?: return
        val chooser = JFileChooser().apply {
            dialogTitle = if (interior) "Choose authored vehicle interior glTF/GLB" else "Choose authored vehicle exterior glTF/GLB"
            fileFilter = FileNameExtensionFilter("glTF 2.0 / GLB (*.gltf, *.glb)", "gltf", "glb")
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return
        val path = chooser.selectedFile.canonicalPath
        document = document.copy(objects = document.objects.map { obj ->
            if (obj.id != target.id) obj else {
                val current = obj.vehicle ?: return@map obj
                obj.copy(vehicle = if (interior) current.copy(interiorModelPath = path) else current.copy(exteriorModelPath = path))
            }
        })
        onSceneChange(document)
        onStatus((if (interior) "Interior" else "Exterior") + " glTF asset assigned to " + target.name + ".")
    }

    fun clearVehicleModel(interior: Boolean) {
        val target = selected ?: return
        document = document.copy(objects = document.objects.map { obj ->
            if (obj.id != target.id) obj else {
                val current = obj.vehicle ?: return@map obj
                obj.copy(vehicle = if (interior) current.copy(interiorModelPath = null) else current.copy(exteriorModelPath = null))
            }
        })
        onSceneChange(document)
        onStatus((if (interior) "Interior" else "Exterior") + " model assignment cleared.")
    }

    fun commit(graph: GameObjectScene, message: String) {
        document = graph.document()
        selectedId = selectedId?.takeIf { id -> document.objects.any { it.id == id && it.vehicle != null } }
            ?: document.objects.firstOrNull { it.vehicle != null }?.id
        onSceneChange(document)
        onStatus(message)
        errorMessage = null
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.92f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Vehicle Workshop", style = MaterialTheme.typography.titleLarge)
                        Text("Procedural vehicle creation, scene components and live control simulation.", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Divider()
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Vehicles in scene: " + vehicles.size, style = MaterialTheme.typography.titleMedium)
                        LazyColumn(Modifier.weight(1f)) {
                            items(vehicles, key = { it.id }) { vehicle ->
                                OutlinedButton(onClick = { selectedId = vehicle.id }, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(vehicle.name)
                                        Text(vehicle.vehicle!!.kind.name.replace('_',' ') + " • " + vehicle.vehicle!!.mobility.name, style = MaterialTheme.typography.labelSmall)
                                        Text("Speed " + "%.1f".format(vehicle.vehicle!!.state.speed) + " / " + vehicle.vehicle!!.maxSpeed, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        if (selected != null) {
                            Text("Parts: " + document.objects.count { it.parentId == selected.id })
                            Text("Mode: " + selected.vehicle!!.mobility)
                            Text("Speed: " + "%.2f".format(selected.vehicle!!.state.speed))
                            Text("Heading: " + "%.1f".format(selected.vehicle!!.state.headingDegrees) + "°")
                            OutlinedButton(onClick = {
                                runCatching {
                                    val graph = GameObjectScene(document)
                                    graph.remove(selected.id)
                                    commit(graph, "Removed vehicle and all of its child parts.")
                                }.onFailure { errorMessage = it.message ?: "Delete failed." }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Delete selected vehicle") }
                        }
                    }
                    Divider(Modifier.fillMaxHeight().width(1.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Create vehicle", style = MaterialTheme.typography.titleMedium)
                        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                            OutlinedTextField(
                                value = kind.name.replace('_',' '), onValueChange = {}, readOnly = true,
                                label = { Text("Vehicle type") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                VehicleKind.values().forEach { option ->
                                    DropdownMenuItem(text = { Text(option.name.replace('_',' ')) }, onClick = { kind = option; expanded = false })
                                }
                            }
                        }
                        Button(onClick = {
                            runCatching {
                                val graph = GameObjectScene(document)
                                val result = graph.createVehicle(kind)
                                commit(graph, "Created " + kind.name + " with generated mesh parts, collider, rigid body and controls.")
                                selectedId = result.rootId
                            }.onFailure { errorMessage = it.message ?: "Vehicle creation failed." }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Create vehicle in scene") }
                        Divider()
                        Text("Authored high-detail model assets", style = MaterialTheme.typography.titleMedium)
                        Text("Assign production glTF 2.0 / GLB files. Embedded PBR maps (base color, metallic/roughness, normal, occlusion and emissive) are rendered by the existing glTF PBR pipeline.", style = MaterialTheme.typography.bodySmall)
                        Text("Exterior: " + (selected?.vehicle?.exteriorModelPath?.let { File(it).name } ?: "Procedural fallback"), style = MaterialTheme.typography.labelSmall)
                        OutlinedButton(onClick = { chooseVehicleModel(false) }, enabled = selected != null, modifier = Modifier.fillMaxWidth()) { Text("Assign exterior model (.gltf / .glb)") }
                        OutlinedButton(onClick = { clearVehicleModel(false) }, enabled = selected?.vehicle?.exteriorModelPath != null, modifier = Modifier.fillMaxWidth()) { Text("Clear exterior model") }
                        Text("Interior: " + (selected?.vehicle?.interiorModelPath?.let { File(it).name } ?: "Not assigned"), style = MaterialTheme.typography.labelSmall)
                        OutlinedButton(onClick = { chooseVehicleModel(true) }, enabled = selected != null, modifier = Modifier.fillMaxWidth()) { Text("Assign interior / cockpit model") }
                        OutlinedButton(onClick = { clearVehicleModel(true) }, enabled = selected?.vehicle?.interiorModelPath != null, modifier = Modifier.fillMaxWidth()) { Text("Clear interior model") }
                        Text("Model paths currently refer to files on this computer; move assets with the project before sharing it.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                        Divider()
                        Text("Live controls", style = MaterialTheme.typography.titleMedium)
                        if (selected != null) {
                            Text("Throttle: " + "%.2f".format(throttle))
                            Slider(throttle, { throttle = it }, valueRange = -1f..1f)
                            Text("Steering: " + "%.2f".format(steering))
                            Slider(steering, { steering = it }, valueRange = -1f..1f)
                            Text("Brake: " + "%.2f".format(brake))
                            Slider(brake, { brake = it }, valueRange = 0f..1f)
                            if (selected.vehicle!!.mobility in setOf(VehicleMobility.AIR,VehicleMobility.SPACE,VehicleMobility.SUBMERGED,VehicleMobility.HOVER)) {
                                Text("Vertical: " + "%.2f".format(vertical))
                                Slider(vertical, { vertical = it }, valueRange = -1f..1f)
                            }
                            Button(onClick = {
                                runCatching {
                                    val graph = GameObjectScene(document)
                                    val state = graph.advanceVehicle(selected.id, VehicleInput(throttle,steering,brake,vertical),0.1f)
                                    commit(graph,"Vehicle simulation advanced: speed " + "%.2f".format(state.speed) + ", heading " + "%.1f".format(state.headingDegrees) + " degrees.")
                                }.onFailure { errorMessage = it.message ?: "Vehicle simulation failed." }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Simulate 0.1 second") }
                            OutlinedButton(onClick = {
                                runCatching {
                                    val graph = GameObjectScene(document)
                                    graph.setVehicleInput(selected.id,VehicleInput(brake=1f))
                                    val state = graph.advanceVehicle(selected.id,VehicleInput(brake=1f),0.1f)
                                    throttle=0f; steering=0f; brake=1f; vertical=0f
                                    commit(graph,"Vehicle brake applied. Current speed: " + "%.2f".format(state.speed) + ".")
                                }.onFailure { errorMessage = it.message ?: "Braking failed." }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Apply brake") }
                        } else {
                            Text("Create or select a vehicle to expose its live controls.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (errorMessage != null) Text(errorMessage ?: "", color = MaterialTheme.colorScheme.error)
                Text("Vehicle objects and generated parts are stored in the active scene document.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
