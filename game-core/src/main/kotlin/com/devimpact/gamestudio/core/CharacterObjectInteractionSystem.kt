package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class CharacterInteractionAction {
    INSPECT, PICK_UP, DROP, TRANSFER, OPEN_CLOSE, HARVEST, USE_EQUIPPED_TOOL, TOGGLE_LIGHT
}

@Serializable
enum class InteractableKind { CHARACTER, WORLD_ITEM, RESOURCE, DOOR, WINDOW, LIGHT, OBJECT }

@Serializable
data class NearbyInteractable(
    val targetId: String,
    val sceneObjectId: String,
    val displayName: String,
    val kind: InteractableKind,
    val distance: Float,
    val availableActions: List<CharacterInteractionAction>
) {
    init {
        require(targetId.isNotBlank() && sceneObjectId.isNotBlank() && displayName.isNotBlank())
        require(distance.isFinite() && distance >= 0f)
        require(availableActions.isNotEmpty())
    }
}

@Serializable
data class CharacterObjectInteractionEvent(
    val sequence: Long,
    val characterId: String,
    val action: CharacterInteractionAction,
    val targetId: String,
    val success: Boolean,
    val message: String,
    val itemId: String? = null,
    val quantity: Int = 0
) {
    init {
        require(sequence > 0L && characterId.isNotBlank() && targetId.isNotBlank())
        require(message.isNotBlank() && quantity >= 0)
    }
}

@Serializable
data class CharacterObjectInteractionSnapshot(
    val events: List<CharacterObjectInteractionEvent> = emptyList(),
    val nextSequence: Long = 1L
) {
    init {
        require(events.size <= 500)
        require(events.map { it.sequence }.distinct().size == events.size)
        require(nextSequence > 0L && (events.maxOfOrNull { it.sequence } ?: 0L) < nextSequence)
    }
}

data class CharacterObjectInteractionResult(
    val success: Boolean,
    val action: CharacterInteractionAction,
    val targetId: String,
    val message: String,
    val nearby: List<NearbyInteractable> = emptyList(),
    val itemId: String? = null,
    val quantity: Int = 0,
    val resourceYield: Int = 0,
    val doorOpen: Boolean? = null,
    val lightEnabled: Boolean? = null
)

/**
 * Single interaction gateway for scene characters and world objects.
 *
 * It delegates mutations to the existing inventory, gathering, door/tool and
 * destruction systems rather than keeping duplicate copies of their state.
 */
