package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MuscleSimulationEngineTest {
    @Test
    fun activeMuscleContractsSurfaceAndPreservesMeshTopology() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 10)
        val muscle = MuscleAttachment(
            id = "biceps_left",
            origin = Float3(-0.2f, 0.45f, 0f),
            insertion = Float3(-0.2f, -0.35f, 0f),
            influenceRadius = 0.35f,
            activation = 1f,
            maximumShortening = 0.18f
        )

        val result = MuscleSimulationEngine.simulate(mesh, listOf(muscle))

        assertTrue(result.report.activeMuscleCount == 1)
        assertTrue(result.report.affectedVertexCount > 0)
        assertTrue(result.report.maximumDisplacement > 0f)
        assertTrue(result.report.topologyPreserved)
        assertEquals(mesh.indices, result.mesh.indices)
        assertEquals(mesh.quadFaces, result.mesh.quadFaces)
        assertEquals(mesh.vertices.size, result.mesh.vertices.size)
    }

    @Test
    fun zeroActivationIsAnExactNoOp() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val result = MuscleSimulationEngine.simulate(mesh, listOf(
            MuscleAttachment("inactive", Float3(0f, 1f, 0f), Float3(0f, -1f, 0f), 0.4f, 0f)
        ))
        assertTrue(result.mesh === mesh)
        assertEquals(0, result.report.affectedVertexCount)
        assertEquals(0f, result.report.maximumDisplacement, 0f)
    }

    @Test
    fun invalidAttachmentsAndDuplicateIdsAreRejected() {
        assertTrue(runCatching {
            MuscleAttachment("zero", Float3(), Float3(), 0.2f)
        }.exceptionOrNull() is IllegalArgumentException)

        val muscle = MuscleAttachment("same", Float3(0f, 1f, 0f), Float3(0f, -1f, 0f), 0.3f, 1f)
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        assertTrue(runCatching {
            MuscleSimulationEngine.simulate(mesh, listOf(muscle, muscle))
        }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun solverClampsExtremeDisplacementAndProducesFiniteVertices() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val muscle = MuscleAttachment(
            "large", Float3(0f, 1f, 0f), Float3(0f, -1f, 0f),
            2f, 1f, maximumShortening = 0.5f, bulgeRatio = 1f
        )
        val result = MuscleSimulationEngine.simulate(
            mesh, listOf(muscle), MuscleSimulationSettings(maximumVertexDisplacement = 0.03f)
        )
        assertTrue(result.report.maximumDisplacement <= 0.030001f)
        assertTrue(result.mesh.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }
}
