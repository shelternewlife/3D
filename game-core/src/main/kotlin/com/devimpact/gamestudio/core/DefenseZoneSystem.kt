package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

@Serializable
enum class DefenseZoneRole { PERIMETER, GATE, WATCHTOWER, RESERVE, MEDICAL, COMMAND, GENERAL }

@Serializable
data class DefenseZoneConfig(
    val id: String, val name: String, val center: Float3, val size: Float3,
    val capacity: Int, val priority: Int = 0, val role: DefenseZoneRole = DefenseZoneRole.GENERAL
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(listOf(center.x, center.y, center.z, size.x, size.y, size.z).all(Float::isFinite))
        require(size.x > 0f && size.y > 0f && size.z > 0f && capacity in 1..512 && priority in -100..100)
    }
}

@Serializable
data class DefenseZone(val config: DefenseZoneConfig, val baseId: String, val defenderTeamId: String) {
    val id: String get() = config.id
    fun contains(p: Float3): Boolean =
        abs(p.x - config.center.x) <= config.size.x / 2f &&
        abs(p.y - config.center.y) <= config.size.y / 2f &&
        abs(p.z - config.center.z) <= config.size.z / 2f
}

@Serializable
data class DefenseZoneState(
    val base: DefenseBase, val defenderTeamId: String, val zones: List<DefenseZone> = emptyList(),
    val assignments: Map<String, String> = emptyMap(), val occupants: Map<String, Set<String>> = emptyMap()
) {
    init {
        require(defenderTeamId.isNotBlank())
        require(zones.map { it.id }.distinct().size == zones.size)
        require(assignments.values.all { id -> zones.any { it.id == id } })
    }
}

@Serializable
data class DefenseZoneEvent(val type: String, val zoneId: String, val unitId: String? = null, val message: String)

data class DefenseZoneUpdate(val state: DefenseZoneState, val events: List<DefenseZoneEvent>)

/** Capacity-limited defensive assignments reconciled against live scene transforms. */
object DefenseZoneSystem {
    fun create(scene: GameObjectScene, teams: TeamSystem, base: DefenseBase, defenderTeamId: String): DefenseZoneState {
        require(scene.find(base.rootObjectId) != null) { "Defensive base root is missing." }
        require(teams.team(defenderTeamId) != null) { "Defender team does not exist." }
        teams.assign(scene, base.rootObjectId, defenderTeamId)
        return DefenseZoneState(base, defenderTeamId)
    }

    fun addZone(scene: GameObjectScene, state: DefenseZoneState, config: DefenseZoneConfig): DefenseZoneState {
        require(scene.find(state.base.rootObjectId) != null)
        require(state.zones.none { it.id == config.id }) { "Zone ID must be unique." }
        val dx = abs(config.center.x - state.base.config.origin.x)
        val dz = abs(config.center.z - state.base.config.origin.z)
        require(dx + config.size.x / 2f <= state.base.config.width / 2f &&
            dz + config.size.z / 2f <= state.base.config.depth / 2f) { "Zone must fit inside the base perimeter." }
        val zone = DefenseZone(config, state.base.id, state.defenderTeamId)
        return state.copy(zones = state.zones + zone, occupants = state.occupants + (zone.id to emptySet()))
    }

    fun assignUnit(scene: GameObjectScene, teams: TeamSystem, state: DefenseZoneState,
        unitId: String, zoneId: String): DefenseZoneUpdate {
        val unit = scene.find(unitId) ?: error("Assigned unit is missing.")
        require(unit.active) { "Inactive units cannot be assigned." }
        require(teams.teamOf(unitId)?.id == state.defenderTeamId) { "Only defenders can be assigned." }
        val zone = state.zones.firstOrNull { it.id == zoneId } ?: error("Unknown defensive zone.")
        val current = state.assignments[unitId]
        if (current == zoneId) return DefenseZoneUpdate(state, emptyList())
        val count = state.assignments.count { (id, assigned) -> id != unitId && assigned == zoneId }
        require(count < zone.config.capacity) { "Defensive zone is at capacity." }
        val assignments = state.assignments.toMutableMap().apply { put(unitId, zoneId) }
        val occupants = state.occupants.toMutableMap()
        current?.let { old -> occupants[old] = occupants[old].orEmpty() - unitId }
        val events = mutableListOf<DefenseZoneEvent>()
        if (current != null) events += DefenseZoneEvent("UNIT_REASSIGNED", current, unitId, "Unit reassigned from another zone.")
        events += DefenseZoneEvent("UNIT_ASSIGNED", zoneId, unitId, "Unit assigned to " + zone.config.name + " (" + zone.config.role + ").")
        return DefenseZoneUpdate(state.copy(assignments = assignments, occupants = occupants), events)
    }

