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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay

@Composable
internal fun VehicleEditorDialog(
    scene: GameObjectSceneDocument,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var document by remember { mutableStateOf(scene) }
    val audioRuntime = remember { VehicleAudioRuntime() }
    DisposableEffect(audioRuntime) { onDispose { audioRuntime.close() } }
    var kind by remember { mutableStateOf(VehicleKind.SEDAN) }
    var expanded by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf(document.objects.firstOrNull { it.vehicle != null }?.id) }
    var throttle by remember { mutableFloatStateOf(0.65f) }
    var steering by remember { mutableFloatStateOf(0f) }
    var brake by remember { mutableFloatStateOf(0f) }
    var vertical by remember { mutableFloatStateOf(0f) }
    var pitch by remember { mutableFloatStateOf(0f) }
    var roll by remember { mutableFloatStateOf(0f) }
    var navigationX by remember { mutableStateOf("0") }
    var navigationZ by remember { mutableStateOf("20") }
    var navigationSpeed by remember { mutableStateOf("8") }
    var connectedGamepadName by remember { mutableStateOf<String?>(null) }
    val pressedKeys = remember { mutableStateListOf<Key>() }
    val controlFocusRequester = remember { FocusRequester() }
    val gamepadRuntime = remember { VehicleGamepadRuntime() }
    DisposableEffect(gamepadRuntime) { onDispose { gamepadRuntime.close() } }
    val latestDocument by rememberUpdatedState(document)
    val latestPressedKeys by rememberUpdatedState(pressedKeys.toSet())
    val latestOnSceneChange by rememberUpdatedState(onSceneChange)
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val vehicles = document.objects.filter { it.vehicle != null }
    val selected = vehicles.firstOrNull { it.id == selectedId }
    LaunchedEffect(selectedId) { audioRuntime.stopEngine(); audioRuntime.stopSiren(); if (selected?.vehicle?.sirenEnabled == true) audioRuntime.startSiren() }
    LaunchedEffect(Unit) { runCatching { controlFocusRequester.requestFocus() } }
    LaunchedEffect(selectedId) {
        while (true) {
            val pad = gamepadRuntime.poll()
            connectedGamepadName = pad.name
            val current = latestDocument
            val activeVehicle = current.objects.firstOrNull { it.id == selectedId && it.vehicle != null }
            if (activeVehicle != null) {
                val keyboardInput = VehicleControlMapper.fromKeyboard(latestPressedKeys)
                val input = VehicleControlMapper.combine(keyboardInput, pad, activeVehicle.vehicle!!.mobility)
                val motion = activeVehicle.vehicle!!.state
                val stillMoving = motion.speed > 0.01f ||
                    kotlin.math.abs(motion.velocity.x) + kotlin.math.abs(motion.velocity.y) +
                    kotlin.math.abs(motion.velocity.z) > 0.01f ||
                    kotlin.math.abs(motion.yawRateDegrees) > 0.01f
                val autoEnabled = activeVehicle.vehicle!!.navigation?.enabled == true
                if (autoEnabled || VehicleControlMapper.hasActiveInput(input) || stillMoving) {
                    runCatching {
                        val graph = GameObjectScene(current)
                        if (autoEnabled && !VehicleControlMapper.hasActiveInput(input)) {
                            graph.advanceVehicleSimulations(1f / 60f)
                        } else {
                            if (autoEnabled) graph.stopVehicleAutopilot(activeVehicle.id)
                            graph.advanceVehicle(activeVehicle.id, input, 1f / 60f)
                        }
                        val updated = graph.document()
                        document = updated
                        latestOnSceneChange(updated)
                    }.onFailure { errorMessage = it.message ?: "Vehicle control update failed." }
                }
            }
            delay(16)
        }
    }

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

    fun updateDynamics(update: (VehicleDynamicsTuning) -> VehicleDynamicsTuning) {
        val target = selected ?: return
        document = document.copy(objects = document.objects.map { obj ->
            if (obj.id != target.id || obj.vehicle == null) obj
            else obj.copy(vehicle = obj.vehicle!!.copy(dynamics = update(obj.vehicle!!.dynamics)))
        })
        onSceneChange(document)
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
        Surface(
            Modifier.fillMaxWidth().fillMaxHeight(0.92f)
                .focusRequester(controlFocusRequester)
                .onPreviewKeyEvent { event ->
                    val key = event.key
                    val supported = key in setOf(
                        Key.W, Key.S, Key.A, Key.D, Key.Spacebar, Key.Q, Key.E,
                        Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight
                    )
                    if (supported) {
                        if (event.type == KeyEventType.KeyDown) {
                            if (key !in pressedKeys) pressedKeys.add(key)
                        } else if (event.type == KeyEventType.KeyUp) {
                            pressedKeys.remove(key)
                        }
                        true
                    } else false
                }
                .focusable(),
            shape = MaterialTheme.shapes.large
        ) {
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
                            val signalVehicle=selected.vehicle!!
                            Text("Vehicle sound and lighting", style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Button(onClick={
                                    audioRuntime.startEngine(throttle)
                                    onStatus("Engine audio preview started.")
                                }) { Text("Start engine sound") }
                                OutlinedButton(onClick={audioRuntime.stopEngine()}) { Text("Stop engine") }
                            }
                            Text("Engine throttle audio: " + "%.2f".format(throttle))
                            Slider(throttle,{ throttle=it; audioRuntime.setThrottle(it) },valueRange=0f..1f)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick={
                                    runCatching {
                                        val graph=GameObjectScene(document)
                                        graph.setVehicleLighting(selected.id,!signalVehicle.headLightsEnabled,signalVehicle.emergencyLightsEnabled)
                                        commit(graph,if(!signalVehicle.headLightsEnabled) "Vehicle headlights enabled." else "Vehicle headlights disabled.")
                                    }.onFailure { errorMessage=it.message ?: "Headlight control failed." }
                                }) { Text(if(signalVehicle.headLightsEnabled) "Headlights OFF" else "Headlights ON") }
                                OutlinedButton(onClick={
                                    runCatching {
                                        val graph=GameObjectScene(document)
                                        graph.setVehicleLighting(selected.id,signalVehicle.headLightsEnabled,!signalVehicle.emergencyLightsEnabled)
                                        commit(graph,if(!signalVehicle.emergencyLightsEnabled) "Emergency beacons enabled." else "Emergency beacons disabled.")
                                    }.onFailure { errorMessage=it.message ?: "Emergency light control failed." }
                                },enabled=signalVehicle.emergencyLightIds.isNotEmpty()) { Text(if(signalVehicle.emergencyLightsEnabled) "Beacons OFF" else "Beacons ON") }
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Button(onClick={
                                    runCatching {
                                        val graph=GameObjectScene(document)
                                        graph.setVehicleSiren(selected.id,!signalVehicle.sirenEnabled)
                                        if(!signalVehicle.sirenEnabled) audioRuntime.startSiren() else audioRuntime.stopSiren()
                                        commit(graph,if(!signalVehicle.sirenEnabled) "Emergency siren activated." else "Emergency siren stopped.")
                                    }.onFailure { errorMessage=it.message ?: "Siren control failed." }
                                },enabled=signalVehicle.emergencyLightIds.isNotEmpty()) { Text(if(signalVehicle.sirenEnabled) "Stop siren" else "Activate siren") }
                                OutlinedButton(onClick={
                                    audioRuntime.stopEngine()
                                    audioRuntime.stopSiren()
                                    if(signalVehicle.sirenEnabled) runCatching {
                                        val graph=GameObjectScene(document)
                                        graph.setVehicleSiren(selected.id,false)
                                        commit(graph,"Vehicle audio muted and siren disabled.")
                                    }.onFailure { errorMessage=it.message ?: "Could not mute vehicle audio." }
                                }) { Text("Mute audio") }
                            }
                            Text("Headlights and beacon states are stored in the scene; engine and siren audio are synthesized live.",style=MaterialTheme.typography.labelSmall)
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
                        if (selected != null && selected.vehicle!!.mobility in setOf(VehicleMobility.WATER, VehicleMobility.SUBMERGED)) {
                            val setup = selected.vehicle!!.dynamics
                            val motion = selected.vehicle!!.state
                            Text("Hydrodynamics • hull and propulsion", style = MaterialTheme.typography.titleMedium)
                            Text("Waterline target: " + "%.2f".format(setup.hullWaterlineFraction))
                            Slider(setup.hullWaterlineFraction, { value -> updateDynamics { it.copy(hullWaterlineFraction=value) } }, valueRange=0.2f..0.8f)
                            Text("Hull drag: " + "%.2f".format(setup.hullDragCoefficient))
                            Slider(setup.hullDragCoefficient, { value -> updateDynamics { it.copy(hullDragCoefficient=value) } }, valueRange=0.1f..2.5f)
                            Text("Lateral water resistance: " + "%.2f".format(setup.lateralWaterDragCoefficient))
                            Slider(setup.lateralWaterDragCoefficient, { value -> updateDynamics { it.copy(lateralWaterDragCoefficient=value) } }, valueRange=0.2f..6f)
                            Text("Rudder effectiveness: " + "%.2f".format(setup.waterRudderEffectiveness))
                            Slider(setup.waterRudderEffectiveness, { value -> updateDynamics { it.copy(waterRudderEffectiveness=value) } }, valueRange=0.2f..5f)
                            Text("Propeller efficiency: " + "%.2f".format(setup.propellerEfficiency))
                            Slider(setup.propellerEfficiency, { value -> updateDynamics { it.copy(propellerEfficiency=value) } }, valueRange=0.2f..1f)
                            Text("Ballast trim: " + "%.2f".format(setup.ballastTrim))
                            Slider(setup.ballastTrim, { value -> updateDynamics { it.copy(ballastTrim=value) } }, valueRange=-0.3f..0.3f)
                            Text("Buoyancy: " + "%.0f".format(motion.buoyancyForceNewtons) + " N • Drag: " + "%.0f".format(motion.hydrodynamicDragNewtons) + " N")
                            Text("Immersion: " + "%.0f".format(motion.submergedFraction*100f) + "% • Thrust: " + "%.0f".format(motion.propulsiveThrustNewtons) + " N")
                            Text("Hydrostatic pressure: " + "%.0f".format(motion.waterPressurePascals) + " Pa • Cavitation: " + if(motion.cavitating) "YES" else "no")
                        }
                        if (selected != null && selected.vehicle!!.mobility == VehicleMobility.AIR) {
                            val setup = selected.vehicle!!.dynamics
                            val motion = selected.vehicle!!.state
                            Text("Aircraft aerodynamics", style = MaterialTheme.typography.titleMedium)
                            Text("Wing area: " + "%.1f".format(setup.wingAreaSquareMeters) + " m²")
                            Slider(setup.wingAreaSquareMeters, { value -> updateDynamics { it.copy(wingAreaSquareMeters=value) } }, valueRange=2f..80f)
                            Text("Stall speed: " + "%.1f".format(setup.stallSpeedMetersPerSecond) + " m/s")
                            Slider(setup.stallSpeedMetersPerSecond, { value -> updateDynamics { it.copy(stallSpeedMetersPerSecond=value) } }, valueRange=8f..100f)
                            Text("Lift slope: " + "%.3f".format(setup.liftSlopePerDegree) + " / degree")
                            Slider(setup.liftSlopePerDegree, { value -> updateDynamics { it.copy(liftSlopePerDegree=value) } }, valueRange=0.01f..0.15f)
                            Text("Maximum angle of attack: " + "%.1f".format(setup.maxAngleOfAttackDegrees) + "°")
                            Slider(setup.maxAngleOfAttackDegrees, { value -> updateDynamics { it.copy(maxAngleOfAttackDegrees=value) } }, valueRange=5f..30f)
                            Text("Drag coefficient: " + "%.3f".format(setup.zeroLiftDragCoefficient))
                            Slider(setup.zeroLiftDragCoefficient, { value -> updateDynamics { it.copy(zeroLiftDragCoefficient=value) } }, valueRange=0.01f..0.12f)
                            Text("Flight telemetry • Lift: " + "%.0f".format(motion.aerodynamicLiftNewtons) + " N • Drag: " + "%.0f".format(motion.aerodynamicDragNewtons) + " N", style = MaterialTheme.typography.labelSmall)
                            Text("AoA: " + "%.1f".format(motion.angleOfAttackDegrees) + "° • Load: " + "%.2f".format(motion.loadFactor) + " g • Stall: " + if(motion.stalled) "YES" else "no", style = MaterialTheme.typography.labelSmall)
                        }
                        Text("Suspension, tires and brake setup", style = MaterialTheme.typography.titleMedium)
                        if (selected != null && selected.vehicle!!.mobility in setOf(VehicleMobility.ROAD,VehicleMobility.BOARD)) {
                            val setup = selected.vehicle!!.dynamics
                            Text("Tire grip: " + "%.2f".format(setup.tireGrip) + " μ")
                            Slider(setup.tireGrip, { value -> updateDynamics { it.copy(tireGrip=value) } }, valueRange = 0.1f..2.5f)
                            Text("Suspension stiffness: " + "%.1f".format(setup.suspensionStiffness))
                            Slider(setup.suspensionStiffness, { value -> updateDynamics { it.copy(suspensionStiffness=value) } }, valueRange = 8f..80f)
                            Text("Suspension damping: " + "%.1f".format(setup.suspensionDamping))
                            Slider(setup.suspensionDamping, { value -> updateDynamics { it.copy(suspensionDamping=value) } }, valueRange = 1f..24f)
                            Text("Suspension travel: " + "%.2f".format(setup.suspensionTravel) + " m")
                            Slider(setup.suspensionTravel, { value -> updateDynamics { it.copy(suspensionTravel=value) } }, valueRange = 0.05f..0.8f)
                            Text("Front brake bias: " + "%.0f".format(setup.frontBrakeBias*100f) + "%")
                            Slider(setup.frontBrakeBias, { value -> updateDynamics { it.copy(frontBrakeBias=value) } }, valueRange = 0.2f..0.8f)
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(checked=setup.absEnabled,onCheckedChange={ value -> updateDynamics { it.copy(absEnabled=value) } })
                                Text("ABS")
                                Spacer(Modifier.width(12.dp))
                                Checkbox(checked=setup.tractionControlEnabled,onCheckedChange={ value -> updateDynamics { it.copy(tractionControlEnabled=value) } })
                                Text("Traction control")
                            }
                            val motion=selected.vehicle!!.state
                            Text("Wheel contacts: " + motion.wheelContactCount + " / " + selected.vehicle!!.wheelPartIds.size + " • ABS: " + if(motion.absActive) "active" else "ready", style = MaterialTheme.typography.labelSmall)
                            Text("Slip ratio: " + "%.2f".format(motion.tireSlipRatio) + " • Yaw rate: " + "%.2f".format(motion.yawRateDegrees) + "°/s", style = MaterialTheme.typography.labelSmall)
                            Text("Front / rear wheel lock: " + motion.frontWheelLocked + " / " + motion.rearWheelLocked + " • TC: " + if(motion.tractionControlActive) "intervening" else "inactive", style = MaterialTheme.typography.labelSmall)
                        } else {
                            Text("Suspension and tire setup is available for road vehicles and boards.", style = MaterialTheme.typography.bodySmall)
                        }
                        if (selected != null) {
                            val navigation = selected.vehicle!!.navigation
                            Text("Autonomous navigation and route planning", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Status: " + (navigation?.status ?: "IDLE") +
                                    " • Waypoint: " + ((navigation?.destinationIndex ?: 0) + 1) +
                                    " • Obstacle: " + if (navigation?.obstacleDetected == true) "detected" else "clear",
                                style = MaterialTheme.typography.labelSmall
                            )
                            if (navigation != null && navigation.route.isNotEmpty()) {
                                Text("Route nodes: " + navigation.route.size + " • Next node: " + (navigation.routeIndex + 1) +
                                    " • Obstacle distance: " + if (navigation.obstacleDistance < 99999f) "%.1f".format(navigation.obstacleDistance) + " m" else "—",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedTextField(
                                value = navigationX,
                                onValueChange = { navigationX = it },
                                label = { Text("Destination X (world metres)") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = navigationZ,
                                onValueChange = { navigationZ = it },
                                label = { Text("Destination Z (world metres)") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = navigationSpeed,
                                onValueChange = { navigationSpeed = it },
                                label = { Text("Target speed (m/s)") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Button(
                                onClick = {
                                    runCatching {
                                        val x = navigationX.toFloat()
                                        val z = navigationZ.toFloat()
                                        val speed = navigationSpeed.toFloat()
                                        require(x.isFinite() && z.isFinite() && speed.isFinite())
                                        val graph = GameObjectScene(document)
                                        graph.startVehicleAutopilot(selected.id, listOf(Float3(x, selected.transform.position.y, z)), speed)
                                        commit(graph, "Autonomous navigation started for " + selected.name + " toward (" + x + ", " + z + ").")
                                    }.onFailure { errorMessage = it.message ?: "Could not start autonomous navigation." }
                                },
                                enabled = selected.vehicle!!.mobility !in setOf(VehicleMobility.RAIL, VehicleMobility.SPACE) &&
                                    navigation?.enabled != true,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Start autonomous driving") }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val graph = GameObjectScene(document)
                                        graph.stopVehicleAutopilot(selected.id)
                                        commit(graph, "Autopilot stopped; service brake applied to " + selected.name + ".")
                                    }.onFailure { errorMessage = it.message ?: "Could not stop autopilot." }
                                },
                                enabled = navigation?.enabled == true,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Stop autopilot and brake") }
                            Text(
                                "Road, board and hover vehicles use obstacle-aware A* routing. Aircraft and watercraft use waypoint following. Rail vehicles retain RailwaySystem route control; orbital vehicles are not yet supported.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Text("Live keyboard and gamepad driving", style = MaterialTheme.typography.titleMedium)
                        Text("Keyboard: W/S throttle or reverse • A/D steering • Space brake • Q/E vertical • Arrow keys pitch/roll or steering.", style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (connectedGamepadName != null) "Controller connected: $connectedGamepadName • Left stick steering • RT throttle • LT brake • Right stick aircraft pitch/roll • A brake • B reverse"
                            else "Controller: not detected. Connect a standard GLFW-mapped gamepad; it is detected automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (connectedGamepadName != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("Device input is applied continuously while a key or controller control is held. Release all controls to stop sending input.", style = MaterialTheme.typography.labelSmall)
                        Text("Live controls (manual test)", style = MaterialTheme.typography.titleMedium)
                        if (selected != null) {
                            Text("Throttle: " + "%.2f".format(throttle))
                            Slider(throttle, { throttle = it }, valueRange = -1f..1f)
                            Text("Steering: " + "%.2f".format(steering))
                            Slider(steering, { steering = it }, valueRange = -1f..1f)
                            Text("Brake: " + "%.2f".format(brake))
                            Slider(brake, { brake = it }, valueRange = 0f..1f)
                            if (selected.vehicle!!.mobility in setOf(VehicleMobility.AIR,VehicleMobility.SPACE,VehicleMobility.SUBMERGED,VehicleMobility.HOVER)) {
                                Text("Vertical / lift assist: " + "%.2f".format(vertical))
                                Slider(vertical, { vertical = it }, valueRange = -1f..1f)
                            }
                            if (selected.vehicle!!.mobility == VehicleMobility.AIR) {
                                Text("Pitch: " + "%.2f".format(pitch) + " • Roll: " + "%.2f".format(roll))
                                Slider(pitch, { pitch = it }, valueRange = -1f..1f)
                                Slider(roll, { roll = it }, valueRange = -1f..1f)
                            }
                            Button(onClick = {
                                runCatching {
                                    val graph = GameObjectScene(document)
                                    val state = graph.advanceVehicle(selected.id, VehicleInput(throttle,steering,brake,vertical,pitch,roll),0.1f)
                                    commit(graph,"Vehicle simulation advanced: speed " + "%.2f".format(state.speed) + ", heading " + "%.1f".format(state.headingDegrees) + " degrees.")
                                }.onFailure { errorMessage = it.message ?: "Vehicle simulation failed." }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Simulate 0.1 second") }
                            OutlinedButton(onClick = {
                                runCatching {
                                    val graph = GameObjectScene(document)
                                    graph.setVehicleInput(selected.id,VehicleInput(brake=1f))
                                    val state = graph.advanceVehicle(selected.id,VehicleInput(brake=1f),0.1f)
                                    throttle=0f; steering=0f; brake=1f; vertical=0f; pitch=0f; roll=0f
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
