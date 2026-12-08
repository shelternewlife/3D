package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanTopologyRebuilderTest {
    @Test
    fun preprocessingWeldsDuplicatedSeamVerticesAndCompactsTheSurface() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val duplicateIndex = source.vertices.size
        val duplicatedVertices = source.vertices + source.vertices.first()
        val faces = source.quadFaces.toMutableList()
        faces[0] = faces[0].map { if (it == 0) duplicateIndex else it }
        val dirty = QuadMesh(duplicatedVertices, faces).toEditableMesh()

        val (cleaned, report) = HumanTopologyRebuilder.preprocess(dirty)

        assertEquals(1, report.weldedVertexCount)
        assertEquals(source.vertices.size, cleaned.vertices.size)
        assertEquals(source.quadFaces.size, cleaned.quadFaces.size)
        assertTrue(cleaned.quadFaces.all { face -> face.distinct().size == face.size })
    }

    @Test
    fun automaticRebuildReturnsClosedQuadSurfaceAndFreshNormalizedBinding() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val rig = AutoRigging.generate(source)
        val result = HumanTopologyRebuilder.rebuild(source, rig)

        assertTrue(result.mesh.quadFaces.isNotEmpty())
        assertTrue(result.mesh.quadFaces.all { it.size == 4 })
        assertEquals(0, result.report.boundaryEdgeCount)
        assertEquals(0, result.report.nonManifoldEdgeCount)
        assertEquals(1, result.report.connectedComponentCount)
        assertEquals(result.mesh.vertices.size, result.rig.bindVertexCount)
        assertEquals(result.mesh.vertices.size, result.rig.vertexWeights.size)
        assertTrue(result.rig.vertexWeights.all { weights ->
            weights.isNotEmpty() && weights.size <= 4 &&
                kotlin.math.abs(weights.sumOf { it.weight.toDouble() } - 1.0) < 0.002
        })
        assertTrue(result.report.animationReady)
    }

    @Test
    fun failedRebuildDoesNotMutateTheInputMesh() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 5)
        val originalVertices = source.vertices.toList()
        val originalIndices = source.indices.toList()
        val failure = runCatching { HumanTopologyRebuilder.rebuild(source) }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertEquals(originalVertices, source.vertices)
        assertEquals(originalIndices, source.indices)
    }

    @Test
    fun invalidWeldSettingsAreRejected() {
        assertTrue(runCatching {
            HumanTopologyRebuildSettings(weldToleranceRelative = -0.1f)
        }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            HumanTopologyRebuildSettings(minimumFaceAreaRelative = Float.NaN)
        }.exceptionOrNull() is IllegalArgumentException)
    }
}
