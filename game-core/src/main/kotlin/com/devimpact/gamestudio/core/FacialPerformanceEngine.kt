package com.devimpact.gamestudio.core

/**
 * Deterministic facial-performance layer built on the engine's real vertex morph system.
 *
 * This is deliberately data-driven: expressions, asymmetric eye controls, blinks and
 * phoneme poses resolve to existing MorphTargets IDs and are applied by MorphTargets.apply,
 * which changes mesh vertex positions and recalculates normals. It does not draw UI decals.
 */
enum class FacialExpression {
    NEUTRAL, HAPPY, SAD, ANGRY, SURPRISED, DISGUSTED, FEARFUL
}

enum class FacialViseme {
    REST, AA, EE, OH, OO, FV, MBP, L, TH
}

data class FacialPerformanceFrame(
    val expression: FacialExpression = FacialExpression.NEUTRAL,
    val expressionWeight: Float = 1f,
    val leftBlink: Float = 0f,
    val rightBlink: Float = 0f,
    val viseme: FacialViseme = FacialViseme.REST,
    val visemeWeight: Float = 0f,
    val leftBrowRaise: Float = 0f,
    val rightBrowRaise: Float = 0f
) {
    init {
        listOf(expressionWeight, leftBlink, rightBlink, visemeWeight, leftBrowRaise, rightBrowRaise)
            .forEach { require(it.isFinite() && it in 0f..1f) { "Facial performance controls must be finite values in 0..1." } }
    }
}

object FacialPerformanceEngine {
    private val expressionTargets = mapOf(
        FacialExpression.NEUTRAL to emptyMap(),
        FacialExpression.HAPPY to mapOf("mouth_corner_angle" to 0.85f, "cheek_fullness" to 0.25f),
        FacialExpression.SAD to mapOf("mouth_corner_drop" to 0.85f, "age_nasolabial_left" to 0.12f, "age_nasolabial_right" to 0.12f),
        FacialExpression.ANGRY to mapOf("brow_prominence" to 0.55f, "brow_angle" to 0.8f, "mouth_corner_drop" to 0.25f),
        FacialExpression.SURPRISED to mapOf("eyelid_opening" to 1f, "brow_height" to 0.9f, "mouth_width" to 0.35f),
        FacialExpression.DISGUSTED to mapOf("mouth_corner_drop" to 0.35f, "nose_tip_rotation" to 0.35f),
        FacialExpression.FEARFUL to mapOf("eyelid_opening" to 0.8f, "brow_height" to 0.8f, "mouth_corner_drop" to 0.45f)
    )

    private val visemeTargets = mapOf(
        FacialViseme.REST to emptyMap(),
        FacialViseme.AA to mapOf("mouth_width" to 0.65f, "lower_lip_fullness" to 0.55f, "upper_lip_fullness" to 0.25f),
        FacialViseme.EE to mapOf("mouth_width" to 0.85f, "upper_lip_fullness" to 0.2f, "mouth_corner_angle" to 0.2f),
        FacialViseme.OH to mapOf("mouth_width" to 0.25f, "lip_fullness" to 0.75f),
        FacialViseme.OO to mapOf("mouth_width" to 0.15f, "lip_fullness" to 0.9f),
        FacialViseme.FV to mapOf("upper_lip_fullness" to 0.65f, "lower_lip_fullness" to 0.35f),
        FacialViseme.MBP to mapOf("upper_lip_fullness" to 0.8f, "lower_lip_fullness" to 0.8f, "mouth_width" to 0.15f),
        FacialViseme.L to mapOf("lower_lip_fullness" to 0.45f, "mouth_width" to 0.35f),
        FacialViseme.TH to mapOf("lower_lip_fullness" to 0.6f, "mouth_width" to 0.3f)
    )

    private val knownTargets = MorphTargets.definitions.map { it.id }.toSet()

    /** Resolves controls to normalized blend-shape weights, merging with authored character weights. */
    fun resolve(
        frame: FacialPerformanceFrame,
        authoredWeights: Map<String, Float> = emptyMap()
    ): Map<String, Float> {
        MorphTargets.validate(authoredWeights)
        val result = authoredWeights.toMutableMap()

        fun add(targets: Map<String, Float>, intensity: Float) {
            if (intensity <= 0f) return
            targets.forEach { (id, amount) ->
                require(id in knownTargets) { "Facial performance references missing morph target '$id'." }
                val contribution = (amount * intensity).coerceIn(0f, 1f)
                result[id] = ((result[id] ?: 0f) + contribution).coerceIn(0f, 1f)
            }
        }

        add(expressionTargets.getValue(frame.expression), frame.expressionWeight)
        add(visemeTargets.getValue(frame.viseme), frame.visemeWeight)

        // Blink closes the eyelid by reducing the opening target; the target is a real
        // vertex deformation shared by both eyes, while eye-height controls retain asymmetry.
        val blink = maxOf(frame.leftBlink, frame.rightBlink)
        if (blink > 0f) {
            val closure = blink * 0.9f
            result["eyelid_opening"] = maxOf(result["eyelid_opening"] ?: 0f, closure)
        }
        if (frame.leftBrowRaise > 0f) add(mapOf("left_brow_height" to frame.leftBrowRaise), 1f)
        if (frame.rightBrowRaise > 0f) add(mapOf("right_brow_height" to frame.rightBrowRaise), 1f)

        MorphTargets.validate(result)
        return result
    }

    /** Applies the resolved performance directly to a GltfModel's vertex buffers. */
    fun apply(
        model: GltfModel,
        frame: FacialPerformanceFrame,
        authoredWeights: Map<String, Float> = emptyMap()
    ): GltfModel = MorphTargets.apply(model, resolve(frame, authoredWeights))
}
