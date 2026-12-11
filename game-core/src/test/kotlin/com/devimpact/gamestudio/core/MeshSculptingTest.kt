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
        val inflated = MeshSculpting.applyBrush(source, Float3(), 1f, 0.8f, MeshSculptBrush.INFLATE)
        val deflated = MeshSculpting.applyBrush(source, Float3(), 1f, 0.8f, MeshSculptBrush.DEFLATE)
        assertNotEquals(source.vertices, inflated.vertices)
        assertNotEquals(source.vertices, deflated.vertices)
        assertNotEquals(inflated.vertices, deflated.vertices)
    }

    @Test
    fun smoothingAndFlatteningModifyOnlyTheirTargetedGeometry() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val smoothed = MeshSculpting.applyBrush(source, Float3(), 1f, 0.6f, MeshSculptBrush.SMOOTH)
        val flattened = MeshSculpting.applyBrush(source, Float3(0f, 0.25f, 0f), 1f, 0.7f, MeshSculptBrush.FLATTEN)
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
    fun dynamicTopologyRefinesOnlyBrushRegion() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 2)
        val refined = MeshSculpting.subdivideNear(source, Float3(), 1f)
        assertTrue(refined.triangleCount > source.triangleCount)
        assertTrue(refined.vertices.size > source.vertices.size)
    }

    @Test
    fun extrudeAddsTopAndSideFaces() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 3)
        val extruded = MeshSculpting.extrudeFace(source, 0, 0.2f)
        assertEquals(source.triangleCount + 7, extruded.triangleCount)
        assertEquals(source.vertices.size + 3, extruded.vertices.size)
    }

    @Test
    fun loopCutSplitsTrianglesAlongSelectedEdge() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 3)
        val edge = source.indices.chunked(3).flatMap { tri ->
            listOf(tri[0] to tri[1], tri[1] to tri[2], tri[2] to tri[0])
        }.groupingBy { (a,b) -> if (a < b) "$a:$b" else "$b:$a" }.eachCount()
            .entries.filter { it.value == 2 }.minBy { entry ->
                val ids = entry.key.split(":").map { it.toInt() }
                val a = source.vertices[ids[0]]
                val b = source.vertices[ids[1]]
                (a.x-b.x)*(a.x-b.x) + (a.z-b.z)*(a.z-b.z)
            }.key.split(":").map { it.toInt() }
        val cut = MeshSculpting.loopCut(source, edge[0], edge[1])
        assertTrue(cut.triangleCount > source.triangleCount)
        assertTrue(cut.vertices.size > source.vertices.size + 1)
        assertTrue(cut.indices.all { it in cut.vertices.indices })
    }

    @Test
    fun mergeVerticesCreatesCompactValidTopology() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 4)
        val merged = MeshSculpting.mergeVertices(source, setOf(0, 1, 2))
        assertTrue(merged.vertices.size < source.vertices.size)
        assertTrue(merged.indices.all { it in merged.vertices.indices })
        assertTrue(merged.triangleCount > 0)
    }

    @Test
    fun bevelInteriorEdgeAddsARealChamferStrip() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 3)
        val edge = source.indices.chunked(3).flatMap { tri ->
            listOf(tri[0] to tri[1], tri[1] to tri[2], tri[2] to tri[0])
        }.groupingBy { (a,b) -> if (a < b) "$a:$b" else "$b:$a" }.eachCount()
            .entries.first { it.value == 2 }.key.split(":").map { it.toInt() }
        val beveled = MeshSculpting.bevelEdge(source, edge[0], edge[1], 0.15f)
        assertTrue(beveled.vertices.size > source.vertices.size)
        assertTrue(beveled.triangleCount > source.triangleCount)
    }

    @Test
    fun cubeFacesShareBoundaryVerticesForConnectedEdgeEditing() {
        val cube = MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 3)
        val edgeCounts = cube.indices.chunked(3).flatMap { tri ->
            listOf(tri[0] to tri[1], tri[1] to tri[2], tri[2] to tri[0])
        }.groupingBy { (a,b) -> if (a < b) "$a:$b" else "$b:$a" }.eachCount()
        assertTrue(edgeCounts.values.any { it == 2 })
        assertTrue(edgeCounts.values.none { it > 2 })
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

    @Test
    fun topologyPreservingBrushesRetainQuadFacesAndCreaseWeights() {
        val base = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        assertTrue(base.quadFaces.isNotEmpty())
        val face = base.quadFaces.first()
        val a = minOf(face[0], face[1])
        val b = maxOf(face[0], face[1])
        val edgeKey = (a.toLong() shl 32) or b.toLong()
        val source = base.copy(creaseWeights = mapOf(edgeKey to 4f))

        listOf(
            MeshSculptBrush.INFLATE,
            MeshSculptBrush.DEFLATE,
            MeshSculptBrush.SMOOTH,
            MeshSculptBrush.FLATTEN,
            MeshSculptBrush.PINCH,
            MeshSculptBrush.CLAY,
            MeshSculptBrush.CREASE
        ).forEach { brush ->
            val result = MeshSculpting.applyBrush(source, Float3(), 0.9f, 0.35f, brush)
            assertEquals("quad boundaries lost by $brush", source.quadFaces, result.quadFaces)
            assertEquals("crease data lost by $brush", source.creaseWeights, result.creaseWeights)
            assertEquals("vertex count changed by $brush", source.vertices.size, result.vertices.size)
            assertTrue("invalid indices after $brush", result.indices.all { it in result.vertices.indices })
        }
    }

    @Test
    fun smoothingKeepsOpenBoundaryVerticesFixed() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 4)
        val edgeUse = hashMapOf<Long, Int>()
        source.indices.chunked(3).forEach { tri ->
            listOf(tri[0] to tri[1], tri[1] to tri[2], tri[2] to tri[0]).forEach { (u, v) ->
                val low = minOf(u, v)
                val high = maxOf(u, v)
                val key = (low.toLong() shl 32) or high.toLong()
                edgeUse[key] = (edgeUse[key] ?: 0) + 1
            }
        }
        val boundary = edgeUse.filterValues { it == 1 }.keys.flatMap { key ->
            listOf((key shr 32).toInt(), key.toInt())
        }.toSet()
        val smoothed = MeshSculpting.smooth(source, 10f, 0.8f)
        boundary.forEach { index -> assertEquals(source.vertices[index], smoothed.vertices[index]) }
        assertEquals(source.quadFaces, smoothed.quadFaces)
    }
}
