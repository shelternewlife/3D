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
import kotlinx.coroutines.delay

@Composable
internal fun MilitaryCommandDialog(
    scene: GameObjectSceneDocument,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var document by remember { mutableStateOf(scene) }
    var selectedId by remember { mutableStateOf(scene.objects.firstOrNull { it.vehicle?.kind?.let { kind -> kind in militaryVehicleKinds } == true }?.id) }
    var targetId by remember { mutableStateOf<String?>(null) }
    var kind by remember { mutableStateOf(VehicleKind.MAIN_BATTLE_TANK) }
    var kindExpanded by remember { mutableStateOf(false) }
    var targetExpanded by remember { mutableStateOf(false) }
    var x by remember { mutableStateOf("0") }
    var y by remember { mutableStateOf("0") }
    var z by remember { mutableStateOf("30") }
    var speed by remember { mutableStateOf("18") }
    var message by remember { mutableStateOf("Select a military vehicle, deploy one, or issue a movement / engagement command.") }
    val latestDocument by rememberUpdatedState(document)
    val latestOnSceneChange by rememberUpdatedState(onSceneChange)
    val vehicles = document.objects.filter { it.vehicle?.kind?.let { kind -> kind in militaryVehicleKinds } == true }
    val selected = vehicles.firstOrNull { it.id == selectedId }
    val target = vehicles.firstOrNull { it.id == targetId && it.id != selectedId }

    fun commit(graph: GameObjectScene, status: String) {
        document = graph.document()
        onSceneChange(document)
        message = status
        onStatus(status)
    }

    LaunchedEffect(Unit) {
        while (true) {
            val graph = GameObjectScene(latestDocument)
            val active = graph.all().filter { obj -> obj.vehicle?.kind?.let { kind -> kind in militaryVehicleKinds } == true && obj.active }
            if (active.any { it.vehicle?.navigation?.enabled == true }) graph.advanceVehicleSimulations(1f / 60f)
            active.forEach { obj ->
                val updated = graph.find(obj.id)?.vehicle ?: return@forEach
                if (updated.combatAI?.enabled == true && updated.weaponLoadout != null) {
                    runCatching {
                        VehicleWeaponSystem.updateCombatAI(graph, obj.id, 1f / 60f)
                        VehicleWeaponSystem.advance(graph, obj.id, 1f / 60f)
                    }.onFailure { message = it.message ?: "Military weapon simulation failed." }
                }
            }
            if (active.any { it.vehicle?.navigation?.enabled == true || it.vehicle?.combatAI?.enabled == true }) {
                document = graph.document()
                latestOnSceneChange(document)
            }
            delay(16)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 8.dp, modifier = Modifier.widthIn(min = 680.dp, max = 900.dp).heightIn(max = 820.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("MILITARY COMMAND CENTER", style = MaterialTheme.typography.titleLarge)
                        Text("Scene-backed deployment, vehicle navigation and weapon engagement", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Divider()
                Text("Deploy military vehicle", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { kindExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(kind.name.replace('_',' ')) }
                        DropdownMenu(expanded = kindExpanded, onDismissRequest = { kindExpanded = false }) {
                            militaryVehicleKinds.forEach { option -> DropdownMenuItem(text = { Text(option.name.replace('_',' ')) }, onClick = { kind = option; kindExpanded = false }) }
                        }
                    }
                    Button(onClick = {
                        runCatching {
                            val graph = GameObjectScene(document)
                            val built = graph.createVehicle(kind)
                            selectedId = built.rootId
                            targetId = null
                            commit(graph, "Deployed " + kind.name.replace('_',' ') + " with its dedicated chassis, mobility profile and weapon stations.")
                        }.onFailure { message = "Deployment failed: " + (it.message ?: "unknown error") }
                    }) { Text("Deploy") }
                }
                Text("Controlled assets (" + vehicles.size + ")", style = MaterialTheme.typography.titleMedium)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 145.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(vehicles, key = { it.id }) { item ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { selectedId = item.id }) {
                                Text((if (item.id == selectedId) "● " else "") + item.name + "  ·  " + item.vehicle!!.kind.name)
                            }
                            Text(item.vehicle!!.state.speed.toInt().toString() + " m/s", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Divider()
                Text("Movement orders", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(x, { x = it }, Modifier.weight(1f), label = { Text("Target X") }, singleLine = true)
                    OutlinedTextField(y, { y = it }, Modifier.weight(1f), label = { Text("Target Y") }, singleLine = true)
                    OutlinedTextField(z, { z = it }, Modifier.weight(1f), label = { Text("Target Z") }, singleLine = true)
                    OutlinedTextField(speed, { speed = it }, Modifier.weight(1f), label = { Text("Speed") }, singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = selected != null, onClick = {
                        runCatching {
                            val activeVehicle = selected ?: error("Select a military vehicle first.")
                            val destination = Float3(x.toFloat(), y.toFloat(), z.toFloat())
                            val velocity = speed.toFloat().also { require(it.isFinite() && it > 0f) }
                            val graph = GameObjectScene(document)
                            graph.startVehicleAutopilot(activeVehicle.id, listOf(destination), targetSpeed = velocity, waypointRadius = 4f)
                            commit(graph, "Movement order sent to " + activeVehicle.name + ".")
                        }.onFailure { message = "Order rejected: " + (it.message ?: "invalid command") }
                    }) { Text("Move to coordinates") }
                    OutlinedButton(enabled = selected?.vehicle?.navigation?.enabled == true, onClick = {
                        runCatching {
                            val activeVehicle = selected ?: error("Select a military vehicle first.")
                            val graph = GameObjectScene(document)
                            graph.stopVehicleAutopilot(activeVehicle.id)
                            commit(graph, "Autopilot stopped for " + activeVehicle.name + ".")
                        }.onFailure { message = it.message ?: "Could not stop autopilot." }
                    }) { Text("Stop") }
                }
                Divider()
                Text("Engagement control", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { targetExpanded = true }, enabled = selected != null && vehicles.any { it.id != selectedId }, modifier = Modifier.fillMaxWidth()) {
                            Text(target?.name ?: "Choose opposing vehicle")
                        }
                        DropdownMenu(expanded = targetExpanded, onDismissRequest = { targetExpanded = false }) {
                            vehicles.filter { it.id != selectedId }.forEach { item ->
                                DropdownMenuItem(text = { Text(item.name + " · " + item.vehicle!!.kind.name) }, onClick = { targetId = item.id; targetExpanded = false })
                            }
                        }
                    }
                    Button(enabled = selected != null && target != null, onClick = {
                        runCatching {
                            val activeVehicle = selected ?: error("Select an attacking vehicle first.")
                            val hostileVehicle = target ?: error("Choose an opposing vehicle.")
                            val graph = GameObjectScene(document)
                            val root = graph.find(activeVehicle.id) ?: error("Attacker disappeared.")
                            require(root.vehicle?.weaponLoadout != null) { "Selected vehicle has no installed weapon stations." }
                            VehicleWeaponSystem.registerTarget(graph, activeVehicle.id, hostileVehicle.id, 240f, if (hostileVehicle.vehicle!!.kind == VehicleKind.MAIN_BATTLE_TANK) 70f else 20f)
                            val ai = root.vehicle!!.combatAI ?: VehicleCombatAIComponent()
                            VehicleWeaponSystem.configureCombatAI(graph, activeVehicle.id, ai.copy(enabled = true, hostileTargetIds = (ai.hostileTargetIds + hostileVehicle.id).distinct(), engagementRange = 500f))
                            commit(graph, "Engagement authorized: " + activeVehicle.name + " will acquire " + hostileVehicle.name + " using installed hardpoints, ammunition and damage simulation.")
                        }.onFailure { message = "Engagement rejected: " + (it.message ?: "invalid target") }
                    }) { Text("Engage target") }
                    OutlinedButton(enabled = selected?.vehicle?.combatAI?.enabled == true, onClick = {
                        runCatching {
                            val activeVehicle = selected ?: error("Select a vehicle first.")
                            val graph = GameObjectScene(document)
                            val root = graph.find(activeVehicle.id) ?: error("Vehicle missing.")
                            VehicleWeaponSystem.configureCombatAI(graph, activeVehicle.id, (root.vehicle!!.combatAI ?: VehicleCombatAIComponent()).copy(enabled = false))
                            commit(graph, "Weapon engagement AI disabled for " + activeVehicle.name + ".")
                        }.onFailure { message = it.message ?: "Could not disable engagement." }
                    }) { Text("Cease fire") }
                }
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                Text("This panel operates scene vehicles and their weapon simulation. Infantry formations and war-level campaign records remain in MilitaryTheaterSystem runtime.", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private val militaryVehicleKinds = listOf(
    VehicleKind.MAIN_BATTLE_TANK,
    VehicleKind.INFANTRY_FIGHTING_VEHICLE,
    VehicleKind.APC,
    VehicleKind.ARMORED_CAR,
    VehicleKind.MILITARY_JEEP,
    VehicleKind.MILITARY_TRUCK,
    VehicleKind.JET,
    VehicleKind.HELICOPTER,
    VehicleKind.WARSHIP,
    VehicleKind.SUBMARINE
)
