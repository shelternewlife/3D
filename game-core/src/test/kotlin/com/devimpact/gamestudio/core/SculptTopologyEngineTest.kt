package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SculptTopologyEngineTest {
    private fun cube()=SculptMesh(
        listOf(SculptVector3(-1f,-1f,-1f),SculptVector3(1f,-1f,-1f),SculptVector3(1f,1f,-1f),SculptVector3(-1f,1f,-1f),SculptVector3(-1f,-1f,1f),SculptVector3(1f,-1f,1f),SculptVector3(1f,1f,1f),SculptVector3(-1f,1f,1f)),
        listOf(listOf(0,3,2,1),listOf(4,5,6,7),listOf(0,1,5,4),listOf(1,2,6,5),listOf(2,3,7,6),listOf(3,0,4,7))
    )
    @Test fun validatesClosedManifoldControlCage() {
        val r=SculptTopologyEngine.validate(cube(),true)
        assertTrue(r.errors.toString(),r.isValid); assertEquals(0,r.boundaryEdgeCount); assertEquals(0,r.nonManifoldEdgeCount)
    }
    @Test fun grabBrushChangesLocalGeometryAndAdvancesRevision() {
        val m=cube(); val e=SculptTopologyEngine.sculpt(m,SculptVector3(1f,1f,1f),SculptBrushSettings(0.8f,0.2f,SculptBrush.GRAB))
        assertEquals(m.revision+1,e.revision); assertNotEquals(m.vertices[6],e.vertices[6]); assertEquals(m.vertices[0],e.vertices[0])
    }
    @Test fun subdivisionCreatesSharedEdgePointsAndFourQuadsPerCubeFace() {
        val r=SculptTopologyEngine.subdivide(cube()); assertEquals(24,r.faceCount); assertEquals(26,r.vertexCount)
        assertEquals(0,SculptTopologyEngine.validate(r,true).boundaryEdgeCount)
    }
    @Test fun extrudeCreatesCapAndSideWallFaces() {
        val r=SculptTopologyEngine.extrudeFaces(cube(),setOf(1),0.4f)
        assertEquals(10,r.faceCount); assertEquals(0,SculptTopologyEngine.validate(r,true).boundaryEdgeCount); assertTrue(r.vertexCount>cube().vertexCount)
    }
    @Test fun insetAndTriangulationProduceIndexedTriangles() {
        val r=SculptTopologyEngine.insetFaces(cube(),setOf(1),0.2f); val (v,i)=SculptTopologyEngine.triangulate(r)
        assertEquals(r.vertexCount,v.size); assertEquals(r.triangleCount*3,i.size); assertTrue(i.all { it in v.indices }); assertEquals(cube().faceCount+4,r.faceCount)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsInvalidBrushRadius() { SculptBrushSettings(0f,0.5f) }
}
