package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.floor
import kotlin.math.max

@Serializable
enum class BattleMatchPhase { SETUP, ACTIVE, FINISHED }

@Serializable
enum class BattleObjectiveKind { CONTROL_POINT, HEADQUARTERS, SUPPLY_DEPOT }

@Serializable
data class BattleObjective(
    val id: String,
    val name: String,
    val kind: BattleObjectiveKind,
    val position: Float3,
    val radius: Float = 12f,
    val ownerTeamId: String? = null,
    val capturingTeamId: String? = null,
    val captureProgress: Float = 0f,
    val contested: Boolean = false,
    val lastPresence: Map<String, Int> = emptyMap()
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(listOf(position.x, position.y, position.z, radius, captureProgress).all(Float::isFinite))
        require(radius in 1f..500f && captureProgress >= 0f)
        require(ownerTeamId?.isNotBlank() != false && capturingTeamId?.isNotBlank() != false)
        require(lastPresence.keys.all { it.isNotBlank() } && lastPresence.values.all { it >= 0 })
    }
}

@Serializable
data class BattleMatchConfig(
    val scoreToWin: Int = 500,
    val timeLimitSeconds: Float = 900f,
    val captureSeconds: Float = 12f,
    val neutralizeSeconds: Float = 8f,
    val pointsPerObjectiveSecond: Float = 1f
) {
    init {
        require(scoreToWin in 1..1_000_000)
        require(timeLimitSeconds.isFinite() && timeLimitSeconds in 1f..86400f)
        require(captureSeconds.isFinite() && captureSeconds in 0.5f..600f)
        require(neutralizeSeconds.isFinite() && neutralizeSeconds in 0.5f..600f)
        require(pointsPerObjectiveSecond.isFinite() && pointsPerObjectiveSecond in 0f..100f)
    }
}

@Serializable
data class BattleMatchSnapshot(
    val phase: BattleMatchPhase = BattleMatchPhase.SETUP,
    val config: BattleMatchConfig = BattleMatchConfig(),
    val objectives: List<BattleObjective> = emptyList(),
    val scores: Map<String, Int> = emptyMap(),
    val elapsedSeconds: Float = 0f,
    val winnerTeamId: String? = null,
    val scoreRemainders: Map<String, Float> = emptyMap()
) {
    init {
        require(objectives.map { it.id }.distinct().size == objectives.size)
        require(scores.keys.all { it.isNotBlank() } && scores.values.all { it >= 0 })
        require(scoreRemainders.keys.all { it.isNotBlank() } && scoreRemainders.values.all { it.isFinite() && it >= 0f && it < 1f })
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
        require(winnerTeamId?.isNotBlank() != false)
        require(phase == BattleMatchPhase.FINISHED || winnerTeamId == null)
    }
}

data class BattleMatchAdvanceResult(val snapshot: BattleMatchSnapshot, val events: List<String>)

/**
 * Live multi-team battle director: objective presence, contested zones, neutralization,
 * capture, objective scoring, time limit and victory resolution.
 */
