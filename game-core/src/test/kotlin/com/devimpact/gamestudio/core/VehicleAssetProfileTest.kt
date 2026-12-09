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


    @Test fun mainBattleTankHasDedicatedTrackedChassisAndWeaponStations() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MAIN_BATTLE_TANK)
        val root = scene.find(built.rootId)!!
        assertEquals(VehicleKind.MAIN_BATTLE_TANK, root.vehicle!!.kind)
        assertEquals(VehicleMobility.ROAD, root.vehicle!!.mobility)
        assertEquals(0, VehicleCatalog.spec(VehicleKind.MAIN_BATTLE_TANK).wheelCount)
        val roles = built.partIds.mapNotNull { scene.find(it)?.vehiclePart?.role }
        assertEquals(2, roles.count { it == VehiclePartRole.TRACK })
        assertTrue(roles.count { it == VehiclePartRole.TRACK_LINK } >= 60)
        assertTrue(roles.count { it == VehiclePartRole.WHEEL } >= 16)
        assertTrue(roles.count { it == VehiclePartRole.TURRET } >= 2)
        val loadout = root.vehicle!!.weaponLoadout!!
        assertTrue(loadout.mountIds.size >= 2)
        assertTrue(loadout.battleState.weapons.values.any { it.definition.id == "tank-120mm-gameplay" })
    }

    @Test fun infantryFightingVehicleHasItsOwnTrackedChassisProfile() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.INFANTRY_FIGHTING_VEHICLE)
        val root = scene.find(built.rootId)!!
        assertEquals(VehicleKind.INFANTRY_FIGHTING_VEHICLE, root.vehicle!!.kind)
        assertEquals(0, VehicleCatalog.spec(VehicleKind.INFANTRY_FIGHTING_VEHICLE).wheelCount)
        assertEquals(2, built.partIds.count { scene.find(it)?.vehiclePart?.role == VehiclePartRole.TRACK })
        assertTrue(root.vehicle!!.weaponLoadout!!.mountIds.isNotEmpty())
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
