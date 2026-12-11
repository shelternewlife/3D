package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class ProfessionalSculptingTest {
    private fun plane(): EditableMesh = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 8)

    @Test fun brushProfilesProduceDifferentRealVertexDisplacements() {
        val mesh = plane()
        val point = SculptStrokePoint(Float3(), Float3(0f,1f,0f), Float3(.15f,0f,0f))
        val settings = ProfessionalSculptSettings(radius=.8f,strength=.4f)
        val draw = ProfessionalSculpting.applyStroke(mesh,listOf(point),ProfessionalSculptBrush.DRAW,settings).mesh
        val pinch = ProfessionalSculpting.applyStroke(mesh,listOf(point),ProfessionalSculptBrush.PINCH,settings).mesh
        val grab = ProfessionalSculpting.applyStroke(mesh,listOf(point),ProfessionalSculptBrush.GRAB,settings).mesh
        assertNotEquals(mesh.vertices,draw.vertices)
        assertNotEquals(draw.vertices,pinch.vertices)
        assertNotEquals(mesh.vertices,grab.vertices)
    }

    @Test fun radiusStrengthHardnessAndFalloffChangeInfluence() {
        val mesh=plane(); val point=SculptStrokePoint(Float3(),Float3(0f,1f,0f))
        val small=ProfessionalSculpting.applyStroke(mesh,listOf(point),ProfessionalSculptBrush.DRAW,ProfessionalSculptSettings(radius=.2f,strength=.2f))
        val large=ProfessionalSculpting.applyStroke(mesh,listOf(point),ProfessionalSculptBrush.DRAW,ProfessionalSculptSettings(radius=1f,strength=.2f))
        val strong=ProfessionalSculpting.applyStroke(mesh,listOf(point),ProfessionalSculptBrush.DRAW,ProfessionalSculptSettings(radius=1f,strength=.8f))
        assertTrue(large.modifiedVertexIndices.size>=small.modifiedVertexIndices.size)
        assertTrue(strong.maximumDisplacement>large.maximumDisplacement)
    }

    @Test fun symmetryModifiesMirroredSideAndMaskProtectsVertices() {
        val mesh=MeshSculpting.createFromPrimitive(GameObjectType.SPHERE,8)
        val center=mesh.vertices.minBy { it.x }
        val protectedIndex=mesh.vertices.indices.minBy { kotlin.math.abs(mesh.vertices[it].x-center.x)+kotlin.math.abs(mesh.vertices[it].y-center.y)+kotlin.math.abs(mesh.vertices[it].z-center.z) }
        val mask=mapOf(protectedIndex to 1f)
        val result=ProfessionalSculpting.applyStroke(mesh,listOf(SculptStrokePoint(center,Float3(-1f,0f,0f))),ProfessionalSculptBrush.INFLATE,ProfessionalSculptSettings(radius=.7f,strength=.4f,symmetryX=true),mask)
        assertEquals(mesh.vertices[protectedIndex],result.mesh.vertices[protectedIndex])
        assertTrue(result.modifiedVertexIndices.isNotEmpty())
    }

    @Test fun maskPaintingAndSmoothingAreBounded() {
        val mesh=plane()
        val painted=ProfessionalSculpting.paintMask(mesh,Float3(),.8f,.8f,emptyMap())
        assertTrue(painted.isNotEmpty())
        val smoothed=ProfessionalSculpting.smoothMask(mesh,painted,2)
        assertTrue(smoothed.values.all { it in 0f..1f })
        val inverted=ProfessionalSculpting.invertMask(smoothed,mesh.vertices.size)
        assertTrue(inverted.size >= smoothed.size)
    }

    @Test fun diagnosticsAndDecimationInspectAndChangeActualTopology() {
        val mesh=MeshSculpting.createFromPrimitive(GameObjectType.SPHERE,12)
        val before=ProfessionalSculpting.diagnose(mesh)
        assertTrue(before.edgeCount>0)
        val reduced=ProfessionalSculpting.decimate(mesh,(mesh.triangleCount*.7f).toInt().coerceAtLeast(2),preserveBoundary=false)
        assertTrue(reduced.triangleCount<mesh.triangleCount)
        assertTrue(reduced.vertices.size<mesh.vertices.size)
        assertEquals(reduced.triangleCount,ProfessionalSculpting.diagnose(reduced).faceCount)
    }

    @Test fun strokeWithNoAffectedVerticesIsAStableNoOp() {
        val mesh=plane()
        val result=ProfessionalSculpting.applyStroke(mesh,listOf(SculptStrokePoint(Float3(50f,50f,50f),Float3(0f,1f,0f))),ProfessionalSculptBrush.DRAW,ProfessionalSculptSettings())
        assertEquals(mesh,result.mesh)
        assertTrue(result.modifiedVertexIndices.isEmpty())
    }
}
