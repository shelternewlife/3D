package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class OpenableKind { DOOR, WINDOW }

@Serializable
data class OpenableState(
    val id: String, val kind: OpenableKind, val pivotObjectId: String, val panelObjectId: String,
    val position: Float3, val open: Boolean = false, val locked: Boolean = false,
    val openAngleDegrees: Float = 90f, val hingeSign: Float = 1f
) {
    init {
        require(id.isNotBlank() && pivotObjectId.isNotBlank() && panelObjectId.isNotBlank())
        require(openAngleDegrees.isFinite() && openAngleDegrees in 15f..170f)
        require(hingeSign == -1f || hingeSign == 1f)
    }
}

@Serializable
data class ToolStack(val kind: GatheringTool, val quantity: Int, val durabilityPerTool: Float) {
    init { require(quantity > 0 && durabilityPerTool.isFinite() && durabilityPerTool > 0f) }
}

@Serializable
data class CharacterToolInventory(
    val characterId: String, val tools: List<ToolStack> = emptyList(),
    val keys: Set<String> = emptySet(), val equipped: GatheringTool? = null
) {
    init {
        require(characterId.isNotBlank())
        require(tools.map { it.kind }.distinct().size == tools.size)
        require(keys.none { it.isBlank() })
        require(equipped == null || tools.any { it.kind == equipped })
    }
}

@Serializable
data class DoorWindowToolSnapshot(
    val openables: List<OpenableState> = emptyList(),
    val inventories: List<CharacterToolInventory> = emptyList()
) {
    init {
        require(openables.map { it.id }.distinct().size == openables.size)
        require(inventories.map { it.characterId }.distinct().size == inventories.size)
    }
}

data class InteractionResult(
    val success: Boolean, val message: String, val openable: OpenableState? = null,
    val inventory: CharacterToolInventory? = null, val structure: DestructibleEnvironmentStructure? = null
)

/** Scene-backed hinged doors/windows, locks/keys and durable character tools. */
class DoorWindowToolSystem(initial: DoorWindowToolSnapshot = DoorWindowToolSnapshot()) {
    private val openables = linkedMapOf<String, OpenableState>().apply { initial.openables.forEach { put(it.id, it) } }
    private val inventories = linkedMapOf<String, CharacterToolInventory>().apply { initial.inventories.forEach { put(it.characterId, it) } }

    fun snapshot() = DoorWindowToolSnapshot(openables.values.toList(), inventories.values.toList())
    fun openables() = openables.values.toList()
    fun openable(id: String) = openables[id]
    fun inventory(characterId: String) = inventories[characterId] ?: CharacterToolInventory(characterId)

    fun createDoor(scene: GameObjectScene, id: String, position: Float3, width: Float = 1.1f,
        height: Float = 2.2f, thickness: Float = 0.12f, locked: Boolean = false,
        openAngleDegrees: Float = 95f, hingeLeft: Boolean = true): OpenableState =
        createHinged(scene, id, OpenableKind.DOOR, position, width, height, thickness, locked, openAngleDegrees, hingeLeft)

    fun createWindow(scene: GameObjectScene, id: String, position: Float3, width: Float = 1.4f,
        height: Float = 1.1f, thickness: Float = 0.08f, locked: Boolean = false,
        openAngleDegrees: Float = 70f, hingeLeft: Boolean = true): OpenableState =
        createHinged(scene, id, OpenableKind.WINDOW, position, width, height, thickness, locked, openAngleDegrees, hingeLeft)

    private fun createHinged(scene: GameObjectScene, id: String, kind: OpenableKind, position: Float3,
        width: Float, height: Float, thickness: Float, locked: Boolean, angle: Float, hingeLeft: Boolean): OpenableState {
        require(id.isNotBlank() && id !in openables)
        require(listOf(position.x, position.y, position.z, width, height, thickness, angle).all { it.isFinite() })
        require(width in 0.4f..5f && height in 0.4f..5f && thickness in 0.04f..0.5f && angle in 15f..170f)
        val pivot = scene.create(GameObjectType.EMPTY_PARENT, id + "-hinge")
        pivot.transform = ObjectTransform(position = position)
        val sign = if (hingeLeft) 1f else -1f
        val panel = scene.create(GameObjectType.CUBE, id + if (kind == OpenableKind.DOOR) "-door-leaf" else "-window-leaf", pivot.id)
        panel.transform = ObjectTransform(position = Float3(sign * width / 2f, height / 2f, 0f),
            scale = Float3(width / 2f, height / 2f, thickness / 2f))
        panel.material = MaterialComponent(
            if (kind == OpenableKind.DOOR) Float3(0.34f, 0.22f, 0.12f) else Float3(0.32f, 0.55f, 0.72f),
            metallic = if (kind == OpenableKind.DOOR) 0.05f else 0.18f,
            roughness = if (kind == OpenableKind.DOOR) 0.82f else 0.22f)
        panel.collider = ColliderComponent(ColliderShape.BOX, radius = 0.5f, height = height)
        return OpenableState(id, kind, pivot.id, panel.id, position, locked = locked,
            openAngleDegrees = angle, hingeSign = sign).also { openables[id] = it }
    }

