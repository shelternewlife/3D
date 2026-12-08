package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GarmentModelingTest {
    @Test
    fun allGarmentTypesProduceClosedThickEditableMeshes() {
        GarmentKind.values().forEach { kind ->
            val result = GarmentModeling.build(GarmentPattern(kind = kind))
            assertTrue(result.mesh.vertices.size > 100)
            assertTrue(result.mesh.triangleCount > 100)
            assertTrue(result.mesh.indices.all { it in result.mesh.vertices.indices })
            assertTrue(result.mesh.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
            assertTrue(result.panelCount >= 2)
            assertTrue(result.seamCount >= 2)
        }
    }

    @Test
    fun patternMeasurementsAndShapeControlsChangeActualGarmentGeometry() {
        val base = GarmentModeling.build(GarmentPattern(kind = GarmentKind.TOP))
        val fitted = GarmentModeling.reshape(
            GarmentPattern(kind = GarmentKind.TOP, chest = 1.12f, waist = 0.72f, length = 0.74f),
            GarmentShape(waistTaper = 0.18f, chestFullness = 0.12f, sleeveScale = 1.25f)
        )
        assertNotEquals(base.mesh.vertices, fitted.mesh.vertices)
        assertNotEquals(base.mesh.indices, fitted.mesh.indices)
    }

    @Test
    fun generatedGarmentIsStoredInSceneAndSurvivesDocumentRoundTrip() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(
            GarmentPattern(kind = GarmentKind.SKIRT, waist = 0.74f, hip = 1.02f),
            GarmentShape(hemFlare = 0.35f)
        )
        assertTrue(garment.editableMesh!!.triangleCount > 100)
        assertEquals(0f, garment.material!!.metallic)
        val restored = GameObjectScene(scene.document()).find(garment.id)!!
        assertEquals(garment.editableMesh, restored.editableMesh)
        assertEquals(garment.material, restored.material)
        assertEquals(garment.garment, restored.garment)
    }

    @Test
    fun selectedGarmentCanBeReshapedUsingItsPersistedPattern() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.TOP))
        val before = garment.editableMesh
        val changed = scene.reshapeGarment(garment.id, GarmentShape(waistTaper = 0.28f, chestFullness = 0.1f))
        assertNotEquals(before, changed.mesh)
        assertEquals(GarmentShape(waistTaper = 0.28f, chestFullness = 0.1f), scene.find(garment.id)!!.garment!!.shape)
    }

    @Test
    fun reshapingRebuildsFromPatternWithoutAccumulatingDeformation() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.TROUSERS))
        val pattern = GarmentPattern(kind = GarmentKind.TROUSERS, waist = 0.8f)
        val shape = GarmentShape(hipFullness = 0.2f, lengthScale = 1.1f)
        val first = scene.reshapeGarment(garment.id, pattern, shape).mesh
        val second = scene.reshapeGarment(garment.id, pattern, shape).mesh
        assertEquals(first, second)
    }
}
