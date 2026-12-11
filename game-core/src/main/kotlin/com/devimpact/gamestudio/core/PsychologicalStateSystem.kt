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
    val needsStressWeight: Float = 0.28f,
    val angerRisePerSecond: Float = 9f,
    val angerRecoveryPerSecond: Float = 2f,
    val sadnessRisePerSecond: Float = 3f,
    val sadnessRecoveryPerSecond: Float = 0.8f,
    val anxietyRisePerSecond: Float = 7f,
    val anxietyRecoveryPerSecond: Float = 1.4f,
    val trustRecoveryPerSecond: Float = 0.15f
) {
    init {
        val values = listOf(fearRisePerSecond, stressRisePerSecond, fearRecoveryPerSecond,
            stressRecoveryPerSecond, happinessDriftPerSecond, threatFearWeight, painStressWeight,
            needsStressWeight, angerRisePerSecond, angerRecoveryPerSecond, sadnessRisePerSecond,
            sadnessRecoveryPerSecond, anxietyRisePerSecond, anxietyRecoveryPerSecond, trustRecoveryPerSecond)
        require(values.all { it.isFinite() && it >= 0f })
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
    val comfort: Float = 0.5f,
    val provocation: Float = 0f,
    val frustration: Float = 0f,
    val loss: Float = 0f,
    val uncertainty: Float = 0f,
    val betrayal: Float = 0f,
    val reliableSupport: Float = 0f
) {
    init {
        require(listOf(threatLevel, safety, socialSupport, recentSuccess, painLevel, isolation,
            comfort, provocation, frustration, loss, uncertainty, betrayal, reliableSupport)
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
    val lastStimulus: String = "INITIAL",
    val anger: Float = 0f,
    val sadness: Float = 0f,
    val anxiety: Float = 0f,
    val trust: Float = 50f
) {
    init {
        require(characterId.isNotBlank())
        require(listOf(fear, stress, happiness, confidence, morale, anger, sadness, anxiety, trust)
            .all { it.isFinite() && it in 0f..100f })
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
        require(lastStimulus.length <= 48)
    }
    val panic: Boolean get() = fear >= 85f || anxiety >= 90f || stress >= 95f
    val distressed: Boolean get() = fear >= 60f || stress >= 70f || anxiety >= 70f || sadness >= 85f
    val positiveMood: Boolean get() = happiness >= 70f && stress < 45f && sadness < 35f
    val emotionallyOverloaded: Boolean get() = listOf(fear, anger, sadness, anxiety, stress).count { it >= 75f } >= 2
}

@Serializable
data class PsychologicalStimulus(
    val type: String,
    val fearDelta: Float = 0f,
    val stressDelta: Float = 0f,
    val happinessDelta: Float = 0f,
    val confidenceDelta: Float = 0f,
    val moraleDelta: Float = 0f,
    val angerDelta: Float = 0f,
    val sadnessDelta: Float = 0f,
    val anxietyDelta: Float = 0f,
    val trustDelta: Float = 0f
) {
    init {
        require(type.isNotBlank() && type.length <= 48)
        require(listOf(fearDelta, stressDelta, happinessDelta, confidenceDelta, moraleDelta,
            angerDelta, sadnessDelta, anxietyDelta, trustDelta).all { it.isFinite() })
    }
    companion object {
        fun betrayal() = PsychologicalStimulus("BETRAYAL", angerDelta = 28f, sadnessDelta = 12f, trustDelta = -35f, stressDelta = 12f)
        fun bereavement() = PsychologicalStimulus("BEREAVEMENT", sadnessDelta = 35f, happinessDelta = -25f, stressDelta = 18f, anxietyDelta = 8f)
        fun reassurance() = PsychologicalStimulus("REASSURANCE", fearDelta = -12f, anxietyDelta = -15f, stressDelta = -8f, trustDelta = 5f, moraleDelta = 4f)
        fun achievement() = PsychologicalStimulus("ACHIEVEMENT", happinessDelta = 12f, confidenceDelta = 10f, moraleDelta = 8f, sadnessDelta = -4f)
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

/** Stateful emotion simulation. Persist the returned PsychologicalState in the owning character runtime. */
object PsychologicalStateSystem {
    fun create(scene: GameObjectScene, characterId: String): PsychologicalState {
        val character = scene.find(characterId) ?: error("Character not found.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        return PsychologicalState(characterId)
    }

    fun applyStimulus(state: PsychologicalState, stimulus: PsychologicalStimulus): PsychologicalUpdate {
        val next = state.copy(
            fear = bounded(state.fear + stimulus.fearDelta),
            stress = bounded(state.stress + stimulus.stressDelta),
            happiness = bounded(state.happiness + stimulus.happinessDelta),
            confidence = bounded(state.confidence + stimulus.confidenceDelta),
            morale = bounded(state.morale + stimulus.moraleDelta),
            anger = bounded(state.anger + stimulus.angerDelta),
            sadness = bounded(state.sadness + stimulus.sadnessDelta),
            anxiety = bounded(state.anxiety + stimulus.anxietyDelta),
            trust = bounded(state.trust + stimulus.trustDelta),
            lastStimulus = stimulus.type
        )
        return PsychologicalUpdate(next, transitionEvents(state, next) +
            PsychologicalEvent("STIMULUS_APPLIED", state.characterId,
                stimulus.stressDelta + stimulus.fearDelta + stimulus.angerDelta + stimulus.sadnessDelta +
                    stimulus.anxietyDelta, stimulus.type))
    }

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

        val survivalPressure = survival?.let { max(100f - it.hunger, 100f - it.thirst) / 100f } ?: 0f
        val hygienePressure = dailyNeeds?.let { max(max(100f - it.hygiene, it.bladder), it.bowel) / 100f } ?: 0f
        val needsPressure = max(survivalPressure, hygienePressure).coerceIn(0f, 1f)
        val e = environment
        val fearTarget = (e.threatLevel * 100f * config.threatFearWeight +
            e.painLevel * 18f + (1f - e.safety) * 12f + e.uncertainty * 12f).coerceIn(0f, 100f)
        val stressTarget = (e.threatLevel * 52f + e.painLevel * 32f * config.painStressWeight +
            needsPressure * 35f * config.needsStressWeight + e.isolation * 12f +
            e.uncertainty * 20f + e.frustration * 18f - e.socialSupport * 18f -
            e.comfort * 12f - e.reliableSupport * 12f).coerceIn(0f, 100f)
        val angerTarget = (e.provocation * 62f + e.frustration * 42f + e.betrayal * 48f +
            e.painLevel * 12f - e.safety * 8f - e.socialSupport * 12f).coerceIn(0f, 100f)
        val sadnessTarget = (e.loss * 78f + e.isolation * 22f + e.painLevel * 12f -
            e.socialSupport * 25f - e.comfort * 12f - e.recentSuccess * 8f).coerceIn(0f, 100f)
        val anxietyTarget = (e.uncertainty * 58f + e.threatLevel * 38f + e.isolation * 12f +
            needsPressure * 18f - e.safety * 12f - e.reliableSupport * 24f).coerceIn(0f, 100f)

        val happinessDrift = (e.recentSuccess * 16f + e.socialSupport * 9f + e.comfort * 7f -
            e.threatLevel * 12f - e.painLevel * 10f - needsPressure * 8f - e.isolation * 4f -
            e.loss * 16f - e.betrayal * 8f) * config.happinessDriftPerSecond

        fun move(current: Float, target: Float, rise: Float, recovery: Float) =
            approach(current, target, (if (target > current) rise else recovery) * deltaSeconds)

        val fear = move(state.fear, fearTarget, config.fearRisePerSecond, config.fearRecoveryPerSecond)
        val stress = move(state.stress, stressTarget, config.stressRisePerSecond, config.stressRecoveryPerSecond)
        val anger = move(state.anger, angerTarget, config.angerRisePerSecond, config.angerRecoveryPerSecond)
        val sadness = move(state.sadness, sadnessTarget, config.sadnessRisePerSecond, config.sadnessRecoveryPerSecond)
        val anxiety = move(state.anxiety, anxietyTarget, config.anxietyRisePerSecond, config.anxietyRecoveryPerSecond)
        val happiness = bounded(state.happiness + happinessDrift * deltaSeconds)
        val confidenceTarget = (50f + e.recentSuccess * 35f + e.socialSupport * 12f +
            e.reliableSupport * 12f - e.threatLevel * 20f - e.painLevel * 12f -
            e.betrayal * 22f).coerceIn(0f, 100f)
        val confidence = move(state.confidence, confidenceTarget, 2f, 1f)
        val trustTarget = (50f + e.reliableSupport * 42f + e.socialSupport * 8f -
            e.betrayal * 72f - e.isolation * 8f).coerceIn(0f, 100f)
        val trust = move(state.trust, trustTarget, 1.2f, config.trustRecoveryPerSecond)
        val moraleTarget = (happiness * 0.34f + confidence * 0.24f + trust * 0.12f +
            e.socialSupport * 16f + e.recentSuccess * 12f - stress * 0.12f -
            sadness * 0.18f - anxiety * 0.08f - anger * 0.05f).coerceIn(0f, 100f)
        val morale = move(state.morale, moraleTarget, 1.5f, 0.9f)
        val next = state.copy(fear = fear, stress = stress, happiness = happiness,
            confidence = confidence, morale = morale, anger = anger, sadness = sadness,
            anxiety = anxiety, trust = trust, elapsedSeconds = state.elapsedSeconds + deltaSeconds)
        return PsychologicalUpdate(next, transitionEvents(state, next))
    }

    /** Combines nearby social bonds with environmental conditions as actual simulation inputs. */
    fun updateWithSocialContext(
        scene: GameObjectScene,
        state: PsychologicalState,
        deltaSeconds: Float,
        social: SocialRelationshipSystem,
        environment: PsychologicalEnvironment = PsychologicalEnvironment(),
        survival: SurvivalNeedsState? = null,
        dailyNeeds: DailyNeedsState? = null,
        config: PsychologicalConfig = PsychologicalConfig()
    ): PsychologicalUpdate {
        val influence = social.influence(scene, state.characterId)
        val socialEnvironment = environment.copy(
            socialSupport = max(environment.socialSupport, influence.nearbySupport),
            reliableSupport = max(environment.reliableSupport, (influence.trust.coerceIn(0f, 100f) / 100f) * influence.nearbySupport),
            provocation = max(environment.provocation, (influence.nearbyEnemies * 0.18f).coerceAtMost(1f))
        )
        return update(scene, state, deltaSeconds, socialEnvironment, survival, dailyNeeds, config)
    }

    fun effects(state: PsychologicalState): PsychologicalEffects {
        val fearPenalty = state.fear / 250f
        val stressPenalty = state.stress / 300f
        val overloadPenalty = if (state.emotionallyOverloaded) 0.12f else 0f
        return PsychologicalEffects(
            movementSpeedMultiplier = (1f - fearPenalty - stressPenalty - state.sadness / 900f).coerceIn(0.4f, 1.08f),
            sprintAllowed = !state.panic && state.anger < 95f,
            decisionDelayMultiplier = (1f + state.stress / 80f + state.fear / 120f +
                state.anxiety / 150f + overloadPenalty).coerceIn(1f, 3.8f),
            accuracyMultiplier = (1f - state.fear / 180f - state.stress / 220f -
                state.anger / 500f - state.anxiety / 260f).coerceIn(0.2f, 1f),
            socialEngagementMultiplier = (1f - state.stress / 125f - state.fear / 180f -
                state.sadness / 220f - state.anger / 260f).coerceIn(0.05f, 1f)
        )
    }

    /** Returns real blend-shape weights; apply them through the character's facial rig. */
    fun facialWeights(state: PsychologicalState): Map<String, Float> {
        val candidates = listOf(
            "fear" to state.fear, "anger" to state.anger, "sad" to state.sadness,
            "pain" to state.stress, "happy" to (state.happiness * (1f - state.stress / 140f)).coerceIn(0f, 100f)
        )
        val selected = candidates.maxByOrNull { it.second } ?: return emptyMap()
        val intensity = (selected.second / 100f).coerceIn(0f, 1f)
        return if (intensity < 0.18f) emptyMap() else FacialExpressionSystem.weights(selected.first, intensity)
    }

    fun effectiveMoveSpeed(baseMoveSpeed: Float, state: PsychologicalState): Float {
        require(baseMoveSpeed.isFinite() && baseMoveSpeed >= 0f)
        return baseMoveSpeed * effects(state).movementSpeedMultiplier
    }

    private fun bounded(value: Float) = value.coerceIn(0f, 100f)
    private fun approach(current: Float, target: Float, amount: Float): Float =
        if (current < target) min(target, current + amount) else max(target, current - amount)

    private fun transitionEvents(previous: PsychologicalState, next: PsychologicalState): List<PsychologicalEvent> {
        val events = mutableListOf<PsychologicalEvent>()
        fun threshold(name: String, before: Float, after: Float, high: Float = 70f) {
            if (before < high && after >= high) events += PsychologicalEvent("${name}_HIGH", next.characterId, after, "$name reached a high level.")
            if (before >= high && after < high) events += PsychologicalEvent("${name}_RECOVERED", next.characterId, after, "$name fell below its high threshold.")
        }
        threshold("FEAR", previous.fear, next.fear, 60f)
        threshold("ANGER", previous.anger, next.anger)
        threshold("SADNESS", previous.sadness, next.sadness, 75f)
        threshold("ANXIETY", previous.anxiety, next.anxiety)
        threshold("STRESS", previous.stress, next.stress)
        if (!previous.panic && next.panic) events += PsychologicalEvent("PANIC_STARTED", next.characterId, max(next.fear, max(next.stress, next.anxiety)), "Character entered a panic state.")
        if (previous.panic && !next.panic) events += PsychologicalEvent("PANIC_ENDED", next.characterId, max(next.fear, max(next.stress, next.anxiety)), "Character recovered from panic.")
        if (!previous.distressed && next.distressed) events += PsychologicalEvent("DISTRESS_STARTED", next.characterId, max(next.fear, max(next.stress, next.anxiety)), "Emotional distress reached a critical level.")
        if (previous.distressed && !next.distressed) events += PsychologicalEvent("DISTRESS_ENDED", next.characterId, 0f, "Character is no longer highly distressed.")
        if (!previous.positiveMood && next.positiveMood) events += PsychologicalEvent("POSITIVE_MOOD", next.characterId, next.happiness, "Character entered a positive mood.")
        if (previous.morale >= 25f && next.morale < 25f) events += PsychologicalEvent("MORALE_COLLAPSE", next.characterId, next.morale, "Morale fell below the critical threshold.")
        return events
    }
}