class CharacterObjectInteractionSystem(
    private val inventory: InventoryCapacitySystem,
    private val doorsAndTools: DoorWindowToolSystem,
    private val resources: ResourceGatheringSystem,
    private val destruction: EnvironmentDestructionSystem,
    initial: CharacterObjectInteractionSnapshot = CharacterObjectInteractionSnapshot()
) {
    private val history = initial.events.toMutableList()
    private var nextSequence = initial.nextSequence

    fun snapshot(): CharacterObjectInteractionSnapshot =
        CharacterObjectInteractionSnapshot(history.toList(), nextSequence)

    fun recentEvents(limit: Int = 50): List<CharacterObjectInteractionEvent> {
        require(limit in 1..500)
        return history.takeLast(limit)
    }

    /** Finds usable scene objects, other characters, dropped items, resources and openables. */
    fun nearby(scene: GameObjectScene, characterId: String, radius: Float = 3.5f): List<NearbyInteractable> {
        require(radius.isFinite() && radius > 0f)
        val actor = requireCharacter(scene, characterId)
        val radiusSquared = radius * radius
        val found = linkedMapOf<String, NearbyInteractable>()

        fun add(targetId: String, objectId: String, name: String, kind: InteractableKind,
                position: Float3, actions: List<CharacterInteractionAction>) {
            val distanceSquared = distanceSquared(actor.transform.position, position)
            if (distanceSquared <= radiusSquared) {
                found[targetId] = NearbyInteractable(targetId, objectId, name, kind,
                    sqrt(distanceSquared), actions)
            }
        }

        inventory.worldDrops().forEach { drop ->
            val obj = scene.find(drop.sceneObjectId) ?: return@forEach
            if (!obj.active) return@forEach
            add(drop.id, obj.id, obj.name, InteractableKind.WORLD_ITEM, obj.transform.position,
                listOf(CharacterInteractionAction.INSPECT, CharacterInteractionAction.PICK_UP))
        }

        resources.nodes().filter { it.active && it.remainingYield > 0 }.forEach { node ->
            val obj = node.sceneObjectId.takeIf { it.isNotBlank() }?.let(scene::find)
            if (obj != null && !obj.active) return@forEach
            add(node.id, obj?.id ?: node.id, obj?.name ?: node.kind.name, InteractableKind.RESOURCE,
                obj?.transform?.position ?: node.position,
                listOf(CharacterInteractionAction.INSPECT, CharacterInteractionAction.HARVEST))
        }

        doorsAndTools.openables().forEach { openable ->
            val panel = scene.find(openable.panelObjectId) ?: return@forEach
            if (!panel.active) return@forEach
            val kind = if (openable.kind == OpenableKind.DOOR) InteractableKind.DOOR else InteractableKind.WINDOW
            add(openable.id, panel.id, panel.name, kind, openable.position,
                listOf(CharacterInteractionAction.INSPECT, CharacterInteractionAction.OPEN_CLOSE))
        }

        scene.all().forEach { obj ->
            if (!obj.active || obj.id == characterId) return@forEach
            if (obj.type == GameObjectType.CHARACTER) {
                add(obj.id, obj.id, obj.name, InteractableKind.CHARACTER, obj.transform.position,
                    listOf(CharacterInteractionAction.INSPECT, CharacterInteractionAction.TRANSFER))
                return@forEach
            }
            if (obj.collider?.enabled != true || obj.collider?.isTrigger == true) return@forEach
            if (found.values.any { it.sceneObjectId == obj.id }) return@forEach
            val actions = buildList {
                add(CharacterInteractionAction.INSPECT)
                if (obj.light?.enabled != null) add(CharacterInteractionAction.TOGGLE_LIGHT)
            }
            add(obj.id, obj.id, obj.name,
                if (obj.light != null) InteractableKind.LIGHT else InteractableKind.OBJECT,
                obj.transform.position, actions)
        }
        return found.values.sortedBy { it.distance }
    }

    /**
     * Executes one real interaction. targetId means: drop ID, recipient character ID,
     * openable ID, resource node ID, destructible structure ID, or scene object ID,
     * according to the requested action. DROP uses itemId/quantity and the actor's position.
     */
    fun interact(
        scene: GameObjectScene,
        characterId: String,
        action: CharacterInteractionAction,
        targetId: String,
        itemId: String? = null,
        quantity: Int = 1,
        tool: GatheringTool? = null,
        keyId: String? = null,
        workSeconds: Float = 1f,
        interactionRadius: Float = 3f
    ): CharacterObjectInteractionResult {
        require(targetId.isNotBlank())
        require(quantity > 0)
        require(interactionRadius.isFinite() && interactionRadius > 0f)
        val actor = requireCharacter(scene, characterId)

        return try {
            val result = when (action) {
                CharacterInteractionAction.INSPECT -> inspect(scene, characterId, targetId, interactionRadius)
                CharacterInteractionAction.PICK_UP -> {
                    val picked = inventory.pickup(scene, characterId, targetId, interactionRadius)
                    CharacterObjectInteractionResult(true, action, targetId, picked.message,
                        itemId = null, quantity = 0)
                }
                CharacterInteractionAction.DROP -> {
                    val id = itemId ?: error("An item ID is required to drop an item.")
                    val dropped = inventory.drop(scene, characterId, id, quantity)
                    CharacterObjectInteractionResult(true, action, dropped.worldDrop?.id ?: characterId,
                        dropped.message, itemId = id, quantity = quantity)
                }
                CharacterInteractionAction.TRANSFER -> {
                    val recipient = requireCharacter(scene, targetId)
                    require(distanceSquared(actor.transform.position, recipient.transform.position) <= interactionRadius * interactionRadius) {
                        "Move closer to the other character to transfer items."
                    }
                    val id = itemId ?: error("An item ID is required for a transfer.")
                    val moved = inventory.transfer(characterId, targetId, id, quantity)
                    CharacterObjectInteractionResult(true, action, targetId, moved.message, itemId = id, quantity = quantity)
                }
                CharacterInteractionAction.OPEN_CLOSE -> {
                    val changed = doorsAndTools.interact(scene, characterId, targetId, keyId, interactionRadius)
                    CharacterObjectInteractionResult(changed.success, action, targetId, changed.message,
                        doorOpen = changed.openable?.open)
                }
                CharacterInteractionAction.HARVEST -> {
                    val selectedTool = tool ?: error("Select the tool required for this resource.")
                    val harvested = resources.harvest(scene, characterId, targetId, selectedTool,
                        workSeconds, interactionRadius)
                    CharacterObjectInteractionResult(true, action, targetId,
                        "Collected ${harvested.itemsCollected} item(s).",
                        itemId = resources.definition(harvested.node.kind)?.itemId,
                        quantity = harvested.itemsCollected, resourceYield = harvested.itemsCollected)
                }
                CharacterInteractionAction.USE_EQUIPPED_TOOL -> {
                    val used = doorsAndTools.useTool(scene, characterId, targetId, destruction,
                        workSeconds, interactionRadius)
                    CharacterObjectInteractionResult(used.success, action, targetId, used.message)
                }
                CharacterInteractionAction.TOGGLE_LIGHT -> {
                    val lightObject = scene.find(targetId) ?: error("Light object does not exist.")
                    require(lightObject.active && lightObject.light != null) { "Target is not an active light." }
                    require(distanceSquared(actor.transform.position, lightObject.transform.position) <= interactionRadius * interactionRadius) {
                        "Move closer to the light to operate it."
                    }
                    val enabled = !(lightObject.light!!.enabled)
                    lightObject.light = lightObject.light!!.copy(enabled = enabled)
                    CharacterObjectInteractionResult(true, action, targetId,
                        if (enabled) "Light switched on." else "Light switched off.", lightEnabled = enabled)
                }
            }
            record(characterId, action, result.targetId, result.success, result.message, result.itemId, result.quantity)
            result
        } catch (failure: IllegalArgumentException) {
            failed(characterId, action, targetId, failure.message ?: "Interaction is not valid.")
        } catch (failure: IllegalStateException) {
            failed(characterId, action, targetId, failure.message ?: "Interaction could not be completed.")
        }
    }

    private fun inspect(
        scene: GameObjectScene, characterId: String, targetId: String, radius: Float
    ): CharacterObjectInteractionResult {
        val actor = requireCharacter(scene, characterId)
        val drop = inventory.worldDrops().firstOrNull { it.id == targetId }
        val resource = resources.node(targetId)
        val openable = doorsAndTools.openable(targetId)
        val targetPosition: Float3
        val description: String
        when {
            drop != null -> {
                val obj = scene.find(drop.sceneObjectId) ?: error("World item object is missing.")
                require(obj.active)
                targetPosition = obj.transform.position
                description = "Dropped item: ${drop.itemId} × ${drop.quantity}."
            }
            resource != null -> {
                require(resource.active)
                targetPosition = resource.position
                description = "Resource: ${resource.kind}; remaining yield: ${resource.remainingYield}."
            }
            openable != null -> {
                targetPosition = openable.position
                description = "${openable.kind}; ${if (openable.open) "open" else "closed"}; ${if (openable.locked) "locked" else "unlocked"}."
            }
            else -> {
                val obj = scene.find(targetId) ?: error("Target object does not exist.")
                require(obj.active)
                targetPosition = obj.transform.position
                description = when {
                    obj.type == GameObjectType.CHARACTER -> "Character: ${obj.name}."
                    obj.light != null -> "Light: ${obj.name}; ${if (obj.light!!.enabled) "on" else "off"}."
                    obj.collider != null -> "World object: ${obj.name}; collider enabled: ${obj.collider!!.enabled}."
                    else -> "Object: ${obj.name}."
                }
            }
        }
        require(distanceSquared(actor.transform.position, targetPosition) <= radius * radius) {
            "Move closer to inspect this target."
        }
        return CharacterObjectInteractionResult(true, CharacterInteractionAction.INSPECT, targetId, description)
    }

    private fun requireCharacter(scene: GameObjectScene, id: String): GameObject {
        val character = scene.find(id) ?: error("Character does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null) {
            "The actor must be an active character."
        }
        return character
    }

    private fun failed(
        characterId: String, action: CharacterInteractionAction, targetId: String, message: String
    ): CharacterObjectInteractionResult {
        record(characterId, action, targetId, false, message)
        return CharacterObjectInteractionResult(false, action, targetId, message)
    }

    private fun record(
        characterId: String, action: CharacterInteractionAction, targetId: String,
        success: Boolean, message: String, itemId: String? = null, quantity: Int = 0
    ) {
        history += CharacterObjectInteractionEvent(nextSequence++, characterId, action,
            targetId, success, message, itemId, quantity)
        if (history.size > 500) history.removeAt(0)
    }

    private fun distanceSquared(a: Float3, b: Float3): Float {
        val x = a.x - b.x
        val y = a.y - b.y
        val z = a.z - b.z
        return x * x + y * y + z * z
    }
}
