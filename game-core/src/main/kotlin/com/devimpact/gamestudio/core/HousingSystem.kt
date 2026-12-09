package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class HomeFurnitureKind { BED, CHAIR, TABLE, STORAGE, LAMP, DOOR }

@Serializable
enum class HomeUseAction { START_SLEEP, WAKE_UP, SIT, STAND_UP, STORE_ITEM, TAKE_ITEM, OPEN, CLOSE, TOGGLE_LIGHT }

@Serializable
data class HomeItemStack(val itemId: String, val quantity: Int) {
    init { require(itemId.isNotBlank() && itemId.length <= 96 && quantity in 1..100000) }
}

@Serializable
data class HomeFurnitureRecord(
    val id: String,
    val homeId: String,
    val kind: HomeFurnitureKind,
    val sceneObjectId: String,
    val storage: List<HomeItemStack> = emptyList(),
    val isOpen: Boolean = false,
    val lightOn: Boolean = false
) {
    init {
        require(id.isNotBlank() && homeId.isNotBlank() && sceneObjectId.isNotBlank())
        require(storage.map { it.itemId }.distinct().size == storage.size)
    }
}

@Serializable
data class HomeResidence(
    val id: String,
    val name: String,
    val ownerCharacterId: String,
    val sceneRootId: String,
    val doorFurnitureId: String,
    val occupants: Set<String> = setOf(ownerCharacterId),
    val furniture: List<HomeFurnitureRecord> = emptyList()
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && ownerCharacterId.isNotBlank() && sceneRootId.isNotBlank())
        require(ownerCharacterId in occupants)
        require(furniture.map { it.id }.distinct().size == furniture.size)
    }
}

@Serializable
data class HousingSnapshot(val homes: List<HomeResidence> = emptyList()) {
    init { require(homes.map { it.id }.distinct().size == homes.size) }
}

data class HomeUseResult(
    val home: HomeResidence,
    val furniture: HomeFurnitureRecord,
    val survivalUpdate: SurvivalNeedsUpdate? = null,
    val storedItem: HomeItemStack? = null,
    val takenItem: HomeItemStack? = null
)

/**
 * Builds persistent residential scene geometry and functional furniture.
 * Bed/chair interactions update the real survival-needs state; storage has item stacks;
 * doors toggle collision and visibility; lamps toggle a real scene light.
 */
class HousingSystem(initial: HousingSnapshot = HousingSnapshot()) {
    private val homes = linkedMapOf<String, HomeResidence>().apply { initial.homes.forEach { put(it.id, it) } }

    fun homes(): List<HomeResidence> = homes.values.toList()
    fun home(homeId: String): HomeResidence? = homes[homeId]
    fun homeOf(characterId: String): HomeResidence? = homes.values.firstOrNull { characterId in it.occupants }
    fun furniture(homeId: String): List<HomeFurnitureRecord> = homes[homeId]?.furniture.orEmpty()

    fun createHome(
        scene: GameObjectScene,
        ownerCharacterId: String,
        name: String,
        position: Float3 = Float3(),
        width: Float = 10f,
        depth: Float = 8f,
        wallHeight: Float = 3f
    ): HomeResidence {
        val owner = requireCharacter(scene, ownerCharacterId)
        require(name.isNotBlank() && name.length <= 96)
        require(width.isFinite() && width in 4f..40f && depth.isFinite() && depth in 4f..40f)
        require(wallHeight.isFinite() && wallHeight in 2f..8f)
        require(homeOf(ownerCharacterId) == null) { "Character already belongs to a residence." }
        val root = scene.create(GameObjectType.EMPTY_PARENT, name)
        scene.setTransform(root.id, ObjectTransform(position))
        fun block(label: String, local: Float3, size: Float3, color: Float3): GameObject {
            val obj = scene.create(GameObjectType.CUBE, label, root.id)
            obj.transform = ObjectTransform(local, scale = size)
            obj.material = MaterialComponent(color = color, roughness = 0.86f)
            obj.collider = obj.collider!!.copy(shape = ColliderShape.BOX)
            return obj
        }
        val wood = Float3(0.48f, 0.29f, 0.16f)
        val plaster = Float3(0.78f, 0.74f, 0.64f)
        block("House Floor", Float3(0f, -0.1f, 0f), Float3(width, 0.2f, depth), wood)
        block("North Wall", Float3(0f, wallHeight / 2f, -depth / 2f), Float3(width, wallHeight, 0.18f), plaster)
        block("South Wall", Float3(0f, wallHeight / 2f, depth / 2f), Float3(width, wallHeight, 0.18f), plaster)
        block("West Wall", Float3(-width / 2f, wallHeight / 2f, 0f), Float3(0.18f, wallHeight, depth), plaster)
        block("East Wall", Float3(width / 2f, wallHeight / 2f, 0f), Float3(0.18f, wallHeight, depth), plaster)
        val door = scene.create(GameObjectType.CUBE, "Front Door", root.id)
        door.transform = ObjectTransform(Float3(0f, 1.05f, depth / 2f), scale = Float3(1.1f, 2.1f, 0.12f))
        door.material = MaterialComponent(color = wood)
        val doorId = "door-${door.id}"
        val record = HomeFurnitureRecord(doorId, root.id, HomeFurnitureKind.DOOR, door.id)
        val home = HomeResidence(root.id, name, ownerCharacterId, root.id, doorId, setOf(ownerCharacterId), listOf(record))
        homes[home.id] = home
        require(owner.active)
        return home
    }

