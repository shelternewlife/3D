package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class AnimationStateDefinition(
    val name: String,
    val clipName: String,
    val speed: Float = 1f,
    val loop: Boolean = true
) {
    init {
        require(name.isNotBlank() && name.length <= 40)
        require(clipName.isNotBlank() && clipName.length <= 80)
        require(speed.isFinite() && speed in 0f..20f)
    }
}

@Serializable
data class AnimationTransitionCondition(
    val parameter: String,
    val comparison: String,
    val threshold: Float
) {
    init {
        require(parameter.isNotBlank() && parameter.length <= 40)
        require(comparison in setOf("GT", "GTE", "LT", "LTE", "EQ", "NE"))
        require(threshold.isFinite())
    }

    fun matches(value: Float): Boolean = when (comparison) {
        "GT" -> value > threshold
        "GTE" -> value >= threshold
        "LT" -> value < threshold
        "LTE" -> value <= threshold
        "EQ" -> kotlin.math.abs(value-threshold) <= 0.0001f
        else -> kotlin.math.abs(value-threshold) > 0.0001f
    }
}

@Serializable
data class AnimationStateTransition(
    val fromState: String,
    val toState: String,
    val conditions: List<AnimationTransitionCondition>,
    val blendSeconds: Float = 0.2f,
    val priority: Int = 0
) {
    init {
        require(fromState.isNotBlank() && toState.isNotBlank() && !fromState.equals(toState, true))
        require(conditions.isNotEmpty() && conditions.size <= 8)
        require(blendSeconds.isFinite() && blendSeconds in 0f..10f)
    }
}

@Serializable
data class IkTargetKeyframe(val timeSeconds: Float, val target: Float3, val poleTarget: Float3? = null) {
    init {
        require(timeSeconds.isFinite() && timeSeconds >= 0f)
        require(listOf(target.x,target.y,target.z).all { it.isFinite() })
        require(poleTarget == null || listOf(poleTarget.x,poleTarget.y,poleTarget.z).all { it.isFinite() })
    }
}

@Serializable
data class AnimatedIkBinding(
    val boneNames: List<String>,
    val keyframes: List<IkTargetKeyframe>,
    val iterations: Int = 32,
    val enabled: Boolean = true
) {
    init {
        require(boneNames.size in 2..16 && boneNames.all { it.isNotBlank() })
        require(keyframes.isNotEmpty() && keyframes.size <= 2048)
        require(keyframes.zipWithNext().all { it.first.timeSeconds < it.second.timeSeconds })
        require(iterations in 1..128)
    }
}

@Serializable
data class AnimationBlendLayer(
    val name: String,
    val clipName: String,
    val boneNames: List<String>,
    val weight: Float = 1f,
    val speed: Float = 1f,
    val timeSeconds: Float = 0f,
    val loop: Boolean = true,
    val enabled: Boolean = true
) {
    init {
        require(name.isNotBlank() && clipName.isNotBlank())
        require(boneNames.isNotEmpty() && boneNames.size <= 128 && boneNames.distinctBy { it.lowercase() }.size == boneNames.size)
        require(weight.isFinite() && weight in 0f..1f)
        require(speed.isFinite() && speed in 0f..20f)
        require(timeSeconds.isFinite() && timeSeconds >= 0f)
    }
}

@Serializable
data class AnimationStateMachineComponent(
    val states: List<AnimationStateDefinition>,
    val transitions: List<AnimationStateTransition>,
    val parameters: Map<String, Float> = emptyMap(),
    val currentState: String = "Idle",
    val stateTimeSeconds: Float = 0f,
    val enabled: Boolean = true,
    val ikBindings: List<AnimatedIkBinding> = emptyList(),
    val layers: List<AnimationBlendLayer> = emptyList()
) {
    init {
        require(states.size in 1..32 && states.map { it.name.lowercase() }.distinct().size == states.size)
        require(transitions.size <= 128)
        require(states.any { it.name.equals(currentState, true) })
        require(transitions.all { t -> states.any { it.name.equals(t.fromState,true) } && states.any { it.name.equals(t.toState,true) } })
        require(parameters.size <= 64 && parameters.all { (k,v) -> k.isNotBlank() && k.length <= 40 && v.isFinite() })
        require(stateTimeSeconds.isFinite() && stateTimeSeconds >= 0f)
        require(ikBindings.size <= 16)
        require(layers.size <= 16 && layers.map { it.name.lowercase() }.distinct().size == layers.size)
    }
}

object AnimationStateMachine {
    fun sampleTarget(binding: AnimatedIkBinding, timeSeconds: Float): IkTargetKeyframe {
        val frames = binding.keyframes
        if (timeSeconds <= frames.first().timeSeconds) return frames.first()
        if (timeSeconds >= frames.last().timeSeconds) return frames.last()
        val right = frames.indexOfFirst { it.timeSeconds >= timeSeconds }.coerceAtLeast(1)
        val a = frames[right-1]
        val b = frames[right]
        val t = ((timeSeconds-a.timeSeconds)/(b.timeSeconds-a.timeSeconds)).coerceIn(0f,1f)
        fun mix(x: Float, y: Float) = x+(y-x)*t
        val target = Float3(mix(a.target.x,b.target.x),mix(a.target.y,b.target.y),mix(a.target.z,b.target.z))
        val pole = if (a.poleTarget != null && b.poleTarget != null) Float3(
            mix(a.poleTarget.x,b.poleTarget.x),mix(a.poleTarget.y,b.poleTarget.y),mix(a.poleTarget.z,b.poleTarget.z)
        ) else if (t < 0.5f) a.poleTarget else b.poleTarget
        return IkTargetKeyframe(timeSeconds,target,pole)
    }
}
