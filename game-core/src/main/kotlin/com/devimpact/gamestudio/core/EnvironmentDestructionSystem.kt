package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class DestructibleEnvironmentKind { BUILDING, WALL, BRIDGE, ROCK, TREE, PROP, TERRAIN }

@Serializable
data class DestructiblePartState(
    val objectId: String, val active: Boolean, val transform: ObjectTransform,
    val collider: ColliderComponent?, val material: MaterialComponent?
) { init { require(objectId.isNotBlank()) } }

@Serializable
data class DestructibleEnvironmentStructure(
    val id: String, val rootObjectId: String, val name: String, val kind: DestructibleEnvironmentKind,
    val maxHealth: Float, val health: Float, val parts: List<DestructiblePartState>,
    val debrisObjectIds: List<String> = emptyList(), val destroyed: Boolean = false
) {
    init {
        require(id.isNotBlank() && rootObjectId.isNotBlank() && name.isNotBlank())
        require(maxHealth.isFinite() && maxHealth > 0f && health.isFinite() && health in 0f..maxHealth)
        require(parts.isNotEmpty() && parts.map { it.objectId }.distinct().size == parts.size)
        require(debrisObjectIds.distinct().size == debrisObjectIds.size)
        require(destroyed == (health <= 0f))
    }
}

@Serializable
data class EnvironmentDestructionSnapshot(val structures: List<DestructibleEnvironmentStructure> = emptyList()) {
    init { require(structures.map { it.id }.distinct().size == structures.size) }
}

data class EnvironmentDestructionResult(
    val structure: DestructibleEnvironmentStructure, val appliedDamage: Float,
    val destroyedNow: Boolean, val debrisCreated: List<String>, val events: List<String>
)

/** Damage, collapse, physical rubble and reconstruction for actual scene hierarchies. */
class EnvironmentDestructionSystem(initial: EnvironmentDestructionSnapshot = EnvironmentDestructionSnapshot()) {
    private val structures = linkedMapOf<String, DestructibleEnvironmentStructure>().apply {
        initial.structures.forEach { put(it.id, it) }
    }

    fun snapshot() = EnvironmentDestructionSnapshot(structures.values.toList())
    fun structure(id: String) = structures[id]
    fun structures() = structures.values.toList()

    fun register(scene: GameObjectScene, id: String, rootObjectId: String,
        kind: DestructibleEnvironmentKind, maxHealth: Float): DestructibleEnvironmentStructure {
        require(id.isNotBlank() && id !in structures) { "Structure ID must be new and non-blank." }
        require(maxHealth.isFinite() && maxHealth > 0f)
        val root = scene.find(rootObjectId) ?: error("Scene root not found.")
        require(root.type != GameObjectType.EMPTY_PARENT || scene.children(root.id).isNotEmpty()) {
            "Register a visible scene object or a non-empty building hierarchy."
        }
        val parts = scene.subtree(rootObjectId).map { part ->
            DestructiblePartState(part.id, part.active, part.transform, part.collider, part.material)
        }
        return DestructibleEnvironmentStructure(id, rootObjectId, root.name, kind, maxHealth, maxHealth, parts)
            .also { structures[id] = it }
    }

