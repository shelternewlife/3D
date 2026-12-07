package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadTopologyTest {
    @Test fun coplanarTrianglesReconstructAsQuads() {
        val source=MeshSculpting.createFromPrimitive(GameObjectType.PLANE,4)
        val quads=QuadMesh.fromEditableMesh(source)
        assertTrue(quads.faces.any { it.size==4 })
        assertTrue(quads.toEditableMesh().indices.all { it in quads.vertices.indices })
    }

    @Test fun curvedPrimitivesAreCreatedWithQuadSurfaceFaces() {
        listOf(GameObjectType.SPHERE,GameObjectType.CAPSULE,GameObjectType.CYLINDER).forEach { type ->
            val mesh=MeshSculpting.createFromPrimitive(type,8)
            assertTrue("$type should contain polygon topology",mesh.quadFaces.isNotEmpty())
            assertTrue("$type should contain quad surface patches",mesh.quadFaces.any { it.size==4 })
            assertTrue(mesh.quadFaces.all { it.size==3 || it.size==4 || it.size>4 })
        }
    }

    @Test fun quadBoundariesSurviveEditableMeshSerializationShape() {
        val source=MeshSculpting.createFromPrimitive(GameObjectType.PLANE,4)
        val quad=QuadMesh.fromEditableMesh(source)
        val editable=quad.toEditableMesh()
        assertEquals(quad.faces,editable.quadFaces)
        assertEquals(quad.faces,QuadMesh.fromEditableMesh(editable).faces)
    }

    @Test fun edgeLoopTraversesOppositeEdgesAcrossQuadFaces() {
        val mesh=QuadMesh.fromEditableMesh(MeshSculpting.createFromPrimitive(GameObjectType.PLANE,4))
        val face=mesh.faces.first { it.size==4 }
        val loop=QuadTopology.selectEdgeLoop(mesh,face[0],face[1])
        assertTrue(loop.isNotEmpty())
        assertTrue(loop.any { (a,b)->QuadMesh.edgeKey(a,b)==QuadMesh.edgeKey(face[0],face[1]) })
    }

    @Test fun primitiveCreationStoresPolygonBoundariesImmediately() {
        val plane=MeshSculpting.createFromPrimitive(GameObjectType.PLANE,4)
        assertTrue(plane.quadFaces.isNotEmpty())
        assertTrue(plane.quadFaces.all { it.size==4 })
        val cube=MeshSculpting.createFromPrimitive(GameObjectType.CUBE,4)
        assertTrue(cube.quadFaces.isNotEmpty())
        assertTrue(cube.quadFaces.any { it.size==4 })
    }

    @Test fun quadLoopCutSplitsCrossedFacesIntoQuads() {
        val mesh=QuadMesh.fromEditableMesh(MeshSculpting.createFromPrimitive(GameObjectType.PLANE,5))
        val interior=mesh.edgeUseCounts().entries.first { it.value==2 }.key
        val result=QuadTopology.cutEdgeLoop(mesh,QuadMesh.edgeA(interior),QuadMesh.edgeB(interior))
        assertTrue(result.faces.size>mesh.faces.size)
        assertTrue(result.faces.all { it.size==4 })
        assertTrue(result.vertices.size>mesh.vertices.size)
    }

    @Test fun remeshKeepsBoundaryEdgesAndProducesConformingQuadSplits() {
        val mesh=QuadMesh(
            listOf(Float3(-1f,0f,-1f),Float3(1f,0f,-1f),Float3(1f,0f,1f),Float3(-1f,0f,1f)),
            listOf(listOf(0,1,2,3))
        )
        val result=QuadTopology.remesh(mesh,0.8f,1)
        assertTrue(result.faces.all { it.size==4 })
        assertTrue(result.vertices.size>mesh.vertices.size)
        assertTrue(result.edgeUseCounts().values.all { it==1 || it==2 })
    }

    @Test fun dissolveRemovesSharedEdgeAndJoinsFaces() {
        val mesh=QuadMesh.fromEditableMesh(MeshSculpting.createFromPrimitive(GameObjectType.PLANE,3))
        val shared=mesh.edgeUseCounts().entries.first { it.value==2 }.key
        val result=QuadTopology.dissolveEdge(mesh,QuadMesh.edgeA(shared),QuadMesh.edgeB(shared))
        assertEquals(mesh.faces.size-1,result.faces.size)
        assertTrue(result.faces.any { it.size>=4 })
    }

    @Test fun insetCreatesInnerFaceAndQuadRing() {
        val mesh=QuadMesh.fromEditableMesh(MeshSculpting.createFromPrimitive(GameObjectType.PLANE,3))
        val index=mesh.faces.indexOfFirst { it.size==4 }
        val result=QuadTopology.insetFace(mesh,index,0.2f)
        assertEquals(mesh.faces.size+mesh.faces[index].size,result.faces.size)
        assertTrue(result.faces.count { it.size==4 }>=4)
    }

    @Test fun bridgeConnectsTwoBoundaryLoops() {
        val mesh=QuadMesh(
            listOf(
                Float3(-1f,0f,-1f),Float3(1f,0f,-1f),Float3(1f,0f,1f),Float3(-1f,0f,1f),
                Float3(-1f,2f,-1f),Float3(1f,2f,-1f),Float3(1f,2f,1f),Float3(-1f,2f,1f)
            ),
            listOf(listOf(0,1,2,3),listOf(4,5,6,7))
        )
        val result=QuadTopology.bridgeLoops(mesh,listOf(0,1,2,3),listOf(4,5,6,7))
        assertEquals(6,result.faces.size)
        assertEquals(4,result.faces.last().size)
    }

    @Test fun knifeSplitsCrossedPolygonAndWeldsCutVertices() {
        val mesh=QuadMesh(
            listOf(Float3(-1f,0f,-1f),Float3(1f,0f,-1f),Float3(1f,0f,1f),Float3(-1f,0f,1f)),
            listOf(listOf(0,1,2,3))
        )
        val result=QuadTopology.knifeCut(mesh,Float3(),Float3(1f,0f,0f))
        assertEquals(2,result.faces.size)
        assertEquals(6,result.vertices.size)
        assertTrue(result.faces.all { it.size==4 })
    }

    @Test fun remeshSplitsLongEdgesAndKeepsValidPolygonIndices() {
        val mesh=QuadMesh(
            listOf(Float3(-1f,0f,-1f),Float3(1f,0f,-1f),Float3(1f,0f,1f),Float3(-1f,0f,1f)),
            listOf(listOf(0,1,2,3))
        )
        val result=QuadTopology.remesh(mesh,1f,1)
        assertTrue(result.vertices.size>mesh.vertices.size)
        assertTrue(result.faces.flatten().all { it in result.vertices.indices })
        assertTrue(result.faces.all { it.size>=3 })
    }
}
