package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class InfantryTacticalAIState { IDLE, INVESTIGATING, ADVANCING, ENGAGING, TAKING_COVER, REGROUPING, RETREATING, WITHDRAWN }

@Serializable
data class InfantryTacticalAIConfig(
    val detectionRange: Float = 120f,
    val engagementRange: Float = 65f,
    val coverThreatRange: Float = 38f,
    val retreatHealthFraction: Float = 0.28f,
    val retreatCasualtyFraction: Float = 0.45f,
    val fallbackPosition: Float3 = Float3(),
    val regroupRadius: Float = 10f,
    val noContactHoldSeconds: Float = 3f
) {
    init {
        require(detectionRange.isFinite() && detectionRange in 1f..2000f)
        require(engagementRange.isFinite() && engagementRange in 1f..detectionRange)
        require(coverThreatRange.isFinite() && coverThreatRange in 1f..detectionRange)
        require(retreatHealthFraction.isFinite() && retreatHealthFraction in 0f..1f)
        require(retreatCasualtyFraction.isFinite() && retreatCasualtyFraction in 0f..1f)
        require(listOf(fallbackPosition.x, fallbackPosition.y, fallbackPosition.z).all(Float::isFinite))
        require(regroupRadius.isFinite() && regroupRadius in 1f..100f)
        require(noContactHoldSeconds.isFinite() && noContactHoldSeconds in 0f..120f)
    }
}

@Serializable
data class InfantryTacticalAIRecord(
    val squadId: String,
    val state: InfantryTacticalAIState = InfantryTacticalAIState.IDLE,
    val targetId: String? = null,
    val lastKnownTargetPosition: Float3? = null,
    val noContactSeconds: Float = 0f,
    val lastDecision: String = "INITIALIZED"
) {
    init {
        require(squadId.isNotBlank() && targetId?.isNotBlank() != false)
        require(noContactSeconds.isFinite() && noContactSeconds >= 0f)
        require(lastKnownTargetPosition == null || listOf(lastKnownTargetPosition.x, lastKnownTargetPosition.y, lastKnownTargetPosition.z).all(Float::isFinite))
    }
}

@Serializable
data class InfantryTacticalAISnapshot(
    val configurations: List<Pair<String, InfantryTacticalAIConfig>> = emptyList(),
    val records: List<InfantryTacticalAIRecord> = emptyList()
) {
    init {
        require(configurations.map { it.first }.distinct().size == configurations.size)
        require(records.map { it.squadId }.distinct().size == records.size)
    }
}

data class InfantryTacticalAIAdvanceResult(
    val snapshot: InfantryTacticalAISnapshot,
    val battleState: WeaponBattleState,
    val weaponEvents: List<WeaponEvent>,
    val events: List<String>
)

/**
 * Deterministic squad-level tactical decision loop.
 *
 * It evaluates faction-filtered contacts and squad casualties, chooses advance/engage/cover/
 * regroup/withdraw orders, and then executes the resulting squad movement and weapon orders.
 * Call once per simulation tick and retain the returned battle state.
 */
