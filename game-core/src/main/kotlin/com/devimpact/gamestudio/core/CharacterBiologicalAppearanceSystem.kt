package com.devimpact.gamestudio.core

import kotlin.math.max
import kotlin.math.min

/** Output of the age-dependent appearance model. Weights are consumed by the real vertex morph pipeline. */
data class HumanAppearanceProfile(
    val morphWeights: Map<String, Float>,
    val skinRoughness: Float,
    val pigmentationFade: Float,
    val hairGreyBlend: Float,
    val hairDensityFactor: Float,
    val hairLengthFactor: Float
)

/**
 * Applies an age profile to actual character assets. The caller supplies the immutable base hair
 * groom so repeated simulation ticks never compound colour or density changes.
 * Facial/body deformation is returned as per-vertex MorphTargets input for the same imported model.
 */
object CharacterBiologicalAppearanceSystem {
    fun profile(ageYears: Float, genetics: Float = 0.5f, sunExposure: Float = 0.25f): HumanAppearanceProfile {
        require(ageYears.isFinite() && ageYears in 0f..120f)
        require(genetics.isFinite() && genetics in 0f..1f)
        require(sunExposure.isFinite() && sunExposure in 0f..1f)
        val aging = ((ageYears - 25f) / 75f).coerceIn(0f, 1f)
        val wrinkle = ((ageYears - 28f) / 62f).coerceIn(0f, 1f) * (0.72f + genetics * 0.28f) *
            (0.8f + sunExposure * 0.4f)
        val weight = min(1f, wrinkle)
        return HumanAppearanceProfile(
            morphWeights = mapOf(
                "age_forehead_folds" to weight * 0.72f,
                "age_crows_feet_left" to weight * 0.62f,
                "age_crows_feet_right" to weight * 0.62f,
                "age_nasolabial_left" to weight * 0.82f,
                "age_nasolabial_right" to weight * 0.82f,
                "age_jowl_softening" to weight * 0.55f,
                "cheek_fullness" to aging * 0.16f,
                "upper_eyelid_fullness" to aging * 0.24f
            ),
            skinRoughness = (0.48f + aging * 0.28f + sunExposure * 0.08f).coerceIn(0f, 1f),
            pigmentationFade = aging * 0.18f,
            hairGreyBlend = ((ageYears - 30f) / 55f).coerceIn(0f, 1f) * (0.65f + genetics * 0.35f),
            hairDensityFactor = (1f - ((ageYears - 35f) / 85f).coerceIn(0f, 1f) * 0.28f),
            hairLengthFactor = max(0.55f, 1f - aging * 0.08f)
        )
    }

    /** Deforms the supplied imported humanoid mesh using localized vertex-level morph targets. */
    fun deformModel(model: GltfModel, profile: HumanAppearanceProfile): GltfModel =
        MorphTargets.apply(model, profile.morphWeights)

    /** Updates the scene character's material and groomed hair from the supplied original groom. */
    fun applyToScene(scene: GameObjectScene, characterId: String, profile: HumanAppearanceProfile,
                     originalHair: HairGroomComponent? = null) {
        val obj = scene.find(characterId) ?: error("Character '$characterId' not found.")
        require(obj.active && obj.type == GameObjectType.CHARACTER && obj.character != null)
        obj.material?.let { material ->
            val fade = profile.pigmentationFade
            obj.material = material.copy(
                color = Float3(
                    (material.color.x * (1f - fade) + 0.56f * fade).coerceIn(0f, 1f),
                    (material.color.y * (1f - fade) + 0.52f * fade).coerceIn(0f, 1f),
                    (material.color.z * (1f - fade) + 0.48f * fade).coerceIn(0f, 1f)
                ),
                roughness = profile.skinRoughness
            )
        }
        val base = originalHair ?: obj.hairGroom ?: return
        val settings = base.settings
        val grey = profile.hairGreyBlend
        val density = (settings.density * profile.hairDensityFactor).toInt().coerceIn(24, 1800)
        val updatedSettings = settings.copy(
            density = density,
            length = (settings.length * profile.hairLengthFactor).coerceIn(0.02f, 1.2f),
            colorR = settings.colorR * (1f - grey) + 0.62f * grey,
            colorG = settings.colorG * (1f - grey) + 0.62f * grey,
            colorB = settings.colorB * (1f - grey) + 0.62f * grey
        )
        val guides = base.guides.take(density).map { guide ->
            guide.copy(length = (guide.length * profile.hairLengthFactor).coerceIn(0.005f, 1.5f))
        }
        obj.hairGroom = base.copy(settings = updatedSettings, guides = guides,
            selectedGuideIds = base.selectedGuideIds.intersect(guides.map { it.id }.toSet()))
    }
}
