package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable enum class InfantryTacticalMode { ASSAULT, DEFEND, RETREAT }
@Serializable enum class InfantryTacticalPhase { APPROACHING, CLEARING, SECURING, HOLDING, SECURED, WITHDRAWN }

@Serializable data class InfantryTacticalSite(
    val id: String, val position: Float3, val radius: Float = 8f, val captureSeconds: Float = 5f,
    val ownerTeamId: String? = null, val capturingTeamId: String? = null, val captureProgressSeconds: Float = 0f
) {
    init {
        require(id.isNotBlank() && listOf(position.x, position.y, position.z, radius, captureSeconds, captureProgressSeconds).all { it.isFinite() })
        require(radius in 1f..250f && captureSeconds in 0.5f..600f && captureProgressSeconds >= 0f)
        require(ownerTeamId?.isNotBlank() != false && capturingTeamId?.isNotBlank() != false)
    }
}
@Serializable data class InfantryTacticalOperation(
    val id: String, val squadId: String, val siteId: String, val teamId: String,
    val mode: InfantryTacticalMode, val phase: InfantryTacticalPhase,
    val retreatPosition: Float3? = null, val elapsedSeconds: Float = 0f
) {
    init {
        require(id.isNotBlank() && squadId.isNotBlank() && siteId.isNotBlank() && teamId.isNotBlank())
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
        retreatPosition?.let { require(listOf(it.x, it.y, it.z).all(Float::isFinite)) }
    }
}
@Serializable data class InfantryTacticalSnapshot(
    val sites: List<InfantryTacticalSite> = emptyList(),
    val operations: List<InfantryTacticalOperation> = emptyList()
) {
    init {
        require(sites.map { it.id }.distinct().size == sites.size)
        require(operations.map { it.id }.distinct().size == operations.size)
    }
}
data class InfantryTacticalAdvanceResult(
    val snapshot: InfantryTacticalSnapshot, val battleState: WeaponBattleState,
    val weaponEvents: List<WeaponEvent>, val events: List<String>
)

