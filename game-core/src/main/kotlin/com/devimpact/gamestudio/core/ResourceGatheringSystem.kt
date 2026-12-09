package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class NaturalResourceKind { TREE, ROCK, IRON_ORE, COPPER_ORE, COAL, FIBER_PLANT, HERB, WATER_SOURCE }
@Serializable
enum class GatheringTool { HANDS, AXE, PICKAXE, SICKLE, BUCKET }
@Serializable
data class ResourceDefinition(
    val kind: NaturalResourceKind,
    val itemId: String,
    val maximumYield: Int,
    val durability: Float,
    val requiredTool: GatheringTool,
    val harvestRatePerSecond: Float,
    val respawnSeconds: Float = 0f
) {
    init {
        require(itemId.isNotBlank() && maximumYield > 0 && durability.isFinite() && durability > 0f)
        require(harvestRatePerSecond.isFinite() && harvestRatePerSecond > 0f)
        require(respawnSeconds.isFinite() && respawnSeconds >= 0f)
    }
}
@Serializable
data class ResourceNode(
    val id: String,
    val kind: NaturalResourceKind,
    val position: Float3,
    val remainingYield: Int,
    val remainingDurability: Float,
    val depletedSeconds: Float = 0f,
    val active: Boolean = true,
    val sceneObjectId: String = ""
) {
    init {
        require(id.isNotBlank() && remainingYield >= 0 && remainingDurability.isFinite() && remainingDurability >= 0f)
        require(depletedSeconds.isFinite() && depletedSeconds >= 0f)
    }
}
@Serializable
data class GatheringInventory(val characterId: String, val items: Map<String, Int> = emptyMap()) {
    init { require(characterId.isNotBlank() && items.all { it.key.isNotBlank() && it.value > 0 }) }
}
@Serializable
data class GatheringSnapshot(
    val definitions: List<ResourceDefinition> = emptyList(),
    val nodes: List<ResourceNode> = emptyList(),
    val inventories: List<GatheringInventory> = emptyList()
) {
    init {
        require(definitions.map { it.kind }.distinct().size == definitions.size)
        require(nodes.map { it.id }.distinct().size == nodes.size)
        require(inventories.map { it.characterId }.distinct().size == inventories.size)
        require(nodes.all { n -> definitions.any { it.kind == n.kind } })
    }
}
data class GatheringResult(
    val node: ResourceNode,
    val inventory: GatheringInventory,
    val itemsCollected: Int,
    val durabilityDamage: Float,
    val depleted: Boolean
)

/** Harvesting/mining runtime: scene-backed nodes, tool gates, finite yields, inventory and respawn. */
class ResourceGatheringSystem(initial: GatheringSnapshot = GatheringSnapshot()) {
    private val definitions = linkedMapOf<NaturalResourceKind, ResourceDefinition>().apply {
        initial.definitions.forEach { put(it.kind, it) }
    }
    private val nodes = linkedMapOf<String, ResourceNode>().apply { initial.nodes.forEach { put(it.id, it) } }
    private val inventories = linkedMapOf<String, GatheringInventory>().apply { initial.inventories.forEach { put(it.characterId, it) } }

    fun define(definition: ResourceDefinition) {
        require(definition.kind !in definitions) { "Resource definition already exists." }
        definitions[definition.kind] = definition
    }
    fun definition(kind: NaturalResourceKind): ResourceDefinition? = definitions[kind]
    fun node(id: String): ResourceNode? = nodes[id]
    fun nodes(): List<ResourceNode> = nodes.values.toList()
    fun inventory(characterId: String): GatheringInventory = inventories[characterId] ?: GatheringInventory(characterId)

    /** Add externally purchased items to the same inventory used by harvesting. */
    fun addItems(characterId: String, items: Map<String, Int>): GatheringInventory {
        require(characterId.isNotBlank() && items.isNotEmpty())
        require(items.all { it.key.isNotBlank() && it.value > 0 })
        val old = inventory(characterId)
        val nextItems = old.items.toMutableMap()
        items.forEach { (id, amount) -> nextItems[id] = Math.addExact(nextItems[id] ?: 0, amount) }
        return old.copy(items = nextItems).also { inventories[characterId] = it }
    }

    /** Remove items only after validating the complete request; failed sales leave inventory unchanged. */
    fun removeItems(characterId: String, items: Map<String, Int>): GatheringInventory {
        require(characterId.isNotBlank() && items.isNotEmpty())
        require(items.all { it.key.isNotBlank() && it.value > 0 })
        val old = inventory(characterId)
        items.forEach { (id, amount) ->
            require((old.items[id] ?: 0) >= amount) { "Insufficient gathered item: $id." }
        }
        val nextItems = old.items.toMutableMap()
        items.forEach { (id, amount) ->
            val remaining = nextItems.getValue(id) - amount
            if (remaining == 0) nextItems.remove(id) else nextItems[id] = remaining
        }
        return old.copy(items = nextItems).also { inventories[characterId] = it }
    }

