package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class DialogueConditionKind { FLAG, REPUTATION_AT_LEAST, ITEM_COUNT_AT_LEAST, QUEST_COMPLETED }

@Serializable
data class DialogueCondition(
    val kind: DialogueConditionKind,
    val key: String,
    val minimum: Int = 1,
    val expectedFlag: Boolean = true
) {
    init { require(key.isNotBlank() && minimum >= 0) }
}

@Serializable
data class DialogueEffect(
    val setFlags: Map<String, Boolean> = emptyMap(),
    val reputationChanges: Map<String, Int> = emptyMap(),
    val itemChanges: Map<String, Int> = emptyMap(),
    val questEventType: String? = null,
    val questTargetId: String? = null
) {
    init {
        require(setFlags.keys.all { it.isNotBlank() })
        require(reputationChanges.keys.all { it.isNotBlank() })
        require(itemChanges.keys.all { it.isNotBlank() })
        require(questEventType?.isNotBlank() != false && questTargetId?.isNotBlank() != false)
    }
}

@Serializable
data class DialogueChoice(
    val id: String,
    val text: String,
    val nextNodeId: String? = null,
    val conditions: List<DialogueCondition> = emptyList(),
    val effects: DialogueEffect = DialogueEffect()
) {
    init { require(id.isNotBlank() && text.isNotBlank() && nextNodeId?.isNotBlank() != false) }
}

@Serializable
data class DialogueNode(
    val id: String,
    val speaker: String,
    val text: String,
    val choices: List<DialogueChoice>,
    val terminal: Boolean = false
) {
    init {
        require(id.isNotBlank() && speaker.isNotBlank() && text.isNotBlank())
        require(choices.map { it.id }.distinct().size == choices.size)
        require(if (terminal) choices.isEmpty() else choices.isNotEmpty())
    }
}

@Serializable
data class DialogueDefinition(val id: String, val startNodeId: String, val nodes: List<DialogueNode>) {
    init {
        require(id.isNotBlank() && startNodeId.isNotBlank() && nodes.isNotEmpty())
        require(nodes.map { it.id }.distinct().size == nodes.size)
        require(nodes.any { it.id == startNodeId })
        val ids = nodes.map { it.id }.toSet()
        require(nodes.flatMap { it.choices }.all { it.nextNodeId == null || it.nextNodeId in ids })
    }
}

@Serializable
data class DialogueSessionSnapshot(
    val dialogueId: String,
    val currentNodeId: String,
    val flags: Map<String, Boolean> = emptyMap(),
    val reputation: Map<String, Int> = emptyMap(),
    val inventory: Map<String, Int> = emptyMap(),
    val selectedChoices: List<String> = emptyList(),
    val completed: Boolean = false
) {
    init {
        require(dialogueId.isNotBlank() && currentNodeId.isNotBlank())
        require(flags.keys.all { it.isNotBlank() } && reputation.keys.all { it.isNotBlank() })
        require(inventory.keys.all { it.isNotBlank() } && inventory.values.all { it >= 0 })
    }
}

data class DialogueChoiceResult(
    val snapshot: DialogueSessionSnapshot,
    val choice: DialogueChoice,
    val questUpdate: QuestProgressionUpdate? = null
)

/**
 * Branching dialogue runtime. Choices are validated against live world-state conditions,
 * apply persistent consequences, and can publish real quest progression events.
 */
class DialogueSystem(
    private val definition: DialogueDefinition,
    initial: DialogueSessionSnapshot? = null,
    private val progression: QuestProgressionSystem? = null
) {
    private val nodes = definition.nodes.associateBy { it.id }
    private var state = initial ?: DialogueSessionSnapshot(definition.id, definition.startNodeId)

    init {
        require(state.dialogueId == definition.id && state.currentNodeId in nodes)
        require(state.selectedChoices.distinct().size == state.selectedChoices.size)
        require(state.inventory.values.all { it >= 0 })
        require(state.completed == nodes.getValue(state.currentNodeId).terminal)
    }

    fun snapshot(): DialogueSessionSnapshot = state
    fun currentNode(): DialogueNode = nodes.getValue(state.currentNodeId)

    fun availableChoices(): List<DialogueChoice> =
        if (state.completed) emptyList() else currentNode().choices.filter(::conditionsMet)

    fun choose(choiceId: String): DialogueChoiceResult {
        check(!state.completed) { "Dialogue has already ended." }
        val choice = availableChoices().firstOrNull { it.id == choiceId }
            ?: error("Choice is unavailable or its conditions are not met.")
        val nextInventory = state.inventory.toMutableMap()
        choice.effects.itemChanges.forEach { (item, delta) ->
            val next = (nextInventory[item] ?: 0) + delta
            require(next >= 0) { "Choice requires unavailable inventory: $item" }
            if (next == 0) nextInventory.remove(item) else nextInventory[item] = next
        }
        val nextNodeId = choice.nextNodeId ?: state.currentNodeId
        val nextNode = nodes.getValue(nextNodeId)
        val next = state.copy(
            currentNodeId = nextNodeId,
            flags = state.flags + choice.effects.setFlags,
            reputation = choice.effects.reputationChanges.mapValues { (faction, delta) ->
                ((state.reputation[faction] ?: 0) + delta).coerceIn(-100, 100)
            },
            inventory = nextInventory,
            selectedChoices = state.selectedChoices + choice.id,
            completed = nextNode.terminal
        )
        // Publish the quest event only after all choice validation and state calculations succeed.
        val questUpdate = choice.effects.questEventType?.let { eventType ->
            progression?.recordEvent(QuestProgressionEvent(eventType, choice.effects.questTargetId))
        }
        state = next
        return DialogueChoiceResult(state, choice, questUpdate)
    }

    private fun conditionsMet(choice: DialogueChoice): Boolean = choice.conditions.all { condition ->
        when (condition.kind) {
            DialogueConditionKind.FLAG -> state.flags[condition.key] == condition.expectedFlag
            DialogueConditionKind.REPUTATION_AT_LEAST -> (state.reputation[condition.key] ?: 0) >= condition.minimum
            DialogueConditionKind.ITEM_COUNT_AT_LEAST -> (state.inventory[condition.key] ?: 0) >= condition.minimum
            DialogueConditionKind.QUEST_COMPLETED -> progression?.quest(condition.key)?.status == QuestStatus.COMPLETED
        }
    }
}

