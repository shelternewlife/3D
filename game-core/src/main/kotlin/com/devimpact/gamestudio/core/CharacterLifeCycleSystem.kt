package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class CharacterLifeStage { INFANT, TODDLER, CHILD, TEENAGER, ADULT, ELDER, DECEASED }

@Serializable
data class LifeStageThresholds(
    val toddlerYears: Float = 2f,
    val childYears: Float = 6f,
    val teenagerYears: Float = 13f,
    val adultYears: Float = 18f,
    val elderYears: Float = 65f
) {
    init {
        require(listOf(toddlerYears, childYears, teenagerYears, adultYears, elderYears).all { it.isFinite() && it >= 0f })
        require(toddlerYears < childYears && childYears < teenagerYears && teenagerYears < adultYears && adultYears < elderYears)
    }
}

@Serializable
data class CharacterLifeCycleState(
    val characterId: String,
    val ageYears: Float = 0f,
    val lifeExpectancyYears: Float = 100f,
    val agingRate: Float = 1f,
    val elapsedRealSeconds: Double = 0.0,
    val alive: Boolean = true,
    val stage: CharacterLifeStage = CharacterLifeStage.INFANT
) {
    init {
        require(characterId.isNotBlank())
        require(ageYears.isFinite() && ageYears >= 0f)
        require(lifeExpectancyYears.isFinite() && lifeExpectancyYears > 0f)
        require(agingRate.isFinite() && agingRate >= 0f)
        require(elapsedRealSeconds.isFinite() && elapsedRealSeconds >= 0.0)
        require((alive && stage != CharacterLifeStage.DECEASED) || (!alive && stage == CharacterLifeStage.DECEASED))
        require(ageYears <= lifeExpectancyYears || !alive)
    }
}

@Serializable
data class LifeStageConfig(
    val thresholds: LifeStageThresholds = LifeStageThresholds(),
    val infantYears: Float = 0.25f,
    val deathAtLifeExpectancy: Boolean = true
) {
    init { require(infantYears.isFinite() && infantYears > 0f && infantYears <= thresholds.toddlerYears) }
}

@Serializable
data class CharacterLifeCycleEvent(val characterId: String, val type: String, val previous: CharacterLifeStage,
    val current: CharacterLifeStage, val ageYears: Float)

data class LifeStageUpdate(val state: CharacterLifeCycleState, val events: List<CharacterLifeCycleEvent>)
data class LifeStageEffects(
    val movementSpeedMultiplier: Float,
    val staminaMultiplier: Float,
    val healthRecoveryMultiplier: Float,
    val bodyHeightMultiplier: Float,
    val bodyMassMultiplier: Float,
    val fertilityEligible: Boolean
)

@Serializable
data class LifeStageSnapshot(val characters: List<CharacterLifeCycleState> = emptyList()) {
    init { require(characters.map { it.characterId }.distinct().size == characters.size) }
}

