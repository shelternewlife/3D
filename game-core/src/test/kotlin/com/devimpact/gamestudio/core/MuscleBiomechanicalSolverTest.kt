package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MuscleBiomechanicalSolverTest {
    @Test fun hillForceDrivesEditableMeshAndReportsJointTorque() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 10)
        val attachment = MuscleAttachment(
            id = "biceps.left",
            origin = Float3(-0.2f, 0.45f, 0f),
            insertion = Float3(-0.2f, -0.35f, 0f),
            influenceRadius = 0.35f,
            maximumShortening = 0.18f
        )
        val anatomy = AnatomicalMuscleDefinition(
            id = attachment.id, name = "Biceps Brachii", region = "upper_arm",
            origin = attachment.origin, insertion = attachment.insertion,
            fiberDirection = Float3(0f, -1f, 0f),
            physiologicalCrossSectionArea = 0.0005f, optimalFiberLength = 0.12f,
            tendonSlackLength = 0.08f, tendonStiffness = 12000f, tendonDamping = 30f,
            maximumIsometricForce = 1200f, maximumContractionVelocity = 10f
        )
        val result = MuscleBiomechanicalSolver.step(
            bindMesh = mesh,
            surfaceMuscles = listOf(attachment),
            anatomy = mapOf(attachment.id to anatomy),
            previousActivationStates = emptyMap(),
            neuralExcitation = mapOf(attachment.id to 1f),
            kinematics = mapOf(attachment.id to MuscleKinematicSample(
                fiberLength = 0.12f, fiberVelocity = 0f,
                tendonLength = 0.084f, tendonVelocity = 0f,
                signedMomentArmByJoint = mapOf("elbow" to 0.04f)
            )),
            deltaTimeSeconds = 1f / 60f
        )
        assertTrue(result.forceResults.getValue(attachment.id).resultantMuscleForce > 0f)
        assertTrue(result.jointTorques.getValue("elbow") > 0f)
        assertTrue(result.deformationReport.affectedVertexCount > 0)
        assertEquals(mesh.indices, result.mesh.indices)
        assertTrue(result.activationStates.getValue(attachment.id).activation > 0f)
    }
}
