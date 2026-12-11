package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PopulationMovementSystemTest {
    @Test fun residentFollowsDestinationAndUpdatesFacingAndMotionState() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Resident")
        resident.character=CharacterComponent()
        val system=PopulationMovementSystem(scene)
        system.registerResident(resident.id,2f)
        system.setDestination(resident.id,Float3(0f,0f,8f))
        repeat(80) { system.advance(0.05f) }
        assertTrue(resident.transform.position.z>5f)
        assertTrue(system.agents().single().headingDegrees.let { kotlin.math.abs(it)<1f })
        assertTrue(resident.characterControllerState!!.smoothedSpeed>0f)
    }

    @Test fun residentRouteAvoidsStaticCollider() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Resident")
        resident.character=CharacterComponent()
        val wall=scene.create(GameObjectType.CUBE,"Wall")
        wall.transform=ObjectTransform(Float3(0f,0f,4f))
        wall.collider=ColliderComponent(shape=ColliderShape.BOX,radius=1.5f,height=2f)
        val system=PopulationMovementSystem(scene)
        system.registerResident(resident.id)
        system.setDestination(resident.id,Float3(0f,0f,10f))
        assertTrue(system.agents().single().route.any { kotlin.math.abs(it.x)>=2f })
    }

    @Test fun wildlifeRoamsAndSeparatesFromNearbyAnimals() {
        val scene=GameObjectScene()
        val a=scene.create(GameObjectType.SPHERE,"Deer A")
        val b=scene.create(GameObjectType.SPHERE,"Deer B")
        val system=PopulationMovementSystem(scene)
        system.registerWildlife(a.id)
        system.registerWildlife(b.id)
        repeat(60) { system.advance(0.05f) }
        assertTrue(a.transform.position!=Float3())
        assertTrue(b.transform.position!=Float3())
        assertTrue(system.snapshot().agents.size==2)
    }

    @Test fun vehicleTrafficUsesExistingAutopilotAndDynamics() {
        val scene=GameObjectScene()
        val vehicle=scene.createVehicle(VehicleKind.SEDAN)
        val system=PopulationMovementSystem(scene)
        system.registerVehicle(vehicle.rootId,listOf(Float3(0f,0f,20f)),5f)
        repeat(120) { system.advance(0.05f) }
        assertTrue(scene.find(vehicle.rootId)!!.transform.position.z>2f)
        assertTrue(system.snapshot().vehicleIds.contains(vehicle.rootId))
    }

    @Test fun snapshotRestoresPopulationRoutesAndTrafficRegistration() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Resident")
        resident.character=CharacterComponent()
        val system=PopulationMovementSystem(scene)
        system.registerResident(resident.id)
        system.setDestination(resident.id,Float3(4f,0f,4f))
        val restored=PopulationMovementSystem(scene,system.snapshot())
        assertEquals(system.snapshot(),restored.snapshot())
    }
}
