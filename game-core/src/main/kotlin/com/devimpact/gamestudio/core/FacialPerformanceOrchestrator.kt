package com.devimpact.gamestudio.core

/**
 * Central, deterministic arbitration for the morph-target portion of facial performance.
 *
 * Every layer is evaluated against the same bind model by MorphTargets.apply. This
 * orchestrator does not claim to solve geometry-level collisions or to replace the
 * separate eye, lip, jaw and facial-rig solvers; it resolves only conflicts represented
 * by the existing shared MorphTargets library.
 */
data class FacialMotionLayer(
    val sourceId: String,
    val priority: Int,
    val weights: Map<String, Float>,
    val enabled: Boolean = true
) {
    init {
        require(sourceId.isNotBlank())
        MorphTargets.validate(weights)
    }
}

enum class FacialConflictRegion { MOUTH, EYES }

enum class FacialConflictPolicy {
    /** Keeps both actions while constraining their combined normalized influence. */
    NORMALIZED_BLEND,
    /** Eye closure wins over eye opening; gaze is not represented by this morph pair. */
    CLOSURE_DOMINATES
}

data class FacialConflictRecord(
    val firstTarget: String,
    val secondTarget: String,
    val region: FacialConflictRegion,
    val policy: FacialConflictPolicy,
    val severity: Float,
    val firstBefore: Float,
    val secondBefore: Float,
    val firstAfter: Float,
    val secondAfter: Float
)

data class FacialPerformanceResolution(
    val weights: Map<String, Float>,
    val conflicts: List<FacialConflictRecord>,
    val contributingSources: List<String>
)

object FacialPerformanceOrchestrator {
    private data class Rule(
        val first: String,
        val second: String,
        val region: FacialConflictRegion,
        val policy: FacialConflictPolicy
    )

    private val rules = listOf(
        Rule("mouth_corner_angle", "mouth_corner_drop", FacialConflictRegion.MOUTH, FacialConflictPolicy.NORMALIZED_BLEND),
        Rule("eye_blink", "eyelid_opening", FacialConflictRegion.EYES, FacialConflictPolicy.CLOSURE_DOMINATES)
    )

    /**
     * Merges source layers in stable order, then arbitrates the supported opposing
     * target pairs. Unknown target IDs and non-finite/out-of-range weights are rejected.
     */
    fun resolve(layers: List<FacialMotionLayer>): FacialPerformanceResolution {
        val active = layers.filter { it.enabled }.sortedWith(
            compareBy<FacialMotionLayer> { it.sourceId }.thenBy { it.priority }
        )
        val merged = linkedMapOf<String, Float>()
        active.forEach { layer ->
            layer.weights.toSortedMap().forEach { (id, value) ->
                if (value > 0f) merged[id] = ((merged[id] ?: 0f) + value).coerceAtMost(1f)
            }
        }

        val conflicts = mutableListOf<FacialConflictRecord>()
        rules.forEach { rule ->
            val first = merged[rule.first] ?: 0f
            val second = merged[rule.second] ?: 0f
            if (first <= 0f || second <= 0f) return@forEach

            val adjusted = when (rule.policy) {
                FacialConflictPolicy.NORMALIZED_BLEND -> {
                    val total = first + second
                    if (total <= 1f) first to second else (first / total) to (second / total)
                }
                FacialConflictPolicy.CLOSURE_DOMINATES -> first to (second * (1f - first))
            }
            merged[rule.first] = adjusted.first
            merged[rule.second] = adjusted.second
            conflicts += FacialConflictRecord(
                firstTarget = rule.first,
                secondTarget = rule.second,
                region = rule.region,
                policy = rule.policy,
                severity = minOf(first, second),
                firstBefore = first,
                secondBefore = second,
                firstAfter = adjusted.first,
                secondAfter = adjusted.second
            )
        }

        val result = merged.filterValues { it > 0.000001f }.toSortedMap()
        MorphTargets.validate(result)
        return FacialPerformanceResolution(
            weights = result,
            conflicts = conflicts,
            contributingSources = active.map { it.sourceId }.distinct().sorted()
        )
    }
}