    fun applyDamage(scene: GameObjectScene, structureId: String, damage: Float,
        debrisPerPart: Int = 1): EnvironmentDestructionResult {
        require(damage.isFinite() && damage >= 0f)
        require(debrisPerPart in 0..4)
        val old = structures[structureId] ?: error("Unknown destructible structure.")
        require(old.parts.all { scene.find(it.objectId) != null }) { "A registered structure part is missing from the scene." }
        if (old.destroyed || damage == 0f)
            return EnvironmentDestructionResult(old, 0f, false, emptyList(), emptyList())

        val health = (old.health - damage).coerceAtLeast(0f)
        if (health > 0f) {
            val ratio = health / old.maxHealth
            old.parts.forEach { part ->
                scene.find(part.objectId)?.let { obj ->
                    val base = part.material ?: obj.material
                    if (base != null) {
                        val tint = 0.55f + ratio * 0.45f
                        obj.material = base.copy(
                            color = Float3(base.color.x * tint, base.color.y * tint, base.color.z * tint),
                            roughness = (base.roughness + (1f - ratio) * 0.18f).coerceAtMost(1f))
                    }
                }
            }
            val updated = old.copy(health = health)
            structures[structureId] = updated
            return EnvironmentDestructionResult(updated, old.health - health, false, emptyList(),
                listOf("ENVIRONMENT_DAMAGED:" + structureId + ":" + (health / old.maxHealth)))
        }

        val debris = mutableListOf<String>()
        old.parts.forEachIndexed { index, part ->
            val obj = scene.find(part.objectId) ?: return@forEachIndexed
            repeat(debrisPerPart) { piece ->
                val rubble = scene.create(GameObjectType.CUBE, old.name + "-rubble-" + index + "-" + piece)
                val scale = obj.transform.scale
                rubble.transform = obj.transform.copy(scale = Float3(
                    (scale.x * 0.24f).coerceAtLeast(0.08f),
                    (scale.y * 0.24f).coerceAtLeast(0.08f),
                    (scale.z * 0.24f).coerceAtLeast(0.08f)))
                rubble.material = obj.material ?: part.material
                rubble.collider = ColliderComponent(ColliderShape.BOX, radius = 0.35f, height = 0.7f)
                val direction = if ((index + piece) % 2 == 0) 1f else -1f
                rubble.rigidBody = RigidBodyComponent(mass = 12f, useGravity = true,
                    linearDamping = 0.45f, restitution = 0.08f,
                    linearVelocity = Float3(direction * (1f + piece * 0.5f), 2f + piece * 0.35f, -direction * 0.8f))
                debris += rubble.id
            }
            obj.active = false
            obj.collider = obj.collider?.copy(enabled = false)
        }
        val updated = old.copy(health = 0f, debrisObjectIds = old.debrisObjectIds + debris, destroyed = true)
        structures[structureId] = updated
        return EnvironmentDestructionResult(updated, old.health, true, debris,
            listOf("ENVIRONMENT_DESTROYED:" + structureId, "ENVIRONMENT_RUBBLE_CREATED:" + structureId + ":" + debris.size))
    }

    fun rebuild(scene: GameObjectScene, structureId: String, restoredHealth: Float? = null): DestructibleEnvironmentStructure {
        val old = structures[structureId] ?: error("Unknown destructible structure.")
        val health = restoredHealth ?: old.maxHealth
        require(health.isFinite() && health in 0f..old.maxHealth && health > 0f)
        old.parts.forEach { part ->
            val obj = scene.find(part.objectId) ?: error("Cannot rebuild: a registered scene part is missing.")
            obj.transform = part.transform
            obj.active = part.active
            obj.collider = part.collider
            obj.material = part.material
        }
        old.debrisObjectIds.forEach { scene.remove(it) }
        val updated = old.copy(health = health, debrisObjectIds = emptyList(), destroyed = false)
        structures[structureId] = updated
        return updated
    }

    fun repair(structureId: String, amount: Float): DestructibleEnvironmentStructure {
        require(amount.isFinite() && amount >= 0f)
        val old = structures[structureId] ?: error("Unknown destructible structure.")
        check(!old.destroyed) { "Destroyed structures must be rebuilt." }
        val updated = old.copy(health = (old.health + amount).coerceAtMost(old.maxHealth))
        structures[structureId] = updated
        return updated
    }

    fun clearRubble(scene: GameObjectScene, structureId: String): DestructibleEnvironmentStructure {
        val old = structures[structureId] ?: error("Unknown destructible structure.")
        old.debrisObjectIds.forEach { scene.remove(it) }
        val updated = old.copy(debrisObjectIds = emptyList())
        structures[structureId] = updated
        return updated
    }
}
