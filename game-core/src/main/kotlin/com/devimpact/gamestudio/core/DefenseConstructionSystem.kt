package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class DefenseStructureKind { WALL, FENCE, GATE, DOOR, WATCHTOWER, BUNKER, BARRICADE, TRENCH, GUARD_POST }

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


    /** Build a real collidable fence with repeated posts and rails; coordinates are base-local. */
    fun addFence(scene: GameObjectScene, base: DefenseBase, start: Float3, end: Float3,
        height: Float = 2.2f, postSpacing: Float = 2.5f, thickness: Float = 0.18f): DefenseBase {
        require(listOf(start.x, start.y, start.z, end.x, end.y, end.z, height, postSpacing, thickness).all(Float::isFinite))
        require(height in 0.8f..5f && postSpacing in 0.8f..5f && thickness in 0.08f..0.8f)
        require(scene.find(base.rootObjectId) != null)
        val dx = end.x - start.x
        val dz = end.z - start.z
        val length = kotlin.math.sqrt(dx * dx + dz * dz)
        require(length in 1f..200f)
        val angle = Math.toDegrees(kotlin.math.atan2(dz.toDouble(), dx.toDouble())).toFloat()
        val count = kotlin.math.ceil(length / postSpacing).toInt().coerceAtLeast(1)
        val parts = mutableListOf<PartSpec>()
        for (i in 0..count) {
            val f = i.toFloat() / count
            parts += PartSpec("Fence post $i", Float3(start.x + dx * f, start.y + height / 2f, start.z + dz * f),
                Float3(thickness, height / 2f, thickness))
        }
        val segmentLength = length / count
        for (i in 0 until count) {
            val f = (i + 0.5f) / count
            for ((rail, y) in listOf("lower" to height * 0.32f, "upper" to height * 0.82f)) {
                parts += PartSpec("Fence $rail rail $i", Float3(start.x + dx * f, start.y + y, start.z + dz * f),
                    Float3(segmentLength * 0.56f, thickness * 0.65f, thickness * 0.65f), Float3(0f, angle, 0f))
            }
        }
        val item = createStructure(scene, base.rootObjectId, base.id + "-fence-" + base.structures.size,
            DefenseStructureKind.FENCE, parts, 1100f + length * height * 18f)
        return base.copy(structures = base.structures + item)
    }

    /** Add a functional door leaf whose collider follows its open/closed state. */
    fun addDoor(scene: GameObjectScene, base: DefenseBase, center: Float3,
        width: Float = 1.2f, height: Float = 2.2f, thickness: Float = 0.16f): DefenseBase {
        require(listOf(center.x, center.y, center.z, width, height, thickness).all(Float::isFinite))
        require(width in 0.6f..5f && height in 1f..5f && thickness in 0.06f..0.6f)
        require(scene.find(base.rootObjectId) != null)
        val item = createStructure(scene, base.rootObjectId, base.id + "-door-" + base.structures.size,
            DefenseStructureKind.DOOR,
            listOf(PartSpec("Door leaf", center.copy(y = center.y + height / 2f),
                Float3(width / 2f, height / 2f, thickness / 2f))), 620f)
        return base.copy(structures = base.structures + item)
    }

    /** Adds a walkable recessed trench with a floor, revetment walls and a protected firing bay. */
    fun addTrench(scene: GameObjectScene, base: DefenseBase, center: Float3, length: Float = 12f,
        width: Float = 2.4f, depth: Float = 1.6f): DefenseBase {
        require(listOf(center.x,center.y,center.z,length,width,depth).all(Float::isFinite))
        require(length in 3f..100f && width in 1.2f..8f && depth in 0.8f..4f)
        require(scene.find(base.rootObjectId)!=null)
        val wallThickness=0.22f
        val parts=listOf(
            PartSpec("Trench floor",Float3(center.x,center.y-depth+0.08f,center.z),Float3(length/2f,0.08f,width/2f)),
            PartSpec("Trench left revetment",Float3(center.x,center.y-depth/2f,center.z-width/2f),Float3(length/2f,depth/2f,wallThickness/2f)),
            PartSpec("Trench right revetment",Float3(center.x,center.y-depth/2f,center.z+width/2f),Float3(length/2f,depth/2f,wallThickness/2f)),
            PartSpec("Trench rear end",Float3(center.x-length/2f,center.y-depth/2f,center.z),Float3(wallThickness/2f,depth/2f,width/2f)),
            PartSpec("Trench firing step",Float3(center.x+length*0.28f,center.y-depth*0.62f,center.z),Float3(length*0.16f,0.12f,width*0.28f))
        )
        val item=createStructure(scene,base.rootObjectId,base.id+"-trench-"+base.structures.size,DefenseStructureKind.TRENCH,parts,2600f+length*depth*80f)
        return base.copy(structures=base.structures+item)
    }

    /** Raised guard post with platform, support legs, parapet and access ramp; every part collides. */
    fun addGuardPost(scene: GameObjectScene, base: DefenseBase, center: Float3, height: Float = 4.5f,
        platformWidth: Float = 3f): DefenseBase {
        require(listOf(center.x,center.y,center.z,height,platformWidth).all(Float::isFinite))
        require(height in 2.5f..15f && platformWidth in 2f..8f && scene.find(base.rootObjectId)!=null)
        val half=platformWidth/2f
        val parts=mutableListOf(
            PartSpec("Guard platform",Float3(center.x,center.y+height,center.z),Float3(half,0.18f,half)),
            PartSpec("Guard parapet north",Float3(center.x,center.y+height+0.45f,center.z-half+0.12f),Float3(half,0.45f,0.12f)),
            PartSpec("Guard parapet south",Float3(center.x,center.y+height+0.45f,center.z+half-0.12f),Float3(half,0.45f,0.12f)),
            PartSpec("Guard parapet east",Float3(center.x+half-0.12f,center.y+height+0.45f,center.z),Float3(0.12f,0.45f,half)),
            PartSpec("Guard parapet west",Float3(center.x-half+0.12f,center.y+height+0.45f,center.z),Float3(0.12f,0.45f,half)),
            PartSpec("Guard access ramp",Float3(center.x-half-0.6f,center.y+height/2f,center.z),Float3(0.55f,height/2f,0.35f),Float3(0f,0f,-18f))
        )
        val leg=0.18f
        for((index,offset) in listOf(Float3(-half+leg,0f,-half+leg),Float3(half-leg,0f,-half+leg),Float3(-half+leg,0f,half-leg),Float3(half-leg,0f,half-leg)).withIndex())
            parts+=PartSpec("Guard support $index",Float3(center.x+offset.x,center.y+height/2f,center.z+offset.z),Float3(leg,height/2f,leg))
        val item=createStructure(scene,base.rootObjectId,base.id+"-guard-post-"+base.structures.size,DefenseStructureKind.GUARD_POST,parts,5200f)
        return base.copy(structures=base.structures+item)
    }

    fun setDoorOpen(scene: GameObjectScene, base: DefenseBase, doorId: String, open: Boolean): DefenseBase {
        val index = base.structures.indexOfFirst { it.id == doorId && it.kind == DefenseStructureKind.DOOR }
        require(index >= 0) { "Unknown door." }
        val door = base.structures[index]
        require(!door.destroyed) { "A destroyed door cannot be operated." }
        door.objectIds.forEach { objectId ->
            val obj = scene.find(objectId) ?: error("Door object is missing.")
            obj.transform = obj.transform.copy(rotationDegrees = obj.transform.rotationDegrees.copy(y = if (open) 90f else 0f))
            obj.collider = obj.collider?.copy(enabled = !open)
        }
        return base.copy(structures = base.structures.toMutableList().also { it[index] = door.copy(gateOpen = open) })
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
                if (obj.active) {
                    val fragment = scene.create(GameObjectType.CUBE, obj.name + "-debris", obj.parentId)
                    fragment.transform = obj.transform.copy(scale = Float3(
                        (obj.transform.scale.x * 0.42f).coerceAtLeast(0.08f),
                        (obj.transform.scale.y * 0.42f).coerceAtLeast(0.08f),
                        (obj.transform.scale.z * 0.42f).coerceAtLeast(0.08f)))
                    fragment.material = obj.material
                    fragment.collider = ColliderComponent(ColliderShape.BOX, radius = 0.35f, height = 0.7f)
                    val sign = if ((objectId.hashCode() and 1) == 0) 1f else -1f
                    fragment.rigidBody = RigidBodyComponent(mass = 18f, useGravity = true,
                        linearDamping = 0.35f, restitution = 0.12f,
                        linearVelocity = Float3(sign * 1.8f, 2.4f, -sign * 1.2f))
                }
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

    private data class PartSpec(val name: String, val center: Float3, val halfExtents: Float3, val rotationDegrees: Float3 = Float3())

    private fun createStructure(scene: GameObjectScene, parentId: String, id: String, kind: DefenseStructureKind, parts: List<PartSpec>, health: Float): DefenseStructure {
        require(parts.isNotEmpty())
        val ids = parts.map { part ->
            require(listOf(part.center.x, part.center.y, part.center.z, part.halfExtents.x, part.halfExtents.y, part.halfExtents.z).all(Float::isFinite))
            require(part.halfExtents.x > 0f && part.halfExtents.y > 0f && part.halfExtents.z > 0f)
            val obj = scene.create(GameObjectType.CUBE, id + "-" + part.name, parentId)
            obj.transform = ObjectTransform(position = part.center, rotationDegrees = part.rotationDegrees, scale = part.halfExtents)
            val color = when (kind) {
                DefenseStructureKind.GATE, DefenseStructureKind.DOOR -> Float3(0.32f, 0.24f, 0.12f)
                DefenseStructureKind.FENCE -> Float3(0.48f, 0.34f, 0.18f)
                DefenseStructureKind.WATCHTOWER -> Float3(0.42f, 0.40f, 0.34f)
                DefenseStructureKind.BUNKER -> Float3(0.34f, 0.37f, 0.38f)
                DefenseStructureKind.BARRICADE -> Float3(0.48f, 0.34f, 0.18f)
                DefenseStructureKind.WALL -> Float3(0.38f, 0.40f, 0.42f)
                DefenseStructureKind.TRENCH -> Float3(0.30f, 0.29f, 0.24f)
                DefenseStructureKind.GUARD_POST -> Float3(0.42f, 0.40f, 0.34f)
            }
            obj.material = MaterialComponent(color, 0.08f, 0.9f)
            obj.collider = ColliderComponent(ColliderShape.BOX, radius = 1f, height = 2f)
            obj.id
        }
        return DefenseStructure(id, kind, ids, health, health)
    }
}
