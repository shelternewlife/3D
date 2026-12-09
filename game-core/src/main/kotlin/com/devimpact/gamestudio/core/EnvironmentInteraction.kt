package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class SurfaceMaterialPreset { DEFAULT, GRASS, SAND, ICE, ROCK, WOOD, METAL, MUD }

@Serializable
data class SurfacePhysicsComponent(
    val preset: SurfaceMaterialPreset = SurfaceMaterialPreset.DEFAULT,
    /** Dynamic friction: controls horizontal velocity loss while the character has no input. */
    val friction: Float = 0.65f,
    /** Available grip: scales acceleration and resistance to downhill sliding. */
    val traction: Float = 0.8f,
    /** Relative movement speed on this surface. */
    val movementSpeedMultiplier: Float = 1f,
    /** Fraction of downhill gravity resisted by surface grip. */
    val slopeGrip: Float = 0.75f,
    /** Vertical velocity fraction returned to the character on a sufficiently hard landing. */
    val restitution: Float = 0.05f
) {
    init {
        require(friction.isFinite() && friction in 0f..4f)
        require(traction.isFinite() && traction in 0f..1f)
        require(movementSpeedMultiplier.isFinite() && movementSpeedMultiplier in 0.1f..2f)
        require(slopeGrip.isFinite() && slopeGrip in 0f..1f)
        require(restitution.isFinite() && restitution in 0f..1f)
    }

    companion object {
        fun preset(value: SurfaceMaterialPreset): SurfacePhysicsComponent = when(value) {
            SurfaceMaterialPreset.DEFAULT -> SurfacePhysicsComponent()
            SurfaceMaterialPreset.GRASS -> SurfacePhysicsComponent(value,0.9f,0.88f,0.92f,0.86f,0.02f)
            SurfaceMaterialPreset.SAND -> SurfacePhysicsComponent(value,1.8f,0.48f,0.62f,0.52f,0f)
            SurfaceMaterialPreset.ICE -> SurfacePhysicsComponent(value,0.035f,0.08f,0.98f,0.06f,0.02f)
            SurfaceMaterialPreset.ROCK -> SurfacePhysicsComponent(value,0.72f,0.96f,0.94f,0.93f,0.04f)
            SurfaceMaterialPreset.WOOD -> SurfacePhysicsComponent(value,0.48f,0.82f,1f,0.78f,0.08f)
            SurfaceMaterialPreset.METAL -> SurfacePhysicsComponent(value,0.22f,0.42f,1f,0.38f,0.12f)
            SurfaceMaterialPreset.MUD -> SurfacePhysicsComponent(value,2.4f,0.38f,0.48f,0.42f,0f)
        }
    }
}

@Serializable
data class CharacterEnvironmentState(
    val surfaceId: String? = null,
    val surfacePreset: SurfaceMaterialPreset = SurfaceMaterialPreset.DEFAULT,
    val surfaceNormal: Float3 = Float3(0f,1f,0f),
    val friction: Float = 0.65f,
    val traction: Float = 0.8f,
    val movementSpeedMultiplier: Float = 1f,
    val grounded: Boolean = true,
    val landingImpactSpeed: Float = 0f,
    val landingCount: Int = 0,
    val footstepCount: Int = 0,
    val inWater: Boolean = false,
    val submergedFraction: Float = 0f
) {
    init {
        require(friction.isFinite() && friction in 0f..4f)
        require(traction.isFinite() && traction in 0f..1f)
        require(movementSpeedMultiplier.isFinite() && movementSpeedMultiplier in 0.1f..2f)
        require(landingImpactSpeed.isFinite() && landingImpactSpeed >= 0f)
        require(landingCount >= 0 && footstepCount >= 0)
        require(submergedFraction.isFinite() && submergedFraction in 0f..1f)
        require(listOf(surfaceNormal.x,surfaceNormal.y,surfaceNormal.z).all { it.isFinite() })
    }
}
