package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.floor
import kotlin.math.sqrt

@Serializable
data class CivilianSafetyState(
    val characterId: String,
    val panicRadius: Float = 22f,
    val fleeDistance: Float = 24f,
    val decisionCooldown: Float = 0f,
    val fleeing: Boolean = false,
    val lastThreatIds: List<String> = emptyList()
) {
    init {
        require(characterId.isNotBlank())
        require(panicRadius.isFinite() && panicRadius in 2f..200f)
        require(fleeDistance.isFinite() && fleeDistance in 2f..200f)
        require(decisionCooldown.isFinite() && decisionCooldown >= 0f)
        require(lastThreatIds.size <= 16 && lastThreatIds.all { it.isNotBlank() })
    }
}

@Serializable
data class CharacterFactionAISnapshot(val civilians: List<CivilianSafetyState> = emptyList()) {
    init { require(civilians.map { it.characterId }.distinct().size == civilians.size) }
}

data class CharacterFactionAIUpdate(
    val snapshot: CharacterFactionAISnapshot,
    val events: List<String>,
    val civiliansEvacuating: Int
)

/**
 * Spatially partitioned civilian threat response. Combatant-versus-combatant decisions remain
 * with TeamSystem + InfantryTacticalAISystem; this system gives unarmed/unassigned civilians
 * real threat detection, escape navigation and safe-state recovery.
 */
class CharacterFactionAISystem(initial: CharacterFactionAISnapshot = CharacterFactionAISnapshot()) {
    private val civilians = linkedMapOf<String, CivilianSafetyState>().apply {
        initial.civilians.forEach { put(it.characterId, it) }
    }

    fun registerCivilian(
        scene: GameObjectScene,
        characterId: String,
        panicRadius: Float = 22f,
        fleeDistance: Float = 24f
    ): CivilianSafetyState {
        val character = scene.find(characterId) ?: error("Civilian does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        require(characterId !in civilians)
        return CivilianSafetyState(characterId, panicRadius, fleeDistance).also { civilians[characterId] = it }
    }

    fun unregister(characterId: String): Boolean = civilians.remove(characterId) != null
    fun state(characterId: String): CivilianSafetyState? = civilians[characterId]
    fun snapshot() = CharacterFactionAISnapshot(civilians.values.toList())

    /**
     * Run once per world tick. Hostile combatants are bucketed spatially, avoiding a full
     * all-pairs scan when hundreds or thousands of civilians are registered.
     */
    fun advance(
        scene: GameObjectScene,
        teams: TeamSystem,
        movement: PopulationMovementSystem,
        deltaSeconds: Float
    ): CharacterFactionAIUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..2f)
        val events = mutableListOf<String>()
        if (civilians.isEmpty() || deltaSeconds == 0f)
            return CharacterFactionAIUpdate(snapshot(), events, civilians.values.count { it.fleeing })

        val maxRadius = civilians.values.maxOf { it.panicRadius }
        val cellSize = maxRadius.coerceAtLeast(4f)
        data class Cell(val x: Int, val z: Int)
        val combatants = scene.all().filter {
            it.active && it.type == GameObjectType.CHARACTER && it.character != null && teams.teamOf(it.id) != null
        }
        val buckets = HashMap<Cell, MutableList<GameObject>>()
        combatants.forEach { obj ->
            val p = obj.transform.position
            val cell = Cell(floor(p.x / cellSize).toInt(), floor(p.z / cellSize).toInt())
            buckets.getOrPut(cell) { mutableListOf() }.add(obj)
        }
        val movementIds = movement.agents().asSequence().map { it.objectId }.toHashSet()

        civilians.values.toList().forEach { old ->
            val civilian = scene.find(old.characterId)
            if (civilian == null || !civilian.active || civilian.character == null) {
                civilians.remove(old.characterId)
                return@forEach
            }
            if (old.characterId !in movementIds) movement.registerResident(old.characterId)
            val nextCooldown = (old.decisionCooldown - deltaSeconds).coerceAtLeast(0f)
            val p = civilian.transform.position
            val center = Cell(floor(p.x / cellSize).toInt(), floor(p.z / cellSize).toInt())
            val nearby = mutableListOf<Pair<GameObject, Float>>()
            val reach = kotlin.math.ceil(old.panicRadius / cellSize).toInt()
            for (dx in -reach..reach) for (dz in -reach..reach) {
                buckets[Cell(center.x + dx, center.z + dz)]?.forEach { hostile ->
                    if (teams.areHostile(old.characterId, hostile.id)) {
                        val hp = hostile.transform.position
                        val x = hp.x - p.x
                        val z = hp.z - p.z
                        val distance = sqrt(x * x + z * z)
                        if (distance <= old.panicRadius) nearby += hostile to distance
                    }
                }
            }
            if (nearby.isNotEmpty() && nextCooldown <= 0f) {
                var fleeX = 0f
                var fleeZ = 0f
                nearby.forEach { (threat, distance) ->
                    val tp = threat.transform.position
                    val dx = p.x - tp.x
                    val dz = p.z - tp.z
                    val length = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                    val weight = (1f - distance / old.panicRadius).coerceAtLeast(0.05f)
                    fleeX += dx / length * weight
                    fleeZ += dz / length * weight
                }
                val magnitude = sqrt(fleeX * fleeX + fleeZ * fleeZ).coerceAtLeast(0.001f)
                val destination = Float3(
                    p.x + fleeX / magnitude * old.fleeDistance,
                    p.y,
                    p.z + fleeZ / magnitude * old.fleeDistance
                )
                movement.setDestination(old.characterId, destination)
                val threatIds = nearby.sortedBy { it.second }.take(16).map { it.first.id }
                if (!old.fleeing || threatIds != old.lastThreatIds)
                    events += "CIVILIAN_EVACUATING:${old.characterId}:${threatIds.joinToString(",")}"
                civilians[old.characterId] = old.copy(decisionCooldown = 1.5f, fleeing = true, lastThreatIds = threatIds)
            } else if (nearby.isEmpty() && old.fleeing && nextCooldown <= 0f) {
                movement.clearDestination(old.characterId)
                civilians[old.characterId] = old.copy(decisionCooldown = 3f, fleeing = false, lastThreatIds = emptyList())
                events += "CIVILIAN_SAFE:${old.characterId}"
            } else {
                civilians[old.characterId] = old.copy(decisionCooldown = nextCooldown)
            }
        }
        return CharacterFactionAIUpdate(snapshot(), events, civilians.values.count { it.fleeing })
    }
}
