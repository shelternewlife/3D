package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class DefenseStructureKind { WALL, GATE, WATCHTOWER, BUNKER, BARRICADE }

@Serializable
data class DefenseBaseConfig(
    val name: String = "Defensive Base", val origin: Float3 = Float3(),
    val width: Float = 40f, val depth: Float = 32f, val wallHeight: Float = 3.5f,
    val wallThickness: Float = 0.6f, val gateWidth: Float = 4f, val towerHeight: Float = 7f,
    val includeCornerTowers: Boolean = true
) {
    init {
        require(name.isNotBlank())
        require(listOf(origin.x, origin.y, origin.z, width, depth, wallHeight, wallThickness, gateWidth, towerHeight).all(Float::isFinite))
        require(width in 12f..500f && depth in 12f..500f)
        require(wallHeight in 2f..15f && wallThickness in 0.25f..3f)
        require(gateWidth in 2f..min(width * 0.45f, 12f) && towerHeight in wallHeight..30f)
    }
}

@Serializable
data class DefenseStructure(
    val id: String, val kind: DefenseStructureKind, val objectIds: List<String>,
    val maxHealth: Float, val health: Float, val gateOpen: Boolean = false
) {
    init {
        require(id.isNotBlank() && objectIds.isNotEmpty())
        require(maxHealth.isFinite() && maxHealth > 0f && health.isFinite() && health in 0f..maxHealth)
    }
    val destroyed: Boolean get() = health <= 0f
}

@Serializable
data class DefenseBase(
    val id: String, val name: String, val rootObjectId: String,
    val config: DefenseBaseConfig, val structures: List<DefenseStructure>
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && rootObjectId.isNotBlank())
        require(structures.map { it.id }.distinct().size == structures.size)
        require(structures.flatMap { it.objectIds }.distinct().size == structures.sumOf { it.objectIds.size })
    }
}

/** Functional, saveable defensive construction: scene geometry, colliders, gates, damage and repair. */
object DefenseConstructionSystem {
    fun buildBase(scene: GameObjectScene, config: DefenseBaseConfig = DefenseBaseConfig(), id: String = "defense-base"): DefenseBase {
        require(id.isNotBlank())
        val root = scene.create(GameObjectType.EMPTY_PARENT, config.name)
        root.transform = ObjectTransform(position = config.origin)
        val structures = mutableListOf<DefenseStructure>()
        val hw = config.width / 2f
        val hd = config.depth / 2f
        fun wall(label: String, center: Float3, half: Float3) {
            structures += createStructure(scene, root.id, id + "-" + label, DefenseStructureKind.WALL,
                listOf(PartSpec(label, center, half)), 1800f + half.x * half.y * half.z * 90f)
        }
        wall("north-wall", Float3(0f, config.wallHeight / 2f, -hd), Float3(hw, config.wallHeight / 2f, config.wallThickness / 2f))
        wall("west-wall", Float3(-hw, config.wallHeight / 2f, 0f), Float3(config.wallThickness / 2f, config.wallHeight / 2f, hd))
        wall("east-wall", Float3(hw, config.wallHeight / 2f, 0f), Float3(config.wallThickness / 2f, config.wallHeight / 2f, hd))
        val side = (config.width - config.gateWidth) / 2f
        wall("front-west-wall", Float3(-(config.gateWidth / 2f + side / 2f), config.wallHeight / 2f, hd),
            Float3(side / 2f, config.wallHeight / 2f, config.wallThickness / 2f))
        wall("front-east-wall", Float3(config.gateWidth / 2f + side / 2f, config.wallHeight / 2f, hd),
            Float3(side / 2f, config.wallHeight / 2f, config.wallThickness / 2f))
        structures += createStructure(scene, root.id, id + "-main-gate", DefenseStructureKind.GATE,
            listOf(PartSpec("Gate leaf", Float3(0f, config.wallHeight * 0.43f, hd),
                Float3(config.gateWidth / 2f, config.wallHeight * 0.43f, config.wallThickness * 0.65f))), 950f)
        if (config.includeCornerTowers) {
            val inset = config.wallThickness
            val corners = listOf(
                Triple("north-west", -hw + inset, -hd + inset), Triple("north-east", hw - inset, -hd + inset),
                Triple("south-west", -hw + inset, hd - inset), Triple("south-east", hw - inset, hd - inset)
            )
            for ((label, x, z) in corners) {
                val w = max(2.4f, config.wallThickness * 3f)
                structures += createStructure(scene, root.id, id + "-tower-" + label, DefenseStructureKind.WATCHTOWER,
                    listOf(
                        PartSpec("Tower shaft", Float3(x, config.towerHeight * 0.42f, z), Float3(w / 2f, config.towerHeight * 0.42f, w / 2f)),
                        PartSpec("Tower platform", Float3(x, config.towerHeight * 0.86f, z), Float3(w * 0.8f, 0.22f, w * 0.8f)),
                        PartSpec("Tower parapet", Float3(x, config.towerHeight * 0.97f, z), Float3(w * 0.8f, 0.18f, w * 0.8f))
                    ), 4200f)
            }
        }
        return DefenseBase(id, config.name, root.id, config, structures)
    }

