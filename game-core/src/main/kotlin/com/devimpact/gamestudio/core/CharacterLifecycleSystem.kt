package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class HumanLifeStage { INFANCY, CHILDHOOD, ADOLESCENCE, ADULTHOOD, MIDDLE_AGE, ELDERLY }

@Serializable
data class CharacterLifeState(
    val characterId: String,
    val ageYears: Float = 20f,
    val ageDays: Float = 0f,
    val birthHeight: Float = 1.8f,
    val birthRadius: Float = 0.35f,
    val baseMoveSpeed: Float = 5f,
    val growthEnabled: Boolean = true,
    val lastStage: HumanLifeStage = stageFor(ageYears)
) {
    init {
        require(characterId.isNotBlank())
        require(ageYears.isFinite() && ageYears in 0f..120f)
        require(ageDays.isFinite() && ageDays >= 0f)
        require(birthHeight.isFinite() && birthHeight in 0.35f..3.5f)
        require(birthRadius.isFinite() && birthRadius in 0.08f..1.2f)
        require(baseMoveSpeed.isFinite() && baseMoveSpeed >= 0f)
    }
    val stage: HumanLifeStage get() = stageFor(ageYears)
    companion object {
        fun stageFor(age: Float): HumanLifeStage = when {
            age < 2f -> HumanLifeStage.INFANCY
            age < 12f -> HumanLifeStage.CHILDHOOD
            age < 18f -> HumanLifeStage.ADOLESCENCE
            age < 40f -> HumanLifeStage.ADULTHOOD
            age < 65f -> HumanLifeStage.MIDDLE_AGE
            else -> HumanLifeStage.ELDERLY
        }
    }
}

@Serializable
data class CharacterGrowthProfile(
    val heightFactor: Float,
    val bodyRadiusFactor: Float,
    val movementFactor: Float,
    val postureLeanDegrees: Float,
    val skinAgeBlend: Float,
    val growthCompletion: Float
)

@Serializable
data class LifeStageEvent(val characterId: String, val from: HumanLifeStage, val to: HumanLifeStage, val ageYears: Float)

data class CharacterLifeUpdate(
    val state: CharacterLifeState,
    val profile: CharacterGrowthProfile,
    val events: List<LifeStageEvent>
)

/** Age progression, growth and visible body-proportion updates. Age is simulated in game-time seconds. */
object CharacterLifecycleSystem {
    fun create(scene: GameObjectScene, characterId: String, ageYears: Float = 20f): CharacterLifeState {
        require(ageYears.isFinite() && ageYears in 0f..120f)
        val obj = requireCharacter(scene, characterId)
        val body = obj.character!!
        return CharacterLifeState(characterId, ageYears, birthHeight = body.height,
            birthRadius = body.radius, baseMoveSpeed = body.moveSpeed)
    }

    fun advance(scene: GameObjectScene, state: CharacterLifeState, deltaSeconds: Float,
                gameSecondsPerYear: Float = 31_536_000f): CharacterLifeUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f)
        require(gameSecondsPerYear.isFinite() && gameSecondsPerYear >= 60f)
        val obj = requireCharacter(scene, state.characterId)
        val nextAge = min(120f, state.ageYears + deltaSeconds / gameSecondsPerYear)
        val next = state.copy(ageYears = nextAge, ageDays = state.ageDays + deltaSeconds / 86400f)
        val profile = growthProfile(next)
        if (state.growthEnabled) applyVisibleGrowth(obj, state, profile)
        val events = if (state.stage != next.stage)
            listOf(LifeStageEvent(state.characterId, state.stage, next.stage, nextAge)) else emptyList()
        return CharacterLifeUpdate(next.copy(lastStage = next.stage), profile, events)
    }

    /** Applies a birth/adoption/age correction and immediately recalculates body proportions. */
    fun setAge(scene: GameObjectScene, state: CharacterLifeState, ageYears: Float): CharacterLifeUpdate {
        require(ageYears.isFinite() && ageYears in 0f..120f)
        val obj = requireCharacter(scene, state.characterId)
        val next = state.copy(ageYears = ageYears, lastStage = state.stage)
        val profile = growthProfile(next)
        if (state.growthEnabled) applyVisibleGrowth(obj, state, profile)
        val events = if (state.stage != next.stage)
            listOf(LifeStageEvent(state.characterId, state.stage, next.stage, ageYears)) else emptyList()
        return CharacterLifeUpdate(next, profile, events)
    }

    fun growthProfile(state: CharacterLifeState): CharacterGrowthProfile {
        val age = state.ageYears
        val height = when {
            age < 2f -> 0.48f + 0.20f * (age / 2f)
            age < 12f -> 0.68f + 0.25f * ((age - 2f) / 10f)
            age < 18f -> 0.93f + 0.07f * ((age - 12f) / 6f)
            else -> 1f
        }
        val radius = when {
            age < 2f -> 0.55f + 0.15f * (age / 2f)
            age < 12f -> 0.70f + 0.22f * ((age - 2f) / 10f)
            age < 18f -> 0.92f + 0.08f * ((age - 12f) / 6f)
            else -> 1f
        }
        val ageFactor = ((age - 40f) / 65f).coerceIn(0f, 1f)
        return CharacterGrowthProfile(
            heightFactor = height * (1f - 0.07f * ageFactor),
            bodyRadiusFactor = radius * (1f + 0.025f * ageFactor),
            movementFactor = (1f - 0.32f * ageFactor).coerceIn(0.55f, 1f),
            postureLeanDegrees = ageFactor * 5f,
            skinAgeBlend = ageFactor,
            growthCompletion = (age / 18f).coerceIn(0f, 1f)
        )
    }

    private fun applyVisibleGrowth(obj: GameObject, state: CharacterLifeState, profile: CharacterGrowthProfile) {
        val body = obj.character ?: error("Character component missing.")
        val height = (state.birthHeight * profile.heightFactor).coerceAtLeast(0.35f)
        val radius = (state.birthRadius * profile.bodyRadiusFactor).coerceAtLeast(0.08f)
        body.let {
            obj.character = it.copy(height = height, radius = radius,
                moveSpeed = state.baseMoveSpeed * profile.movementFactor)
        }
        val baseScale = obj.transform.scale
        val oldHeightFactor = if (body.height > 0f) height / body.height else 1f
        val oldRadiusFactor = if (body.radius > 0f) radius / body.radius else 1f
        obj.transform = obj.transform.copy(
            scale = Float3(baseScale.x * oldRadiusFactor, baseScale.y * oldHeightFactor, baseScale.z * oldRadiusFactor),
            rotationDegrees = obj.transform.rotationDegrees.copy(x = profile.postureLeanDegrees)
        )
        val material = obj.material
        if (material != null && profile.skinAgeBlend > 0f) {
            val blend = profile.skinAgeBlend * 0.12f
            obj.material = material.copy(color = Float3(
                (material.color.x * (1f - blend) + 0.48f * blend).coerceIn(0f, 1f),
                (material.color.y * (1f - blend) + 0.43f * blend).coerceIn(0f, 1f),
                (material.color.z * (1f - blend) + 0.38f * blend).coerceIn(0f, 1f)
            ))
        }
    }

    private fun requireCharacter(scene: GameObjectScene, id: String): GameObject {
        val obj = scene.find(id) ?: error("Character '$id' not found.")
        require(obj.active && obj.type == GameObjectType.CHARACTER && obj.character != null)
        return obj
    }
}