@Serializable
enum class GameRunStatus { READY, RUNNING, VICTORY, DEFEAT, DRAW }

@Serializable
data class GameRunSnapshot(
    val status: GameRunStatus = GameRunStatus.READY,
    val attempt: Int = 1,
    val resultReason: String? = null,
    val playerTeamId: String? = null,
    val checkpointId: String? = null,
    val completedObjectives: Set<String> = emptySet(),
    val failedObjectives: Set<String> = emptySet()
) {
    init {
        require(attempt >= 1 && resultReason?.isNotBlank() != false)
        require(playerTeamId?.isNotBlank() != false && checkpointId?.isNotBlank() != false)
        require(completedObjectives.none { it.isBlank() } && failedObjectives.none { it.isBlank() })
        require(completedObjectives.intersect(failedObjectives).isEmpty())
        require(status in setOf(GameRunStatus.VICTORY, GameRunStatus.DEFEAT, GameRunStatus.DRAW) || resultReason == null)
    }
}

/**
 * Game run state machine for start, objective completion, victory/defeat resolution and retry.
 * A retry starts from the configured checkpoint while retaining the monotonically increasing attempt.
 */
class GameOutcomeSystem(
    private val initialCheckpointId: String,
    initial: GameRunSnapshot = GameRunSnapshot(checkpointId = initialCheckpointId)
) {
    private var state = initial
    init {
        require(initialCheckpointId.isNotBlank())
        require(state.checkpointId == initialCheckpointId)
    }

    fun snapshot(): GameRunSnapshot = state

    fun start(playerTeamId: String? = null): GameRunSnapshot {
        check(state.status == GameRunStatus.READY) { "Run is not ready to start." }
        require(playerTeamId?.isNotBlank() != false)
        state = state.copy(status = GameRunStatus.RUNNING, playerTeamId = playerTeamId)
        return state
    }

    fun completeObjective(objectiveId: String, requiredObjectives: Set<String>): GameRunSnapshot {
        check(state.status == GameRunStatus.RUNNING) { "Run is not active." }
        require(objectiveId.isNotBlank() && requiredObjectives.isNotEmpty() && requiredObjectives.all { it.isNotBlank() })
        require(objectiveId in requiredObjectives) { "Objective is not part of this run." }
        if (objectiveId in state.completedObjectives) return state
        state = state.copy(completedObjectives = state.completedObjectives + objectiveId)
        if (state.completedObjectives.containsAll(requiredObjectives)) {
            state = state.copy(status = GameRunStatus.VICTORY, resultReason = "ALL_OBJECTIVES_COMPLETED")
        }
        return state
    }

    fun failObjective(objectiveId: String, mandatory: Boolean): GameRunSnapshot {
        check(state.status == GameRunStatus.RUNNING) { "Run is not active." }
        require(objectiveId.isNotBlank())
        state = state.copy(failedObjectives = state.failedObjectives + objectiveId)
        if (mandatory) state = state.copy(status = GameRunStatus.DEFEAT, resultReason = "MANDATORY_OBJECTIVE_FAILED:$objectiveId")
        return state
    }

    fun resolvePlayerHealth(health: CharacterHealthState): GameRunSnapshot {
        check(state.status == GameRunStatus.RUNNING) { "Run is not active." }
        if (!health.alive) state = state.copy(status = GameRunStatus.DEFEAT, resultReason = "PLAYER_DEAD")
        return state
    }

    fun resolveBattle(snapshot: BattleMatchSnapshot): GameRunSnapshot {
        check(state.status == GameRunStatus.RUNNING) { "Run is not active." }
        if (snapshot.phase == BattleMatchPhase.FINISHED) {
            val playerTeam = state.playerTeamId ?: error("Player team must be selected before resolving a battle.")
            state = when {
                snapshot.winnerTeamId == playerTeam -> state.copy(status = GameRunStatus.VICTORY, resultReason = "BATTLE_WON")
                snapshot.winnerTeamId != null -> state.copy(status = GameRunStatus.DEFEAT, resultReason = "BATTLE_LOST")
                else -> state.copy(status = GameRunStatus.DRAW, resultReason = "BATTLE_DRAW")
            }
        }
        return state
    }

    fun retry(): GameRunSnapshot {
        check(state.status in setOf(GameRunStatus.VICTORY, GameRunStatus.DEFEAT, GameRunStatus.DRAW)) {
            "Retry is available only after a finished run."
        }
        state = GameRunSnapshot(attempt = state.attempt + 1, checkpointId = initialCheckpointId)
        return state
    }
}
