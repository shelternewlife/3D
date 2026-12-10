package com.devimpact.gamestudio.core

/**
 * Deterministic facial-performance entry point for the engine's shared morph library.
 *
 * Expression, viseme, authored and asymmetric controls are represented as independent
 * source layers, arbitrated centrally, then applied to the bind model through MorphTargets.
 * Geometry-level eyelid/lip contact and mandible kinematics remain separate solvers.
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

    /** Resolves controls through the central conflict arbiter and preserves authored morphs. */
    fun resolve(
        frame: FacialPerformanceFrame,
        authoredWeights: Map<String, Float> = emptyMap()
    ): Map<String, Float> {
        MorphTargets.validate(authoredWeights)
        val layers = mutableListOf<FacialMotionLayer>()
        if (authoredWeights.isNotEmpty()) {
            layers += FacialMotionLayer("authored", 0, authoredWeights)
        }
        val expression = expressionTargets.getValue(frame.expression).mapValues { it.value * frame.expressionWeight }
        if (expression.isNotEmpty()) layers += FacialMotionLayer("expression", 20, expression)
        val viseme = visemeTargets.getValue(frame.viseme).mapValues { it.value * frame.visemeWeight }
        if (viseme.isNotEmpty()) layers += FacialMotionLayer("viseme", 30, viseme)
        val blink = maxOf(frame.leftBlink, frame.rightBlink)
        if (blink > 0f) layers += FacialMotionLayer("blink", 40, mapOf("eye_blink" to blink))
        val brows = buildMap {
            if (frame.leftBrowRaise > 0f) put("left_brow_height", frame.leftBrowRaise)
            if (frame.rightBrowRaise > 0f) put("right_brow_height", frame.rightBrowRaise)
        }
        if (brows.isNotEmpty()) layers += FacialMotionLayer("brows", 20, brows)
        return FacialPerformanceOrchestrator.resolve(layers).weights
    }

    /** Applies the resolved performance directly to a GltfModel's vertex buffers. */
    fun apply(
        model: GltfModel,
        frame: FacialPerformanceFrame,
        authoredWeights: Map<String, Float> = emptyMap()
    ): GltfModel = MorphTargets.apply(model, resolve(frame, authoredWeights))
}
