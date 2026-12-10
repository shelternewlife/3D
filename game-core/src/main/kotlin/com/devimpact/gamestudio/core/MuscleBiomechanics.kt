package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Persistent anatomical and contractile parameters for one musculotendon unit.
 * Positions and lengths use the character's local metre-like unit convention.
 */
@Serializable
data class AnatomicalMuscleDefinition(
    val id: String,
    val name: String,
    val region: String,
    val origin: Float3,
    val insertion: Float3,
    val fiberDirection: Float3,
    val physiologicalCrossSectionArea: Float,
    val optimalFiberLength: Float,
    val tendonSlackLength: Float,
    val tendonStiffness: Float,
    val tendonDamping: Float,
    val maximumIsometricForce: Float,
    val maximumContractionVelocity: Float,
    val pennationAngleRadians: Float = 0f,
    val specificTensionPascals: Float = 300_000f
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && region.isNotBlank())
        require(listOf(origin.x, origin.y, origin.z, insertion.x, insertion.y, insertion.z,
            fiberDirection.x, fiberDirection.y, fiberDirection.z).all(Float::isFinite))
        val directionLength = sqrt(fiberDirection.x * fiberDirection.x +
            fiberDirection.y * fiberDirection.y + fiberDirection.z * fiberDirection.z)
        require(directionLength > 1e-6f) { "Muscle fiber direction must be non-zero." }
        require(distance(origin, insertion) > 1e-5f) { "Muscle origin and insertion must differ." }
        require(physiologicalCrossSectionArea.isFinite() && physiologicalCrossSectionArea > 0f)
        require(optimalFiberLength.isFinite() && optimalFiberLength > 1e-5f)
        require(tendonSlackLength.isFinite() && tendonSlackLength > 1e-5f)
        require(tendonStiffness.isFinite() && tendonStiffness > 0f)
        require(tendonDamping.isFinite() && tendonDamping >= 0f)
        require(maximumIsometricForce.isFinite() && maximumIsometricForce > 0f)
        require(maximumContractionVelocity.isFinite() && maximumContractionVelocity > 0f)
        require(pennationAngleRadians.isFinite() && pennationAngleRadians in 0f..1.45f)
        require(specificTensionPascals.isFinite() && specificTensionPascals > 0f)
    }

    /** PCSA-derived physiological ceiling, additionally capped by the authored force limit. */
    val effectiveMaximumIsometricForce: Float
        get() = min(maximumIsometricForce, physiologicalCrossSectionArea * specificTensionPascals)

    private fun distance(a: Float3, b: Float3): Float {
        val x = a.x - b.x; val y = a.y - b.y; val z = a.z - b.z
        return sqrt(x * x + y * y + z * z)
    }
}

@Serializable
data class MuscleActivationState(
    val activation: Float = 0f,
    val excitation: Float = 0f
) {
    init {
        require(activation.isFinite() && activation in 0f..1f)
        require(excitation.isFinite() && excitation in 0f..1f)
    }
}

/** First-order neural excitation to activation dynamics with separate rise/relaxation constants. */
object MuscleActivationDynamics {
    fun step(
        state: MuscleActivationState,
        excitation: Float,
        deltaTimeSeconds: Float,
        activationRiseTimeSeconds: Float = 0.015f,
        relaxationTimeSeconds: Float = 0.050f
    ): MuscleActivationState {
        require(excitation.isFinite() && excitation in 0f..1f)
        require(deltaTimeSeconds.isFinite() && deltaTimeSeconds >= 0f)
        require(activationRiseTimeSeconds.isFinite() && activationRiseTimeSeconds > 0f)
        require(relaxationTimeSeconds.isFinite() && relaxationTimeSeconds > 0f)
        if (deltaTimeSeconds == 0f) return state.copy(excitation = excitation)

        val maxStep = 1f / 120f
        val steps = kotlin.math.ceil(deltaTimeSeconds / maxStep).toInt().coerceAtLeast(1)
        val dt = deltaTimeSeconds / steps
        var activation = state.activation
        repeat(steps) {
            val tau = if (excitation > activation) activationRiseTimeSeconds else relaxationTimeSeconds
            val alpha = 1f - exp(-dt / tau)
            activation += (excitation - activation) * alpha
            activation = activation.coerceIn(0f, 1f)
        }
        return MuscleActivationState(activation, excitation)
    }
}

data class HillMuscleInput(
    val activation: Float,
    val fiberLength: Float,
    /** Positive means lengthening (eccentric); negative means shortening (concentric). */
    val fiberVelocity: Float,
    val tendonLength: Float,
    /** Positive means tendon lengthening. */
    val tendonVelocity: Float
) {
    init {
        require(activation.isFinite() && activation in 0f..1f)
        require(fiberLength.isFinite() && fiberLength > 1e-6f)
        require(fiberVelocity.isFinite())
        require(tendonLength.isFinite() && tendonLength > 1e-6f)
        require(tendonVelocity.isFinite())
    }
}

