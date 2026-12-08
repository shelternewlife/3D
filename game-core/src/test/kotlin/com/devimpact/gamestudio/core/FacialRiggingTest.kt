package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FacialRiggingTest {
    private fun generatedSkinMesh(): EditableMesh {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        return EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x,it.position.y,it.position.z) },
            indices = skin.indices,
            quadFaces = skin.quadFaces
        )
    }

    @Test
    fun facialRigBuildsPerVertexWeightsAndDeformsActualMesh() {
        val mesh = generatedSkinMesh()
        val rig = FacialRigging.generate(mesh)
        assertEquals(mesh.vertices.size,rig.bindVertexCount)
        assertEquals(mesh.vertices.size,rig.weights.size)
        val posed = FacialRigging.deform(mesh,FacialRigging.setControl(rig,"jaw_open",1f))
        assertEquals(mesh.vertices.size,posed.vertices.size)
        assertEquals(mesh.indices,posed.indices)
        assertEquals(mesh.quadFaces,posed.quadFaces)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != posed.vertices[it] })
    }

    @Test
    fun facialControlsAreIndependentAndResettable() {
        val rig = FacialRigging.generate(generatedSkinMesh())
        val posed = FacialRigging.setControl(rig,"smile_left",0.8f)
        assertEquals(0.8f,posed.smileLeft,0.0001f)
        assertEquals(0f,posed.smileRight,0.0001f)
        assertEquals(0f,posed.jawOpen,0.0001f)
        assertEquals(0f,FacialRigging.reset(posed).smileLeft,0.0001f)
    }

    @Test
    fun facialRigRejectsTopologyChangesAndInvalidControls() {
        val mesh = generatedSkinMesh()
        val rig = FacialRigging.generate(mesh)
        assertThrows(IllegalArgumentException::class.java) {
            FacialRigging.deform(mesh.copy(vertices = mesh.vertices.dropLast(1)),rig)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FacialRigging.setControl(rig,"jaw_open",1.5f)
        }
        assertThrows(IllegalStateException::class.java) {
            FacialRigging.setControl(rig,"unknown",0.5f)
        }
    }
}
