package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class CharacterControllerState(
    val moveInput: Float3 = Float3(),
    val velocity: Float3 = Float3(),
    val verticalVelocity: Float = 0f,
    val grounded: Boolean = true,
    val jumpRequested: Boolean = false,
    val enabled: Boolean = true,
    /** Distance-driven normalized gait cycle; advances only by actual horizontal travel. */
    val gaitPhase: Float = 0f,
    /** Low-pass filtered horizontal speed used to prevent animation-state chatter. */
    val smoothedSpeed: Float = 0f
) {
    init {
        require(listOf(moveInput.x,moveInput.y,moveInput.z,velocity.x,velocity.y,velocity.z,verticalVelocity,gaitPhase,smoothedSpeed).all { it.isFinite() })
        require(kotlin.math.abs(moveInput.x) <= 1f && kotlin.math.abs(moveInput.z) <= 1f)
        require(gaitPhase in 0f..1f && smoothedSpeed >= 0f)
    }
}

@Serializable
data class FootIkSettings(
    val enabled: Boolean = true,
    val weight: Float = 1f,
    val soleOffset: Float = 0.025f,
    val maxCorrection: Float = 0.45f,
    val iterations: Int = 24,
    val contactTolerance: Float = 0.055f,
    val releaseTolerance: Float = 0.11f,
    val probeDistance: Float = 0.22f,
    val terrainProbeRadius: Float = 0.075f,
    val maximumSlopeDegrees: Float = 55f,
    val maximumPenetration: Float = 0.035f
) {
    init {
        require(weight.isFinite() && weight in 0f..1f)
        require(soleOffset.isFinite() && soleOffset in -0.1f..0.2f)
        require(maxCorrection.isFinite() && maxCorrection in 0.01f..2f)
        require(iterations in 1..128)
        require(contactTolerance.isFinite() && contactTolerance in 0.001f..0.25f)
        require(releaseTolerance.isFinite() && releaseTolerance >= contactTolerance && releaseTolerance <= 0.4f)
        require(probeDistance.isFinite() && probeDistance in 0.02f..1f)
        require(terrainProbeRadius.isFinite() && terrainProbeRadius in 0f..0.25f)
        require(maximumSlopeDegrees.isFinite() && maximumSlopeDegrees in 0f..89f)
        require(maximumPenetration.isFinite() && maximumPenetration in 0f..0.15f)
    }
}

@Serializable
data class FootGroundContact(
    val surfaceId: String,
    val pointWorld: Float3,
    val normalWorld: Float3,
    val distance: Float,
    val penetration: Float = 0f
) {
    init {
        require(surfaceId.isNotBlank() && distance.isFinite() && distance >= 0f)
        require(penetration.isFinite() && penetration >= 0f)
        require(listOf(pointWorld.x,pointWorld.y,pointWorld.z,normalWorld.x,normalWorld.y,normalWorld.z).all { it.isFinite() })
    }
}

@Serializable
data class FootPlantState(
    val leftAnchorWorld: Float3? = null,
    val rightAnchorWorld: Float3? = null,
    val leftPlanted: Boolean = false,
    val rightPlanted: Boolean = false,
    val leftContact: FootGroundContact? = null,
    val rightContact: FootGroundContact? = null
)
