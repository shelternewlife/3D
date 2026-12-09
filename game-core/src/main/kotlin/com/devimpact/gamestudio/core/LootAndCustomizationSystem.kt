package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable enum class LootQuality { COMMON, UNCOMMON, RARE, EPIC, LEGENDARY, MYTHIC }
@Serializable enum class LootCategory { CONSUMABLE, MATERIAL, CLOTHING, WEAPON, VEHICLE_PART, ACCESSORY, CURRENCY, TOOL }

@Serializable
data class LootItemDefinition(
    val id: String, val name: String, val category: LootCategory, val quality: LootQuality,
    val weightKg: Float, val maxStack: Int = 1, val value: Int = 1,
    val attributes: Map<String, Float> = emptyMap(),
    val color: Float3 = Float3(0.5f, 0.5f, 0.5f), val hidden: Boolean = false
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(weightKg.isFinite() && weightKg > 0f && maxStack in 1..9999 && value >= 0)
        require(attributes.size <= 64 && attributes.all { it.key.isNotBlank() && it.value.isFinite() })
        require(listOf(color.x, color.y, color.z).all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class LootEntry(val itemId: String, val quantityMin: Int = 1, val quantityMax: Int = 1, val weight: Float = 1f) {
    init { require(itemId.isNotBlank() && quantityMin > 0 && quantityMax >= quantityMin && weight.isFinite() && weight > 0f) }
}

@Serializable
data class LootTableDefinition(
    val id: String, val entries: List<LootEntry>, val rollsMin: Int = 1, val rollsMax: Int = 3,
    val guaranteedItemIds: List<String> = emptyList()
) {
    init {
        require(id.isNotBlank() && entries.isNotEmpty() && entries.size <= 512)
        require(rollsMin >= 0 && rollsMax >= rollsMin && rollsMax <= 64)
        require(guaranteedItemIds.distinct().size == guaranteedItemIds.size)
    }
}

@Serializable
data class LootContainerState(
    val id: String, val sceneObjectId: String, val tableId: String,
    val opened: Boolean = false, val hidden: Boolean = false, val seed: Int = 0
) { init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && tableId.isNotBlank()) } }

@Serializable
data class LootWorldPickup(val id: String, val sceneObjectId: String, val itemId: String, val quantity: Int, val hidden: Boolean = false) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && itemId.isNotBlank() && quantity > 0) }
}

@Serializable
data class LootCustomizationSnapshot(
    val items: List<LootItemDefinition> = emptyList(), val tables: List<LootTableDefinition> = emptyList(),
    val containers: List<LootContainerState> = emptyList(), val pickups: List<LootWorldPickup> = emptyList(),
    val openedContainerIds: List<String> = emptyList(), val customizedCharacterIds: List<String> = emptyList(),
    val nextId: Long = 1L
) {
    init {
        require(items.map { it.id }.distinct().size == items.size && tables.map { it.id }.distinct().size == tables.size)
        require(containers.map { it.id }.distinct().size == containers.size && pickups.map { it.id }.distinct().size == pickups.size)
        require(openedContainerIds.distinct().size == openedContainerIds.size && nextId > 0L)
    }
}

data class LootAward(val itemId: String, val quantity: Int, val quality: LootQuality)
data class LootOpenResult(val containerId: String, val awards: List<LootAward>, val inventory: CarryInventory, val opened: Boolean)
data class LootSpawnReport(val containerIds: List<String>, val pickupIds: List<String>)

