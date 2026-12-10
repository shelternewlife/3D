package com.devimpact.gamestudio.core

/**
 * Central, deterministic arbitration for the morph-target portion of facial performance.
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
        MorphTargets.validate(weights)
    }
}

enum class FacialConflictRegion { MOUTH, EYES }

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
        val region: FacialConflictRegion
    )

    private val rules = listOf(
        Rule("mouth_corner_angle", "mouth_corner_drop", FacialConflictRegion.MOUTH),
        Rule("eye_blink", "eyelid_opening", FacialConflictRegion.EYES)
    )

    /**
     * Merges source layers in canonical order and arbitrates opposing targets.
     * Priority is meaningful for mouth-corner opposition; eye closure is a hard
     * semantic constraint and therefore remains dominant regardless of source.
     */
    fun resolve(layers: List<FacialMotionLayer>): FacialPerformanceResolution {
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
            val first = merged[rule.first] ?: 0f
            val second = merged[rule.second] ?: 0f
            if (first <= 0f || second <= 0f) return@forEach

            val firstPriority = priorities[rule.first] ?: Int.MIN_VALUE
            val secondPriority = priorities[rule.second] ?: Int.MIN_VALUE
            val policy: FacialConflictPolicy
            val adjusted: Pair<Float, Float>
            when (rule.region) {
                FacialConflictRegion.MOUTH -> {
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
                FacialConflictRegion.EYES -> {
                    policy = FacialConflictPolicy.CLOSURE_DOMINATES
                    adjusted = first to (second * (1f - first))
                }
            }
            merged[rule.first] = adjusted.first.coerceIn(0f, 1f)
            merged[rule.second] = adjusted.second.coerceIn(0f, 1f)
            conflicts += FacialConflictRecord(
                firstTarget = rule.first,
                secondTarget = rule.second,
                region = rule.region,
                policy = policy,
                severity = minOf(first, second),
                firstBefore = first,
                secondBefore = second,
                firstAfter = adjusted.first,
                secondAfter = adjusted.second,
                firstPriority = firstPriority,
                secondPriority = secondPriority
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
