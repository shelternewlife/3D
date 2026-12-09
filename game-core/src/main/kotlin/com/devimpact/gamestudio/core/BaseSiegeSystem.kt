package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
enum class BaseSiegePhase { SECURE, CONTESTED, UNDER_SIEGE, BREACHED, OVERRUN }

@Serializable
data class BaseSiegeConfig(
    val id: String,
    val attackerTeamId: String,
    val defenderTeamId: String,
    val pressureRadius: Float = 75f,
    val pressurePerAttackerSecond: Float = 4f,
    val pressureDecayPerSecond: Float = 1.5f,
    val overrunThreshold: Float = 100f
) {
    init {
        require(id.isNotBlank() && attackerTeamId.isNotBlank() && defenderTeamId.isNotBlank())
        require(attackerTeamId != defenderTeamId)
        require(pressureRadius.isFinite() && pressureRadius > 0f)
        require(pressurePerAttackerSecond.isFinite() && pressurePerAttackerSecond >= 0f)
        require(pressureDecayPerSecond.isFinite() && pressureDecayPerSecond >= 0f)
        require(overrunThreshold.isFinite() && overrunThreshold > 0f)
    }
}

@Serializable
data class BaseSiegeState(
    val id: String,
    val base: DefenseBase,
    val attackerTeamId: String,
    val defenderTeamId: String,
    val pressure: Float = 0f,
    val phase: BaseSiegePhase = BaseSiegePhase.SECURE,
    val breachedAttackerIds: Set<String> = emptySet(),
    val lastKnownAttackerPositions: Map<String, Float3> = emptyMap(),
    val elapsedSeconds: Float = 0f
) {
    init {
        require(id.isNotBlank() && pressure.isFinite() && pressure >= 0f)
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
    }
}

@Serializable
data class BaseSiegeEvent(
    val type: String,
    val siegeId: String,
    val attackerId: String? = null,
    val structureId: String? = null,
    val pressure: Float,
    val position: Float3? = null,
    val message: String
)

data class BaseSiegeUpdate(val state: BaseSiegeState, val events: List<BaseSiegeEvent>)

object BaseSiegeSystem {
    fun begin(
        scene: GameObjectScene,
        teams: TeamSystem,
        base: DefenseBase,
        config: BaseSiegeConfig
    ): BaseSiegeState {
        require(scene.find(base.rootObjectId) != null) { "Base root is missing from the scene." }
        require(teams.team(config.attackerTeamId) != null && teams.team(config.defenderTeamId) != null)
        teams.assign(scene, base.rootObjectId, config.defenderTeamId)
        require(teams.relationForTeams(config.attackerTeamId, config.defenderTeamId) == TeamRelation.HOSTILE) {
            "A siege requires hostile attacker and defender teams."
        }
        return BaseSiegeState(config.id, base, config.attackerTeamId, config.defenderTeamId)
    }

    /** Apply structural damage only when the attacking object belongs to the hostile siege faction. */
    fun attackStructure(
        scene: GameObjectScene,
        teams: TeamSystem,
        state: BaseSiegeState,
        attackerObjectId: String,
        structureId: String,
        damage: Float
    ): BaseSiegeUpdate {
        require(damage.isFinite() && damage > 0f)
        require(teams.teamOf(attackerObjectId)?.id == state.attackerTeamId) { "Attacker is not a member of the siege team." }
        require(teams.areHostile(attackerObjectId, state.base.rootObjectId)) { "Attacker is not hostile to this base." }
        val before = state.base.structures.firstOrNull { it.id == structureId }
            ?: error("Unknown defensive structure.")
        val base = DefenseConstructionSystem.applyDamage(scene, state.base, structureId, damage)
        val after = base.structures.first { it.id == structureId }
        val events = if (!before.destroyed && after.destroyed) listOf(
            BaseSiegeEvent("DEFENSE_BREACHED", state.id, attackerObjectId, structureId,
                state.pressure, message = "A defensive structure has been destroyed.")
        ) else emptyList()
        return BaseSiegeUpdate(state.copy(base = base,
            phase = if (events.isNotEmpty()) BaseSiegePhase.BREACHED else state.phase), events)
    }

