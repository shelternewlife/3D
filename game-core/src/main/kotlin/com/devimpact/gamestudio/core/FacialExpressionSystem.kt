package com.devimpact.gamestudio.core

/**
 * Reusable, composable human expression presets backed by real facial blend-shape targets.
 * Presets are normalized weights, not UI-only labels.
 */
object FacialExpressionSystem {
    private val presets: Map<String, Map<String, Float>> = linkedMapOf(
        "happy" to mapOf("smile" to 0.82f, "cheek_raise_left" to 0.48f, "cheek_raise_right" to 0.48f, "eye_squint_left" to 0.18f, "eye_squint_right" to 0.18f),
        "joy" to mapOf("smile" to 1f, "cheek_raise_left" to 0.85f, "cheek_raise_right" to 0.85f, "eye_squint_left" to 0.42f, "eye_squint_right" to 0.42f, "jaw_open" to 0.12f),
        "sad" to mapOf("frown" to 0.78f, "brow_furrow_left" to 0.42f, "brow_furrow_right" to 0.42f, "brow_raise_left" to 0.22f, "brow_raise_right" to 0.22f, "jaw_open" to 0.08f),
        "anger" to mapOf("brow_furrow" to 0.9f, "brow_furrow_left" to 0.65f, "brow_furrow_right" to 0.65f, "eye_squint_left" to 0.55f, "eye_squint_right" to 0.55f, "lip_press" to 0.75f),
        "fear" to mapOf("surprise" to 0.72f, "eye_wide_left" to 0.9f, "eye_wide_right" to 0.9f, "brow_raise_left" to 0.7f, "brow_raise_right" to 0.7f, "jaw_open" to 0.42f),
        "disgust" to mapOf("nose_wrinkle" to 0.82f, "upper_lip_raise" to 0.72f, "sneer_left" to 0.35f, "sneer_right" to 0.35f, "eye_squint_left" to 0.25f, "eye_squint_right" to 0.25f),
        "contempt_left" to mapOf("sneer_left" to 0.9f, "smile_left" to 0.38f, "eye_squint_left" to 0.22f),
        "contempt_right" to mapOf("sneer_right" to 0.9f, "smile_right" to 0.38f, "eye_squint_right" to 0.22f),
        "confused" to mapOf("brow_raise_left" to 0.68f, "brow_furrow_right" to 0.5f, "jaw_shift_left" to 0.2f, "smile_right" to 0.18f),
        "skeptical" to mapOf("brow_raise_left" to 0.65f, "eye_squint_right" to 0.55f, "sneer_right" to 0.22f),
        "tired" to mapOf("eye_squint_left" to 0.88f, "eye_squint_right" to 0.88f, "brow_raise" to 0.08f, "frown" to 0.12f),
        "excited" to mapOf("smile" to 0.92f, "eye_wide_left" to 0.68f, "eye_wide_right" to 0.68f, "brow_raise_left" to 0.5f, "brow_raise_right" to 0.5f, "jaw_open" to 0.24f),
        "pain" to mapOf("brow_furrow" to 0.85f, "eye_squint_left" to 0.72f, "eye_squint_right" to 0.72f, "frown" to 0.58f, "jaw_open" to 0.16f),
        "relief" to mapOf("smile" to 0.42f, "brow_raise_left" to 0.16f, "brow_raise_right" to 0.16f, "eye_squint_left" to 0.12f, "eye_squint_right" to 0.12f),
        "shy" to mapOf("smile" to 0.34f, "blink_left" to 0.55f, "blink_right" to 0.55f, "cheek_raise_left" to 0.28f, "cheek_raise_right" to 0.28f),
        "smirk_left" to mapOf("smile_left" to 0.82f, "eye_squint_left" to 0.22f),
        "smirk_right" to mapOf("smile_right" to 0.82f, "eye_squint_right" to 0.22f),
        "determined" to mapOf("brow_furrow" to 0.58f, "eye_squint_left" to 0.3f, "eye_squint_right" to 0.3f, "lip_press" to 0.62f),
        "curious" to mapOf("brow_raise_left" to 0.48f, "brow_raise_right" to 0.22f, "eye_wide_left" to 0.32f, "eye_wide_right" to 0.32f, "jaw_open" to 0.08f),
        "bored" to mapOf("eye_squint_left" to 0.52f, "eye_squint_right" to 0.52f, "frown" to 0.2f, "jaw_shift_right" to 0.08f)
    )

    val expressionIds: List<String> get() = presets.keys.toList()

    fun weights(expressionId: String, intensity: Float = 1f): Map<String, Float> {
        require(intensity.isFinite() && intensity in 0f..1f) { "Expression intensity must be between 0 and 1." }
        val preset = presets[expressionId] ?: error("Unknown facial expression: " + expressionId)
        return preset.mapValues { (_, value) -> (value * intensity).coerceIn(0f, 1f) }
    }

    fun blend(from: Map<String, Float>, to: Map<String, Float>, amount: Float): Map<String, Float> {
        require(amount.isFinite() && amount in 0f..1f) { "Blend amount must be between 0 and 1." }
        return (from.keys + to.keys).associateWith { id ->
            ((from[id] ?: 0f) * (1f - amount) + (to[id] ?: 0f) * amount).coerceIn(0f, 1f)
        }.filterValues { it > 0.0001f }
    }
}