    fun releaseUnit(state: DefenseZoneState, unitId: String): DefenseZoneUpdate {
        val zoneId = state.assignments[unitId] ?: return DefenseZoneUpdate(state, emptyList())
        val occupants = state.occupants.toMutableMap().apply { put(zoneId, get(zoneId).orEmpty() - unitId) }
        return DefenseZoneUpdate(state.copy(assignments = state.assignments - unitId, occupants = occupants),
            listOf(DefenseZoneEvent("UNIT_RELEASED", zoneId, unitId, "Unit removed from defensive assignment.")))
    }

    /** Distributes every unassigned active defender to the nearest zone with available capacity. */
    fun autoDistribute(scene: GameObjectScene, teams: TeamSystem, state: DefenseZoneState): DefenseZoneUpdate {
        require(state.zones.isNotEmpty()) { "Create a defensive zone before distribution." }
        val assignments = state.assignments.toMutableMap()
        val counts = state.zones.associate { z -> z.id to assignments.values.count { it == z.id } }.toMutableMap()
        val events = mutableListOf<DefenseZoneEvent>()
        val units = teams.members(scene, state.defenderTeamId)
            .filter { it.id != state.base.rootObjectId && it.id !in assignments }.sortedBy { it.id }
        for (unit in units) {
            val p = unit.transform.position
            val chosen = state.zones.asSequence().filter { (counts[it.id] ?: 0) < it.config.capacity }
                .sortedWith(compareBy<DefenseZone> {
                    val x = p.x - it.config.center.x
                    val y = p.y - it.config.center.y
                    val z = p.z - it.config.center.z
                    sqrt(x * x + y * y + z * z)
                }.thenByDescending { it.config.priority }.thenBy { it.id }).firstOrNull() ?: continue
            assignments[unit.id] = chosen.id
            counts[chosen.id] = counts.getValue(chosen.id) + 1
            events += DefenseZoneEvent("UNIT_ASSIGNED", chosen.id, unit.id,
                "Unit automatically distributed to " + chosen.config.name + ".")
        }
        return DefenseZoneUpdate(state.copy(assignments = assignments), events)
    }

    /** Reconciles assignments and reports actual entry/exit using each unit's world position. */
    fun update(scene: GameObjectScene, teams: TeamSystem, state: DefenseZoneState): DefenseZoneUpdate {
        val valid = state.assignments.filter { (id, zoneId) ->
            val unit = scene.find(id)
            unit != null && unit.active && teams.teamOf(id)?.id == state.defenderTeamId &&
                state.zones.any { it.id == zoneId }
        }
        val occupants = state.zones.associate { zone ->
            zone.id to valid.filter { it.value == zone.id }.keys
                .filter { id -> zone.contains(scene.find(id)!!.transform.position) }.toSet()
        }
        val events = mutableListOf<DefenseZoneEvent>()
        for (zone in state.zones) {
            val before = state.occupants[zone.id].orEmpty()
            val after = occupants[zone.id].orEmpty()
            (after - before).sorted().forEach { id ->
                events += DefenseZoneEvent("UNIT_ENTERED_ZONE", zone.id, id, "Assigned unit entered " + zone.config.name + ".")
            }
            (before - after).sorted().forEach { id ->
                events += DefenseZoneEvent("UNIT_LEFT_ZONE", zone.id, id, "Assigned unit left " + zone.config.name + ".")
            }
        }
        (state.assignments.keys - valid.keys).sorted().forEach { id ->
            events += DefenseZoneEvent("UNIT_ASSIGNMENT_INVALIDATED", state.assignments.getValue(id), id,
                "Assignment removed because the unit is inactive or no longer a defender.")
        }
        return DefenseZoneUpdate(state.copy(assignments = valid, occupants = occupants), events)
    }

    fun assignedUnits(state: DefenseZoneState, zoneId: String): Set<String> {
        require(state.zones.any { it.id == zoneId })
        return state.assignments.filterValues { it == zoneId }.keys
    }

    fun occupancy(state: DefenseZoneState, zoneId: String): Int {
        require(state.zones.any { it.id == zoneId })
        return state.occupants[zoneId].orEmpty().size
    }
}
