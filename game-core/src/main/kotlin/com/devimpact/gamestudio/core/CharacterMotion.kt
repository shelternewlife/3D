package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class CharacterControllerState(
    val moveInput: Float3 = Float3(),
    val velocity: Float3 = Float3(),
    val verticalVelocity: Float = 0f,
    val grounded: Boolean = true,
    val jumpRequested: Boolean = false,
    val enabled: Boolean = true
) {
    init {
        require(listOf(moveInput.x,moveInput.y,moveInput.z,velocity.x,velocity.y,velocity.z,verticalVelocity).all { it.isFinite() })
        require(kotlin.math.abs(moveInput.x) <= 1f && kotlin.math.abs(moveInput.z) <= 1f)
    }
}

@Serializable
data class FootIkSettings(
    val enabled: Boolean = true,
    val weight: Float = 1f,
    val soleOffset: Float = 0.025f,
    val maxCorrection: Float = 0.45f,
    val iterations: Int = 24
) {
    init {
        require(weight.isFinite() && weight in 0f..1f)
        require(soleOffset.isFinite() && soleOffset in -0.1f..0.2f)
        require(maxCorrection.isFinite() && maxCorrection in 0.01f..2f)
        require(iterations in 1..128)
    }
}

@Serializable
data class FootPlantState(
    val leftAnchorWorld: Float3? = null,
    val rightAnchorWorld: Float3? = null,
    val leftPlanted: Boolean = false,
    val rightPlanted: Boolean = false
)
