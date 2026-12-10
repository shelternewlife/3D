package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FacialBlendShapesTest {
    private fun generatedSkinMesh(): EditableMesh {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        return EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x,it.position.y,it.position.z) },
            indices = skin.indices.toList(),
            quadFaces = skin.quadFaces
        )
    }

    @Test
    fun expressionTargetsContainOneDeltaPerBaseVertex() {
        val mesh = generatedSkinMesh()
        val shapes = FacialBlendShapes.generate(mesh)
        assertEquals(mesh.vertices.size,shapes.bindVertexCount)
        assertEquals(FacialBlendShapes.expressionIds.toSet(),shapes.targetDeltas.keys)
        shapes.targetDeltas.values.forEach { assertEquals(mesh.vertices.size,it.size) }
        assertTrue(shapes.targetDeltas.values.all { deltas -> deltas.any { it.x != 0f || it.y != 0f || it.z != 0f } })
    }

    @Test
    fun multipleExpressionsBlendOnActualVerticesAndKeepTopology() {
        val mesh = generatedSkinMesh()
        val shapes = FacialBlendShapes.generate(mesh)
        val combined = FacialBlendShapes.setWeight(
            FacialBlendShapes.setWeight(shapes,"smile",0.75f),
            "blink_left",0.6f
        )
        val posed = FacialBlendShapes.deform(mesh,combined)
        assertEquals(mesh.indices,posed.indices)
        assertEquals(mesh.quadFaces,posed.quadFaces)
        assertEquals(mesh.vertices.size,posed.vertices.size)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != posed.vertices[it] })
        assertEquals(0.75f,combined.weights["smile"]!!,0.0001f)
        assertEquals(0.6f,combined.weights["blink_left"]!!,0.0001f)
    }

    @Test
    fun expressionWeightsCanBeResetAndInvalidTopologyIsRejected() {
        val mesh = generatedSkinMesh()
        val shapes = FacialBlendShapes.generate(mesh)
        val posed = FacialBlendShapes.setWeight(shapes,"jaw_open",1f)
        assertTrue(FacialBlendShapes.reset(posed).weights.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            FacialBlendShapes.setWeight(shapes,"unknown",0.5f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FacialBlendShapes.setWeight(shapes,"smile",1.1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FacialBlendShapes.deform(mesh.copy(vertices = mesh.vertices.dropLast(1)),shapes)
        }
    }
}
