package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class GarmentFittingTest {
    private fun bodyMesh(): EditableMesh {
        val sections = listOf(
            Triple(0.00f, 0.12f, 0.10f),
            Triple(0.30f, 0.18f, 0.14f),
            Triple(0.43f, 0.23f, 0.17f),
            Triple(0.54f, 0.17f, 0.13f),
            Triple(0.70f, 0.22f, 0.16f),
            Triple(0.82f, 0.25f, 0.12f),
            Triple(1.00f, 0.08f, 0.08f)
        )
        val segments = 32
        val vertices = sections.flatMap { (y, radiusX, radiusZ) ->
            (0 until segments).map { index ->
                val angle = 2.0 * PI * index / segments
                Float3(cos(angle).toFloat() * radiusX, y - 0.5f, sin(angle).toFloat() * radiusZ)
            }
        }
        val indices = mutableListOf<Int>()
        for (ring in 0 until sections.lastIndex) {
            for (index in 0 until segments) {
                val next = (index + 1) % segments
                val a = ring * segments + index
                val b = ring * segments + next
                val c = (ring + 1) * segments + next
                val d = (ring + 1) * segments + index
                indices.addAll(listOf(a, b, d, b, c, d))
            }
        }
        return EditableMesh(vertices, indices)
    }

    @Test
    fun measuresCircumferencesFromActualCharacterTriangleSections() {
        val mesh = bodyMesh()
        val measurements = GarmentFitting.measureCharacter(mesh, ObjectTransform())

        assertEquals(1f, measurements.bodyHeight, 0.0001f)
        assertTrue(measurements.chestCircumference > measurements.waistCircumference)
        assertTrue(measurements.hipCircumference > measurements.waistCircumference)
        assertEquals(0.5f, measurements.shoulderWidth, 0.025f)
    }

    @Test
    fun bodyScaleIsIncludedInRealWorldMeasurements() {
        val measurements = GarmentFitting.measureCharacter(
            bodyMesh(), ObjectTransform(scale = Float3(2f, 1.5f, 2f))
        )
        assertEquals(1.5f, measurements.bodyHeight, 0.0001f)
        assertEquals(2f, measurements.chestCircumference / GarmentFitting.measureCharacter(bodyMesh(), ObjectTransform()).chestCircumference, 0.02f)
    }

    @Test
    fun fitCreatesPatternWithConfiguredEaseAndPersistsMeasurementReport() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Custom Body")
        character.editableMesh = bodyMesh()
        val shape = GarmentShape(waistTaper = 0.2f, chestFullness = 0.1f, hipFullness = 0.15f)
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.TOP), shape)
        val settings = GarmentFitSettings(circumferenceEase = 0.08f)
        val report = scene.fitGarmentToCharacter(garment.id, character.id, settings)

        assertEquals(report.measurements.chestCircumference + 0.08f,
            (report.fittedPattern.chest + report.fittedPattern.ease * 2f) * (1f + shape.chestFullness), 0.002f)
        assertEquals(report.measurements.waistCircumference + 0.08f,
            (report.fittedPattern.waist + report.fittedPattern.ease * 2f) * (1f - shape.waistTaper), 0.002f)
        assertEquals(report.measurements.hipCircumference + 0.08f,
            (report.fittedPattern.hip + report.fittedPattern.ease * 2f) * (1f + shape.hipFullness), 0.002f)
        assertEquals(shape, report.appliedShape)
        assertEquals(0.08f, report.chestEase, 0.002f)
        assertEquals(report.fittedPattern, garment.garment!!.pattern)
        assertEquals(report.measurements.hipLevel, garment.transform.position.y, 0.0001f)
        val restored = GameObjectScene(scene.document()).find(garment.id)!!
        assertEquals(character.id, restored.garmentFitReport!!.characterId)
        assertEquals(report.measurements, restored.garmentFitReport!!.measurements)
    }


    @Test
    fun skirtAndTrouserOriginsFollowWaistAndFloorLandmarks() {
        val settings = GarmentFitSettings()
        val skirtScene = GameObjectScene()
        val skirtCharacter = skirtScene.create(GameObjectType.CHARACTER, "Skirt Fit Body")
        skirtCharacter.editableMesh = bodyMesh()
        val skirt = skirtScene.createGarment(GarmentPattern(kind = GarmentKind.SKIRT))
        val skirtReport = skirtScene.fitGarmentToCharacter(skirt.id, skirtCharacter.id, settings)
        assertEquals(
            skirtReport.measurements.waistLevel -
                skirtReport.fittedPattern.length * skirtReport.appliedShape.lengthScale,
            skirt.transform.position.y, 0.0001f
        )

        val trouserScene = GameObjectScene()
        val trouserCharacter = trouserScene.create(GameObjectType.CHARACTER, "Trouser Fit Body")
        trouserCharacter.editableMesh = bodyMesh()
        val trousers = trouserScene.createGarment(GarmentPattern(kind = GarmentKind.TROUSERS))
        val trouserReport = trouserScene.fitGarmentToCharacter(trousers.id, trouserCharacter.id, settings)
        val expectedFloor = trouserReport.measurements.hipLevel -
            trouserReport.measurements.bodyHeight * settings.hipHeightFraction
        assertEquals(expectedFloor, trousers.transform.position.y, 0.0001f)
    }

    @Test
    fun fittingRejectsMeshesWithoutUsableBodyCrossSections() {
        val invalid = EditableMesh(
            vertices = listOf(Float3(), Float3(1f, 0f, 0f), Float3(0f, 1f, 0f)),
            indices = listOf(0, 1, 2)
        )
        val failure = runCatching { GarmentFitting.measureCharacter(invalid, ObjectTransform()) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }
}