    fun addFurniture(
        scene: GameObjectScene,
        homeId: String,
        kind: HomeFurnitureKind,
        localPosition: Float3
    ): HomeFurnitureRecord {
        val home = homes[homeId] ?: error("Residence does not exist.")
        require(kind != HomeFurnitureKind.DOOR) { "A residence already has its entrance door." }
        require(listOf(localPosition.x, localPosition.y, localPosition.z).all { it.isFinite() })
        require(scene.find(home.sceneRootId) != null) { "Residence geometry is missing from the scene." }
        val type = when (kind) {
            HomeFurnitureKind.BED, HomeFurnitureKind.TABLE, HomeFurnitureKind.STORAGE -> GameObjectType.CUBE
            HomeFurnitureKind.CHAIR -> GameObjectType.CUBE
            HomeFurnitureKind.LAMP -> GameObjectType.LIGHT
            HomeFurnitureKind.DOOR -> error("Door is created with the residence.")
        }
        val obj = scene.create(type, kind.name.lowercase().replaceFirstChar { it.uppercase() }, home.sceneRootId)
        obj.transform = ObjectTransform(localPosition, scale = when (kind) {
            HomeFurnitureKind.BED -> Float3(2f, 0.35f, 1.2f)
            HomeFurnitureKind.CHAIR -> Float3(0.55f, 0.9f, 0.55f)
            HomeFurnitureKind.TABLE -> Float3(1.4f, 0.8f, 0.9f)
            HomeFurnitureKind.STORAGE -> Float3(0.9f, 1.5f, 0.7f)
            HomeFurnitureKind.LAMP -> Float3(1f, 1f, 1f)
            HomeFurnitureKind.DOOR -> Float3(1f, 1f, 1f)
        })
        if (kind == HomeFurnitureKind.LAMP) {
            obj.light = LightComponent(kind = "POINT", intensity = 0f, range = 8f, enabled = false)
        } else {
            obj.material = MaterialComponent(color = when (kind) {
                HomeFurnitureKind.BED -> Float3(0.35f, 0.22f, 0.16f)
                HomeFurnitureKind.CHAIR -> Float3(0.42f, 0.25f, 0.12f)
                HomeFurnitureKind.TABLE -> Float3(0.55f, 0.34f, 0.18f)
                HomeFurnitureKind.STORAGE -> Float3(0.32f, 0.22f, 0.14f)
                else -> Float3(0.5f, 0.5f, 0.5f)
            })
        }
        val record = HomeFurnitureRecord("furniture-${obj.id}", homeId, kind, obj.id)
        homes[homeId] = home.copy(furniture = home.furniture + record)
        return record
    }

    fun addOccupant(homeId: String, characterId: String, scene: GameObjectScene): HomeResidence {
        requireCharacter(scene, characterId)
        val home = homes[homeId] ?: error("Residence does not exist.")
        require(home.occupants.size < 16 || characterId in home.occupants) { "Residence occupancy limit reached." }
        val conflict = homeOf(characterId)
        require(conflict == null || conflict.id == homeId) { "Character already belongs to another residence." }
        val next = home.copy(occupants = home.occupants + characterId)
        homes[homeId] = next
        return next
    }

    fun removeOccupant(homeId: String, characterId: String): HomeResidence {
        val home = homes[homeId] ?: error("Residence does not exist.")
        require(characterId != home.ownerCharacterId) { "The owner cannot be removed; transfer ownership first." }
        val next = home.copy(occupants = home.occupants - characterId)
        homes[homeId] = next
        return next
    }