    /**
     * Tracks hostile units around the base and detects actual perimeter crossings.
     * Positions are base-local, matching DefenseBaseConfig.origin-relative construction coordinates.
     */
    fun update(
        scene: GameObjectScene,
        teams: TeamSystem,
        state: BaseSiegeState,
        attackerPositions: Map<String, Float3>,
        deltaSeconds: Float,
        config: BaseSiegeConfig
    ): BaseSiegeUpdate {
        require(config.id == state.id && config.attackerTeamId == state.attackerTeamId &&
            config.defenderTeamId == state.defenderTeamId) { "Siege configuration does not match state." }
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..1f)
        require(attackerPositions.values.all { listOf(it.x, it.y, it.z).all(Float::isFinite) })
        val halfWidth = state.base.config.width / 2f
        val halfDepth = state.base.config.depth / 2f
        val radiusSquared = config.pressureRadius * config.pressureRadius
        val activeAttackers = attackerPositions.filter { (id, _) ->
            scene.find(id)?.active == true && teams.teamOf(id)?.id == state.attackerTeamId &&
                teams.areHostile(id, state.base.rootObjectId)
        }
        val nearbyCount = activeAttackers.values.count { p ->
            val x = p.x - state.base.config.origin.x
            val z = p.z - state.base.config.origin.z
            x * x + z * z <= radiusSquared
        }
        val pressure = if (nearbyCount > 0)
            (state.pressure + config.pressurePerAttackerSecond * nearbyCount * deltaSeconds)
                .coerceAtMost(config.overrunThreshold)
        else (state.pressure - config.pressureDecayPerSecond * deltaSeconds).coerceAtLeast(0f)

        val events = mutableListOf<BaseSiegeEvent>()
        val breached = state.breachedAttackerIds.toMutableSet()
        activeAttackers.forEach { (id, position) ->
            if (id in breached) return@forEach
            val previous = state.lastKnownAttackerPositions[id] ?: return@forEach
            val localX = position.x - state.base.config.origin.x
            val localZ = position.z - state.base.config.origin.z
            val inside = abs(localX) < halfWidth && abs(localZ) < halfDepth
            val wasOutside = abs(previous.x - state.base.config.origin.x) >= halfWidth ||
                abs(previous.z - state.base.config.origin.z) >= halfDepth
            if (inside && wasOutside && hasPerimeterOpening(state.base, localX, localZ, halfWidth, halfDepth)) {
                breached += id
                events += BaseSiegeEvent("INTRUDER_ENTERED_BASE", state.id, id, pressure = pressure,
                    position = position, message = "Hostile unit crossed an opening in the defensive perimeter.")
            }
        }
        val phase = when {
            breached.isNotEmpty() && pressure >= config.overrunThreshold -> BaseSiegePhase.OVERRUN
            breached.isNotEmpty() -> BaseSiegePhase.BREACHED
            pressure >= config.overrunThreshold -> BaseSiegePhase.OVERRUN
            pressure > 0f -> BaseSiegePhase.UNDER_SIEGE
            else -> BaseSiegePhase.SECURE
        }
        if (state.phase != phase) {
            events += BaseSiegeEvent("SIEGE_PHASE_CHANGED", state.id, pressure = pressure,
                message = "Base siege phase changed to $phase.")
        }
        val next = state.copy(pressure = pressure, phase = phase, breachedAttackerIds = breached,
            lastKnownAttackerPositions = activeAttackers, elapsedSeconds = state.elapsedSeconds + deltaSeconds)
        return BaseSiegeUpdate(next, events)
    }

    private fun hasPerimeterOpening(
        base: DefenseBase,
        localX: Float,
        localZ: Float,
        halfWidth: Float,
        halfDepth: Float
    ): Boolean {
        val structures = base.structures
        fun destroyed(idSuffix: String) = structures.any { it.id.endsWith(idSuffix) && it.destroyed }
        // The gate is centered on the positive-Z side; the two adjacent wall sections are separate.
        if (localZ >= 0f && abs(localX) <= base.config.gateWidth / 2f) {
            val gate = structures.firstOrNull { it.kind == DefenseStructureKind.GATE }
            if (gate == null || gate.destroyed || gate.gateOpen) return true
        }
        if (localZ <= -halfDepth + 1.5f && destroyed("north-wall")) return true
        if (localX <= -halfWidth + 1.5f && destroyed("west-wall")) return true
        if (localX >= halfWidth - 1.5f && destroyed("east-wall")) return true
        if (localZ >= halfDepth - 1.5f) {
            if (localX < -base.config.gateWidth / 2f && destroyed("front-west-wall")) return true
            if (localX > base.config.gateWidth / 2f && destroyed("front-east-wall")) return true
        }
        return false
    }
}

/** Team-level diplomacy lookup used when validating a siege before assigning scene ownership. */
fun TeamSystem.relationForTeams(firstTeamId: String, secondTeamId: String): TeamRelation {
    require(team(firstTeamId) != null && team(secondTeamId) != null)
    if (firstTeamId == secondTeamId) return TeamRelation.ALLIED
    val key = if (firstTeamId < secondTeamId) "$firstTeamId|$secondTeamId" else "$secondTeamId|$firstTeamId"
    return snapshot().relations[key] ?: TeamRelation.NEUTRAL
}
