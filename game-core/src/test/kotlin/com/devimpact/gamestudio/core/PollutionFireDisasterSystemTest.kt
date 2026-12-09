package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PollutionFireDisasterSystemTest {
    @Test fun pollutionHasSpatialFalloffAndCanBeCleaned() {
        val system=PollutionFireDisasterSystem()
        system.addPollution("smog",PollutionKind.AIR,Float3(),10f,80f,0f)
        assertTrue(system.pollutionAt(Float3())>79f)
        assertTrue(system.pollutionAt(Float3(9f,0f,0f))<10f)
        system.cleanPollution("smog",30f)
        assertEquals(50f,system.pollutionAt(Float3()),0.01f)
    }
    @Test fun fireCreatesRealSceneParticleObjectAndCanBeExtinguished() {
        val scene=GameObjectScene();val system=PollutionFireDisasterSystem()
        val fire=system.ignite(scene,"house-fire",Float3(2f,0f,1f),2f,0.8f,FireFuelKind.WOOD,100f)
        assertTrue(scene.all().any{it.name=="Fire house-fire"&&it.particleSystem!=null})
        assertTrue(system.pollutionAt(Float3(2f,0f,1f),PollutionKind.SMOKE)>0f)
        assertTrue(system.extinguish(scene,fire.id,100f))
        assertTrue(system.fires().isEmpty())
        assertFalse(scene.all().any{it.name=="Fire house-fire"||it.name=="Smoke house-fire"})
    }
    @Test fun activeFireConsumesFuelAndEmitsSmoke() {
        val scene=GameObjectScene();val system=PollutionFireDisasterSystem()
        system.ignite(scene,"camp",Float3(),fuelAmount=10f)
        val result=system.advance(scene,3600f)
        assertTrue(result.events.any{it.type=="FIRE_BURNED_OUT"})
        assertTrue(system.fires().isEmpty())
    }
    @Test fun disasterDamagesCharactersAndChangesSceneObjectsPhysics() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Survivor")
        val system=PollutionFireDisasterSystem()
        system.startDisaster("quake",NaturalDisasterKind.EARTHQUAKE,c.transform.position,20f,1f,3600f)
        val result=system.advance(scene,3600f)
        assertTrue(result.events.any{it.type=="DISASTER_EXPOSURE"&&it.targetId==c.id})
        val health=HealthInjuryDiseaseSystem.create(c.id)
        val updated=system.applyHazardEvents(health,result.events)
        assertTrue(updated.first.health<100f)
    }
    @Test fun floodAndVolcanicAshCreateEnvironmentalPollution() {
        val scene=GameObjectScene();val system=PollutionFireDisasterSystem()
        system.startDisaster("flood",NaturalDisasterKind.FLOOD,Float3(),30f,1f,600f)
        system.startDisaster("ash",NaturalDisasterKind.VOLCANIC_ASH,Float3(100f,0f,0f),30f,1f,600f)
        system.advance(scene,60f)
        assertTrue(system.pollutionAt(Float3(),PollutionKind.WATER)>0f)
        assertTrue(system.pollutionAt(Float3(100f,0f,0f),PollutionKind.AIR)>0f)
    }
    @Test fun snapshotRestoresPollutionFiresAndDisasters() {
        val scene=GameObjectScene();val system=PollutionFireDisasterSystem()
        system.addPollution("soil",PollutionKind.SOIL,Float3(),5f,25f)
        system.ignite(scene,"burn",Float3(4f,0f,0f))
        system.startDisaster("storm",NaturalDisasterKind.TORNADO,Float3(),50f,0.5f,120f)
        val restored=PollutionFireDisasterSystem(system.snapshot())
        assertEquals(system.snapshot(),restored.snapshot())
    }

    @Test fun fireCreatesSmokePlumeAndDamagesRegisteredStructuresOverTime() {
        val scene=GameObjectScene()
        val house=scene.create(GameObjectType.CUBE,"Wooden house")
        house.collider=ColliderComponent()
        house.material=MaterialComponent(color=Float3(0.5f,0.25f,0.1f))
        val destruction=EnvironmentDestructionSystem()
        val structure=destruction.register(scene,"house",house.id,DestructibleEnvironmentKind.BUILDING,100f)
        val system=PollutionFireDisasterSystem()
        system.ignite(scene,"house-fire",house.transform.position,2f,0.8f,FireFuelKind.WOOD,500f,house.id)
        assertTrue(scene.all().any{it.name=="Smoke house-fire"&&it.particleSystem!=null})
        val result=system.advance(scene,3600f,destruction)
        assertTrue(result.events.any{it.type=="FIRE_STRUCTURE_DAMAGE"&&it.targetId==structure.id})
        assertTrue(destruction.structure("house")!!.health<100f)
        assertTrue(system.pollutionAt(house.transform.position,PollutionKind.SMOKE)>0f)
    }

    @Test fun explosionDamagesCharactersStructuresAndPushesRigidBodies() {
        val scene=GameObjectScene()
        val survivor=scene.create(GameObjectType.CHARACTER,"Survivor")
        val crate=scene.create(GameObjectType.CUBE,"Crate")
        crate.transform=ObjectTransform(position=Float3(1f,0f,0f))
        crate.collider=ColliderComponent()
        crate.rigidBody=RigidBodyComponent(mass=2f)
        val house=scene.create(GameObjectType.CUBE,"House")
        house.transform=ObjectTransform(position=Float3(0.5f,0f,0f))
        house.collider=ColliderComponent()
        val destruction=EnvironmentDestructionSystem()
        destruction.register(scene,"house",house.id,DestructibleEnvironmentKind.BUILDING,100f)
        val health=HealthInjuryDiseaseSystem.create(survivor.id)
        val system=PollutionFireDisasterSystem()
        val result=system.explode(scene,"blast-1",Float3(),5f,160f,destruction,mapOf(survivor.id to health))

        assertTrue(result.events.any{it.type=="EXPLOSION_DETONATED"})
        assertTrue(result.affectedObjectIds.contains(crate.id))
        assertTrue(crate.rigidBody!!.linearVelocity.x>0f)
        assertTrue(result.updatedHealth[survivor.id]!!.health<100f)
        assertTrue(result.updatedHealth[survivor.id]!!.injuries.any{it.type==InjuryType.BURN})
        assertTrue(result.destroyedStructureIds.contains("house"))
        assertTrue(scene.all().any{it.name=="Explosion Smoke blast-1"})
        assertTrue(system.pollutionAt(Float3(),PollutionKind.SMOKE)>0f)
    }


    @Test fun fireSpreadTargetsOnlyExplicitlyRegisteredFuelAndSnapshotPreservesFuelRegistry() {
        val scene=GameObjectScene()
        val source=scene.create(GameObjectType.CUBE,"Burning timber")
        source.collider=ColliderComponent()
        source.material=MaterialComponent(color=Float3(0.45f,0.2f,0.08f))
        val target=scene.create(GameObjectType.CUBE,"Dry wood stack")
        target.transform=ObjectTransform(position=Float3(1f,0f,0f))
        target.collider=ColliderComponent()
        target.material=MaterialComponent(color=Float3(0.5f,0.25f,0.1f))
        val distant=scene.create(GameObjectType.CUBE,"Stored timber")
        distant.transform=ObjectTransform(position=Float3(30f,0f,0f))
        distant.collider=ColliderComponent()
        distant.material=MaterialComponent(color=Float3(0.5f,0.25f,0.1f))
        val system=PollutionFireDisasterSystem()
        system.registerFlammableObject(scene,target.id,FireFuelKind.WOOD,200f)
        system.registerFlammableObject(scene,distant.id,FireFuelKind.WOOD,300f)
        system.ignite(scene,"source-fire",source.transform.position,2f,1f,FireFuelKind.WOOD,500f,
            spreadRatePerHour=1f)
        val result=system.advance(scene,3600f)
        assertTrue(result.events.any{it.type=="FIRE_SPREAD"&&it.targetId==target.id})
        assertTrue(system.fires().any{it.burningObjectId==target.id})
        assertFalse(system.fires().any{it.burningObjectId==distant.id})
        val restored=PollutionFireDisasterSystem(system.snapshot())
        assertTrue(restored.flammableObjects().any{it.objectId==distant.id})
        assertFalse(restored.flammableObjects().any{it.objectId==target.id})
    }

}
