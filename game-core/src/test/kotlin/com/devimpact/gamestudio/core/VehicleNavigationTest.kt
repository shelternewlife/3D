package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class VehicleNavigationTest {
    @Test fun autopilotPlansAndFollowsAWorldSpaceDestination() {
        val scene = GameObjectScene()
        val vehicle = scene.createVehicle(VehicleKind.SEDAN)
        scene.startVehicleAutopilot(vehicle.rootId, listOf(Float3(0f, 0f, 24f)), targetSpeed = 6f)
        repeat(240) { scene.advanceVehicleSimulations(1f / 40f) }
        val updated = scene.find(vehicle.rootId)!!
        val navigation = updated.vehicle!!.navigation!!
        assertTrue(updated.transform.position.z > 8f)
        assertTrue(updated.vehicle!!.state.speed > 0f)
        assertTrue(navigation.status in setOf("FOLLOWING", "REROUTING", "ARRIVED"))
        assertTrue(navigation.route.isNotEmpty() || navigation.status == "ARRIVED")
    }

    @Test fun groundAutopilotRoutesAroundAStaticCollider() {
        val scene = GameObjectScene()
        val vehicle = scene.createVehicle(VehicleKind.SUV)
        val obstacle = scene.create(GameObjectType.CUBE, "Navigation obstacle")
        obstacle.transform = ObjectTransform(Float3(0f, 0f, 10f))
        obstacle.collider = ColliderComponent(shape = ColliderShape.BOX, radius = 1.5f, height = 2f)
        scene.startVehicleAutopilot(vehicle.rootId, listOf(Float3(0f, 0f, 22f)), targetSpeed = 4f)
        VehicleNavigationSystem.advance(scene, vehicle.rootId, 1f / 60f)
        val route = scene.find(vehicle.rootId)!!.vehicle!!.navigation!!.route
        assertTrue("A* route should detour around the blocking collider", route.any { abs(it.x) >= 2.5f })
    }

    @Test fun autopilotCanBeStoppedAndItsRouteStatePersists() {
        val scene = GameObjectScene()
        val vehicle = scene.createVehicle(VehicleKind.PICKUP)
        scene.startVehicleAutopilot(vehicle.rootId, listOf(Float3(12f, 0f, 30f), Float3(18f, 0f, 42f)), targetSpeed = 9f)
        VehicleNavigationSystem.advance(scene, vehicle.rootId, 1f / 60f)
        val directory = java.nio.file.Files.createTempDirectory("vehicle-autopilot").toFile()
        try {
            GameObjectSceneStore.save(directory, scene)
            val saved = GameObjectSceneStore.load(directory).find(vehicle.rootId)!!.vehicle!!.navigation!!
            assertTrue(saved.enabled)
            assertEquals(2, saved.destinations.size)
            assertEquals(9f, saved.targetSpeed, 0.0001f)
            assertTrue(saved.route.isNotEmpty())
        } finally {
            directory.deleteRecursively()
        }
        scene.stopVehicleAutopilot(vehicle.rootId)
        val stopped = scene.find(vehicle.rootId)!!.vehicle!!
        assertFalse(stopped.navigation!!.enabled)
        assertEquals("MANUAL", stopped.navigation!!.status)
        assertEquals(1f, stopped.input.brake, 0.0001f)
    }

    @Test fun unsupportedMobilityCannotAccidentallyUseRoadAutopilot() {
        val scene = GameObjectScene()
        val train = scene.createVehicle(VehicleKind.PASSENGER_TRAIN)
        assertThrows(IllegalArgumentException::class.java) {
            scene.startVehicleAutopilot(train.rootId, listOf(Float3(0f, 0f, 50f)))
        }
        val orbital = scene.createVehicle(VehicleKind.SATELLITE)
        assertThrows(IllegalArgumentException::class.java) {
            scene.startVehicleAutopilot(orbital.rootId, listOf(Float3(0f, 0f, 50f)))
        }
    }
}
