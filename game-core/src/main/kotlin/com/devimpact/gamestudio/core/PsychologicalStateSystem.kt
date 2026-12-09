package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
data class PsychologicalConfig(
    val fearRisePerSecond: Float = 18f,
    val stressRisePerSecond: Float = 12f,
    val fearRecoveryPerSecond: Float = 2.5f,
    val stressRecoveryPerSecond: Float = 1.8f,
    val happinessDriftPerSecond: Float = 0.35f,
    val threatFearWeight: Float = 0.72f,
    val painStressWeight: Float = 0.45f,
    val needsStressWeight: Float = 0.28f
) {
    init {
        require(listOf(fearRisePerSecond, stressRisePerSecond, fearRecoveryPerSecond,
            stressRecoveryPerSecond, happinessDriftPerSecond, threatFearWeight,
            painStressWeight, needsStressWeight).all { it.isFinite() && it >= 0f })
        require(threatFearWeight <= 2f && painStressWeight <= 2f && needsStressWeight <= 2f)
    }
}

@Serializable
data class PsychologicalEnvironment(
    val threatLevel: Float = 0f,
    val safety: Float = 0.5f,
    val socialSupport: Float = 0f,
    val recentSuccess: Float = 0f,
    val painLevel: Float = 0f,
    val isolation: Float = 0f,
    val comfort: Float = 0.5f
) {
    init {
        require(listOf(threatLevel, safety, socialSupport, recentSuccess, painLevel, isolation, comfort)
            .all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class PsychologicalState(
    val characterId: String,
    val fear: Float = 0f,
    val stress: Float = 0f,
    val happiness: Float = 55f,
    val confidence: Float = 50f,
    val morale: Float = 55f,
    val elapsedSeconds: Float = 0f,
    val lastStimulus: String = "INITIAL"
) {
    init {
        require(characterId.isNotBlank())
        require(listOf(fear, stress, happiness, confidence, morale).all { it.isFinite() && it in 0f..100f })
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
        require(lastStimulus.length <= 48)
    }
    val panic: Boolean get() = fear >= 85f || stress >= 95f
    val distressed: Boolean get() = fear >= 60f || stress >= 70f
    val positiveMood: Boolean get() = happiness >= 70f && stress < 45f
}

@Serializable
data class PsychologicalStimulus(
    val type: String,
    val fearDelta: Float = 0f,
    val stressDelta: Float = 0f,
    val happinessDelta: Float = 0f,
    val confidenceDelta: Float = 0f,
    val moraleDelta: Float = 0f
) {
    init {
        require(type.isNotBlank() && type.length <= 48)
        require(listOf(fearDelta, stressDelta, happinessDelta, confidenceDelta, moraleDelta).all { it.isFinite() })
    }
}

@Serializable
data class PsychologicalEvent(val type: String, val characterId: String, val value: Float, val detail: String)
data class PsychologicalUpdate(val state: PsychologicalState, val events: List<PsychologicalEvent>)

data class PsychologicalEffects(
    val movementSpeedMultiplier: Float,
    val sprintAllowed: Boolean,
    val decisionDelayMultiplier: Float,
    val accuracyMultiplier: Float,
    val socialEngagementMultiplier: Float
)

/** Time-based character emotion, fear, stress and happiness simulation. */
object PsychologicalStateSystem {
    fun create(scene: GameObjectScene, characterId: String): PsychologicalState {
        val character = scene.find(characterId) ?: error("Character not found.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        return PsychologicalState(characterId)
    }

    /** Applies a discrete gameplay event, such as a nearby threat, victory, injury or reassurance. */
    fun applyStimulus(state: PsychologicalState, stimulus: PsychologicalStimulus): PsychologicalUpdate {
        val next = state.copy(
            fear = (state.fear + stimulus.fearDelta).coerceIn(0f, 100f),
            stress = (state.stress + stimulus.stressDelta).coerceIn(0f, 100f),
            happiness = (state.happiness + stimulus.happinessDelta).coerceIn(0f, 100f),
            confidence = (state.confidence + stimulus.confidenceDelta).coerceIn(0f, 100f),
            morale = (state.morale + stimulus.moraleDelta).coerceIn(0f, 100f),
            lastStimulus = stimulus.type
        )
        return PsychologicalUpdate(next, transitionEvents(state, next) +
            PsychologicalEvent("STIMULUS_APPLIED", state.characterId, stimulus.stressDelta + stimulus.fearDelta, stimulus.type))
    }

    /** Advances emotion using threat/safety perception, pain, comfort, social support and existing survival needs. */
    fun update(
        scene: GameObjectScene,
        state: PsychologicalState,
        deltaSeconds: Float,
        environment: PsychologicalEnvironment = PsychologicalEnvironment(),
        survival: SurvivalNeedsState? = null,
        dailyNeeds: DailyNeedsState? = null,
        config: PsychologicalConfig = PsychologicalConfig()
    ): PsychologicalUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f)
        require(survival == null || survival.characterId == state.characterId)
        require(dailyNeeds == null || dailyNeeds.characterId == state.characterId)
        val character = scene.find(state.characterId) ?: error("Character no longer exists.")
        require(character.type == GameObjectType.CHARACTER && character.character != null)
        if (!character.active || deltaSeconds == 0f) return PsychologicalUpdate(state, emptyList())

        val survivalPressure = survival?.let {
            max(100f - it.hunger, 100f - it.thirst) / 100f
        } ?: 0f
        val hygienePressure = dailyNeeds?.let {
            max(max(100f - it.hygiene, it.bladder), it.bowel) / 100f
        } ?: 0f
        val needsPressure = max(survivalPressure, hygienePressure).coerceIn(0f, 1f)
        val threat = environment.threatLevel
        val fearTarget = (threat * 100f * config.threatFearWeight +
            environment.painLevel * 18f + (1f - environment.safety) * 12f).coerceIn(0f, 100f)
        val stressTarget = (threat * 52f + environment.painLevel * 32f * config.painStressWeight +
            needsPressure * 35f * config.needsStressWeight + environment.isolation * 12f -
            environment.socialSupport * 18f - environment.comfort * 12f).coerceIn(0f, 100f)
        val happinessDrift = (environment.recentSuccess * 16f + environment.socialSupport * 9f +
            environment.comfort * 7f - threat * 12f - environment.painLevel * 10f -
            needsPressure * 8f - environment.isolation * 4f) * config.happinessDriftPerSecond
        val fearRate = if (fearTarget > state.fear) config.fearRisePerSecond else config.fearRecoveryPerSecond
        val stressRate = if (stressTarget > state.stress) config.stressRisePerSecond else config.stressRecoveryPerSecond
        val fear = approach(state.fear, fearTarget, fearRate * deltaSeconds)
        val stress = approach(state.stress, stressTarget, stressRate * deltaSeconds)
        val happiness = (state.happiness + happinessDrift * deltaSeconds).coerceIn(0f, 100f)
        val confidenceTarget = (50f + environment.recentSuccess * 35f +
            environment.socialSupport * 12f - threat * 20f - environment.painLevel * 12f).coerceIn(0f, 100f)
        val confidence = approach(state.confidence, confidenceTarget, 2f * deltaSeconds)
        val moraleTarget = (happiness * 0.48f + confidence * 0.32f +
            environment.socialSupport * 20f - stress * 0.2f).coerceIn(0f, 100f)
        val morale = approach(state.morale, moraleTarget, 1.5f * deltaSeconds)
        val next = state.copy(fear = fear, stress = stress, happiness = happiness,
            confidence = confidence, morale = morale, elapsedSeconds = state.elapsedSeconds + deltaSeconds)
        return PsychologicalUpdate(next, transitionEvents(state, next))
    }

    fun effects(state: PsychologicalState): PsychologicalEffects {
        val fearPenalty = state.fear / 250f
        val stressPenalty = state.stress / 300f
        return PsychologicalEffects(
            movementSpeedMultiplier = (1f - fearPenalty - stressPenalty).coerceIn(0.45f, 1.08f),
            sprintAllowed = !state.panic,
            decisionDelayMultiplier = (1f + state.stress / 80f + state.fear / 120f).coerceIn(1f, 3.2f),
            accuracyMultiplier = (1f - state.fear / 180f - state.stress / 220f).coerceIn(0.25f, 1f),
            socialEngagementMultiplier = (1f - state.stress / 125f - state.fear / 180f).coerceIn(0.1f, 1f)
        )
    }

    /** Returns blend-shape weights consumable by FacialBlendShapes.setWeight/deform. */
    fun facialWeights(state: PsychologicalState): Map<String, Float> {
        val fear = state.fear / 100f
        val stress = state.stress / 100f
        val joy = (state.happiness / 100f * (1f - stress * 0.7f)).coerceIn(0f, 1f)
        return when {
            fear >= 0.55f -> FacialExpressionSystem.weights("fear", fear)
            stress >= 0.65f -> FacialExpressionSystem.weights("pain", stress * 0.7f)
            joy >= 0.65f -> FacialExpressionSystem.weights("happy", joy)
            state.happiness <= 25f -> FacialExpressionSystem.weights("sad", (1f - state.happiness / 100f) * 0.75f)
            else -> emptyMap()
        }
    }

    fun effectiveMoveSpeed(baseMoveSpeed: Float, state: PsychologicalState): Float {
        require(baseMoveSpeed.isFinite() && baseMoveSpeed >= 0f)
        return baseMoveSpeed * effects(state).movementSpeedMultiplier
    }

    private fun approach(current: Float, target: Float, amount: Float): Float =
        if (current < target) min(target, current + amount) else max(target, current - amount)

    private fun transitionEvents(previous: PsychologicalState, next: PsychologicalState): List<PsychologicalEvent> {
        val events = mutableListOf<PsychologicalEvent>()
        if (!previous.panic && next.panic) events += PsychologicalEvent("PANIC_STARTED", next.characterId, max(next.fear, next.stress), "Character entered a panic state.")
        if (previous.panic && !next.panic) events += PsychologicalEvent("PANIC_ENDED", next.characterId, max(next.fear, next.stress), "Character recovered from panic.")
        if (!previous.distressed && next.distressed) events += PsychologicalEvent("DISTRESS_STARTED", next.characterId, max(next.fear, next.stress), "Fear or stress reached a critical level.")
        if (previous.distressed && !next.distressed) events += PsychologicalEvent("DISTRESS_ENDED", next.characterId, max(next.fear, next.stress), "Character is no longer highly distressed.")
        if (!previous.positiveMood && next.positiveMood) events += PsychologicalEvent("POSITIVE_MOOD", next.characterId, next.happiness, "Character entered a positive mood.")
        return events
    }
}
