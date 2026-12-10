package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CharacterTopologyDeformerTest {
    @Test fun facialAndBodyMorphsMoveVerticesWithoutChangingTopology() {
        val base = ProceduralCharacterGenerator.create()
        val result = CharacterTopologyDeformer.applyMorphs(
            base,
            mapOf("jaw_width" to 0.85f, "nose_tip_projection" to 0.7f, "chest_volume" to 0.6f)
        )

        assertTrue(result.report.movedVertexCount > 0)
        assertEquals(base.primitives.size, result.model.primitives.size)
        assertEquals(base.vertexCount, result.model.vertexCount)
        assertEquals(base.triangleCount, result.model.triangleCount)
        base.primitives.indices.forEach { index ->
            val original = base.primitives[index]
            val updated = result.model.primitives[index]
            assertEquals(original.name, updated.name)
            assertEquals(original.vertices.size, updated.vertices.size)
            assertArrayEquals(original.indices, updated.indices)
            assertEquals(original.quadFaces, updated.quadFaces)
            assertEquals(original.quadFeatureLoops, updated.quadFeatureLoops)
        }
        assertTrue(result.report.preservedQuadFaceCount > 0)
        assertTrue(result.report.preservedFeatureLoopCount > 0)
    }

    @Test fun zeroWeightMorphsReturnIdenticalGeometryAndUnknownTargetsFail() {
        val base = ProceduralCharacterGenerator.create()
        val unchanged = CharacterTopologyDeformer.applyMorphs(base, mapOf("jaw_width" to 0f))
        assertEquals(base.vertexCount, unchanged.model.vertexCount)
        assertEquals(0, unchanged.report.movedVertexCount)
        try {
            CharacterTopologyDeformer.applyMorphs(base, mapOf("not_registered" to 0.5f))
            fail("Unknown morph target must be rejected.")
        } catch (_: IllegalArgumentException) {
            // Expected validation failure.
        }
    }
}
