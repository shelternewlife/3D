package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

/** Serializable event-to-audio routing. Events are emitted by gameplay code, not by editor UI. */
@Serializable
data class AudioEventBinding(
    val eventName: String,
    val audioAsset: String,
    val volume: Float = 1f,
    val pitch: Float = 1f,
    val cooldownSeconds: Float = 0f,
    val spatial: Boolean = true,
    val enabled: Boolean = true
) {
    init {
        require(eventName.isNotBlank() && eventName.length <= 80)
        require(audioAsset.isNotBlank() && audioAsset.length <= 240)
        require(volume.isFinite() && volume in 0f..1f)
        require(pitch.isFinite() && pitch in 0.25f..4f)
        require(cooldownSeconds.isFinite() && cooldownSeconds in 0f..3600f)
    }
}

data class AudioEventPlayback(
    val eventName: String, val audioAsset: String, val volume: Float, val pitch: Float,
    val spatial: Boolean, val sourceObjectId: String?
)

/** Deterministic event router. The host audio backend consumes returned playback requests. */
class AudioEventRouter(bindings: List<AudioEventBinding> = emptyList()) {
    private val bindings = bindings.toMutableList()
    private val cooldowns = mutableMapOf<Int, Float>()
    fun bindings(): List<AudioEventBinding> = bindings.toList()
    fun replaceBindings(value: List<AudioEventBinding>) {
        require(value.size <= 2048)
        bindings.clear(); bindings.addAll(value); cooldowns.keys.retainAll(bindings.indices.toSet())
    }
    fun advance(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..10f)
        cooldowns.keys.toList().forEach { index ->
            val next = (cooldowns.getValue(index) - deltaSeconds).coerceAtLeast(0f)
            if (next == 0f) cooldowns.remove(index) else cooldowns[index] = next
        }
    }
    fun emit(eventName: String, sourceObjectId: String? = null): List<AudioEventPlayback> {
        require(eventName.isNotBlank())
        return bindings.mapIndexedNotNull { index, binding ->
            if (!binding.enabled || !binding.eventName.equals(eventName, true) || (cooldowns[index] ?: 0f) > 0f) null
            else {
                if (binding.cooldownSeconds > 0f) cooldowns[index] = binding.cooldownSeconds
                AudioEventPlayback(eventName, binding.audioAsset, binding.volume, binding.pitch, binding.spatial, sourceObjectId)
            }
        }
    }
}

@Serializable
data class UiFontStyle(
    val family: String = "SansSerif",
    val sizeSp: Float = 16f,
    val weight: Int = 400,
    val italic: Boolean = false,
    val colorHex: String = "#FFFFFFFF"
) {
    init {
        require(family.isNotBlank() && family.length <= 100)
        require(sizeSp.isFinite() && sizeSp in 6f..160f)
        require(weight in 100..900 && weight % 100 == 0)
        require(Regex("^#[0-9A-Fa-f]{8}$").matches(colorHex))
    }
}

@Serializable
data class UiButtonStyle(
    val backgroundHex: String = "#FF315B82",
    val pressedHex: String = "#FF193B59",
    val cornerRadiusDp: Float = 8f,
    val horizontalPaddingDp: Float = 16f,
    val verticalPaddingDp: Float = 9f,
    val font: UiFontStyle = UiFontStyle()
) {
    init {
        require(Regex("^#[0-9A-Fa-f]{8}$").matches(backgroundHex))
        require(Regex("^#[0-9A-Fa-f]{8}$").matches(pressedHex))
        require(cornerRadiusDp.isFinite() && cornerRadiusDp in 0f..64f)
        require(horizontalPaddingDp.isFinite() && horizontalPaddingDp in 0f..128f)
        require(verticalPaddingDp.isFinite() && verticalPaddingDp in 0f..64f)
    }
}

@Serializable
data class UiMenuItemDefinition(
    val id: String, val label: String, val action: String, val enabled: Boolean = true,
    val children: List<UiMenuItemDefinition> = emptyList()
) {
    init {
        require(id.isNotBlank() && label.isNotBlank() && action.isNotBlank())
        require(children.size <= 64)
    }
}