    fun giveTool(characterId: String, kind: GatheringTool, quantity: Int = 1,
        durabilityPerTool: Float = 100f): CharacterToolInventory {
        require(quantity > 0 && durabilityPerTool.isFinite() && durabilityPerTool > 0f)
        val old = inventory(characterId)
        val existing = old.tools.firstOrNull { it.kind == kind }
        val tools = if (existing == null) old.tools + ToolStack(kind, quantity, durabilityPerTool)
            else old.tools.map { if (it.kind == kind) it.copy(quantity = it.quantity + quantity,
                durabilityPerTool = maxOf(it.durabilityPerTool, durabilityPerTool)) else it }
        return old.copy(tools = tools).also { inventories[characterId] = it }
    }

    fun giveKey(characterId: String, keyId: String): CharacterToolInventory {
        require(keyId.isNotBlank())
        val old = inventory(characterId)
        return old.copy(keys = old.keys + keyId).also { inventories[characterId] = it }
    }

    fun equip(characterId: String, kind: GatheringTool): CharacterToolInventory {
        val old = inventory(characterId)
        require(old.tools.any { it.kind == kind }) { "Character does not own this tool." }
        return old.copy(equipped = kind).also { inventories[characterId] = it }
    }

    fun interact(scene: GameObjectScene, characterId: String, openableId: String,
        keyId: String? = null, interactionRadius: Float = 2.5f): InteractionResult {
        require(interactionRadius.isFinite() && interactionRadius > 0f)
        val character = scene.find(characterId) ?: error("Character does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        val state = openables[openableId] ?: error("Door or window does not exist.")
        require(distanceSquared(character.transform.position, state.position) <= interactionRadius * interactionRadius) {
            "Character is too far away to interact."
        }
        if (state.locked) {
            val inv = inventory(characterId)
            if (keyId == null || keyId !in inv.keys)
                return InteractionResult(false, "Locked: a matching key is required.", state, inv)
            openables[openableId] = state.copy(locked = false)
        }
        val unlocked = openables.getValue(openableId)
        val next = unlocked.copy(open = !unlocked.open)
        val pivot = scene.find(next.pivotObjectId) ?: error("Hinge object is missing.")
        require(scene.find(next.panelObjectId) != null) { "Door/window panel is missing." }
        pivot.transform = pivot.transform.copy(rotationDegrees = pivot.transform.rotationDegrees.copy(
            y = if (next.open) next.openAngleDegrees * next.hingeSign else 0f))
        openables[openableId] = next
        return InteractionResult(true, if (next.open) "Opened." else "Closed.", next, inventory(characterId))
    }

    fun useTool(scene: GameObjectScene, characterId: String, structureId: String,
        destruction: EnvironmentDestructionSystem, work: Float = 1f, interactionRadius: Float = 3f): InteractionResult {
        require(work.isFinite() && work > 0f && work <= 120f)
        require(interactionRadius.isFinite() && interactionRadius > 0f)
        val character = scene.find(characterId) ?: error("Character does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        val structure = destruction.structure(structureId) ?: error("Target structure is not registered.")
        val root = scene.find(structure.rootObjectId) ?: error("Target structure is missing from scene.")
        require(distanceSquared(character.transform.position, root.transform.position) <= interactionRadius * interactionRadius) {
            "Character must move closer to use a tool."
        }
        val inv = inventory(characterId)
        val equipped = inv.equipped ?: error("Equip a tool before using it.")
        val stack = inv.tools.firstOrNull { it.kind == equipped } ?: error("Equipped tool is unavailable.")
        val compatible = when (equipped) {
            GatheringTool.AXE -> structure.kind in setOf(DestructibleEnvironmentKind.TREE, DestructibleEnvironmentKind.BUILDING, DestructibleEnvironmentKind.WALL, DestructibleEnvironmentKind.PROP)
            GatheringTool.PICKAXE -> structure.kind in setOf(DestructibleEnvironmentKind.ROCK, DestructibleEnvironmentKind.BRIDGE, DestructibleEnvironmentKind.WALL, DestructibleEnvironmentKind.TERRAIN)
            GatheringTool.SICKLE -> structure.kind == DestructibleEnvironmentKind.TREE
            GatheringTool.HANDS, GatheringTool.BUCKET -> false
        }
        require(compatible) { "This tool cannot work on the selected structure." }
        val damage = when (equipped) {
            GatheringTool.AXE -> 24f
            GatheringTool.PICKAXE -> 30f
            GatheringTool.SICKLE -> 8f
            else -> 0f
        } * work
        val result = destruction.applyDamage(scene, structureId, damage)
        val tools = if (result.appliedDamage <= 0f) inv.tools else {
            val remaining = stack.durabilityPerTool - work
            if (remaining > 0f) inv.tools.map { if (it.kind == equipped) it.copy(durabilityPerTool = remaining) else it }
            else if (stack.quantity > 1) inv.tools.map { if (it.kind == equipped) it.copy(quantity = it.quantity - 1) else it }
            else inv.tools.filterNot { it.kind == equipped }
        }
        val nextInv = inv.copy(tools = tools, equipped = if (tools.any { it.kind == equipped }) equipped else null)
        inventories[characterId] = nextInv
        return InteractionResult(true, "Tool used; durability consumed.", inventory = nextInv, structure = result.structure)
    }

    private fun distanceSquared(a: Float3, b: Float3): Float {
        val x = a.x - b.x; val y = a.y - b.y; val z = a.z - b.z
        return x * x + y * y + z * z
    }
}