    fun addBunker(scene: GameObjectScene, base: DefenseBase, center: Float3, width: Float = 8f, depth: Float = 7f, height: Float = 3.2f): DefenseBase {
        require(listOf(center.x, center.y, center.z, width, depth, height).all(Float::isFinite))
        require(width in 4f..40f && depth in 4f..40f && height in 2f..8f)
        require(scene.find(base.rootObjectId) != null)
        val t = 0.35f
        val parts = listOf(
            PartSpec("Bunker floor", center.copy(y = center.y + 0.12f), Float3(width / 2f, 0.12f, depth / 2f)),
            PartSpec("Bunker roof", center.copy(y = center.y + height), Float3(width / 2f, 0.22f, depth / 2f)),
            PartSpec("Bunker left wall", Float3(center.x - width / 2f, center.y + height / 2f, center.z), Float3(t / 2f, height / 2f, depth / 2f)),
            PartSpec("Bunker right wall", Float3(center.x + width / 2f, center.y + height / 2f, center.z), Float3(t / 2f, height / 2f, depth / 2f)),
            PartSpec("Bunker rear wall", Float3(center.x, center.y + height / 2f, center.z - depth / 2f), Float3(width / 2f, height / 2f, t / 2f)),
            PartSpec("Bunker front wall", Float3(center.x, center.y + height / 2f, center.z + depth / 2f), Float3(width * 0.32f, height / 2f, t / 2f))
        )
        val item = createStructure(scene, base.rootObjectId, base.id + "-bunker-" + base.structures.size,
            DefenseStructureKind.BUNKER, parts, 9000f)
        return base.copy(structures = base.structures + item)
    }

    fun addBarricade(scene: GameObjectScene, base: DefenseBase, center: Float3, width: Float = 4f, height: Float = 1.4f, depth: Float = 0.8f): DefenseBase {
        require(listOf(center.x, center.y, center.z, width, height, depth).all(Float::isFinite))
        require(width in 1f..20f && height in 0.4f..4f && depth in 0.3f..4f)
        require(scene.find(base.rootObjectId) != null)
        val item = createStructure(scene, base.rootObjectId, base.id + "-barricade-" + base.structures.size,
            DefenseStructureKind.BARRICADE,
            listOf(PartSpec("Barricade", center.copy(y = center.y + height / 2f), Float3(width / 2f, height / 2f, depth / 2f))), 700f)
        return base.copy(structures = base.structures + item)
    }

    fun setGateOpen(scene: GameObjectScene, base: DefenseBase, open: Boolean): DefenseBase {
        val index = base.structures.indexOfFirst { it.kind == DefenseStructureKind.GATE }
        require(index >= 0) { "This base has no gate." }
        val gate = base.structures[index]
        require(!gate.destroyed) { "A destroyed gate cannot be operated." }
        gate.objectIds.forEach { objectId ->
            val obj = scene.find(objectId) ?: error("Gate object is missing.")
            obj.transform = obj.transform.copy(rotationDegrees = obj.transform.rotationDegrees.copy(y = if (open) 90f else 0f))
            obj.collider = obj.collider?.copy(enabled = !open)
        }
        return base.copy(structures = base.structures.toMutableList().also { it[index] = gate.copy(gateOpen = open) })
    }

