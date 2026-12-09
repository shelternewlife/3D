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
internal fun FieldOperationsDialog(
    scene: GameObjectSceneDocument,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var document by remember { mutableStateOf(scene) }
    var selectedId by remember { mutableStateOf(scene.objects.firstOrNull { it.character != null }?.id) }
    var targetId by remember { mutableStateOf(scene.objects.firstOrNull { it.character != null && it.id != selectedId }?.id) }
    var x by remember { mutableStateOf("0") }; var y by remember { mutableStateOf("0") }; var z by remember { mutableStateOf("0") }
    var frequency by remember { mutableStateOf("150") }; var bandwidth by remember { mutableStateOf("4") }
    var stealth by remember { mutableStateOf("0.45") }; var noise by remember { mutableStateOf("0.35") }
    var status by remember { mutableStateOf("Choose an actor to run detection, signals, and field tools.") }
    var contacts by remember { mutableStateOf<List<FieldEnemyContact>>(emptyList()) }
    var signals by remember { mutableStateOf<List<FieldSignalContact>>(emptyList()) }
    var resources by remember(document.resourceGathering) { mutableStateOf(document.resourceGathering.nodes) }
    var plots by remember(document.farming) { mutableStateOf(document.farming.plots) }
    var structures by remember { mutableStateOf<List<GameObject>>(emptyList()) }
    val operations = remember(document.fieldOperations) { FieldOperationsSystem(document.fieldOperations) }
    val gathering = remember(document.resourceGathering) {
        ResourceGatheringSystem(document.resourceGathering).apply {
            if (snapshot().definitions.isEmpty()) {
            define(ResourceDefinition(NaturalResourceKind.IRON_ORE, "iron_ore", 12, 12f, GatheringTool.PICKAXE, 1.2f))
            define(ResourceDefinition(NaturalResourceKind.COPPER_ORE, "copper_ore", 10, 10f, GatheringTool.PICKAXE, 1f))
            define(ResourceDefinition(NaturalResourceKind.ROCK, "stone", 16, 16f, GatheringTool.PICKAXE, 1.5f))
            define(ResourceDefinition(NaturalResourceKind.TREE, "wood", 12, 12f, GatheringTool.AXE, 1.3f))
            }
        }
    }
    val farming = remember(document.farming) {
        FarmingLivestockSystem(document.farming).apply {
            if (snapshot().crops.isEmpty()) {
                defineCrop(CropDefinition(FarmCropKind.WHEAT, "wheat_seed", "wheat", 45f, yieldMin = 3, yieldMax = 6))
                defineCrop(CropDefinition(FarmCropKind.CARROT, "carrot_seed", "carrot", 35f, yieldMin = 2, yieldMax = 5))
            }
        }
    }
    val alarmAudio = remember { SpatialAudioRuntime() }
    DisposableEffect(alarmAudio) { onDispose { alarmAudio.close() } }
    val graph = remember(document) { GameObjectScene(document) }
    val actors = graph.all().filter { it.active && it.character != null }
    val actor = actors.firstOrNull { it.id == selectedId }
    val target = actors.firstOrNull { it.id == targetId }
    fun commit(g: GameObjectScene, message: String) {
        g.resourceGatheringSnapshot = gathering.snapshot()
        g.farmingSnapshot = farming.snapshot()
        g.fieldOperationsSnapshot = operations.snapshot()
        document = g.document()
        resources = g.resourceGatheringSnapshot.nodes
        plots = g.farmingSnapshot.plots
        onSceneChange(document)
        status = message
        onStatus(message)
        structures = g.all().filter { it.fieldIntegrity != null }
    }
    fun point() = Float3(x.toFloatOrNull() ?: error("Invalid X coordinate."), y.toFloatOrNull() ?: error("Invalid Y coordinate."), z.toFloatOrNull() ?: error("Invalid Z coordinate."))

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f).widthIn(min = 720.dp, max = 1040.dp),
            shape = MaterialTheme.shapes.large
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("FIELD OPERATIONS · SURVEILLANCE · ENGINEERING", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Divider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    var actorMenu by remember { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { actorMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(actor?.name ?: "Select operator") }
                        DropdownMenu(actorMenu, { actorMenu = false }) {
                            actors.forEach { item -> DropdownMenuItem(text = { Text(item.name) }, onClick = { selectedId = item.id; actorMenu = false }) }
                        }
                    }
                    var targetMenu by remember { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { targetMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(target?.name ?: "Select signal source / target") }
                        DropdownMenu(targetMenu, { targetMenu = false }) {
                            actors.filter { it.id != selectedId }.forEach { item -> DropdownMenuItem(text = { Text(item.name) }, onClick = { targetId = item.id; targetMenu = false }) }
                        }
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("1 · Enemy detection, stealth and alerts", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(stealth, { stealth = it }, label = { Text("Visual signature 0–2") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(noise, { noise = it }, label = { Text("Noise signature 0–2") }, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val value = stealth.toFloatOrNull() ?: error("Invalid visual signature.")
                            val n = noise.toFloatOrNull() ?: error("Invalid noise signature.")
                            val profile = FieldStealthComponent(
                                visualSignature = value.coerceIn(0f, 2f), thermalSignature = (value + 0.25f).coerceIn(0f, 2f),
                                radarSignature = (value + 0.2f).coerceIn(0f, 2f), noiseSignature = n, movementNoise = n,
                                camouflageCoverage = 0.78f
                            )
                            operations.applyVisualCamouflage(g, selectedId ?: error("Select an actor."), profile)
                            commit(g, "Camouflage material blend applied to the actor and rendered attachments; sensor signatures updated.")
                        }.onFailure { status = it.message ?: "Stealth update failed." } }, enabled = actor != null) { Text("Apply stealth profile") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val teams = TeamSystem()
                            teams.createTeam("observer", "Observer")
                            teams.createTeam("hostile", "Hostile")
                            teams.setRelation("observer", "hostile", TeamRelation.HOSTILE)
                            teams.assign(g, selectedId ?: error("Select observer."), "observer")
                            actors.filter { it.id != selectedId }.forEach { teams.assign(g, it.id, "hostile") }
                            contacts = operations.detectEnemies(g, teams, selectedId!!, 500f, 0.8f)
                            status = "Enemy detection complete: ${contacts.size} contacts. Detection used hostility, line of sight and stealth signatures."
                            onStatus(status)
                        }.onFailure { status = it.message ?: "Detection failed." } }, enabled = actors.size > 1) { Text("Detect enemies") }
                    }
                    if (contacts.isNotEmpty()) contacts.forEach { Text("${it.objectId.take(8)} · ${it.distance.toInt()} m · ${it.detectedBy.joinToString()} · visual ${(it.visualConfidence*100).toInt()}%") }
                    Divider()
                    Text("2 · Communications, RF signal discovery and jamming", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(frequency, { frequency = it }, label = { Text("Tuned frequency MHz") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(bandwidth, { bandwidth = it }, label = { Text("Bandwidth MHz") }, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            operations.setSignal(g, targetId ?: error("Select a source."), FieldSignalComponent(FieldSignalKind.RADIO, frequency.toFloat(), 8f, 1200f, bandwidth.toFloat(), true, encrypted = true))
                            commit(g, "Radio transmitter configured on the selected source.")
                        }.onFailure { status = it.message ?: "Transmitter setup failed." } }, enabled = target != null) { Text("Configure radio source") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            signals = operations.scanSignals(g, selectedId ?: error("Select receiver."), frequency.toFloat(), bandwidth.toFloat(), 5000f)
                            status = "Signal scan completed: ${signals.size} emitters detected. Frequency overlap, range, obstruction and jammer attenuation were evaluated."
                            onStatus(status)
                        }.onFailure { status = it.message ?: "Signal scan failed." } }, enabled = actor != null) { Text("Scan RF signals") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            operations.setSignal(g, selectedId ?: error("Select jammer operator."), FieldSignalComponent(FieldSignalKind.JAMMER, frequency.toFloat(), 18f, 900f, bandwidth.toFloat()))
                            commit(g, "Electronic jammer activated. It attenuates matching nearby emitters during signal scans.")
                        }.onFailure { status = it.message ?: "Jammer activation failed." } }, enabled = actor != null) { Text("Activate jammer") }
                    }
                    signals.forEach { Text("${it.kind} · ${it.frequencyMHz} MHz · ${it.distance.toInt()} m · confidence ${(it.confidence*100).toInt()}% · ${if (it.encrypted) "encrypted" else "open"}") }
                    Divider()
                    Text("3 · Alarm systems", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val alarm = g.create(GameObjectType.LIGHT, "Field Security Alarm")
                            alarm.transform = ObjectTransform(position = point())
                            alarm.light = LightComponent(kind = "POINT", color = Float3(1f, 0.02f, 0.02f), intensity = 0f, range = 24f, enabled = false)
                            operations.triggerAlarm(g, alarm.id, 3, "MANUAL SECURITY ALERT")
                            alarmAudio.playSiren(alarm.transform.position, actor?.transform?.position ?: alarm.transform.position,
                                Float3(0f, 0f, 1f), 0f, 3)
                            commit(g, "Security beacon activated and stereo siren playing until the alarm is silenced.")
                        }.onFailure { status = it.message ?: "Alarm failed." } }) { Text("Install & trigger alarm") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val alarm = g.all().firstOrNull { it.name == "Field Security Alarm" } ?: error("No field alarm exists.")
                            operations.silenceAlarm(g, alarm.id)
                            alarmAudio.stop()
                            commit(g, "Alarm silenced; audio playback stopped.")
                        }.onFailure { status = it.message ?: "Silence failed." } }) { Text("Silence alarm") }
                    }
                    Divider()
                    Text("4 · Construction, mining, farming and repair tools", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(x, { x = it }, label = { Text("X") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(y, { y = it }, label = { Text("Y") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(z, { z = it }, label = { Text("Z") }, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            operations.buildFieldStructure(g, "Field Barrier", point(), "BARRIER")
                            commit(g, "Built a collidable barrier with persistent integrity.")
                        }.onFailure { status = it.message ?: "Build failed." } }) { Text("Build barrier") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            operations.buildFieldStructure(g, "Field Workbench", point(), "WORKBENCH")
                            commit(g, "Built a collidable workbench.")
                        }.onFailure { status = it.message ?: "Workbench failed." } }) { Text("Build workbench") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            operations.buildFieldStructure(g, "Field Watch Post", point(), "WATCH_POST")
                            commit(g, "Built a raised, collidable watch post.")
                        }.onFailure { status = it.message ?: "Watch post failed." } }) { Text("Build watch post") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            gathering.spawn(g, "ore-${System.currentTimeMillis()}", NaturalResourceKind.IRON_ORE, point())
                            commit(g, "Placed an iron-ore node. Mining requires a nearby character and a pickaxe.")
                        }.onFailure { status = it.message ?: "Ore placement failed." } }) { Text("Place iron ore") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val node = resources.firstOrNull { it.active } ?: error("Place a resource node first.")
                            val result = gathering.harvest(g, selectedId ?: error("Select miner."), node.id, GatheringTool.PICKAXE, 3f)
                            resources = resources.map { if (it.id == node.id) result.node else it }
                            commit(g, "Mining collected ${result.itemsCollected} ${gathering.definition(node.kind)?.itemId}; remaining yield ${result.node.remainingYield}.")
                        }.onFailure { status = it.message ?: "Mining failed." } }, enabled = actor != null) { Text("Mine with pickaxe") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val owner = selectedId ?: error("Select farmer.")
                            val plot = farming.createPlot(g, "field-plot-${plots.size+1}", owner, point(), 3f)
                            farming.addItems(owner, "wheat_seed", 5)
                            farming.till(g, plot.id, owner)
                            farming.plant(g, plot.id, owner, FarmCropKind.WHEAT)
                            commit(g, "Created, tilled and seeded a wheat plot. Plot, seed inventory and growth state are saved with the scene.")
                        }.onFailure { status = it.message ?: "Farm setup failed." } }, enabled = actor != null) { Text("Create & plant wheat") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val plot = plots.firstOrNull { it.crop != null } ?: error("Plant a crop first.")
                            farming.water(g, plot.id, selectedId ?: error("Select farmer."), 40f)
                            farming.advance(g, 45f)
                            val harvested = farming.harvest(g, plot.id, selectedId!!)
                            commit(g, "Farm operation complete. Harvested ${harvested.produced} crop units; inventory and field state saved.")
                        }.onFailure { status = it.message ?: "Farming failed." } }, enabled = actor != null) { Text("Water, grow & harvest") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { runCatching {
                            val stock = operations.addRepairMaterials(20f)
                            val g = GameObjectScene(document)
                            commit(g, "Supplied 20 repair-material units; persisted stock is now $stock.")
                        }.onFailure { status = it.message ?: "Material supply failed." } }) { Text("Supply repair materials") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val repairable = g.all().firstOrNull { it.fieldIntegrity != null && it.fieldIntegrity!!.current < it.fieldIntegrity!!.maximum }
                                ?: error("No damaged field structure. Use the damage test first.")
                            operations.repairStructure(g, repairable.id, 10f)
                            commit(g, "Repaired ${repairable.name}; integrity is now ${repairable.fieldIntegrity!!.current}/${repairable.fieldIntegrity!!.maximum}.")
                        }.onFailure { status = it.message ?: "Repair failed." } }) { Text("Repair with materials") }
                        OutlinedButton(onClick = { runCatching {
                            val g = GameObjectScene(document)
                            val repairable = g.all().firstOrNull { it.fieldIntegrity != null } ?: error("Build a field structure first.")
                            operations.damageStructure(g, repairable.id, 35f)
                            commit(g, "Damage simulation applied to ${repairable.name}; use repair to restore it.")
                        }.onFailure { status = it.message ?: "Damage simulation failed." } }) { Text("Damage test") }
                    }
                    Text("Resource nodes, depleted yield, mining inventories, crop plots, growth, moisture, seeds, harvested produce and repair-material stock are serialized into the scene document and survive save/reopen.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Divider()
                Text(status, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
