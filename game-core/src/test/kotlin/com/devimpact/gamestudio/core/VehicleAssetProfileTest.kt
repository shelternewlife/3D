package com.devimpact.gamestudio.core

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class VehicleAssetProfileTest {
    @Test fun authoredExteriorAndInteriorAssetsSurviveSceneSaveLoad() {
        val directory = Files.createTempDirectory("vehicle-authored-assets").toFile()
        try {
            val scene = GameObjectScene()
            val created = scene.createVehicle(VehicleKind.SPORTS_CAR)
            val root = scene.find(created.rootId)!!
            root.vehicle = root.vehicle!!.copy(
                exteriorModelPath = "/models/sports-car-exterior.glb",
                interiorModelPath = "/models/sports-car-cockpit.glb",
                assetScale = 1.25f,
                assetOffset = Float3(0.1f, -0.2f, 0.3f),
                assetRotationDegrees = Float3(0f, 90f, 0f)
            )
            GameObjectSceneStore.save(directory, scene)
            val loaded = GameObjectSceneStore.load(directory).find(created.rootId)!!.vehicle!!
            assertEquals("/models/sports-car-exterior.glb", loaded.exteriorModelPath)
            assertEquals("/models/sports-car-cockpit.glb", loaded.interiorModelPath)
            assertEquals(1.25f, loaded.assetScale, 0.0001f)
            assertEquals(Float3(0.1f, -0.2f, 0.3f), loaded.assetOffset)
            assertEquals(Float3(0f, 90f, 0f), loaded.assetRotationDegrees)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun vehicleAssetTransformRejectsInvalidScaleAndNonFiniteOffsets() {
        val scene = GameObjectScene()
        val root = scene.find(scene.createVehicle(VehicleKind.SEDAN).rootId)!!
        try {
            root.vehicle = root.vehicle!!.copy(assetScale = 0f)
            fail("Zero asset scale must be rejected.")
        } catch (_: IllegalArgumentException) { }
        try {
            root.vehicle!!.copy(assetOffset = Float3(Float.NaN, 0f, 0f))
            fail("Non-finite asset offsets must be rejected.")
        } catch (_: IllegalArgumentException) { }
    }
}