data class HillMuscleForceResult(
    val normalizedFiberLength: Float,
    val normalizedFiberVelocity: Float,
    val activeForceLengthMultiplier: Float,
    val forceVelocityMultiplier: Float,
    val activeContractileForce: Float,
    val passiveElasticForce: Float,
    val tendonForce: Float,
    val dampingForce: Float,
    val resultantMuscleForce: Float
)

/**
 * Bounded Hill-style contractile element in series with a unilateral elastic tendon.
 * This is a lumped 1-D musculotendon model, not a volumetric tissue or FEM solver.
 */
object HillTypeMuscleModel {
    fun evaluate(
        muscle: AnatomicalMuscleDefinition,
        input: HillMuscleInput
    ): HillMuscleForceResult {
        val normalizedLength = input.fiberLength / muscle.optimalFiberLength
        val normalizedVelocity = input.fiberVelocity /
            (muscle.maximumContractionVelocity * muscle.optimalFiberLength)
        val activeLength = exp(-((normalizedLength - 1f) / 0.45f).pow(2))
        val passiveStrain = (normalizedLength - 1f).coerceAtLeast(0f)
        val passiveMultiplier = (exp((passiveStrain / 0.6f).coerceAtMost(8f)) - 1f) /
            (exp(1f / 0.6f) - 1f)

        val velocityMultiplier = when {
            normalizedVelocity < 0f -> {
                // Hill hyperbola for shortening; remains finite at high shortening speed.
                ((1f + normalizedVelocity) / (1f - normalizedVelocity / 0.25f))
                    .coerceIn(0.05f, 1f)
            }
            normalizedVelocity > 0f -> {
                // Eccentric force rises smoothly and is capped at 1.8 x isometric.
                (1f + 0.8f * normalizedVelocity / (normalizedVelocity + 0.25f))
                    .coerceIn(1f, 1.8f)
            }
            else -> 1f
        }

        val cosinePennation = kotlin.math.cos(muscle.pennationAngleRadians)
        val active = muscle.effectiveMaximumIsometricForce * input.activation *
            activeLength * velocityMultiplier * cosinePennation
        val passive = muscle.effectiveMaximumIsometricForce * passiveMultiplier * cosinePennation

        val tendonStrain = (input.tendonLength / muscle.tendonSlackLength - 1f).coerceAtLeast(0f)
        val elasticTendon = muscle.tendonStiffness * tendonStrain
        val damping = (muscle.tendonDamping * input.tendonVelocity).coerceAtLeast(0f)
        val tendonForce = elasticTendon + damping
        val fiberForce = active + passive
        val resultant = min(fiberForce, tendonForce).coerceAtLeast(0f)

        return HillMuscleForceResult(
            normalizedLength, normalizedVelocity, activeLength, velocityMultiplier,
            active, passive, tendonForce, damping, resultant
        )
    }
}

/** Signed scalar torque contribution around one joint axis (N·m). */
object MuscleJointBiomechanics {
    fun torque(forceNewtons: Float, momentArmMeters: Float): Float {
        require(forceNewtons.isFinite() && forceNewtons >= 0f)
        require(momentArmMeters.isFinite())
        return forceNewtons * momentArmMeters
    }

    /** Signed perpendicular distance from the joint axis to the musculotendon line of action. */
    fun momentArm(
        jointCenter: Float3,
        jointAxis: Float3,
        origin: Float3,
        insertion: Float3
    ): Float {
        val axisLength = sqrt(jointAxis.x * jointAxis.x + jointAxis.y * jointAxis.y + jointAxis.z * jointAxis.z)
        require(axisLength > 1e-6f && axisLength.isFinite())
        val ax = jointAxis.x / axisLength; val ay = jointAxis.y / axisLength; val az = jointAxis.z / axisLength
        val fx = insertion.x - origin.x; val fy = insertion.y - origin.y; val fz = insertion.z - origin.z
        val length = sqrt(fx * fx + fy * fy + fz * fz)
        require(length > 1e-6f && length.isFinite())
        val ux = fx / length; val uy = fy / length; val uz = fz / length
        val rx = origin.x - jointCenter.x; val ry = origin.y - jointCenter.y; val rz = origin.z - jointCenter.z
        val cx = ry * uz - rz * uy
        val cy = rz * ux - rx * uz
        val cz = rx * uy - ry * ux
        return ax * cx + ay * cy + az * cz
    }
}
