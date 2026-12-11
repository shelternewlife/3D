package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
data class SurvivalNeedsConfig(
    val hungerDrainPerHour: Float = 4.0f,
    val thirstDrainPerHour: Float = 6.0f,
    val sleepinessGainPerHour: Float = 3.0f,
    val fatigueGainPerMinuteAtRunSpeed: Float = 7.0f,
    val fatigueRecoveryPerMinuteResting: Float = 5.0f,
    val fatigueRecoveryPerMinuteSleeping: Float = 12.0f,
    val sleepinessRecoveryPerHourSleeping: Float = 18.0f,
    val starvationDamagePerHour: Float = 5.0f,
    val dehydrationDamagePerHour: Float = 9.0f,
    val exhaustionDamagePerHour: Float = 3.0f
) {
    init {
        val values = listOf(hungerDrainPerHour, thirstDrainPerHour, sleepinessGainPerHour,
            fatigueGainPerMinuteAtRunSpeed, fatigueRecoveryPerMinuteResting,
            fatigueRecoveryPerMinuteSleeping, sleepinessRecoveryPerHourSleeping,
            starvationDamagePerHour, dehydrationDamagePerHour, exhaustionDamagePerHour)
        require(values.all { it.isFinite() && it >= 0f })
    }
}

@Serializable
data class SurvivalNeedsState(
    val characterId: String, val hunger: Float = 100f, val thirst: Float = 100f,
    val sleepiness: Float = 0f, val fatigue: Float = 0f, val health: Float = 100f,
    val sleeping: Boolean = false, val resting: Boolean = false,
    val elapsedSeconds: Float = 0f, val lastPosition: Float3 = Float3(), val lastSpeed: Float = 0f
) {
    init {
        require(characterId.isNotBlank())
        require(listOf(hunger, thirst, sleepiness, fatigue, health, elapsedSeconds, lastSpeed).all { it.isFinite() })
        require(hunger in 0f..100f && thirst in 0f..100f && sleepiness in 0f..100f)
        require(fatigue in 0f..100f && health in 0f..100f && elapsedSeconds >= 0f && lastSpeed >= 0f)
        require(!(sleeping && resting))
    }
    /** Available physical energy is the inverse of accumulated fatigue. */
    val energy: Float get() = (100f - fatigue).coerceIn(0f, 100f)
    val alive: Boolean get() = health > 0f
}

@Serializable
data class SurvivalNeedsEvent(val type: String, val characterId: String, val value: Float, val message: String)
data class SurvivalNeedsUpdate(val state: SurvivalNeedsState, val events: List<SurvivalNeedsEvent>)
data class SurvivalNeedsEffects(val movementSpeedMultiplier: Float, val sprintAllowed: Boolean, val healthRegenerationMultiplier: Float)

/** Time-based hunger, hydration, sleep and exertion simulation for real scene characters. */
object SurvivalNeedsSystem {
    fun create(scene: GameObjectScene, characterId: String): SurvivalNeedsState {
        val character = scene.find(characterId) ?: error("Character not found.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null) {
            "Survival needs require an active character with CharacterComponent."
        }
        return SurvivalNeedsState(characterId = characterId, lastPosition = character.transform.position)
    }