class BattleObjectiveSystem(
    initial: BattleMatchSnapshot = BattleMatchSnapshot(),
    private val squads: InfantrySquadSystem? = null
) {
    private var phase = initial.phase
    private val config = initial.config
    private val objectives = linkedMapOf<String, BattleObjective>().apply { initial.objectives.forEach { put(it.id, it) } }
    private val scores = linkedMapOf<String, Int>().apply { putAll(initial.scores) }
    private val scoreRemainders = linkedMapOf<String, Float>().apply { putAll(initial.scoreRemainders) }
    private var elapsedSeconds = initial.elapsedSeconds
    private var winnerTeamId = initial.winnerTeamId

    fun phase() = phase
    fun objective(id: String) = objectives[id]
    fun objectives() = objectives.values.toList()
    fun score(teamId: String) = scores[teamId] ?: 0
    fun winner() = winnerTeamId
    fun snapshot() = BattleMatchSnapshot(phase, config, objectives.values.toList(), scores.toMap(),
        elapsedSeconds, winnerTeamId, scoreRemainders.toMap())

    fun addObjective(
        id: String, name: String, kind: BattleObjectiveKind, position: Float3,
        radius: Float = 12f, ownerTeamId: String? = null
    ): BattleObjective {
        require(phase == BattleMatchPhase.SETUP) { "Objectives can only be edited before the match starts." }
        require(id !in objectives) { "Objective ID already exists." }
        return BattleObjective(id, name, kind, position, radius, ownerTeamId).also { objectives[id] = it }
    }

    fun start(teams: TeamSystem) {
        require(phase == BattleMatchPhase.SETUP) { "Match has already started." }
        require(objectives.isNotEmpty()) { "A battle requires at least one objective." }
        require(teams.allTeams().size >= 2) { "A battle requires at least two teams." }
        objectives.values.forEach { objective ->
            require(objective.ownerTeamId == null || teams.team(objective.ownerTeamId) != null) {
                "Objective owner team does not exist."
            }
        }
        teams.allTeams().forEach {
            scores.putIfAbsent(it.id, 0)
            scoreRemainders.putIfAbsent(it.id, 0f)
        }
        phase = BattleMatchPhase.ACTIVE
    }

    /** Assign a real squad to move toward a selected objective. */
    fun orderSquadToObjective(squadId: String, objectiveId: String): InfantrySquad {
        require(phase == BattleMatchPhase.ACTIVE) { "Battle is not active." }
        val squadSystem = squads ?: error("No InfantrySquadSystem was supplied.")
        val objective = objectives[objectiveId] ?: error("Objective not found.")
        return squadSystem.move(squadId, objective.position)
    }

    fun advance(
        scene: GameObjectScene, teams: TeamSystem, battleState: WeaponBattleState, deltaSeconds: Float
    ): BattleMatchAdvanceResult {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        if (phase != BattleMatchPhase.ACTIVE || deltaSeconds == 0f) return BattleMatchAdvanceResult(snapshot(), emptyList())
        val events = mutableListOf<String>()
        elapsedSeconds = (elapsedSeconds + deltaSeconds).coerceAtMost(config.timeLimitSeconds)

        objectives.values.toList().forEach { old ->
            val presence = linkedMapOf<String, Int>()
            teams.allTeams().forEach { team ->
                val count = teams.members(scene, team.id).count { character ->
                    character.type == GameObjectType.CHARACTER &&
                        battleState.health[character.id]?.eliminated != true &&
                        distanceSquaredXZ(character.transform.position, old.position) <= old.radius * old.radius
                }
                if (count > 0) presence[team.id] = count
            }
            val occupying = presence.keys.toList()
            val contested = occupying.indices.any { i ->
                (i + 1 until occupying.size).any { j ->
                    val first = teams.members(scene, occupying[i]).firstOrNull()
                    val second = teams.members(scene, occupying[j]).firstOrNull()
                    first != null && second != null && teams.areHostile(first.id, second.id)
                }
            }
            var next = old.copy(lastPresence = presence, contested = contested)

            if (contested) {
                if (!old.contested) events += "OBJECTIVE_CONTESTED:${old.id}"
            } else {
                val controllingTeam = presence.entries.maxWithOrNull(
                    compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
                )?.key
                if (controllingTeam != null) {
                    if (old.ownerTeamId != controllingTeam) {
                        val progress = if (old.capturingTeamId == controllingTeam) old.captureProgress + deltaSeconds else deltaSeconds
                        next = next.copy(capturingTeamId = controllingTeam, captureProgress = progress)
                        if (old.ownerTeamId != null && progress >= config.neutralizeSeconds) {
                            next = next.copy(ownerTeamId = null, captureProgress = 0f)
                            events += "OBJECTIVE_NEUTRALIZED:${old.id}:${old.ownerTeamId}"
                        } else if (old.ownerTeamId == null && progress >= config.captureSeconds) {
                            next = next.copy(ownerTeamId = controllingTeam, capturingTeamId = null, captureProgress = 0f)
                            events += "OBJECTIVE_CAPTURED:${old.id}:$controllingTeam"
                        }
                    } else {
                        next = next.copy(capturingTeamId = null, captureProgress = 0f)
                    }
                } else if (old.capturingTeamId != null) {
                    next = next.copy(capturingTeamId = null, captureProgress = max(0f, old.captureProgress - deltaSeconds))
                }
            }
            objectives[old.id] = next
            next.ownerTeamId?.let { teamId ->
                val accumulated = (scoreRemainders[teamId] ?: 0f) + config.pointsPerObjectiveSecond * deltaSeconds
                val wholePoints = floor(accumulated).toInt()
                if (wholePoints > 0) scores[teamId] = (scores[teamId] ?: 0) + wholePoints
                scoreRemainders[teamId] = accumulated - wholePoints
            }
        }

        val leading = scores.entries.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        if (leading != null && leading.value >= config.scoreToWin) {
            finish(leading.key, events, "SCORE_LIMIT")
        } else if (elapsedSeconds >= config.timeLimitSeconds) {
            val topScore = scores.values.maxOrNull() ?: 0
            val leaders = scores.filterValues { it == topScore }.keys
            if (leaders.size == 1) finish(leaders.first(), events, "TIME_LIMIT")
            else {
                phase = BattleMatchPhase.FINISHED
                events += "BATTLE_DRAW"
            }
        }
        return BattleMatchAdvanceResult(snapshot(), events)
    }

    private fun finish(teamId: String, events: MutableList<String>, reason: String) {
        phase = BattleMatchPhase.FINISHED
        winnerTeamId = teamId
        events += "BATTLE_WON:$teamId:$reason"
    }

    private fun distanceSquaredXZ(a: Float3, b: Float3): Float {
        val x = a.x - b.x
        val z = a.z - b.z
        return x * x + z * z
    }
}
