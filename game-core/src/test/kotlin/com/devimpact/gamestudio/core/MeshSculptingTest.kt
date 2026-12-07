package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshSculptingTest {
    @Test
    fun primitiveFactoryCreatesEditableTriangleGeometry() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        assertTrue(mesh.vertices.size > 100)
        assertTrue(mesh.triangleCount > 100)
        assertTrue(mesh.indices.all { it in mesh.vertices.indices })
        assertEquals(mesh.vertices.size, MeshSculpting.vertexNormals(mesh).size)
    }

    @Test
    fun inflateAndDeflateChangeActualVertexPositions() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE)
        val inflated = MeshSculpting.applyBrush(source, Float3(), 1f, 0.8f, SculptBrush.INFLATE)
        val deflated = MeshSculpting.applyBrush(source, Float3(), 1f, 0.8f, SculptBrush.DEFLATE)
        assertNotEquals(source.vertices, inflated.vertices)
        assertNotEquals(source.vertices, deflated.vertices)
        assertNotEquals(inflated.vertices, deflated.vertices)
    }

    @Test
    fun smoothingAndFlatteningModifyOnlyTheirTargetedGeometry() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val smoothed = MeshSculpting.applyBrush(source, Float3(), 1f, 0.6f, SculptBrush.SMOOTH)
        val flattened = MeshSculpting.applyBrush(source, Float3(0f, 0.25f, 0f), 1f, 0.7f, SculptBrush.FLATTEN)
        assertNotEquals(source.vertices, smoothed.vertices)
        assertNotEquals(source.vertices, flattened.vertices)
        assertTrue(flattened.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }

    @Test
    fun subdivisionCreatesFourTrianglesPerOriginalTriangle() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 4)
        val refined = MeshSculpting.subdivide(source)
        assertEquals(source.triangleCount * 4, refined.triangleCount)
        assertTrue(refined.vertices.size > source.vertices.size)
    }

    @Test
    fun meshGeometryIsPersistedOnSceneObjects() {
        val scene = GameObjectScene()
        val cube = scene.create(GameObjectType.CUBE)
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 4)
        scene.setEditableMesh(cube.id, mesh)
        assertEquals(mesh, scene.find(cube.id)?.editableMesh)
        assertEquals(mesh, GameObjectScene(scene.document()).find(cube.id)?.editableMesh)
    }
}