/** Deterministic, serializable age progression and life-stage simulation. */
class CharacterLifeCycleSystem(
    initial: LifeStageSnapshot = LifeStageSnapshot(),
    private val config: LifeStageConfig = LifeStageConfig()
) {
    private val states = linkedMapOf<String, CharacterLifeCycleState>().apply {
        initial.characters.forEach { put(it.characterId, it) }
    }

    fun create(scene: GameObjectScene, characterId: String, ageYears: Float = 18f,
        lifeExpectancyYears: Float = 100f, agingRate: Float = 1f): CharacterLifeCycleState {
        val character = scene.find(characterId) ?: error("Character does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        require(ageYears.isFinite() && ageYears >= 0f && lifeExpectancyYears.isFinite() &&
            lifeExpectancyYears > 0f && ageYears <= lifeExpectancyYears)
        require(agingRate.isFinite() && agingRate >= 0f)
        require(characterId !in states) { "Life state already exists." }
        val state = CharacterLifeCycleState(characterId, ageYears, lifeExpectancyYears, agingRate,
            alive = ageYears < lifeExpectancyYears || !config.deathAtLifeExpectancy,
            stage = stageFor(ageYears, lifeExpectancyYears, ageYears >= lifeExpectancyYears))
        states[characterId] = state
        return state
    }

    fun state(characterId: String): CharacterLifeCycleState? = states[characterId]
    fun all(): List<CharacterLifeCycleState> = states.values.toList()

    fun advance(scene: GameObjectScene, characterId: String, deltaSeconds: Double): LifeStageUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0.0..31536000.0)
        val character = scene.find(characterId) ?: error("Character does not exist.")
        require(character.type == GameObjectType.CHARACTER && character.character != null)
        val old = states[characterId] ?: error("Character life state has not been created.")
        if (!character.active || !old.alive || deltaSeconds == 0.0) return LifeStageUpdate(old, emptyList())
        val age = (old.ageYears + deltaSeconds * old.agingRate / SECONDS_PER_YEAR).toFloat()
        val died = config.deathAtLifeExpectancy && age >= old.lifeExpectancyYears
        val boundedAge = if (died) old.lifeExpectancyYears else age
        val nextStage = stageFor(boundedAge, old.lifeExpectancyYears, died)
        val next = old.copy(ageYears = boundedAge, elapsedRealSeconds = old.elapsedRealSeconds + deltaSeconds,
            alive = !died, stage = nextStage)
        states[characterId] = next
        val events = buildList {
            if (old.stage != next.stage) add(CharacterLifeCycleEvent(characterId,
                if (died) "DIED_OF_OLD_AGE" else "LIFE_STAGE_CHANGED", old.stage, next.stage, boundedAge))
        }
        return LifeStageUpdate(next, events)
    }

    fun setAgingRate(characterId: String, rate: Float): CharacterLifeCycleState {
        require(rate.isFinite() && rate >= 0f)
        val old = states[characterId] ?: error("Character life state does not exist.")
        val next = old.copy(agingRate = rate)
        states[characterId] = next
        return next
    }

    fun effects(state: CharacterLifeCycleState): LifeStageEffects {
        if (!state.alive) return LifeStageEffects(0f, 0f, 0f, 1f, 1f, false)
        val age = state.ageYears
        val height = when {
            age < config.thresholds.toddlerYears -> 0.45f + 0.275f * (age / config.thresholds.toddlerYears)
            age < config.thresholds.adultYears -> 0.725f + 0.275f * ((age - config.thresholds.toddlerYears) /
                (config.thresholds.adultYears - config.thresholds.toddlerYears))
            else -> 1f - ((age - config.thresholds.elderYears).coerceAtLeast(0f) * 0.0015f).coerceAtMost(0.06f)
        }.coerceIn(0.4f, 1f)
        val elderFactor = if (age < config.thresholds.elderYears) 0f else
            ((age - config.thresholds.elderYears) / 35f).coerceIn(0f, 1f)
        val childFactor = if (age < config.thresholds.adultYears)
            (age / config.thresholds.adultYears).coerceIn(0.35f, 1f) else 1f
        return LifeStageEffects(
            movementSpeedMultiplier = (childFactor * (1f - elderFactor * 0.3f)).coerceIn(0.45f, 1f),
            staminaMultiplier = (childFactor * (1f - elderFactor * 0.4f)).coerceIn(0.3f, 1f),
            healthRecoveryMultiplier = (1f - elderFactor * 0.25f).coerceIn(0.65f, 1f),
            bodyHeightMultiplier = height,
            bodyMassMultiplier = (0.55f + 0.45f * childFactor - elderFactor * 0.08f).coerceIn(0.4f, 1f),
            fertilityEligible = age >= config.thresholds.adultYears && age < config.thresholds.elderYears
        )
    }

    fun registerParentChild(scene: GameObjectScene, social: SocialRelationshipSystem,
        parentId: String, childId: String): SocialBond {
        val parent = states[parentId] ?: error("Parent life state is missing.")
        val child = states[childId] ?: error("Child life state is missing.")
        require(parent.alive && child.alive && parentId != childId)
        require(parent.ageYears >= config.thresholds.adultYears && child.ageYears < config.thresholds.adultYears)
        return social.setFamilyRelation(scene, parentId, childId, FamilyRelation.PARENT)
    }

    fun snapshot(): LifeStageSnapshot = LifeStageSnapshot(states.values.toList())

    private fun stageFor(age: Float, expectancy: Float, deceased: Boolean): CharacterLifeStage {
        if (deceased) return CharacterLifeStage.DECEASED
        val t = config.thresholds
        return when {
            age < config.infantYears -> CharacterLifeStage.INFANT
            age < t.toddlerYears -> CharacterLifeStage.TODDLER
            age < t.childYears -> CharacterLifeStage.CHILD
            age < t.teenagerYears -> CharacterLifeStage.CHILD
            age < t.adultYears -> CharacterLifeStage.TEENAGER
            age < t.elderYears -> CharacterLifeStage.ADULT
            else -> CharacterLifeStage.ELDER
        }
    }

    companion object { private const val SECONDS_PER_YEAR = 31557600.0 }
}