/** Objective assault, perimeter defense, retreat and capture logic driven by live scene combat. */
class InfantryTacticalSystem(
    initial: InfantryTacticalSnapshot = InfantryTacticalSnapshot(),
    private val squads: InfantrySquadSystem,
    private val cover: InfantryCoverSystem = InfantryCoverSystem()
) {
    private val sites = linkedMapOf<String, InfantryTacticalSite>().apply { initial.sites.forEach { put(it.id, it) } }
    private val operations = linkedMapOf<String, InfantryTacticalOperation>().apply { initial.operations.forEach { put(it.id, it) } }
    fun sites() = sites.values.toList()
    fun site(id: String) = sites[id]
    fun operation(id: String) = operations[id]
    fun snapshot() = InfantryTacticalSnapshot(sites.values.toList(), operations.values.toList())

    fun createSite(id: String, position: Float3, radius: Float = 8f, captureSeconds: Float = 5f,
                   ownerTeamId: String? = null): InfantryTacticalSite {
        require(id !in sites) { "Tactical site ID already exists." }
        return InfantryTacticalSite(id, position, radius, captureSeconds, ownerTeamId).also { sites[id] = it }
    }

    fun issueAssault(id: String, squadId: String, siteId: String): InfantryTacticalOperation {
        val squad = squads.squad(squadId) ?: error("Squad not found.")
        val site = sites[siteId] ?: error("Tactical site not found.")
        require(id !in operations) { "Operation ID already exists." }
        squads.move(squadId, site.position)
        return InfantryTacticalOperation(id, squadId, siteId, squad.teamId, InfantryTacticalMode.ASSAULT,
            InfantryTacticalPhase.APPROACHING).also { operations[id] = it }
    }

    fun issueDefense(id: String, squadId: String, siteId: String): InfantryTacticalOperation {
        val squad = squads.squad(squadId) ?: error("Squad not found.")
        val site = sites[siteId] ?: error("Tactical site not found.")
        require(id !in operations) { "Operation ID already exists." }
        squads.move(squadId, site.position)
        return InfantryTacticalOperation(id, squadId, siteId, squad.teamId, InfantryTacticalMode.DEFEND,
            InfantryTacticalPhase.APPROACHING).also { operations[id] = it }
    }

    fun issueRetreat(scene: GameObjectScene, id: String, squadId: String, siteId: String,
                     safePosition: Float3): InfantryTacticalOperation {
        val squad = squads.squad(squadId) ?: error("Squad not found.")
        require(sites.containsKey(siteId)) { "Tactical site not found." }
        require(listOf(safePosition.x, safePosition.y, safePosition.z).all(Float::isFinite))
        require(id !in operations) { "Operation ID already exists." }
        squad.members.forEach { cover.leaveCover(scene, it.characterId) }
        squads.retreat(squadId, safePosition)
        return InfantryTacticalOperation(id, squadId, siteId, squad.teamId, InfantryTacticalMode.RETREAT,
            InfantryTacticalPhase.APPROACHING, safePosition).also { operations[id] = it }
    }

    fun advance(scene: GameObjectScene, teams: TeamSystem, battleState: WeaponBattleState,
                deltaSeconds: Float): InfantryTacticalAdvanceResult {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        val squadTick = squads.advance(scene, teams, battleState, deltaSeconds)
        val coverTick = cover.advance(scene, deltaSeconds)
        var battle = squadTick.battleState
        val events = (squadTick.events + coverTick.events).toMutableList()
        val weaponEvents = squadTick.weaponEvents.toMutableList()

        operations.values.toList().forEach { old ->
            var op = operations[old.id] ?: return@forEach
            val squad = squads.squad(op.squadId)
            val site = sites[op.siteId]
            if (squad == null || site == null) {
                operations.remove(op.id); events += "TACTICAL_OPERATION_INVALID:" + op.id; return@forEach
            }
            val living = squad.members.mapNotNull { member ->
                scene.find(member.characterId)?.takeIf { it.active && it.character != null &&
                    battle.health[member.characterId]?.eliminated != true }
            }
            if (living.isEmpty()) {
                if (op.mode == InfantryTacticalMode.RETREAT) op = op.copy(phase = InfantryTacticalPhase.WITHDRAWN)
                operations[op.id] = op
                events += "TACTICAL_SQUAD_UNAVAILABLE:" + op.squadId
                return@forEach
            }
            val hostiles = teams.allTeams().flatMap { teams.members(scene, it.id) }.filter { target ->
                target.active && teams.areHostile(living.first().id, target.id) &&
                    distanceXZ(target.transform.position, site.position) <= site.radius &&
                    battle.health[target.id]?.eliminated != true
            }
            when (op.mode) {
                InfantryTacticalMode.ASSAULT -> {
                    val arrived = living.all { distanceXZ(it.transform.position, site.position) <= site.radius }
                    if (op.phase == InfantryTacticalPhase.APPROACHING && arrived) {
                        squads.attack(op.squadId); op = op.copy(phase = InfantryTacticalPhase.CLEARING)
                        events += "ASSAULT_REACHED:" + site.id
                    }
                    if (op.phase == InfantryTacticalPhase.CLEARING || op.phase == InfantryTacticalPhase.SECURING) {
                        if (hostiles.isNotEmpty()) {
                            op = op.copy(phase = InfantryTacticalPhase.CLEARING, elapsedSeconds = 0f)
                            sites[site.id] = sites.getValue(site.id).copy(capturingTeamId = null, captureProgressSeconds = 0f)
                        } else {
                            val current = sites.getValue(site.id)
                            val progress = (if (current.capturingTeamId == op.teamId) current.captureProgressSeconds else 0f) + deltaSeconds
                            sites[site.id] = current.copy(capturingTeamId = op.teamId, captureProgressSeconds = progress)
                            op = op.copy(phase = InfantryTacticalPhase.SECURING, elapsedSeconds = op.elapsedSeconds + deltaSeconds)
                            if (progress >= current.captureSeconds) {
                                sites[site.id] = sites.getValue(site.id).copy(ownerTeamId = op.teamId,
                                    capturingTeamId = null, captureProgressSeconds = 0f)
                                squads.hold(op.squadId); op = op.copy(phase = InfantryTacticalPhase.SECURED)
                                events += "SITE_CAPTURED:" + site.id + ":" + op.teamId
                            }
                        }
                    }
                }
                InfantryTacticalMode.DEFEND -> {
                    val arrived = living.all { distanceXZ(it.transform.position, site.position) <= site.radius }
                    if (op.phase == InfantryTacticalPhase.APPROACHING && arrived) {
                        squads.hold(op.squadId); op = op.copy(phase = InfantryTacticalPhase.HOLDING)
                        events += "DEFENSE_POSITION_ESTABLISHED:" + site.id
                    }
                    if (op.phase == InfantryTacticalPhase.HOLDING) {
                        if (hostiles.isNotEmpty()) {
                            squads.attack(op.squadId); op = op.copy(phase = InfantryTacticalPhase.CLEARING)
                            events += "DEFENSE_CONTACT:" + site.id
                        } else {
                            if (squads.squad(op.squadId)?.order != InfantryOrder.HOLD) squads.hold(op.squadId)
                            val threat = teams.selectTargets(scene, living.first().id, battle.health, site.radius * 3f, 8)
                                .firstOrNull()?.let { scene.find(it.objectId)?.transform?.position }
                            if (threat != null) living.forEach { soldier ->
                                if (cover.assignment(soldier.id) == null) runCatching {
                                    cover.takeCover(scene, soldier.id, threat, site.radius * 2f)
                                }
                            }
                        }
                    } else if (op.phase == InfantryTacticalPhase.CLEARING && hostiles.isEmpty()) {
                        squads.hold(op.squadId); op = op.copy(phase = InfantryTacticalPhase.HOLDING)
                        events += "DEFENSE_CONTACT_CLEARED:" + site.id
                    }
                }
                InfantryTacticalMode.RETREAT -> {
                    val safe = op.retreatPosition ?: site.position
                    if (living.all { distanceXZ(it.transform.position, safe) <= 1.5f }) {
                        living.forEach { cover.leaveCover(scene, it.id) }
                        squads.hold(op.squadId)
                        if (op.phase != InfantryTacticalPhase.WITHDRAWN) {
                            op = op.copy(phase = InfantryTacticalPhase.WITHDRAWN)
                            events += "SQUAD_WITHDRAWN:" + op.squadId
                        }
                    }
                }
            }
            operations[op.id] = op
        }
        return InfantryTacticalAdvanceResult(snapshot(), battle, weaponEvents, events)
    }

    private fun distanceXZ(a: Float3, b: Float3): Float {
        val x = a.x - b.x; val z = a.z - b.z
        return sqrt(x * x + z * z)
    }
}
