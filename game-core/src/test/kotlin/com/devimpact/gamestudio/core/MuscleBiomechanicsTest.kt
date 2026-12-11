package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MuscleBiomechanicsTest {
    private fun muscle() = AnatomicalMuscleDefinition(
        id = "biceps.left", name = "Biceps Brachii", region = "upper_arm",
        origin = Float3(0f, 0.5f, 0f), insertion = Float3(0f, -0.3f, 0f),
        fiberDirection = Float3(0f, -1f, 0f),
        physiologicalCrossSectionArea = 0.0005f, optimalFiberLength = 0.12f,
        tendonSlackLength = 0.08f, tendonStiffness = 12000f, tendonDamping = 30f,
        maximumIsometricForce = 1200f, maximumContractionVelocity = 10f
    )

    @Test fun activationRisesAndRelaxesSmoothlyWithinBounds() {
        var state = MuscleActivationState()
        repeat(30) { state = MuscleActivationDynamics.step(state, 1f, 1f / 60f) }
        assertTrue(state.activation in 0.99f..1f)
        val beforeRelaxation = state.activation
        repeat(30) { state = MuscleActivationDynamics.step(state, 0f, 1f / 60f) }
        assertTrue(state.activation < beforeRelaxation)
        assertTrue(state.activation >= 0f)
    }

    @Test fun hillModelSeparatesActivePassiveAndTendonForces() {
        val result = HillTypeMuscleModel.evaluate(
            muscle(),
            HillMuscleInput(activation = 0.8f, fiberLength = 0.12f, fiberVelocity = 0f,
                tendonLength = 0.084f, tendonVelocity = 0f)
        )
        assertTrue(result.activeContractileForce > 0f)
        assertEquals(150f, muscle().effectiveMaximumIsometricForce, 1e-4f)
        assertEquals(0f, result.passiveElasticForce, 1e-4f)
        assertTrue(result.tendonForce > 0f)
        assertTrue(result.resultantMuscleForce > 0f)
        assertTrue(result.resultantMuscleForce <= result.activeContractileForce + result.passiveElasticForce)
    }

    @Test fun forceLengthAndForceVelocityChangeOutput() {
        val m = muscle()
        val baseline = HillTypeMuscleModel.evaluate(m, HillMuscleInput(1f, 0.12f, 0f, 0.084f, 0f))
        val short = HillTypeMuscleModel.evaluate(m, HillMuscleInput(1f, 0.075f, 0f, 0.084f, 0f))
        val eccentric = HillTypeMuscleModel.evaluate(m, HillMuscleInput(1f, 0.12f, 0.4f, 0.084f, 0f))
        val concentric = HillTypeMuscleModel.evaluate(m, HillMuscleInput(1f, 0.12f, -0.4f, 0.084f, 0f))
        assertTrue(baseline.activeContractileForce > short.activeContractileForce)
        assertTrue(eccentric.activeContractileForce > baseline.activeContractileForce)
        assertTrue(concentric.activeContractileForce < baseline.activeContractileForce)
    }

    @Test fun tendonSlackAndJointTorqueBehaveAsExpected() {
        val m = muscle()
        val slack = HillTypeMuscleModel.evaluate(m, HillMuscleInput(1f, 0.12f, 0f, 0.08f, 0f))
        assertEquals(0f, slack.tendonForce, 1e-5f)
        assertEquals(0f, slack.resultantMuscleForce, 1e-5f)
        assertEquals(6f, MuscleJointBiomechanics.torque(120f, 0.05f), 1e-5f)
        assertEquals(1f, MuscleJointBiomechanics.momentArm(
            jointCenter = Float3(0f, 0f, 0f), jointAxis = Float3(0f, 0f, 1f),
            origin = Float3(1f, 0f, 0f), insertion = Float3(1f, 1f, 0f)
        ), 1e-5f)
    }
}
