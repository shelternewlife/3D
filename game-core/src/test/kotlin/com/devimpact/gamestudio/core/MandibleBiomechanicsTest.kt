package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MandibleBiomechanicsTest {
    private fun mesh(): EditableMesh {
        val p=ProceduralCharacterGenerator.create().primitives.first { it.name=="skin" }
        return EditableMesh(vertices=p.vertices.map { Float3(it.position.x,it.position.y,it.position.z) },indices=p.indices.toList(),quadFaces=p.quadFaces)
    }

    @Test
    fun generatesBilateralCondylarRigAndMuscleAttachments() {
        val mesh=mesh()
        val rig=MandibleBiomechanics.generate(mesh)
        assertEquals(mesh.vertices.size,rig.bindVertexCount)
        assertEquals(mesh.vertices.size,rig.jawRegionWeights.size)
        assertTrue(rig.leftCondylarCenter.x < rig.rightCondylarCenter.x)
        assertTrue(rig.muscles.map { it.id }.containsAll(listOf("masseter","temporalis","medial_pterygoid","lateral_pterygoid","digastric")))
        assertTrue(rig.jawRegionWeights.any { it>0.5f })
        assertTrue(rig.jawRegionWeights.any { it<0.1f })
    }

    @Test
    fun openingAndGlideDeformOnlyBoundRegionAndPreserveTopology() {
        val mesh=mesh()
        val rig=MandibleBiomechanics.generate(mesh)
        val result=MandibleBiomechanics.simulate(mesh,rig,MandibleControls(opening=0.7f,protrusion=0.5f,lateralExcursion=-0.4f))
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it]!=result.mesh.vertices[it] })
        assertEquals(mesh.indices,result.mesh.indices)
        assertEquals(mesh.quadFaces,result.mesh.quadFaces)
        assertEquals(mesh.uvSets,result.mesh.uvSets)
        rig.jawRegionWeights.indices.filter { rig.jawRegionWeights[it]<1e-6f }.forEach {
            assertEquals(mesh.vertices[it],result.mesh.vertices[it])
        }
        assertTrue(result.openingRadians>0f)
    }

    @Test
    fun muscleDrivenModeReportsForcesAndProducesBoundedJawPose() {
        val mesh=mesh()
        val rig=MandibleBiomechanics.generate(mesh)
        val result=MandibleBiomechanics.simulate(
            mesh,rig,MandibleControls(),
            mapOf("digastric" to 1f,"lateral_pterygoid" to 0.7f,"masseter" to 0.1f),
            muscleDriven=true
        )
        assertTrue(result.usedMuscleDrivenMode)
        assertEquals(rig.muscles.size,result.muscleResults.size)
        assertTrue(result.muscleResults.any { it.force.y!=0f || it.force.z!=0f })
        assertTrue(result.openingRadians in 0f..rig.maximumOpeningRadians)
    }

    @Test
    fun relaxedMusclesKeepMuscleDrivenJawAtNeutralPose() {
        val mesh=mesh()
        val rig=MandibleBiomechanics.generate(mesh)
        val result=MandibleBiomechanics.simulate(
            mesh,rig,MandibleControls(),
            MandibleBiomechanics.neutralActivations(rig),
            muscleDriven=true
        )
        assertEquals(0f,result.openingRadians,0.0001f)
        assertEquals(mesh.vertices, result.mesh.vertices)
    }

    @Test
    fun rejectsInvalidControlsAndStaleTopology() {
        val mesh=mesh()
        val rig=MandibleBiomechanics.generate(mesh)
        assertThrows(IllegalArgumentException::class.java) { MandibleControls(opening=1.1f) }
        assertThrows(IllegalArgumentException::class.java) {
            MandibleBiomechanics.simulate(mesh.copy(vertices=mesh.vertices.dropLast(1)),rig,MandibleControls())
        }
    }
}