    fun applyDamage(scene: GameObjectScene, base: DefenseBase, structureId: String, damage: Float): DefenseBase {
        require(damage.isFinite() && damage >= 0f)
        val index = base.structures.indexOfFirst { it.id == structureId }
        require(index >= 0) { "Unknown defensive structure." }
        val structure = base.structures[index]
        if (structure.destroyed || damage == 0f) return base
        val health = (structure.health - damage).coerceAtLeast(0f)
        structure.objectIds.forEach { objectId ->
            val obj = scene.find(objectId) ?: error("Defensive object is missing.")
            if (health <= 0f) {
                obj.active = false
                obj.collider = obj.collider?.copy(enabled = false)
            } else {
                val ratio = health / structure.maxHealth
                val baseColor = if (structure.kind == DefenseStructureKind.GATE) Float3(0.32f, 0.24f, 0.12f) else Float3(0.38f, 0.40f, 0.42f)
                val factor = 0.45f + ratio * 0.55f
                obj.material = MaterialComponent(Float3(baseColor.x * factor, baseColor.y * factor, baseColor.z * factor), 0.12f, 0.88f)
            }
        }
        val updated = structure.copy(health = health, gateOpen = if (health <= 0f) false else structure.gateOpen)
        return base.copy(structures = base.structures.toMutableList().also { it[index] = updated })
    }

    fun repair(scene: GameObjectScene, base: DefenseBase, structureId: String, amount: Float): DefenseBase {
        require(amount.isFinite() && amount >= 0f)
        val index = base.structures.indexOfFirst { it.id == structureId }
        require(index >= 0) { "Unknown defensive structure." }
        val structure = base.structures[index]
        if (amount == 0f || structure.health >= structure.maxHealth) return base
        val health = (structure.health + amount).coerceAtMost(structure.maxHealth)
        structure.objectIds.forEach { objectId ->
            val obj = scene.find(objectId) ?: error("Defensive object is missing.")
            obj.active = true
            obj.collider = obj.collider?.copy(enabled = !structure.gateOpen)
        }
        val updated = structure.copy(health = health)
        return base.copy(structures = base.structures.toMutableList().also { it[index] = updated })
    }

    fun removeBase(scene: GameObjectScene, base: DefenseBase): Boolean = scene.remove(base.rootObjectId)

    private data class PartSpec(val name: String, val center: Float3, val halfExtents: Float3)

    private fun createStructure(scene: GameObjectScene, parentId: String, id: String, kind: DefenseStructureKind, parts: List<PartSpec>, health: Float): DefenseStructure {
        require(parts.isNotEmpty())
        val ids = parts.map { part ->
            require(listOf(part.center.x, part.center.y, part.center.z, part.halfExtents.x, part.halfExtents.y, part.halfExtents.z).all(Float::isFinite))
            require(part.halfExtents.x > 0f && part.halfExtents.y > 0f && part.halfExtents.z > 0f)
            val obj = scene.create(GameObjectType.CUBE, id + "-" + part.name, parentId)
            obj.transform = ObjectTransform(position = part.center, scale = part.halfExtents)
            val color = when (kind) {
                DefenseStructureKind.GATE -> Float3(0.32f, 0.24f, 0.12f)
                DefenseStructureKind.WATCHTOWER -> Float3(0.42f, 0.40f, 0.34f)
                DefenseStructureKind.BUNKER -> Float3(0.34f, 0.37f, 0.38f)
                DefenseStructureKind.BARRICADE -> Float3(0.48f, 0.34f, 0.18f)
                DefenseStructureKind.WALL -> Float3(0.38f, 0.40f, 0.42f)
            }
            obj.material = MaterialComponent(color, 0.08f, 0.9f)
            obj.collider = ColliderComponent(ColliderShape.BOX, radius = 1f, height = 2f)
            obj.id
        }
        return DefenseStructure(id, kind, ids, health, health)
    }
}