@Serializable
data class HudElementDefinition(
    val id: String, val kind: String, val anchor: String, val x: Float, val y: Float,
    val width: Float, val height: Float, val text: String = "", val visible: Boolean = true,
    val font: UiFontStyle = UiFontStyle()
) {
    init {
        require(id.isNotBlank() && kind in setOf("TEXT", "IMAGE", "BAR", "BUTTON", "CROSSHAIR", "MINIMAP"))
        require(anchor in setOf("TOP_LEFT", "TOP_CENTER", "TOP_RIGHT", "CENTER", "BOTTOM_LEFT", "BOTTOM_CENTER", "BOTTOM_RIGHT"))
        require(listOf(x,y,width,height).all { it.isFinite() })
        require(x in -2f..2f && y in -2f..2f && width in 0f..2f && height in 0f..2f)
    }
}

@Serializable
data class GameplayUiDocument(
    val menus: List<UiMenuItemDefinition> = emptyList(),
    val buttonStyle: UiButtonStyle = UiButtonStyle(),
    val hud: List<HudElementDefinition> = emptyList()
) {
    init {
        require(menus.size <= 128 && hud.size <= 256)
        require(hud.map { it.id }.distinct().size == hud.size)
    }
}

@Serializable\nenum class BehaviorNodeKind { SEQUENCE, SELECTOR, CONDITION, ACTION, WAIT }
enum class BehaviorStatus { SUCCESS, FAILURE, RUNNING }

@Serializable
data class BehaviorTreeNode(
    val id: String,
    val kind: BehaviorNodeKind,
    val children: List<String> = emptyList(),
    val key: String = "",
    val operator: String = "GTE",
    val threshold: Float = 0f,
    val action: String = "",
    val waitSeconds: Float = 0f
) {
    init {
        require(id.isNotBlank() && id.length <= 80)
        require(children.size <= 64 && children.distinct().size == children.size)
        require(operator in setOf("GT", "GTE", "LT", "LTE", "EQ", "NE"))
        require(threshold.isFinite() && waitSeconds.isFinite() && waitSeconds in 0f..3600f)
        if (kind == BehaviorNodeKind.CONDITION) require(key.isNotBlank())
        if (kind == BehaviorNodeKind.ACTION) require(action.isNotBlank())
        if (kind == BehaviorNodeKind.WAIT) require(waitSeconds > 0f)
    }
}

@Serializable
data class BehaviorTreeDefinition(val name: String, val rootNodeId: String, val nodes: List<BehaviorTreeNode>) {
    init {
        require(name.isNotBlank() && rootNodeId.isNotBlank())
        require(nodes.size in 1..512 && nodes.map { it.id }.distinct().size == nodes.size)
        val map = nodes.associateBy { it.id }
        require(rootNodeId in map)
        require(nodes.all { node -> node.children.all { it in map } })
        require(nodes.filter { it.kind == BehaviorNodeKind.CONDITION || it.kind == BehaviorNodeKind.ACTION || it.kind == BehaviorNodeKind.WAIT }.all { it.children.isEmpty() })
        require(nodes.filter { it.kind == BehaviorNodeKind.SEQUENCE || it.kind == BehaviorNodeKind.SELECTOR }.all { it.children.isNotEmpty() })
        val visiting = mutableSetOf<String>(); val visited = mutableSetOf<String>()
        fun visit(id: String) {
            require(id !in visiting) { "Behavior tree contains a cycle at $id." }
            if (!visited.add(id)) return
            visiting.add(id); map.getValue(id).children.forEach(::visit); visiting.remove(id)
        }
        visit(rootNodeId)
        require(visited.size == nodes.size) { "Every behavior node must be reachable from the root." }
    }
}

data class BehaviorTreeContext(
    val numericValues: Map<String, Float>,
    val deltaSeconds: Float,
    val actionExecutor: (String) -> BehaviorStatus
) {
    init { require(deltaSeconds.isFinite() && deltaSeconds in 0f..2f && numericValues.values.all { it.isFinite() }) }
}