class InfantryTacticalAISystem(
    initial: InfantryTacticalAISnapshot = InfantryTacticalAISnapshot(),
    private val squads: InfantrySquadSystem,
    private val cover: InfantryCoverSystem = InfantryCoverSystem()
) {
    private val configurations = linkedMapOf<String, InfantryTacticalAIConfig>().apply {
        initial.configurations.forEach { put(it.first, it.second) }
    }
    private val records = linkedMapOf<String, InfantryTacticalAIRecord>().apply {
        initial.records.forEach { put(it.squadId, it) }
    }

    fun configure(squadId: String, config: InfantryTacticalAIConfig): InfantryTacticalAIRecord {
        require(squads.squad(squadId) != null) { "Squad not found." }
        configurations[squadId] = config
        return records.getOrPut(squadId) { InfantryTacticalAIRecord(squadId) }
    }

    fun record(squadId: String): InfantryTacticalAIRecord? = records[squadId]
    fun snapshot() = InfantryTacticalAISnapshot(
        configurations.entries.map { it.key to it.value },
        records.values.toList()
    )

    fun advance(
        scene: GameObjectScene,
        teams: TeamSystem,
        battleState: WeaponBattleState,
        deltaSeconds: Float
    ): InfantryTacticalAIAdvanceResult {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        var battle = battleState
        val events = mutableListOf<String>()

        squads.squads().forEach { squad ->
            val config = configurations[squad.id] ?: InfantryTacticalAIConfig()
            var record = records[squad.id] ?: InfantryTacticalAIRecord(squad.id)
            val members = squad.members.mapNotNull { member ->
                scene.find(member.characterId)?.takeIf { it.active && it.character != null }?.let { member to it }
            }
            if (members.isEmpty()) {
                records[squad.id] = record.copy(state = InfantryTacticalAIState.WITHDRAWN, targetId = null,
                    lastDecision = "SQUAD_UNAVAILABLE")
                events += "TACTICAL_AI_SQUAD_UNAVAILABLE:${squad.id}"
                return@forEach
            }

            val living = members.filter { (member, _) ->
                battle.health[member.characterId]?.eliminated != true
            }
            val casualtyFraction = 1f - living.size.toFloat() / squad.members.size.toFloat()
            val healthFractions = living.mapNotNull { (member, _) ->
                battle.health[member.characterId]?.let { health ->
                    if (health.maximum > 0f) health.current / health.maximum else null
                }
            }
            val averageHealth = if (healthFractions.isEmpty()) 1f else healthFractions.average().toFloat()
            val criticallyWeak = living.isNotEmpty() &&
                (averageHealth <= config.retreatHealthFraction || casualtyFraction >= config.retreatCasualtyFraction)

            if (record.state == InfantryTacticalAIState.RETREATING) {
                val reached = living.isEmpty() || living.all {
                    distanceXZ(it.second.transform.position, config.fallbackPosition) <= config.regroupRadius
                }
                if (reached) {
                    squads.hold(squad.id)
                    living.forEach { cover.leaveCover(scene, it.first.characterId) }
                    record = record.copy(state = InfantryTacticalAIState.WITHDRAWN, targetId = null,
                        lastDecision = "FALLBACK_REACHED")
                    events += "TACTICAL_AI_WITHDRAWAL_COMPLETE:${squad.id}"
                }
                records[squad.id] = record
                return@forEach
            }

            if (criticallyWeak) {
                living.forEach { cover.leaveCover(scene, it.first.characterId) }
                squads.retreat(squad.id, config.fallbackPosition)
                record = record.copy(state = InfantryTacticalAIState.RETREATING, targetId = null,
                    lastKnownTargetPosition = null, noContactSeconds = 0f, lastDecision = "CASUALTIES_OR_HEALTH_CRITICAL")
                records[squad.id] = record
                events += "TACTICAL_AI_WITHDRAW_ORDER:${squad.id}"
                return@forEach
            }

            val contacts = living.flatMap { (member, _) ->
                teams.selectTargets(scene, member.characterId, battle.health, config.detectionRange, 16)
            }.distinctBy { it.objectId }
                .sortedWith(compareBy<TargetCandidate> { it.score }.thenBy { it.objectId })
            val contact = contacts.firstOrNull()
            if (contact != null) {
                val target = scene.find(contact.objectId)
                if (target != null) {
                    val position = target.transform.position
                    val nearestDistance = living.minOf { distanceXZ(it.second.transform.position, position) }
                    record = record.copy(targetId = contact.objectId, lastKnownTargetPosition = position,
                        noContactSeconds = 0f)
                    when {
                        nearestDistance <= config.engagementRange -> {
                            squads.attack(squad.id, config.engagementRange)
                            record = record.copy(state = InfantryTacticalAIState.ENGAGING, lastDecision = "HOSTILE_IN_ENGAGEMENT_RANGE")
                            if (nearestDistance <= config.coverThreatRange) {
                                living.forEach { (_, soldier) ->
                                    if (cover.assignment(soldier.id) == null) {
                                        runCatching { cover.takeCover(scene, soldier.id, position, config.coverThreatRange) }
                                    }
                                }
                                record = record.copy(state = InfantryTacticalAIState.TAKING_COVER)
                            }
                        }
                        else -> {
                            living.forEach { cover.leaveCover(scene, it.first.characterId) }
                            squads.move(squad.id, position)
                            record = record.copy(state = InfantryTacticalAIState.ADVANCING, lastDecision = "CONTACT_OUTSIDE_ENGAGEMENT_RANGE")
                        }
                    }
                    events += "TACTICAL_AI_CONTACT:${squad.id}:${contact.objectId}"
                }
            } else {
                val elapsed = record.noContactSeconds + deltaSeconds
                record = record.copy(noContactSeconds = elapsed)
                if (elapsed >= config.noContactHoldSeconds &&
                    record.state in setOf(InfantryTacticalAIState.ENGAGING, InfantryTacticalAIState.TAKING_COVER, InfantryTacticalAIState.ADVANCING)) {
                    living.forEach { cover.leaveCover(scene, it.first.characterId) }
                    squads.hold(squad.id)
                    record = record.copy(state = InfantryTacticalAIState.REGROUPING, targetId = null,
                        lastDecision = "CONTACT_LOST_HOLD_POSITION")
                    events += "TACTICAL_AI_CONTACT_LOST:${squad.id}"
                } else if (record.state == InfantryTacticalAIState.IDLE) {
                    record = record.copy(lastDecision = "NO_HOSTILE_CONTACT")
                }
            }
            records[squad.id] = record
        }

        val squadTick = squads.advance(scene, teams, battle, deltaSeconds)
        battle = squadTick.battleState
        val coverTick = cover.advance(scene, deltaSeconds)
        events += squadTick.events
        events += coverTick.events
        return InfantryTacticalAIAdvanceResult(snapshot(), battle,
            squadTick.weaponEvents, events)
    }

    private fun distanceXZ(a: Float3, b: Float3): Float {
        val x = a.x - b.x
        val z = a.z - b.z
        return sqrt(x * x + z * z)
    }
}
