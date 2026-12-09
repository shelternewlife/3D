package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
data class CarryItemDefinition(
    val id: String,
    val name: String,
    val unitWeightKg: Float,
    val maxStack: Int = 99
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(unitWeightKg.isFinite() && unitWeightKg > 0f)
        require(maxStack in 1..9999)
    }
}

@Serializable
data class CarryInventory(
    val characterId: String,
    val maxWeightKg: Float = 30f,
    val maxSlots: Int = 24,
    val capacityBonusKg: Float = 0f,
    val items: Map<String, Int> = emptyMap()
) {
    init {
        require(characterId.isNotBlank())
        require(maxWeightKg.isFinite() && maxWeightKg > 0f)
        require(maxSlots in 1..500)
        require(capacityBonusKg.isFinite() && capacityBonusKg >= 0f)
        require(items.all { it.key.isNotBlank() && it.value > 0 })
    }
    val effectiveCapacityKg: Float get() = maxWeightKg + capacityBonusKg
}

@Serializable
data class WorldItemDrop(
    val id: String,
    val sceneObjectId: String,
    val itemId: String,
    val quantity: Int
) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && itemId.isNotBlank() && quantity > 0) }
}

@Serializable
data class CarryInventorySnapshot(
    val definitions: List<CarryItemDefinition> = emptyList(),
    val inventories: List<CarryInventory> = emptyList(),
    val worldDrops: List<WorldItemDrop> = emptyList(),
    val nextDropId: Long = 1L
) {
    init {
        require(definitions.map { it.id }.distinct().size == definitions.size)
        require(inventories.map { it.characterId }.distinct().size == inventories.size)
        require(worldDrops.map { it.id }.distinct().size == worldDrops.size)
        require(nextDropId > 0L)
    }
}

data class CarryLoad(
    val currentWeightKg: Float,
    val capacityKg: Float,
    val usedSlots: Int,
    val maxSlots: Int,
    val weightRatio: Float,
    val movementSpeedMultiplier: Float,
    val jumpHeightMultiplier: Float,
    val sprintAllowed: Boolean
)

data class CarryResult(
    val inventory: CarryInventory,
    val load: CarryLoad,
    val worldDrop: WorldItemDrop? = null,
    val message: String
)

/**
 * Weight- and slot-limited character inventory with physical world pickups/drops.
 * All mutations are atomic: a failed capacity check leaves inventory and scene unchanged.
 */
class InventoryCapacitySystem(initial: CarryInventorySnapshot = CarryInventorySnapshot()) {
    private val definitions = linkedMapOf<String, CarryItemDefinition>().apply {
        initial.definitions.forEach { put(it.id, it) }
    }
    private val inventories = linkedMapOf<String, CarryInventory>().apply {
        initial.inventories.forEach { put(it.characterId, it) }
    }
    private val worldDrops = linkedMapOf<String, WorldItemDrop>().apply {
        initial.worldDrops.forEach { put(it.id, it) }
    }
    private var nextDropId = initial.nextDropId

    fun defineItem(definition: CarryItemDefinition) {
        require(definition.id !in definitions) { "Item is already defined." }
        definitions[definition.id] = definition
    }

    fun definitions(): List<CarryItemDefinition> = definitions.values.toList()
    fun inventory(characterId: String): CarryInventory =
        inventories[characterId] ?: CarryInventory(characterId)
    fun worldDrops(): List<WorldItemDrop> = worldDrops.values.toList()

    fun currentWeight(characterId: String): Float {
        val inv = inventory(characterId)
        return inv.items.entries.sumOf { (id, quantity) ->
            (definitions[id] ?: error("Undefined inventory item: $id")).unitWeightKg.toDouble() * quantity
        }.toFloat()
    }

    fun usedSlots(characterId: String): Int {
        val inv = inventory(characterId)
        return inv.items.entries.sumOf { (id, quantity) ->
            val stack = definitions[id] ?: error("Undefined inventory item: $id")
            (quantity + stack.maxStack - 1) / stack.maxStack
        }
    }

    fun load(characterId: String): CarryLoad {
        val inv = inventory(characterId)
        val weight = currentWeight(characterId)
        val ratio = weight / inv.effectiveCapacityKg
        val speed = when {
            ratio <= 0.5f -> 1f
            ratio <= 0.75f -> 0.95f
            ratio <= 1f -> (1f - (ratio - 0.75f) * 0.6f).coerceIn(0.8f, 0.95f)
            else -> (1f - (ratio - 1f) * 0.5f).coerceIn(0.35f, 0.8f)
        }
        val jump = when {
            ratio <= 0.5f -> 1f
            ratio <= 1f -> (1f - (ratio - 0.5f) * 0.5f).coerceIn(0.75f, 1f)
            else -> (0.75f - (ratio - 1f) * 0.35f).coerceIn(0.4f, 0.75f)
        }
        return CarryLoad(weight, inv.effectiveCapacityKg, usedSlots(characterId), inv.maxSlots,
            ratio, speed, jump, ratio <= 1f)
    }

    fun add(characterId: String, itemId: String, quantity: Int): CarryResult {
        require(quantity > 0)
        val definition = definitions[itemId] ?: error("Item is not defined.")
        val old = inventory(characterId)
        val nextItems = old.items + (itemId to ((old.items[itemId] ?: 0) + quantity))
        val next = old.copy(items = nextItems)
        validateCapacity(next)
        inventories[characterId] = next
        return result(next, "Items added.")
    }

    fun remove(characterId: String, itemId: String, quantity: Int): CarryResult {
        require(quantity > 0 && itemId in definitions)
        val old = inventory(characterId)
        val current = old.items[itemId] ?: 0
        require(current >= quantity) { "Not enough items." }
        val remaining = current - quantity
        val next = old.copy(items = if (remaining == 0) old.items - itemId else old.items + (itemId to remaining))
        inventories[characterId] = next
        return result(next, "Items removed.")
    }