/** Evaluates sequence/selector trees with per-node wait timers and caller-provided game actions. */
class BehaviorTreeRuntime(val definition: BehaviorTreeDefinition) {
    private val waitRemaining = mutableMapOf<String, Float>()
    fun reset() = waitRemaining.clear()
    fun tick(context: BehaviorTreeContext): BehaviorStatus {
        fun evaluate(id: String): BehaviorStatus {
            val node = definition.nodes.first { it.id == id }
            return when (node.kind) {
                BehaviorNodeKind.CONDITION -> {
                    val value = context.numericValues[node.key] ?: return BehaviorStatus.FAILURE
                    val matched = when (node.operator) {
                        "GT" -> value > node.threshold; "GTE" -> value >= node.threshold
                        "LT" -> value < node.threshold; "LTE" -> value <= node.threshold
                        "EQ" -> kotlin.math.abs(value-node.threshold) <= 0.0001f
                        else -> kotlin.math.abs(value-node.threshold) > 0.0001f
                    }
                    if (matched) BehaviorStatus.SUCCESS else BehaviorStatus.FAILURE
                }
                BehaviorNodeKind.ACTION -> context.actionExecutor(node.action)
                BehaviorNodeKind.WAIT -> {
                    val remaining = waitRemaining[node.id] ?: node.waitSeconds
                    val next = (remaining - context.deltaSeconds).coerceAtLeast(0f)
                    if (next <= 0f) { waitRemaining.remove(node.id); BehaviorStatus.SUCCESS }
                    else { waitRemaining[node.id] = next; BehaviorStatus.RUNNING }
                }
                BehaviorNodeKind.SEQUENCE -> {
                    for (child in node.children) when (val result = evaluate(child)) {
                        BehaviorStatus.FAILURE -> return BehaviorStatus.FAILURE
                        BehaviorStatus.RUNNING -> return BehaviorStatus.RUNNING
                        BehaviorStatus.SUCCESS -> Unit
                    }
                    BehaviorStatus.SUCCESS
                }
                BehaviorNodeKind.SELECTOR -> {
                    for (child in node.children) when (val result = evaluate(child)) {
                        BehaviorStatus.SUCCESS -> return BehaviorStatus.SUCCESS
                        BehaviorStatus.RUNNING -> return BehaviorStatus.RUNNING
                        BehaviorStatus.FAILURE -> Unit
                    }
                    BehaviorStatus.FAILURE
                }
            }
        }
        return evaluate(definition.rootNodeId)
    }
}

@Serializable
data class StateGraphNode(val id: String, val label: String, val x: Float, val y: Float) {
    init { require(id.isNotBlank() && label.isNotBlank() && x.isFinite() && y.isFinite()) }
}

@Serializable
data class StateGraphTransition(
    val from: String, val to: String, val parameter: String, val operator: String,
    val threshold: Float, val priority: Int = 0, val blendSeconds: Float = 0.15f
) {
    init {
        require(from.isNotBlank() && to.isNotBlank() && from != to && parameter.isNotBlank())
        require(operator in setOf("GT", "GTE", "LT", "LTE", "EQ", "NE"))
        require(threshold.isFinite() && blendSeconds.isFinite() && blendSeconds in 0f..10f)
    }
}

@Serializable
data class CharacterStateGraph(val nodes: List<StateGraphNode>, val transitions: List<StateGraphTransition>) {
    init {
        require(nodes.size in 1..64 && nodes.map { it.id }.distinct().size == nodes.size)
        require(transitions.size <= 256 && transitions.all { edge -> nodes.any { it.id == edge.from } && nodes.any { it.id == edge.to } })
    }
    fun nextState(current: String, parameters: Map<String, Float>): StateGraphTransition? =
        transitions.asSequence().filter { it.from == current }.sortedByDescending { it.priority }.firstOrNull { edge ->
            val value = parameters[edge.parameter] ?: return@firstOrNull false
            when (edge.operator) {
                "GT" -> value > edge.threshold; "GTE" -> value >= edge.threshold
                "LT" -> value < edge.threshold; "LTE" -> value <= edge.threshold
                "EQ" -> kotlin.math.abs(value-edge.threshold) <= 0.0001f
                else -> kotlin.math.abs(value-edge.threshold) > 0.0001f
            }
        }
}
