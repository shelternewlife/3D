package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class TeamRelation { ALLIED, NEUTRAL, HOSTILE }

@Serializable
data class TeamDefinition(
    val id: String,
    val name: String,
    val color: Float3 = Float3(0.35f, 0.65f, 1f),
    val score: Int = 0
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(listOf(color.x, color.y, color.z).all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class TeamSystemSnapshot(
    val teams: List<TeamDefinition> = emptyList(),
    val memberships: Map<String, String> = emptyMap(),
    /** Each relation is stored once using lexicographically ordered team IDs. */
    val relations: Map<String, TeamRelation> = emptyMap()
) {
    init {
        require(teams.map { it.id }.distinct().size == teams.size)
        require(memberships.keys.all { it.isNotBlank() })
        require(memberships.values.all { id -> teams.any { it.id == id } })
    }
}

data class TargetCandidate(
    val objectId: String,
    val teamId: String,
    val distance: Float,
    val healthFraction: Float,
    val score: Float
)

/**
 * Runtime team/faction authority for a game scene.
 *
 * Membership and diplomacy are explicit; objects without a team are never implicitly hostile.
 * The snapshot is serializable so a game session can persist and restore its faction state.
 */
class TeamSystem(initial: TeamSystemSnapshot = TeamSystemSnapshot()) {
    private val teams = linkedMapOf<String, TeamDefinition>().apply {
        initial.teams.forEach { put(it.id, it) }
    }
    private val memberships = initial.memberships.toMutableMap()
    private val relations = initial.relations.toMutableMap()

    fun createTeam(id: String, name: String, color: Float3 = Float3(0.35f, 0.65f, 1f)): TeamDefinition {
        require(id.isNotBlank() && id !in teams) { "Team ID must be unique and non-blank." }
        return TeamDefinition(id, name, color).also { teams[id] = it }
    }

    fun removeTeam(teamId: String): Boolean {
        if (teams.remove(teamId) == null) return false
        memberships.entries.removeAll { it.value == teamId }
        relations.keys.removeAll { it.split('|').any { part -> part == teamId } }
        return true
    }

    fun team(teamId: String): TeamDefinition? = teams[teamId]
    fun allTeams(): List<TeamDefinition> = teams.values.toList()
    fun teamOf(objectId: String): TeamDefinition? = memberships[objectId]?.let(teams::get)

    fun assign(scene: GameObjectScene, objectId: String, teamId: String) {
        require(scene.find(objectId) != null) { "Cannot assign a missing scene object." }
        require(teamId in teams) { "Team does not exist." }
        memberships[objectId] = teamId
    }

    fun leave(objectId: String): Boolean = memberships.remove(objectId) != null

    fun members(scene: GameObjectScene, teamId: String): List<GameObject> {
        require(teamId in teams) { "Team does not exist." }
        return memberships.filterValues { it == teamId }.keys.mapNotNull(scene::find).filter { it.active }
    }

    fun setRelation(firstTeamId: String, secondTeamId: String, relation: TeamRelation) {
        require(firstTeamId in teams && secondTeamId in teams) { "Both teams must exist." }
        require(firstTeamId != secondTeamId) { "A team is always allied with itself." }
        relations[key(firstTeamId, secondTeamId)] = relation
    }

    fun relation(firstObjectId: String, secondObjectId: String): TeamRelation {
        val first = memberships[firstObjectId] ?: return TeamRelation.NEUTRAL
        val second = memberships[secondObjectId] ?: return TeamRelation.NEUTRAL
        if (first == second) return TeamRelation.ALLIED
        return relations[key(first, second)] ?: TeamRelation.NEUTRAL
    }

    fun areAllied(firstObjectId: String, secondObjectId: String): Boolean =
        relation(firstObjectId, secondObjectId) == TeamRelation.ALLIED

    fun areHostile(firstObjectId: String, secondObjectId: String): Boolean =
        relation(firstObjectId, secondObjectId) == TeamRelation.HOSTILE

    /** Returns active, registered hostile targets, ranked by distance and remaining health. */
    fun selectTargets(
        scene: GameObjectScene,
        observerId: String,
        registeredHealth: Map<String, WeaponHealth>,
        maximumRange: Float = 500f,
        maximumTargets: Int = 32
    ): List<TargetCandidate> {
        require(maximumRange.isFinite() && maximumRange > 0f)
        require(maximumTargets in 1..128)
        val observer = scene.find(observerId) ?: error("Observer object not found.")
        val observerTeam = memberships[observerId] ?: return emptyList()
        if (observerTeam !in teams) return emptyList()
        return registeredHealth.entries.mapNotNull { (targetId, health) ->
            if (targetId == observerId || health.eliminated || !areHostile(observerId, targetId)) return@mapNotNull null
            val target = scene.find(targetId) ?: return@mapNotNull null
            if (!target.active) return@mapNotNull null
            val dx = target.transform.position.x - observer.transform.position.x
            val dy = target.transform.position.y - observer.transform.position.y
            val dz = target.transform.position.z - observer.transform.position.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            if (!distance.isFinite() || distance <= 0.001f || distance > maximumRange) return@mapNotNull null
            val healthFraction = (health.current / health.maximum).coerceIn(0f, 1f)
            // Prefer nearer threats, with a small deterministic preference for already-damaged targets.
            val score = distance + healthFraction * maximumRange * 0.15f
            TargetCandidate(targetId, memberships.getValue(targetId), distance, healthFraction, score)
        }.sortedWith(compareBy<TargetCandidate> { it.score }.thenBy { it.objectId })
            .take(maximumTargets)
    }

    /**
     * Synchronizes team diplomacy into the vehicle AI allow-list, then runs the existing
     * weapon/turret simulation. Targets still must be registered in the vehicle battle state.
     */
    fun updateVehicleCombatAI(
        scene: GameObjectScene,
        vehicleId: String,
        deltaSeconds: Float,
        maximumTargets: Int = 32
    ): List<WeaponEvent> {
        val vehicle = scene.find(vehicleId)?.vehicle ?: error("Object is not a vehicle.")
        val loadout = vehicle.weaponLoadout ?: error("Vehicle has no installed weapons.")
        val candidates = selectTargets(scene, vehicleId, loadout.battleState.health,
            vehicle.combatAI?.engagementRange ?: 180f, maximumTargets)
        VehicleWeaponSystem.setHostileTargets(scene, vehicleId, candidates.map { it.objectId })
        return VehicleWeaponSystem.updateCombatAI(scene, vehicleId, deltaSeconds)
    }

    fun snapshot(): TeamSystemSnapshot = TeamSystemSnapshot(
        teams = teams.values.toList(),
        memberships = memberships.toMap(),
        relations = relations.toMap()
    )

    private fun key(first: String, second: String): String =
        if (first < second) "$first|$second" else "$second|$first"
}