/** Real seeded loot, physical pickups and material/mesh customization backed by the scene and inventory. */
class LootAndCustomizationSystem(
    private val inventory: InventoryCapacitySystem,
    initial: LootCustomizationSnapshot = LootCustomizationSnapshot()
) {
    private val items = linkedMapOf<String, LootItemDefinition>().apply { initial.items.forEach { put(it.id, it) } }
    private val tables = linkedMapOf<String, LootTableDefinition>().apply { initial.tables.forEach { put(it.id, it) } }
    private val containers = linkedMapOf<String, LootContainerState>().apply { initial.containers.forEach { put(it.id, it) } }
    private val pickups = linkedMapOf<String, LootWorldPickup>().apply { initial.pickups.forEach { put(it.id, it) } }
    private val opened = initial.openedContainerIds.toMutableSet()
    private val customized = initial.customizedCharacterIds.toMutableSet()
    private var nextId = initial.nextId

    init {
        items.values.forEach { definition ->
            if (inventory.definitions().none { it.id == definition.id }) {
                inventory.defineItem(CarryItemDefinition(definition.id, definition.name, definition.weightKg, definition.maxStack))
            }
        }
        require(tables.values.all { table ->
            (table.entries.map { it.itemId } + table.guaranteedItemIds).all { it in items }
        }) { "Restored loot tables reference undefined items." }
    }

    fun defineItem(definition: LootItemDefinition) {
        require(definition.id !in items) { "Loot item already exists." }
        if (inventory.definitions().none { it.id == definition.id }) {
            inventory.defineItem(CarryItemDefinition(definition.id, definition.name, definition.weightKg, definition.maxStack))
        }
        items[definition.id] = definition
    }

    fun defineTable(table: LootTableDefinition) {
        require(table.id !in tables) { "Loot table already exists." }
        require((table.entries.map { it.itemId } + table.guaranteedItemIds).all { it in items }) {
            "Every loot-table entry must reference a registered item."
        }
        tables[table.id] = table
    }

    fun item(id: String): LootItemDefinition? = items[id]
    fun itemDefinitions(): List<LootItemDefinition> = items.values.toList()
    fun lootTables(): List<LootTableDefinition> = tables.values.toList()
    fun containers(): List<LootContainerState> = containers.values.toList()
    fun pickups(): List<LootWorldPickup> = pickups.values.toList()

    /** Creates a real renderable and collidable container in the world. */
    fun spawnContainer(scene: GameObjectScene, tableId: String, position: Float3,
                       hidden: Boolean = false, seed: Int = nextId.toInt()): LootContainerState {
        require(tableId in tables)
        requireVector(position)
        val id = "loot-container-$nextId"
        val obj = scene.create(GameObjectType.CUBE, if (hidden) "Hidden cache" else "Loot crate")
        obj.transform = ObjectTransform(position, scale = Float3(0.8f, 0.65f, 0.65f))
        obj.material = MaterialComponent(if (hidden) Float3(0.24f, 0.32f, 0.22f) else Float3(0.48f, 0.31f, 0.16f), 0.35f, 0.72f)
        obj.collider = ColliderComponent(ColliderShape.BOX, isTrigger = true, radius = 0.5f, height = 0.65f)
        obj.active = !hidden
        val state = LootContainerState(id, obj.id, tableId, hidden = hidden, seed = seed)
        containers[id] = state
        nextId++
        return state
    }

    /** Deterministic area distribution; hidden caches are independently seeded. */
    fun distribute(scene: GameObjectScene, tableId: String, center: Float3, count: Int,
                   radius: Float, seed: Int, hiddenChance: Float = 0.12f): LootSpawnReport {
        require(count in 0..500 && radius.isFinite() && radius >= 0f)
        require(hiddenChance.isFinite() && hiddenChance in 0f..1f && tableId in tables)
        requireVector(center)
        val random = Random(seed)
        val crates = (0 until count).map { index ->
            val angle = random.nextFloat() * (2f * Math.PI.toFloat())
            val distance = kotlin.math.sqrt(random.nextFloat()) * radius
            val point = Float3(center.x + kotlin.math.cos(angle) * distance, center.y,
                center.z + kotlin.math.sin(angle) * distance)
            spawnContainer(scene, tableId, point, random.nextFloat() < hiddenChance, seed xor (index * 7919))
        }
        return LootSpawnReport(crates.map { it.id }, emptyList())
    }

    /** Reveals hidden caches only when a character approaches their actual world position. */
    fun discoverHiddenCaches(scene: GameObjectScene, characterId: String, radius: Float = 2.5f): List<String> {
        require(radius.isFinite() && radius > 0f)
        val actor = requireCharacter(scene, characterId)
        val revealed = mutableListOf<String>()
        containers.values.filter { it.hidden && !it.opened }.forEach { state ->
            val obj = scene.find(state.sceneObjectId) ?: return@forEach
            if (distanceSquared(actor.transform.position, obj.transform.position) <= radius * radius) {
                obj.active = true
                revealed += state.id
            }
        }
        pickups.values.filter { it.hidden }.forEach { pickup ->
            val obj = scene.find(pickup.sceneObjectId) ?: return@forEach
            if (distanceSquared(actor.transform.position, obj.transform.position) <= radius * radius) {
                obj.active = true
                revealed += pickup.id
            }
        }
        return revealed
    }

    /** One-shot seeded reward. Capacity is preflighted before the crate or inventory is mutated. */
    fun openContainer(scene: GameObjectScene, characterId: String, containerId: String,
                      interactionRadius: Float = 3f): LootOpenResult {
        require(interactionRadius.isFinite() && interactionRadius > 0f)
        val state = containers[containerId] ?: error("Loot container does not exist.")
        require(!state.opened && containerId !in opened) { "This container has already been opened." }
        val actor = requireCharacter(scene, characterId)
        val crate = scene.find(state.sceneObjectId) ?: error("Loot container object is missing.")
        require(crate.active && distanceSquared(actor.transform.position, crate.transform.position) <= interactionRadius * interactionRadius) {
            "Move closer to the loot container."
        }
        val table = tables[state.tableId] ?: error("Loot table is missing.")
        val random = Random(state.seed)
        val rolled = mutableListOf<LootAward>()
        table.guaranteedItemIds.forEach { id -> rolled += LootAward(id, 1, items.getValue(id).quality) }
        val rollCount = if (table.rollsMin == table.rollsMax) table.rollsMin else random.nextInt(table.rollsMin, table.rollsMax + 1)
        repeat(rollCount) {
            val entry = weightedEntry(table.entries, random.nextFloat())
            val quantity = if (entry.quantityMin == entry.quantityMax) entry.quantityMin
                else random.nextInt(entry.quantityMin, entry.quantityMax + 1)
            rolled += LootAward(entry.itemId, quantity, items.getValue(entry.itemId).quality)
        }
        val awards = rolled.groupBy { it.itemId }.map { (id, rows) ->
            LootAward(id, rows.sumOf { it.quantity }, items.getValue(id).quality)
        }
        var candidate = inventory.inventory(characterId)
        val defs = inventory.definitions().associateBy { it.id }
        awards.forEach { award ->
            require(defs.containsKey(award.itemId)) { "Loot item is not registered in inventory." }
            candidate = candidate.copy(items = candidate.items + (award.itemId to ((candidate.items[award.itemId] ?: 0) + award.quantity)))
        }
        val totalWeight = candidate.items.entries.sumOf { (id, qty) -> defs.getValue(id).unitWeightKg.toDouble() * qty }.toFloat()
        val totalSlots = candidate.items.entries.sumOf { (id, qty) ->
            val maxStack = defs.getValue(id).maxStack
            (qty + maxStack - 1) / maxStack
        }
        require(totalWeight <= candidate.effectiveCapacityKg + 0.0001f && totalSlots <= candidate.maxSlots) {
            "Inventory capacity is insufficient; the crate remains unopened."
        }
        awards.forEach { inventory.add(characterId, it.itemId, it.quantity) }
        containers[containerId] = state.copy(opened = true)
        opened += containerId
        crate.active = false
        crate.collider = crate.collider?.copy(enabled = false)
        crate.material = crate.material?.copy(color = Float3(0.25f, 0.25f, 0.25f))
        return LootOpenResult(containerId, awards, inventory.inventory(characterId), true)
    }

    /** Physical, trigger-based world item. */
    fun spawnPickup(scene: GameObjectScene, itemId: String, quantity: Int, position: Float3, hidden: Boolean = false): LootWorldPickup {
        require(itemId in items && quantity > 0)
        requireVector(position)
        val definition = items.getValue(itemId)
        val concealed = hidden || definition.hidden
        val obj = scene.create(GameObjectType.SPHERE, definition.name)
        obj.transform = ObjectTransform(position, scale = Float3(0.24f, 0.24f, 0.24f))
        obj.material = MaterialComponent(definition.color, metallic = 0.15f, roughness = 0.48f)
        obj.collider = ColliderComponent(ColliderShape.SPHERE, isTrigger = true, radius = 0.35f, height = 0.35f)
        obj.active = !concealed
        val id = "loot-pickup-$nextId"
        val pickup = LootWorldPickup(id, obj.id, itemId, quantity, concealed)
        pickups[id] = pickup
        nextId++
        return pickup
    }

    fun collectPickup(scene: GameObjectScene, characterId: String, pickupId: String, radius: Float = 2.5f): CarryInventory {
        require(radius.isFinite() && radius > 0f)
        val pickup = pickups[pickupId] ?: error("World pickup does not exist.")
        val actor = requireCharacter(scene, characterId)
        val obj = scene.find(pickup.sceneObjectId) ?: error("Pickup object is missing.")
        require(obj.active && distanceSquared(actor.transform.position, obj.transform.position) <= radius * radius) {
            "Move closer to the item."
        }
        inventory.add(characterId, pickup.itemId, pickup.quantity)
        scene.remove(obj.id)
        pickups.remove(pickupId)
        return inventory.inventory(characterId)
    }

    /** Removes carried units and materializes them as a reachable world pickup. */
    fun dropInventoryItem(scene: GameObjectScene, characterId: String, itemId: String,
                          quantity: Int, position: Float3): LootWorldPickup {
        require(itemId in items && quantity > 0)
        requireVector(position)
        inventory.remove(characterId, itemId, quantity)
        return spawnPickup(scene, itemId, quantity, position)
    }

    /** Applies registered item attributes to the actual character controller component. */
    fun applyItemAttributes(scene: GameObjectScene, characterId: String, itemId: String): CharacterComponent {
        val definition = items[itemId] ?: error("Item definition does not exist.")
        val character = requireCharacter(scene, characterId)
        val base = character.character ?: error("Character controller is missing.")
        val speed = definition.attributes["move_speed_multiplier"] ?: 1f
        val jump = definition.attributes["jump_height_multiplier"] ?: 1f
        require(speed in 0.1f..3f && jump in 0.1f..3f) { "Item movement attributes must be between 0.1 and 3.0." }
        val updated = base.copy(moveSpeed = base.moveSpeed * speed, jumpHeight = base.jumpHeight * jump)
        character.character = updated
        return updated
    }

    /** Adds a real mesh decoration under the character, replacing the same slot. */
    fun addDecoration(scene: GameObjectScene, characterId: String, slot: String, design: String,
                      color: Float3, primitive: GameObjectType = GameObjectType.CUBE,
                      offset: Float3 = Float3(0f, 0.7f, 0f),
                      scale: Float3 = Float3(0.12f, 0.12f, 0.12f)): GameObject {
        require(slot.isNotBlank() && design.isNotBlank())
        require(primitive in setOf(GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.CYLINDER))
        requireColor(color); requireVector(offset); requireScale(scale)
        requireCharacter(scene, characterId)
        val prefix = "custom-decoration-$slot"
        scene.children(characterId).filter { it.name.startsWith(prefix) }.forEach { scene.remove(it.id) }
        val decoration = scene.create(primitive, "$prefix-$design", characterId)
        decoration.transform = ObjectTransform(offset, scale = scale)
        decoration.material = MaterialComponent(color, metallic = 0.25f, roughness = 0.5f)
        decoration.collider = null
        return decoration
    }

    /** Per-roll probability from normalized weighted entries. */
    fun probability(tableId: String, itemId: String): Float {
        val table = tables[tableId] ?: error("Loot table does not exist.")
        require(itemId in items)
        fun factor(id: String): Double = when (items.getValue(id).quality) {
            LootQuality.COMMON -> 1.0
            LootQuality.UNCOMMON -> 0.48
            LootQuality.RARE -> 0.20
            LootQuality.EPIC -> 0.075
            LootQuality.LEGENDARY -> 0.022
            LootQuality.MYTHIC -> 0.006
        }
        val matching = table.entries.filter { it.itemId == itemId }.sumOf { it.weight.toDouble() * factor(it.itemId) }
        val total = table.entries.sumOf { it.weight.toDouble() * factor(it.itemId) }
        return if (total <= 0.0) 0f else (matching / total).toFloat()
    }

    /** Applies color and roughness to the character's real body material. */
    fun setCharacterColor(scene: GameObjectScene, characterId: String, color: Float3, roughness: Float? = null) {
        requireColor(color)
        require(roughness == null || roughness.isFinite() && roughness in 0f..1f)
        val character = requireCharacter(scene, characterId)
        val old = character.material ?: MaterialComponent()
        character.material = old.copy(color = color, roughness = roughness ?: old.roughness)
        customized += characterId
    }

    /** Replaces a clothing slot with an actual child mesh in the character hierarchy. */
    fun equipClothing(scene: GameObjectScene, characterId: String, slot: String, style: String, color: Float3,
                      scale: Float3 = Float3(0.72f, 0.55f, 0.38f),
                      offset: Float3 = Float3(0f, 0.25f, 0f)): GameObject {
        require(slot.isNotBlank() && style.isNotBlank())
        requireColor(color); requireScale(scale); requireVector(offset)
        requireCharacter(scene, characterId)
        val name = "custom-clothing-$slot"
        scene.children(characterId).filter { it.name.startsWith(name) }.forEach { scene.remove(it.id) }
        val garment = scene.create(GameObjectType.CUBE, "$name-$style", characterId)
        garment.transform = ObjectTransform(offset, scale = scale)
        garment.material = MaterialComponent(color, metallic = 0f, roughness = 0.82f)
        garment.collider = null
        garment.rigidBody = null
        customized += characterId
        return garment
    }

    /** Recolors an attached weapon and optionally adds a renderable attachment mesh. */
    fun customizeWeapon(scene: GameObjectScene, characterId: String, weaponObjectId: String,
                        color: Float3, attachmentName: String? = null,
                        attachmentScale: Float3 = Float3(0.08f, 0.08f, 0.18f)): GameObject {
        requireColor(color); requireScale(attachmentScale)
        requireCharacter(scene, characterId)
        val weapon = scene.find(weaponObjectId) ?: error("Weapon object does not exist.")
        require(weapon.active && (weapon.weaponAttachment?.characterId == characterId || weapon.parentId == characterId)) {
            "Weapon must be attached to the selected character."
        }
        weapon.material = (weapon.material ?: MaterialComponent()).copy(color = color)
        if (!attachmentName.isNullOrBlank()) {
            val prefix = "custom-weapon-attachment-$weaponObjectId"
            scene.children(weapon.id).filter { it.name.startsWith(prefix) }.forEach { scene.remove(it.id) }
            val attachment = scene.create(GameObjectType.CUBE, "$prefix-$attachmentName", weapon.id)
            attachment.transform = ObjectTransform(Float3(0f, 0.09f, 0f), scale = attachmentScale)
            attachment.material = MaterialComponent(color, metallic = 0.65f, roughness = 0.28f)
            attachment.collider = null
        }
        customized += characterId
        return weapon
    }

    /** Repaints the root and all renderable descendants without replacing vehicle geometry. */
    fun customizeVehicle(scene: GameObjectScene, vehicleRootId: String, bodyColor: Float3,
                         accentColor: Float3? = null): Int {
        requireColor(bodyColor)
        if (accentColor != null) requireColor(accentColor)
        val root = scene.find(vehicleRootId) ?: error("Vehicle does not exist.")
        require(root.vehicle != null) { "Selected object is not a vehicle root." }
        val parts = scene.subtree(vehicleRootId)
        parts.forEachIndexed { index, copy ->
            val part = scene.find(copy.id) ?: return@forEachIndexed
            if (part.mesh == null && part.material == null) return@forEachIndexed
            val color = if (accentColor != null && index > 0 && index % 3 == 0) accentColor else bodyColor
            part.material = (part.material ?: MaterialComponent()).copy(color = color)
            part.mesh = part.mesh?.copy(color = color)
        }
        return parts.size
    }

    /** Creates a child accessory mesh or a functional point light. */
    fun attachAccessory(scene: GameObjectScene, characterId: String, name: String, color: Float3,
                        offset: Float3 = Float3(0.35f, 0.4f, 0f),
                        scale: Float3 = Float3(0.16f, 0.16f, 0.16f), emitsLight: Boolean = false): GameObject {
        require(name.isNotBlank()); requireColor(color); requireVector(offset); requireScale(scale)
        requireCharacter(scene, characterId)
        val child = scene.create(if (emitsLight) GameObjectType.LIGHT else GameObjectType.CUBE,
            "custom-accessory-$name", characterId)
        child.transform = ObjectTransform(offset, scale = scale)
        child.material = MaterialComponent(color, metallic = 0.2f, roughness = 0.45f,
            emissive = if (emitsLight) color else Float3())
        if (emitsLight) child.light = LightComponent(kind = "POINT", color = color, intensity = 1.5f, range = 5f)
        child.collider = null
        return child
    }

    fun snapshot() = LootCustomizationSnapshot(items.values.toList(), tables.values.toList(),
        containers.values.toList(), pickups.values.toList(), opened.toList(), customized.toList(), nextId)

    private fun weightedEntry(entries: List<LootEntry>, roll: Float): LootEntry {
        fun factor(id: String): Float = when (items.getValue(id).quality) {
            LootQuality.COMMON -> 1f
            LootQuality.UNCOMMON -> 0.48f
            LootQuality.RARE -> 0.20f
            LootQuality.EPIC -> 0.075f
            LootQuality.LEGENDARY -> 0.022f
            LootQuality.MYTHIC -> 0.006f
        }
        val weighted = entries.map { it to (it.weight * factor(it.itemId)) }
        val total = weighted.sumOf { it.second.toDouble() }.toFloat()
        var cursor = roll.coerceIn(0f, 0.99999994f) * total
        weighted.forEach { (entry, weight) -> cursor -= weight; if (cursor < 0f) return entry }
        return entries.last()
    }

    private fun requireCharacter(scene: GameObjectScene, id: String): GameObject {
        val actor = scene.find(id) ?: error("Character does not exist.")
        require(actor.active && actor.type == GameObjectType.CHARACTER && actor.character != null)
        return actor
    }
    private fun distanceSquared(a: Float3, b: Float3): Float {
        val x = a.x - b.x; val y = a.y - b.y; val z = a.z - b.z
        return x * x + y * y + z * z
    }
    private fun requireColor(c: Float3) {
        require(listOf(c.x, c.y, c.z).all { it.isFinite() && it in 0f..1f })
    }
    private fun requireVector(v: Float3) { require(listOf(v.x, v.y, v.z).all { it.isFinite() }) }
    private fun requireScale(v: Float3) {
        require(listOf(v.x, v.y, v.z).all { it.isFinite() && it in 0.001f..20f })
    }
}