    fun setCapacityBonus(characterId: String, bonusKg: Float): CarryResult {
        require(bonusKg.isFinite() && bonusKg >= 0f)
        val next = inventory(characterId).copy(capacityBonusKg = bonusKg)
        inventories[characterId] = next
        return result(next, "Carry capacity updated.")
    }

    fun transfer(fromCharacterId: String, toCharacterId: String, itemId: String, quantity: Int): CarryResult {
        require(fromCharacterId != toCharacterId && quantity > 0 && itemId in definitions)
        val from = inventory(fromCharacterId)
        val available = from.items[itemId] ?: 0
        require(available >= quantity) { "Source character does not have enough items." }
        val to = inventory(toCharacterId)
        val destination = to.copy(items = to.items + (itemId to ((to.items[itemId] ?: 0) + quantity)))
        validateCapacity(destination)
        val left = available - quantity
        inventories[fromCharacterId] = from.copy(items =
            if (left == 0) from.items - itemId else from.items + (itemId to left))
        inventories[toCharacterId] = destination
        return result(destination, "Items transferred.")
    }

    fun drop(
        scene: GameObjectScene,
        characterId: String,
        itemId: String,
        quantity: Int,
        offset: Float3 = Float3(0f, 0.2f, 1f)
    ): CarryResult {
        require(quantity > 0 && listOf(offset.x, offset.y, offset.z).all { it.isFinite() })
        val character = scene.find(characterId) ?: error("Character does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER)
        val old = inventory(characterId)
        val available = old.items[itemId] ?: 0
        require(itemId in definitions && available >= quantity) { "Not enough items to drop." }
        val remaining = available - quantity
        val next = old.copy(items = if (remaining == 0) old.items - itemId else old.items + (itemId to remaining))
        val dropId = "carry-drop-$nextDropId"
        val obj = scene.create(GameObjectType.CUBE, "Dropped: ${definitions.getValue(itemId).name}")
        obj.transform = ObjectTransform(position = Float3(
            character.transform.position.x + offset.x,
            character.transform.position.y + offset.y,
            character.transform.position.z + offset.z
        ), scale = Float3(0.22f, 0.22f, 0.22f))
        obj.material = MaterialComponent(Float3(0.72f, 0.58f, 0.32f))
        obj.collider = ColliderComponent(shape = ColliderShape.BOX, radius = 0.2f, height = 0.22f, isTrigger = true)
        val drop = WorldItemDrop(dropId, obj.id, itemId, quantity)
        inventories[characterId] = next
        worldDrops[dropId] = drop
        nextDropId++
        return result(next, "Items dropped into the world.", drop)
    }

    fun pickup(scene: GameObjectScene, characterId: String, dropId: String, radius: Float = 2.5f): CarryResult {
        require(radius.isFinite() && radius > 0f)
        val drop = worldDrops[dropId] ?: error("World drop does not exist.")
        val character = scene.find(characterId) ?: error("Character does not exist.")
        val obj = scene.find(drop.sceneObjectId) ?: error("Dropped object is missing.")
        require(character.active && character.type == GameObjectType.CHARACTER && obj.active)
        val dx = character.transform.position.x - obj.transform.position.x
        val dy = character.transform.position.y - obj.transform.position.y
        val dz = character.transform.position.z - obj.transform.position.z
        require(dx * dx + dy * dy + dz * dz <= radius * radius) { "Move closer to the dropped item." }
        val old = inventory(characterId)
        val next = old.copy(items = old.items + (drop.itemId to ((old.items[drop.itemId] ?: 0) + drop.quantity)))
        validateCapacity(next)
        inventories[characterId] = next
        scene.remove(drop.sceneObjectId)
        worldDrops.remove(dropId)
        return result(next, "World item picked up.")
    }

    /** Applies current load penalties to the actual scene character; pass unmodified base stats. */
    fun applyToCharacter(
        scene: GameObjectScene,
        characterId: String,
        baseMoveSpeed: Float,
        baseJumpHeight: Float
    ): CarryLoad {
        require(baseMoveSpeed.isFinite() && baseMoveSpeed >= 0f)
        require(baseJumpHeight.isFinite() && baseJumpHeight >= 0f)
        val character = scene.find(characterId) ?: error("Character does not exist.")
        require(character.type == GameObjectType.CHARACTER && character.character != null)
        val effects = load(characterId)
        val stats = character.character!!
        character.character = stats.copy(
            moveSpeed = baseMoveSpeed * effects.movementSpeedMultiplier,
            jumpHeight = baseJumpHeight * effects.jumpHeightMultiplier
        )
        return effects
    }

    fun snapshot() = CarryInventorySnapshot(
        definitions.values.toList(), inventories.values.toList(), worldDrops.values.toList(), nextDropId
    )

    private fun validateCapacity(inventory: CarryInventory) {
        val weight = inventory.items.entries.sumOf { (id, quantity) ->
            val definition = definitions[id] ?: error("Item is not defined: $id")
            definition.unitWeightKg.toDouble() * quantity
        }.toFloat()
        require(weight <= inventory.effectiveCapacityKg + 0.0001f) { "Carry weight capacity exceeded." }
        val slots = inventory.items.entries.sumOf { (id, quantity) ->
            val definition = definitions[id] ?: error("Item is not defined: $id")
            (quantity + definition.maxStack - 1) / definition.maxStack
        }
        require(slots <= inventory.maxSlots) { "Inventory slot capacity exceeded." }
    }

    private fun result(inventory: CarryInventory, message: String, drop: WorldItemDrop? = null) =
        CarryResult(inventory, load(inventory.characterId), drop, message)
}