    fun update(scene: GameObjectScene, state: SurvivalNeedsState, deltaSeconds: Float,
        config: SurvivalNeedsConfig = SurvivalNeedsConfig()): SurvivalNeedsUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f) { "deltaSeconds must be between 0 and 86400." }
        val character = scene.find(state.characterId) ?: error("Character no longer exists.")
        require(character.type == GameObjectType.CHARACTER && character.character != null)
        if (!character.active || !state.alive || deltaSeconds == 0f)
            return SurvivalNeedsUpdate(state.copy(lastPosition = character.transform.position), emptyList())
        val dt = deltaSeconds
        val position = character.transform.position
        val dx = position.x - state.lastPosition.x
        val dy = position.y - state.lastPosition.y
        val dz = position.z - state.lastPosition.z
        val speed = sqrt(dx * dx + dy * dy + dz * dz) / dt
        val runSpeed = character.character!!.moveSpeed.coerceAtLeast(0.1f)
        val exertion = (speed / runSpeed).coerceIn(0f, 1.5f)
        val hunger = (state.hunger - config.hungerDrainPerHour * dt / 3600f).coerceIn(0f, 100f)
        val thirst = (state.thirst - config.thirstDrainPerHour * dt / 3600f).coerceIn(0f, 100f)
        val sleepiness = (if (state.sleeping) state.sleepiness - config.sleepinessRecoveryPerHourSleeping * dt / 3600f
            else state.sleepiness + config.sleepinessGainPerHour * dt / 3600f).coerceIn(0f, 100f)
        val fatigueDelta = when {
            state.sleeping -> -config.fatigueRecoveryPerMinuteSleeping * dt / 60f
            state.resting -> -config.fatigueRecoveryPerMinuteResting * dt / 60f
            else -> config.fatigueGainPerMinuteAtRunSpeed * exertion * dt / 60f
        }
        val fatigue = (state.fatigue + fatigueDelta).coerceIn(0f, 100f)
        var health = state.health
        if (hunger <= 0f) health -= config.starvationDamagePerHour * dt / 3600f
        if (thirst <= 0f) health -= config.dehydrationDamagePerHour * dt / 3600f
        if (sleepiness >= 100f) health -= config.exhaustionDamagePerHour * dt / 3600f
        health = health.coerceIn(0f, 100f)
        val next = state.copy(hunger = hunger, thirst = thirst, sleepiness = sleepiness, fatigue = fatigue,
            health = health, elapsedSeconds = state.elapsedSeconds + dt, lastPosition = position, lastSpeed = speed)
        val events = mutableListOf<SurvivalNeedsEvent>()
        if (state.hunger > 0f && hunger == 0f) events += SurvivalNeedsEvent("STARVING", state.characterId, hunger, "Character is starving.")
        if (state.thirst > 0f && thirst == 0f) events += SurvivalNeedsEvent("DEHYDRATED", state.characterId, thirst, "Character is dehydrated.")
        if (state.sleepiness < 100f && sleepiness == 100f) events += SurvivalNeedsEvent("SLEEP_DEPRIVED", state.characterId, sleepiness, "Character is critically sleep deprived.")
        if (state.fatigue < 100f && fatigue == 100f) events += SurvivalNeedsEvent("EXHAUSTED", state.characterId, fatigue, "Character is exhausted.")
        if (state.health > 0f && health == 0f) events += SurvivalNeedsEvent("SURVIVAL_DEATH", state.characterId, health, "Character died from unmet survival needs.")
        return SurvivalNeedsUpdate(next, events)
    }

    fun eat(state: SurvivalNeedsState, nutrition: Float): SurvivalNeedsUpdate {
        require(nutrition.isFinite() && nutrition > 0f)
        require(state.alive) { "A dead character cannot eat." }
        val next = state.copy(hunger = (state.hunger + nutrition).coerceIn(0f, 100f))
        return SurvivalNeedsUpdate(next, listOf(SurvivalNeedsEvent("ATE", state.characterId, next.hunger, "Food consumed.")))
    }

    fun drink(state: SurvivalNeedsState, hydration: Float): SurvivalNeedsUpdate {
        require(hydration.isFinite() && hydration > 0f)
        require(state.alive) { "A dead character cannot drink." }
        val next = state.copy(thirst = (state.thirst + hydration).coerceIn(0f, 100f))
        return SurvivalNeedsUpdate(next, listOf(SurvivalNeedsEvent("DRANK", state.characterId, next.thirst, "Water consumed.")))
    }

    fun setSleeping(state: SurvivalNeedsState, sleeping: Boolean): SurvivalNeedsUpdate {
        require(state.alive) { "A dead character cannot sleep." }
        val next = state.copy(sleeping = sleeping, resting = if (sleeping) false else state.resting)
        return SurvivalNeedsUpdate(next, listOf(SurvivalNeedsEvent(if (sleeping) "SLEEP_STARTED" else "SLEEP_STOPPED",
            state.characterId, next.sleepiness, if (sleeping) "Character started sleeping." else "Character woke up.")))
    }

    fun setResting(state: SurvivalNeedsState, resting: Boolean): SurvivalNeedsUpdate {
        require(state.alive) { "A dead character cannot rest." }
        val next = state.copy(resting = resting, sleeping = if (resting) false else state.sleeping)
        return SurvivalNeedsUpdate(next, listOf(SurvivalNeedsEvent(if (resting) "REST_STARTED" else "REST_STOPPED",
            state.characterId, next.fatigue, if (resting) "Character started resting." else "Character stopped resting.")))
    }

    fun effects(state: SurvivalNeedsState): SurvivalNeedsEffects {
        if (!state.alive) return SurvivalNeedsEffects(0f, false, 0f)
        val hungerPenalty = if (state.hunger < 20f) (20f - state.hunger) / 100f else 0f
        val thirstPenalty = if (state.thirst < 20f) (20f - state.thirst) / 80f else 0f
        val sleepPenalty = state.sleepiness / 250f
        val fatiguePenalty = state.fatigue / 200f
        val speed = (1f - hungerPenalty - thirstPenalty - sleepPenalty - fatiguePenalty).coerceIn(0.25f, 1f)
        val sprint = state.hunger > 5f && state.thirst > 5f && state.sleepiness < 85f && state.fatigue < 85f
        val regeneration = if (state.hunger > 30f && state.thirst > 30f && state.sleepiness < 70f)
            (1f - state.fatigue / 125f).coerceIn(0.2f, 1f) else 0f
        return SurvivalNeedsEffects(speed, sprint, regeneration)
    }

    fun effectiveMoveSpeed(baseMoveSpeed: Float, state: SurvivalNeedsState): Float {
        require(baseMoveSpeed.isFinite() && baseMoveSpeed >= 0f)
        return baseMoveSpeed * effects(state).movementSpeedMultiplier
    }
}
