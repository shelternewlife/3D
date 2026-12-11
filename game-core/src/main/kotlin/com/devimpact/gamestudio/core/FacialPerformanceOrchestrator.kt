package com.devimpact.gamestudio.core

/**
 * Central deterministic arbitration for facial morph/blend-shape source layers.
 * Geometry-level eye/lip contact and mandible kinematics remain separate solvers.
 */
data class FacialMotionLayer(
    val sourceId: String,
    val priority: Int,
    val weights: Map<String, Float>,
    val enabled: Boolean = true
) {
    init {
        require(sourceId.isNotBlank())
        require(weights.values.all { it.isFinite() && it in 0f..1f }) {
            "Facial source weights must be finite values in 0..1."
        }
    }
}

enum class FacialConflictRegion { MOUTH, EYES, BROWS }

enum class FacialConflictPolicy {
    PRIORITY_OVERRIDE,
    NORMALIZED_BLEND,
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
    val secondAfter: Float,
    val firstPriority: Int,
    val secondPriority: Int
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
        Rule("mouth_corner_angle", "mouth_corner_drop", FacialConflictRegion.MOUTH, FacialConflictPolicy.PRIORITY_OVERRIDE),
        Rule("smile", "frown", FacialConflictRegion.MOUTH, FacialConflictPolicy.PRIORITY_OVERRIDE),
        Rule("jaw_open", "lip_press", FacialConflictRegion.MOUTH, FacialConflictPolicy.PRIORITY_OVERRIDE),
        Rule("pout", "viseme_ee", FacialConflictRegion.MOUTH, FacialConflictPolicy.PRIORITY_OVERRIDE),
        Rule("pout", "viseme_oh", FacialConflictRegion.MOUTH, FacialConflictPolicy.NORMALIZED_BLEND),
        Rule("eye_blink", "eyelid_opening", FacialConflictRegion.EYES, FacialConflictPolicy.CLOSURE_DOMINATES),
        Rule("blink_left", "eye_wide_left", FacialConflictRegion.EYES, FacialConflictPolicy.CLOSURE_DOMINATES),
        Rule("blink_right", "eye_wide_right", FacialConflictRegion.EYES, FacialConflictPolicy.CLOSURE_DOMINATES),
        Rule("eye_squint_left", "eye_wide_left", FacialConflictRegion.EYES, FacialConflictPolicy.NORMALIZED_BLEND),
        Rule("eye_squint_right", "eye_wide_right", FacialConflictRegion.EYES, FacialConflictPolicy.NORMALIZED_BLEND),
        Rule("brow_raise", "brow_furrow", FacialConflictRegion.BROWS, FacialConflictPolicy.PRIORITY_OVERRIDE),
        Rule("brow_raise_left", "brow_furrow_left", FacialConflictRegion.BROWS, FacialConflictPolicy.PRIORITY_OVERRIDE),
        Rule("brow_raise_right", "brow_furrow_right", FacialConflictRegion.BROWS, FacialConflictPolicy.PRIORITY_OVERRIDE)
    )

    /** Resolve only IDs supported by the caller's active deformation component. */
    fun resolve(
        layers: List<FacialMotionLayer>,
        knownTargetIds: Set<String> = MorphTargets.definitions.map { it.id }.toSet()
    ): FacialPerformanceResolution {
        require(knownTargetIds.isNotEmpty())
        layers.forEach { layer ->
            require(layer.weights.keys.all { it in knownTargetIds }) {
                "Facial source '${layer.sourceId}' references a target absent from the active deformation component."
            }
        }
        val active = layers.filter { it.enabled }.sortedWith(
            compareBy<FacialMotionLayer> { it.sourceId }
                .thenBy { it.priority }
                .thenBy { it.weights.toSortedMap().entries.joinToString(";") { entry -> "${entry.key}=${entry.value}" } }
        )
        val merged = linkedMapOf<String, Float>()
        val priorities = linkedMapOf<String, Int>()
        active.forEach { layer ->
            layer.weights.toSortedMap().forEach { (id, value) ->
                if (value > 0f) {
                    merged[id] = ((merged[id] ?: 0f) + value).coerceAtMost(1f)
                    priorities[id] = maxOf(priorities[id] ?: Int.MIN_VALUE, layer.priority)
                }
            }
        }

        val conflicts = mutableListOf<FacialConflictRecord>()
        rules.forEach { rule ->
            if (rule.first !in knownTargetIds || rule.second !in knownTargetIds) return@forEach
            val first = merged[rule.first] ?: 0f
            val second = merged[rule.second] ?: 0f
            if (first <= 0f || second <= 0f) return@forEach

            val firstPriority = priorities[rule.first] ?: Int.MIN_VALUE
            val secondPriority = priorities[rule.second] ?: Int.MIN_VALUE
            val policy: FacialConflictPolicy
            val adjusted: Pair<Float, Float>
            when (rule.policy) {
                FacialConflictPolicy.PRIORITY_OVERRIDE -> {
                    if (firstPriority != secondPriority) {
                        policy = FacialConflictPolicy.PRIORITY_OVERRIDE
                        adjusted = if (firstPriority > secondPriority) {
                            first to minOf(second, 1f - first)
                        } else {
                            minOf(first, 1f - second) to second
                        }
                    } else {
                        policy = FacialConflictPolicy.NORMALIZED_BLEND
                        val total = first + second
                        adjusted = if (total <= 1f) first to second else (first / total) to (second / total)
                    }
                }
                FacialConflictPolicy.NORMALIZED_BLEND -> {
                    policy = FacialConflictPolicy.NORMALIZED_BLEND
                    val total = first + second
                    adjusted = if (total <= 1f) first to second else (first / total) to (second / total)
                }
                FacialConflictPolicy.CLOSURE_DOMINATES -> {
                    policy = FacialConflictPolicy.CLOSURE_DOMINATES
                    adjusted = first to (second * (1f - first))
                }
            }
            merged[rule.first] = adjusted.first.coerceIn(0f, 1f)
            merged[rule.second] = adjusted.second.coerceIn(0f, 1f)
            conflicts += FacialConflictRecord(
                rule.first, rule.second, rule.region, policy, minOf(first, second),
                first, second, adjusted.first, adjusted.second, firstPriority, secondPriority
            )
        }

        val result = merged.filterValues { it > 0.000001f }.toSortedMap()
        require(result.keys.all { it in knownTargetIds })
        return FacialPerformanceResolution(result, conflicts, active.map { it.sourceId }.distinct().sorted())
    }
}
