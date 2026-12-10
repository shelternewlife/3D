package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TerrainAuthoring3DTest {
    private fun plane(): EditableMesh = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 8)

    @Test
    fun heightfieldMatchesTerrainFootprintAndResolution() {
        val mesh = TerrainAuthoring3D.createHeightField(40f, 24f, 8)
        assertEquals(81, mesh.vertices.size)
        assertEquals(8 * 8 * 6, mesh.indices.size)
        assertEquals(64, mesh.quadFaces.size)
        assertEquals(-20f, mesh.vertices.first().x)
        assertEquals(-12f, mesh.vertices.first().z)
        assertEquals(20f, mesh.vertices.last().x)
        assertEquals(12f, mesh.vertices.last().z)
        assertTrue(mesh.vertices.all { it.y == 0f })
    }
    @Test
    fun raiseAndLowerOnlyModifyVerticesInsideBrushFootprint() {
        val source = plane()
        val center = source.vertices[source.vertices.size / 2]
        val raised = TerrainAuthoring3D.sculpt(source, center, 0.35f, 0.8f, TerrainBrushMode3D.RAISE)
        assertTrue(raised.vertices.indices.any { raised.vertices[it].y > source.vertices[it].y })
        val tinyBrush = TerrainAuthoring3D.sculpt(source, center, 0.01f, 0.8f, TerrainBrushMode3D.RAISE)
        val outside = source.vertices.indices.filter {
            val dx = source.vertices[it].x - center.x
            val dz = source.vertices[it].z - center.z
            dx * dx + dz * dz >= 0.01f * 0.01f
        }
        assertTrue(outside.all { tinyBrush.vertices[it] == source.vertices[it] })
        val lowered = TerrainAuthoring3D.sculpt(raised, center, 0.35f, 0.8f, TerrainBrushMode3D.LOWER)
        assertTrue(lowered.vertices.indices.any { lowered.vertices[it].y < raised.vertices[it].y })
    }

    @Test
    fun flattenAndSmoothPreserveMeshTopology() {
        val source = plane()
        val center = source.vertices[source.vertices.size / 2]
        val rough = TerrainAuthoring3D.sculpt(source, center, 0.8f, 0.7f, TerrainBrushMode3D.RAISE)
        val flattened = TerrainAuthoring3D.sculpt(rough, center, 0.8f, 1f, TerrainBrushMode3D.FLATTEN, 0f)
        val smoothed = TerrainAuthoring3D.sculpt(rough, center, 0.8f, 0.5f, TerrainBrushMode3D.SMOOTH)
        assertEquals(source.indices, flattened.indices)
        assertEquals(source.indices, smoothed.indices)
        assertNotEquals(rough.vertices, flattened.vertices)
    }

    @Test
    fun roadRibbonHasTwoVerticesPerPointAndContinuousUvDistance() {
        val road = TerrainAuthoring3D.buildRoad(
            listOf(Float3(0f, 0f, 0f), Float3(0f, 0f, 10f), Float3(10f, 0f, 10f)),
            width = 6f
        )
        assertEquals(6, road.vertices.size)
        assertEquals(12, road.indices.size)
        assertEquals(2, road.quadFaces.size)
        assertEquals(6, road.uvSets.getValue(0).size)
        assertTrue(road.vertices.all { it.y > 0f })
    }
}
