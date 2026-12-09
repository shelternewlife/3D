package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class CharacterMemoryEntry(
    val sequence: Long,
    val characterId: String,
    val eventType: String,
    val goal: CharacterGoal,
    val targetId: String? = null,
    val detail: String = "",
    val reward: Float = 0f,
    val simulationSeconds: Float = 0f
) {
    init {
        require(sequence >= 0L && characterId.isNotBlank() && eventType.isNotBlank())
        require(targetId?.isNotBlank() != false && reward.isFinite() && reward in -1f..1f)
        require(simulationSeconds.isFinite() && simulationSeconds >= 0f)
    }
}

@Serializable
data class CharacterMemorySnapshot(
    val entries: List<CharacterMemoryEntry> = emptyList(),
    val nextSequence: Long = 0L,
    val simulationSeconds: Float = 0f,
    val capacityPerCharacter: Int = 128
) {
    init {
        require(nextSequence >= 0L && simulationSeconds.isFinite() && simulationSeconds >= 0f)
        require(capacityPerCharacter in 8..2048)
        require(entries.map { it.sequence }.distinct().size == entries.size)
        require(entries.size <= capacityPerCharacter * entries.map { it.characterId }.distinct().size.coerceAtLeast(1))
    }
}

/** Bounded episodic memory with recency-weighted reinforcement learning from real gameplay events. */
class CharacterMemorySystem(initial: CharacterMemorySnapshot = CharacterMemorySnapshot()) {
    private val entries = initial.entries.toMutableList()
    private var sequence = maxOf(initial.nextSequence, (initial.entries.maxOfOrNull { it.sequence } ?: -1L) + 1L)
    private var elapsed = initial.simulationSeconds
    val capacityPerCharacter: Int = initial.capacityPerCharacter

    fun remember(
        characterId: String,
        eventType: String,
        goal: CharacterGoal,
        targetId: String? = null,
        detail: String = "",
        reward: Float = 0f
    ): CharacterMemoryEntry {
        require(characterId.isNotBlank() && eventType.isNotBlank())
        require(reward.isFinite() && reward in -1f..1f)
        val entry = CharacterMemoryEntry(sequence++, characterId, eventType, goal, targetId,
            detail.take(512), reward, elapsed)
        entries += entry
        val characterEntries = entries.filter { it.characterId == characterId }
        val excess = characterEntries.size - capacityPerCharacter
        if (excess > 0) {
            val remove = characterEntries.take(excess).map { it.sequence }.toSet()
            entries.removeAll { it.sequence in remove }
        }
        return entry
    }

    fun observe(event: CharacterDecisionEvent) {
        val reward = when (event.type) {
            "NEED_SATISFIED", "CLOCKED_IN", "SOCIAL_INTERACTION", "REST_STARTED", "JOB_ACCEPTED" -> 1f
            "GOAL_FAILED", "ACTION_FAILED", "TARGET_UNAVAILABLE" -> -0.75f
            "GOAL_SELECTED" -> -0.05f
            else -> 0f
        }
        remember(event.characterId, event.type, event.goal, event.targetId, event.detail, reward)
    }

    fun recall(characterId: String, limit: Int = 32): List<CharacterMemoryEntry> {
        require(limit in 1..capacityPerCharacter)
        return entries.asSequence().filter { it.characterId == characterId }
            .sortedByDescending { it.sequence }.take(limit).toList()
    }

    fun learnedUtility(characterId: String, goal: CharacterGoal): Float {
        val history = entries.asSequence().filter { it.characterId == characterId && it.goal == goal }
            .sortedByDescending { it.sequence }.take(32).toList()
        if (history.isEmpty()) return 0f
        var weighted = 0f
        var totalWeight = 0f
        history.forEachIndexed { index, entry ->
            val weight = 1f / (1f + index * 0.18f)
            weighted += entry.reward * weight
            totalWeight += weight
        }
        return if (totalWeight <= 0f) 0f else (weighted / totalWeight).coerceIn(-1f, 1f)
    }

    fun advance(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f)
        elapsed += deltaSeconds
    }

    fun snapshot() = CharacterMemorySnapshot(entries.toList(), sequence, elapsed, capacityPerCharacter)
}