    fun spawn(scene: GameObjectScene, id: String, kind: NaturalResourceKind, position: Float3,
        scale: Float = 1f): ResourceNode {
        require(id.isNotBlank() && id !in nodes && scale.isFinite() && scale in 0.25f..10f)
        require(listOf(position.x, position.y, position.z).all { it.isFinite() })
        val definition = definitions[kind] ?: error("Resource kind has no definition.")
        val obj = scene.create(GameObjectType.SPHERE, "Resource: ${kind.name}")
        obj.transform = ObjectTransform(position = position, scale = Float3(scale, scale, scale))
        obj.material = MaterialComponent(colorFor(kind), metallic = if (kind in setOf(NaturalResourceKind.IRON_ORE, NaturalResourceKind.COPPER_ORE)) 0.65f else 0.05f)
        obj.collider = ColliderComponent(shape = ColliderShape.SPHERE, radius = 0.5f * scale, height = scale)
        val node = ResourceNode(id, kind, position, definition.maximumYield, definition.durability * scale, sceneObjectId = obj.id)
        nodes[id] = node
        return node
    }


    fun harvest(scene: GameObjectScene, characterId: String, nodeId: String, tool: GatheringTool,
        workSeconds: Float, interactionRadius: Float = 3f): GatheringResult {
        val character = scene.find(characterId) ?: error("Character does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        require(workSeconds.isFinite() && workSeconds in 0.1f..120f)
        require(interactionRadius.isFinite() && interactionRadius > 0f)
        val node = nodes[nodeId] ?: error("Resource node does not exist.")
        require(node.active && node.remainingYield > 0 && node.remainingDurability > 0f) { "Resource node is depleted." }
        val resourceObject = node.sceneObjectId.takeIf { it.isNotBlank() }?.let(scene::find)
        require(resourceObject == null || resourceObject.active) { "Resource object is inactive." }
        val targetPosition = resourceObject?.transform?.position ?: node.position
        require(distanceSquared(character.transform.position, targetPosition) <= interactionRadius * interactionRadius) {
            "Character must be near the resource."
        }
        val definition = definitions.getValue(node.kind)
        require(tool == definition.requiredTool) { "This resource requires ${definition.requiredTool}." }
        val damage = (definition.harvestRatePerSecond * workSeconds).coerceAtMost(node.remainingDurability)
        val collected = if (damage >= node.remainingDurability - 0.0001f)
            node.remainingYield else (node.remainingYield * damage / node.remainingDurability).toInt().coerceAtMost(node.remainingYield)
        require(collected > 0 || damage > 0f)
        val remainingYield = node.remainingYield - collected
        val remainingDurability = (node.remainingDurability - damage).coerceAtLeast(0f)
        val depleted = remainingYield == 0 || remainingDurability <= 0.0001f
        val nextNode = node.copy(remainingYield = if (depleted) 0 else remainingYield,
            remainingDurability = if (depleted) 0f else remainingDurability, active = !depleted)
        nodes[nodeId] = nextNode
        if (depleted) resourceObject?.let { it.active = false; it.collider = it.collider?.copy(enabled = false) }
        val oldInventory = inventory(characterId)
        val nextInventory = oldInventory.copy(items = oldInventory.items +
            (definition.itemId to ((oldInventory.items[definition.itemId] ?: 0) + collected)))
        inventories[characterId] = nextInventory
        return GatheringResult(nextNode, nextInventory, collected, damage, depleted)
    }

    fun advance(scene: GameObjectScene, deltaSeconds: Float): List<ResourceNode> {
        val changed = advance(deltaSeconds)
        syncScene(scene)
        return changed
    }

    fun advance(deltaSeconds: Float): List<ResourceNode> {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        val changed = mutableListOf<ResourceNode>()
        nodes.values.toList().forEach { node ->
            if (node.active) return@forEach
            val definition = definitions.getValue(node.kind)
            if (definition.respawnSeconds <= 0f) return@forEach
            val elapsed = node.depletedSeconds + deltaSeconds
            if (elapsed >= definition.respawnSeconds) {
                val restored = node.copy(remainingYield = definition.maximumYield,
                    remainingDurability = definition.durability, depletedSeconds = 0f, active = true)
                nodes[node.id] = restored
                changed += restored
            } else nodes[node.id] = node.copy(depletedSeconds = elapsed)
        }
        return changed
    }

    fun syncScene(scene: GameObjectScene) {
        nodes.values.forEach { node ->
            val id = node.sceneObjectId.takeIf { it.isNotBlank() } ?: return@forEach
            scene.find(id)?.let { obj ->
                obj.active = node.active
                obj.collider = obj.collider?.copy(enabled = node.active)
            }
        }
    }

    fun snapshot(): GatheringSnapshot = GatheringSnapshot(definitions.values.toList(), nodes.values.toList(), inventories.values.toList())

    private fun distanceSquared(a: Float3, b: Float3): Float {
        val x=a.x-b.x; val y=a.y-b.y; val z=a.z-b.z
        return x*x+y*y+z*z
    }
    private fun colorFor(kind: NaturalResourceKind): Float3 = when (kind) {
        NaturalResourceKind.TREE -> Float3(0.18f, 0.48f, 0.16f)
        NaturalResourceKind.ROCK -> Float3(0.48f, 0.49f, 0.51f)
        NaturalResourceKind.IRON_ORE -> Float3(0.38f, 0.24f, 0.18f)
        NaturalResourceKind.COPPER_ORE -> Float3(0.68f, 0.34f, 0.16f)
        NaturalResourceKind.COAL -> Float3(0.12f, 0.13f, 0.15f)
        NaturalResourceKind.FIBER_PLANT -> Float3(0.36f, 0.62f, 0.22f)
        NaturalResourceKind.HERB -> Float3(0.22f, 0.58f, 0.28f)
        NaturalResourceKind.WATER_SOURCE -> Float3(0.12f, 0.42f, 0.78f)
    }
}
