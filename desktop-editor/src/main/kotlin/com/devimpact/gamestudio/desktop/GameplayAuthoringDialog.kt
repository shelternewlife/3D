package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.devimpact.gamestudio.core.*
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Composable
internal fun GameplayAuthoringDialog(projectDirectory: File, onStatus: (String) -> Unit, onDismiss: () -> Unit) {
    var section by remember { mutableStateOf("Audio Events") }
    var message by remember { mutableStateOf("Create and save gameplay authoring assets in this project.") }
    var eventName by remember { mutableStateOf("PLAYER_JUMP") }
    var audioPath by remember { mutableStateOf("audio/jump.wav") }
    var volume by remember { mutableStateOf("1.0") }
    var cooldown by remember { mutableStateOf("0.1") }
    var hudId by remember { mutableStateOf("health") }
    var hudText by remember { mutableStateOf("Health") }
    var fontName by remember { mutableStateOf("SansSerif") }
    var fontSize by remember { mutableStateOf("16") }
    var fontColor by remember { mutableStateOf("#FFFFFFFF") }
    var buttonColor by remember { mutableStateOf("#FF315B82") }
    var action by remember { mutableStateOf("SeekCover") }
    var blackboardKey by remember { mutableStateOf("health") }
    var threshold by remember { mutableStateOf("25") }
    var fromState by remember { mutableStateOf("Idle") }
    var toState by remember { mutableStateOf("Run") }
    var parameter by remember { mutableStateOf("speed") }
    var particleKind by remember { mutableStateOf("SPARKS") }
    var particleSpread by remember { mutableStateOf("0.8") }
    var particleSpeed by remember { mutableStateOf("5") }
    var particleLife by remember { mutableStateOf("1.5") }
    val json = remember { Json { prettyPrint = true } }
    fun save(relative: String, data: String) {
        val root = projectDirectory.canonicalFile
        val file = File(root, relative).canonicalFile
        require(file.toPath().startsWith(root.toPath())) { "Asset path escaped the project." }
        require(file.parentFile.exists() || file.parentFile.mkdirs()) { "Could not create asset directory." }
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(data, Charsets.UTF_8)
        if (file.exists() && !file.delete()) error("Could not replace " + relative)
        if (!temp.renameTo(file)) error("Could not finalize " + relative)
        message = "Saved " + relative
        onStatus(message)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(0.96f),
        title = { Text("Gameplay Authoring Studio") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 650.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Audio Events", "Menus & HUD", "Behavior Tree", "State Graph", "Particles").forEach { name ->
                        TextButton(onClick = { section = name }) { Text(if (section == name) "• " + name else name) }
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (section) {
                        "Audio Events" -> {
                            Text("Create a mapping from a gameplay event to a real project audio asset.")
                            OutlinedTextField(eventName, { eventName = it }, label = { Text("Event key") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(audioPath, { audioPath = it }, label = { Text("Path under assets/") }, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(volume, { volume = it }, label = { Text("Volume 0–1") }, modifier = Modifier.weight(1f))
                                OutlinedTextField(cooldown, { cooldown = it }, label = { Text("Cooldown seconds") }, modifier = Modifier.weight(1f))
                            }
                            Button(onClick = { runCatching {
                                val binding = AudioEventBinding(eventName.trim(), audioPath.trim(), volume.toFloat(), cooldownSeconds = cooldown.toFloat())
                                val file = File(projectDirectory, "assets/audio/events.json")
                                val existing = if (file.isFile) json.decodeFromString<List<AudioEventBinding>>(file.readText()) else emptyList()
                                save("assets/audio/events.json", json.encodeToString(existing.filterNot { it.eventName == binding.eventName } + binding))
                            }.onFailure { message = it.message ?: "Invalid audio binding." } }) { Text("Save Event Binding") }
                            Text("AudioEventRouter.emit(eventName, sourceObjectId) resolves matching bindings, enforces cooldowns and returns audio asset, volume, pitch and spatial metadata for the runtime audio backend.")
                        }
                        "Menus & HUD" -> {
                            Text("Author menu actions, button appearance, font settings and HUD elements.")
                            OutlinedTextField(hudId, { hudId = it }, label = { Text("HUD element ID") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(hudText, { hudText = it }, label = { Text("HUD text") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(fontName, { fontName = it }, label = { Text("Font family") }, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(fontSize, { fontSize = it }, label = { Text("Font size sp") }, modifier = Modifier.weight(1f))
                                OutlinedTextField(fontColor, { fontColor = it }, label = { Text("Font #AARRGGBB") }, modifier = Modifier.weight(1f))
                            }
                            OutlinedTextField(buttonColor, { buttonColor = it }, label = { Text("Button background #AARRGGBB") }, modifier = Modifier.fillMaxWidth())
                            Button(onClick = { runCatching {
                                val font = UiFontStyle(fontName.trim(), fontSize.toFloat(), colorHex = fontColor.trim())
                                val hud = HudElementDefinition(hudId.trim(), "TEXT", "TOP_LEFT", 0.04f, 0.04f, 0.25f, 0.06f, hudText, true, font)
                                val style = UiButtonStyle(backgroundHex = buttonColor.trim(), font = font)
                                val doc = GameplayUiDocument(listOf(UiMenuItemDefinition("start", "Play", "START_GAME")), style, listOf(hud))
                                save("assets/ui/gameplay-ui.json", json.encodeToString(doc))
                            }.onFailure { message = it.message ?: "Invalid UI definition." } }) { Text("Save Menu, Button, Font & HUD") }
                        }
                        "Behavior Tree" -> {
                            Text("Build an executable Sequence: condition → action.")
                            OutlinedTextField(blackboardKey, { blackboardKey = it }, label = { Text("Blackboard numeric key") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(threshold, { threshold = it }, label = { Text("Condition threshold") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(action, { action = it }, label = { Text("Action callback key") }, modifier = Modifier.fillMaxWidth())
                            Button(onClick = { runCatching {
                                val tree = BehaviorTreeDefinition("CharacterBehavior", "root", listOf(
                                    BehaviorTreeNode("root", BehaviorNodeKind.SEQUENCE, listOf("condition", "action")),
                                    BehaviorTreeNode("condition", BehaviorNodeKind.CONDITION, key = blackboardKey.trim(), operator = "LTE", threshold = threshold.toFloat()),
                                    BehaviorTreeNode("action", BehaviorNodeKind.ACTION, action = action.trim())
                                ))
                                save("assets/ai/behavior-trees.json", json.encodeToString(listOf(tree)))
                            }.onFailure { message = it.message ?: "Invalid behavior tree." } }) { Text("Save Behavior Tree") }
                            Text("Runtime evaluation uses live blackboard values and invokes the supplied action callback only when the condition succeeds.")
                        }
                        "State Graph" -> {
                            Text("Create two character states and a condition-driven directed transition.")
                            OutlinedTextField(fromState, { fromState = it }, label = { Text("From state") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(toState, { toState = it }, label = { Text("To state") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(parameter, { parameter = it }, label = { Text("Parameter key") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(threshold, { threshold = it }, label = { Text("GTE threshold") }, modifier = Modifier.fillMaxWidth())
                            Button(onClick = { runCatching {
                                val graph = CharacterStateGraph(
                                    listOf(StateGraphNode(fromState.trim(), fromState.trim(), 0.1f, 0.5f), StateGraphNode(toState.trim(), toState.trim(), 0.7f, 0.5f)),
                                    listOf(StateGraphTransition(fromState.trim(), toState.trim(), parameter.trim(), "GTE", threshold.toFloat()))
                                )
                                save("assets/ai/state-graphs.json", json.encodeToString(graph))
                            }.onFailure { message = it.message ?: "Invalid state graph." } }) { Text("Save State Graph & Transition") }
                            Text("CharacterStateGraph.nextState selects the highest-priority transition whose parameter condition is satisfied.")
                        }
                        else -> {
                            Text("Configure particle spread, initial speed and lifetime.")
                            OutlinedTextField(particleKind, { particleKind = it.uppercase() }, label = { Text("Particle kind") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(particleSpread, { particleSpread = it }, label = { Text("Spread") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(particleSpeed, { particleSpeed = it }, label = { Text("Maximum speed") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(particleLife, { particleLife = it }, label = { Text("Maximum lifetime seconds") }, modifier = Modifier.fillMaxWidth())
                            Button(onClick = { runCatching {
                                val profile = ParticleEmissionProfile3D(ParticleEffectKind.valueOf(particleKind), spread = Vec3(particleSpread.toFloat(), particleSpread.toFloat(), particleSpread.toFloat()), speedMin = 0f, speedMax = particleSpeed.toFloat(), lifetimeMin = 0.1f, lifetimeMax = particleLife.toFloat())
                                save("assets/effects/particle-profile.json", json.encodeToString(profile))
                            }.onFailure { message = it.message ?: "Invalid particle profile." } }) { Text("Save Particle Profile") }
                            Text("ParticleEffectSystem3D.emitConfigured applies the profile to simulated particles; update advances velocity, drag, gravity, age and expiration.")
                        }
                    }
                }
                Text(message, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
