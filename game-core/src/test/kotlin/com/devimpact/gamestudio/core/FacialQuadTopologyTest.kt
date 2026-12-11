package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FacialQuadTopologyTest {
    @Test
    fun generatedFaceUsesAllQuadFacesAndClosedFeatureLoops() {
        val face = FacialQuadTopology.create()
        assertTrue(face.validate())
        assertTrue(face.mesh.faces.isNotEmpty())
        assertTrue(face.mesh.faces.all { it.size == 4 })
        assertTrue(face.loops.leftEye.size >= 8)
        assertTrue(face.loops.rightEye.size >= 8)
        assertTrue(face.loops.mouth.size >= 8)
        assertTrue(face.loops.outer.size >= 8)
        assertTrue(face.mesh.edgeUseCounts().values.all { it == 1 || it == 2 })
    }

    @Test
    fun proceduralCharacterRetainsFaceTopologyAndNamedLoops() {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        assertTrue(skin.quadFaces.isNotEmpty())
        assertTrue(skin.quadFaces.all { it.size == 4 && it.all { index -> index in skin.vertices.indices } })
        assertEquals(setOf("left-eye", "right-eye", "mouth", "face-outline"), skin.quadFeatureLoops.keys)
        skin.quadFeatureLoops.values.forEach { loop ->
            assertTrue(loop.size >= 8)
            assertTrue(loop.all { it in skin.vertices.indices })
        }
    }

    @Test
    fun facialQuadTopologyScalesWithHeadProportionsWithoutInvalidIndices() {
        val face = FacialQuadTopology.create(headScale = 1.08f, headWidth = 1.25f, headHeight = 0.82f, headDepth = 1.3f)
        assertTrue(face.validate())
        assertTrue(face.mesh.faces.flatten().all { it in face.mesh.vertices.indices })
        assertTrue(face.mesh.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }

    @Test
    fun faceQuadAndFeatureLoopMetadataSurviveMorphApplication() {
        val base = ProceduralCharacterGenerator.create()
        val original = base.primitives.first { it.name == "skin" }
        val changed = MorphTargets.apply(base, mapOf("cheek_fullness" to 0.75f))
            .primitives.first { it.name == "skin" }
        assertEquals(original.quadFaces, changed.quadFaces)
        assertEquals(original.quadFeatureLoops, changed.quadFeatureLoops)
        assertTrue(changed.vertices.indices.any { changed.vertices[it].position != original.vertices[it].position })
    }
}