    fun use(
        scene: GameObjectScene,
        homeId: String,
        characterId: String,
        furnitureId: String,
        action: HomeUseAction,
        survival: SurvivalNeedsState? = null,
        item: HomeItemStack? = null
    ): HomeUseResult {
        val home = homes[homeId] ?: error("Residence does not exist.")
        require(characterId in home.occupants) { "Character is not a resident of this home." }
        val character = requireCharacter(scene, characterId)
        val old = home.furniture.firstOrNull { it.id == furnitureId } ?: error("Furniture does not belong to this home.")
        val obj = scene.find(old.sceneObjectId) ?: error("Furniture scene object is missing.")
        val dx = character.transform.position.x - (scene.find(home.sceneRootId)!!.transform.position.x + obj.transform.position.x)
        val dy = character.transform.position.y - (scene.find(home.sceneRootId)!!.transform.position.y + obj.transform.position.y)
        val dz = character.transform.position.z - (scene.find(home.sceneRootId)!!.transform.position.z + obj.transform.position.z)
        require(dx * dx + dy * dy + dz * dz <= 16f) { "Character must be close to the furniture to use it." }
        var survivalUpdate: SurvivalNeedsUpdate? = null
        var stored: HomeItemStack? = null
        var taken: HomeItemStack? = null
        val next = when (action) {
            HomeUseAction.START_SLEEP -> {
                require(old.kind == HomeFurnitureKind.BED && survival?.characterId == characterId) { "A bed and matching survival state are required." }
                survivalUpdate = SurvivalNeedsSystem.setSleeping(survival, true)
                old
            }
            HomeUseAction.WAKE_UP -> {
                require(old.kind == HomeFurnitureKind.BED && survival?.characterId == characterId) { "A bed and matching survival state are required." }
                survivalUpdate = SurvivalNeedsSystem.setSleeping(survival, false)
                old
            }
            HomeUseAction.SIT -> {
                require(old.kind == HomeFurnitureKind.CHAIR && survival?.characterId == characterId) { "A chair and matching survival state are required." }
                survivalUpdate = SurvivalNeedsSystem.setResting(survival, true)
                old
            }
            HomeUseAction.STAND_UP -> {
                require(old.kind == HomeFurnitureKind.CHAIR && survival?.characterId == characterId) { "A chair and matching survival state are required." }
                survivalUpdate = SurvivalNeedsSystem.setResting(survival, false)
                old
            }
            HomeUseAction.STORE_ITEM -> {
                require(old.kind == HomeFurnitureKind.STORAGE && item != null) { "Storage furniture and an item stack are required." }
                val existing = old.storage.firstOrNull { it.itemId == item.itemId }
                val stacks = if (existing == null) old.storage + item else old.storage.map {
                    if (it.itemId == item.itemId) it.copy(quantity = it.quantity + item.quantity) else it
                }
                stored = item
                old.copy(storage = stacks)
            }
            HomeUseAction.TAKE_ITEM -> {
                require(old.kind == HomeFurnitureKind.STORAGE) { "Only storage furniture accepts items." }
                val requested = item ?: error("Specify the item and quantity to retrieve.")
                val existing = old.storage.firstOrNull { it.itemId == requested.itemId } ?: error("Item is not stored here.")
                require(existing.quantity >= requested.quantity) { "Not enough items in storage." }
                val remaining = existing.quantity - requested.quantity
                val stacks = if (remaining == 0) old.storage.filterNot { it.itemId == requested.itemId }
                    else old.storage.map { if (it.itemId == requested.itemId) it.copy(quantity = remaining) else it }
                taken = requested
                old.copy(storage = stacks)
            }
            HomeUseAction.OPEN, HomeUseAction.CLOSE -> {
                require(old.kind == HomeFurnitureKind.DOOR) { "Only doors can be opened or closed." }
                val open = action == HomeUseAction.OPEN
                obj.active = true
                obj.collider = obj.collider?.copy(enabled = !open)
                old.copy(isOpen = open)
            }
            HomeUseAction.TOGGLE_LIGHT -> {
                require(old.kind == HomeFurnitureKind.LAMP && obj.light != null) { "A working lamp is required." }
                val on = !old.lightOn
                obj.light = obj.light!!.copy(enabled = on, intensity = if (on) 1.5f else 0f)
                old.copy(lightOn = on)
            }
        }
        homes[homeId] = home.copy(furniture = home.furniture.map { if (it.id == old.id) next else it })
        return HomeUseResult(homes.getValue(homeId), next, survivalUpdate, stored, taken)
    }

    fun snapshot(): HousingSnapshot = HousingSnapshot(homes.values.toList())

    fun removeHome(scene: GameObjectScene, homeId: String): Boolean {
        val home = homes.remove(homeId) ?: return false
        scene.remove(home.sceneRootId)
        return true
    }

    private fun requireCharacter(scene: GameObjectScene, id: String): GameObject {
        val character = scene.find(id) ?: error("Character '$id' does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null) {
            "Housing requires an active scene character."
        }
        return character
    }
}
