package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubdivisionSurfaceTest {
    private fun cube(): QuadMesh = QuadMesh(
        listOf(
            Float3(-1f,-1f,-1f), Float3(1f,-1f,-1f),
            Float3(1f,1f,-1f), Float3(-1f,1f,-1f),
            Float3(-1f,-1f,1f), Float3(1f,-1f,1f),
            Float3(1f,1f,1f), Float3(-1f,1f,1f)
        ),
        listOf(
            listOf(0,3,2,1), listOf(4,5,6,7),
            listOf(0,1,5,4), listOf(1,2,6,5),
            listOf(2,3,7,6), listOf(3,0,4,7)
        )
    )

    @Test fun catmullClarkCreatesOneQuadPerOriginalFaceCorner() {
        val result = SubdivisionSurface.subdivide(cube(), 1)
        assertEquals(26, result.vertices.size)
        assertEquals(24, result.faces.size)
        assertTrue(result.faces.all { it.size == 4 })
        assertTrue(result.edgeUseCounts().values.all { it == 2 })
    }

    @Test fun subdivisionLevelsAreBoundedAndAppliedRepeatedly() {
        val one = SubdivisionSurface.subdivide(cube(), 1)
        val two = SubdivisionSurface.subdivide(cube(), 2)
        assertEquals(one.faces.size * 4, two.faces.size)
        assertTrue(two.vertices.size > one.vertices.size)
    }

    @Test fun creaseWeightsAreStoredAndSurviveEditableMeshConversion() {
        val source = cube()
        val creased = SubdivisionSurface.setCrease(source, 0, 1, 2.5f)
        assertEquals(2.5f, SubdivisionSurface.creaseWeight(creased, 0, 1), 0.0001f)
        val editable = creased.toEditableMesh()
        val restored = QuadMesh.fromEditableMesh(editable)
        assertEquals(2.5f, SubdivisionSurface.creaseWeight(restored, 0, 1), 0.0001f)
        val cleared = SubdivisionSurface.setCrease(restored, 0, 1, 0f)
        assertEquals(0f, SubdivisionSurface.creaseWeight(cleared, 0, 1), 0.0001f)
    }

    @Test fun creaseChangesTheSubdivisionResultAndDecaysByLevel() {
        val source = cube()
        val smooth = SubdivisionSurface.subdivide(source, 1)
        val creased = SubdivisionSurface.subdivide(SubdivisionSurface.setCrease(source, 0, 1, 1f), 1)
        assertNotEquals(smooth.vertices, creased.vertices)
        assertTrue(creased.creaseWeights.isEmpty())
    }

    @Test fun semiSharpCreasesDecayGraduallyAcrossSubdivisionLevels() {
        val source = SubdivisionSurface.setCrease(cube(), 0, 1, 2.5f)
        val first = SubdivisionSurface.subdivide(source, 1)
        assertEquals(2, first.creaseWeights.size)
        assertTrue(first.creaseWeights.values.all { kotlin.math.abs(it - 1.5f) < 0.0001f })
        val second = SubdivisionSurface.subdivide(first, 1)
        assertTrue(second.creaseWeights.values.all { kotlin.math.abs(it - 0.5f) < 0.0001f })
        val third = SubdivisionSurface.subdivide(second, 1)
        assertTrue(third.creaseWeights.isEmpty())
    }

    @Test fun smoothnessZeroKeepsOriginalControlVertices() {
        val source = cube()
        val result = SubdivisionSurface.subdivide(source, 1, 0f)
        source.vertices.forEachIndexed { index, point ->
            assertEquals(point, result.vertices[index])
        }
    }

    @Test fun boundaryEdgesAreTreatedAsSharp() {
        val plane = QuadMesh(
            listOf(Float3(-1f,0f,-1f), Float3(1f,0f,-1f), Float3(1f,0f,1f), Float3(-1f,0f,1f)),
            listOf(listOf(0,1,2,3))
        )
        val result = SubdivisionSurface.subdivide(plane, 1)
        assertEquals(4, result.faces.size)
        assertTrue(result.faces.all { it.size == 4 })
        assertTrue(result.vertices.take(4).all { it.y == 0f })
    }


    @Test fun modifierSettingsAreStoredWithoutChangingTheControlMesh() {
        val scene = GameObjectScene()
        val obj = scene.create(GameObjectType.CUBE)
        val original = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        scene.setEditableMesh(obj.id, original)
        scene.setSubdivisionModifier(obj.id, SubdivisionModifierComponent(levels = 3, smoothness = 0.65f))

        val stored = scene.find(obj.id)!!
        assertEquals(original, stored.editableMesh)
        assertEquals(3, stored.subdivisionModifier?.levels)
        assertEquals(0.65f, stored.subdivisionModifier?.smoothness ?: -1f, 0.0001f)
    }

    @Test fun removingModifierKeepsOriginalControlMesh() {
        val scene = GameObjectScene()
        val obj = scene.create(GameObjectType.CUBE)
        val original = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        scene.setEditableMesh(obj.id, original)
        scene.setSubdivisionModifier(obj.id, SubdivisionModifierComponent(levels = 2))
        scene.clearSubdivisionModifier(obj.id)

        assertEquals(original, scene.find(obj.id)?.editableMesh)
        assertEquals(null, scene.find(obj.id)?.subdivisionModifier)
    }

    @Test fun applyingModifierCanBakeEvaluatedGeometryAndClearModifier() {
        val scene = GameObjectScene()
        val obj = scene.create(GameObjectType.CUBE)
        val original = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val modifier = SubdivisionModifierComponent(levels = 1, smoothness = 1f)
        scene.setEditableMesh(obj.id, original)
        scene.setSubdivisionModifier(obj.id, modifier)

        val baked = SubdivisionSurface.subdivide(QuadMesh.fromEditableMesh(original), modifier.levels, modifier.smoothness).toEditableMesh()
        scene.setEditableMesh(obj.id, baked)
        scene.clearSubdivisionModifier(obj.id)

        assertEquals(null, scene.find(obj.id)?.subdivisionModifier)
        assertTrue(scene.find(obj.id)!!.editableMesh!!.vertices.size > original.vertices.size)
    }
}
