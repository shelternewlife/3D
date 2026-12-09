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

    @Test fun tsunamiExpandsWavefrontAndDamagesCoastalObjects() {
        val scene=GameObjectScene()
        val near=scene.create(GameObjectType.CUBE,"Coastal crate")
        near.transform=ObjectTransform(position=Float3(3f,0f,0f))
        near.rigidBody=RigidBodyComponent(mass=2f)
        val system=PollutionFireDisasterSystem()
        system.startDisaster("wave",NaturalDisasterKind.TSUNAMI,Float3(),100f,1f,30f)
        val first=system.advance(scene,1f)
        assertTrue(first.events.any{it.type=="DISASTER_EXPOSURE"&&it.targetId==near.id})
        assertTrue(system.pollutionAt(Float3(),PollutionKind.WATER)>0f)
        assertTrue(near.rigidBody!!.linearVelocity.x>0f)
    }

    @Test fun hurricaneAndDroughtChangeTerrainAndCreatePollution() {
        val scene=GameObjectScene()
        val system=PollutionFireDisasterSystem()
        system.registerTerrainCell(HazardTerrainCell("soil",Float3(),20f,10f,soilMoisture=0.8f,soilStability=0.8f))
        system.startDisaster("dry",NaturalDisasterKind.DROUGHT,Float3(),30f,1f,3600f)
        system.startDisaster("cyclone",NaturalDisasterKind.HURRICANE,Float3(100f,0f,0f),30f,1f,3600f,direction=Float3(1f,0f,0f))
        system.advance(scene,3600f)
        assertTrue(system.terrainCells().single().soilMoisture<0.8f)
        assertTrue(system.pollutionAt(Float3(100f,0f,0f),PollutionKind.WATER)>0f)
        assertTrue(system.pollutionAt(Float3(),PollutionKind.AIR)>0f)
    }

    @Test fun earthquakeAndLandslideReduceTerrainStabilityAndTriggerSlopeFailure() {
        val scene=GameObjectScene()
        val system=PollutionFireDisasterSystem()
        system.registerTerrainCell(HazardTerrainCell("slope",Float3(),15f,80f,soilStability=0.2f,slopeDegrees=35f))
        system.startDisaster("quake",NaturalDisasterKind.EARTHQUAKE,Float3(),30f,1f,600f)
        val result=system.advance(scene,60f)
        assertTrue(system.terrainCells().single().soilStability<0.2f)
        assertTrue(result.events.any{it.type=="LANDSLIDE_TRIGGERED"})
        assertTrue(system.disasters().any{it.kind==NaturalDisasterKind.LANDSLIDE})
    }

    @Test fun chemicalSpillsDecayAndCanBeRemediated() {
        val system=PollutionFireDisasterSystem()
        system.addChemicalSpill(ChemicalSpill("spill-1","solvent",PollutionKind.WATER,Float3(),10f,20f,0.9f,48f))
        assertTrue(system.pollutionAt(Float3(),PollutionKind.WATER)>0f)
        val remaining=system.remediateChemicalSpill("spill-1",5f)
        assertEquals(15f,remaining!!.massKg,0.001f)
        assertTrue(system.pollutionAt(Float3(),PollutionKind.WATER) in 70f..80f)
        system.advance(GameObjectScene(),48f*3600f)
        assertEquals(7.5f,system.chemicalSpills().single().massKg,0.001f)
    }

    @Test fun wasteDegradesIntoLeachateAndCanBeRemoved() {
        val system=PollutionFireDisasterSystem()
        system.addWasteDeposit(WasteDeposit("dump",Float3(),8f,100f,WasteMaterial.HAZARDOUS,0.8f,0.1f))
        system.advance(GameObjectScene(),86400f)
        assertTrue(system.wasteDeposits().single().massKg<100f)
        assertTrue(system.pollutionAt(Float3(),PollutionKind.WASTE_LEACHATE)>0f)
        system.cleanupWaste("dump",100f)
        assertTrue(system.wasteDeposits().isEmpty())
    }

    @Test fun volcanicEruptionCreatesAshAndHeatFront() {
        val scene=GameObjectScene()
        val system=PollutionFireDisasterSystem()
        system.startDisaster("eruption",NaturalDisasterKind.VOLCANO,Float3(),50f,1f,600f)
        val result=system.advance(scene,60f)
        assertTrue(result.events.any{it.type=="VOLCANIC_HEAT_FRONT"})
        assertTrue(system.pollutionAt(Float3(),PollutionKind.AIR)>0f)
        assertTrue(system.pollutionAt(Float3(),PollutionKind.SOIL)>0f)
    }

    @Test fun floodAndTsunamiAccumulateSurfaceWaterOnTerrain() {
        val scene=GameObjectScene()
        val system=PollutionFireDisasterSystem()
        system.registerTerrainCell(HazardTerrainCell("coast",Float3(),30f,1f))
        system.startDisaster("surge",NaturalDisasterKind.TSUNAMI,Float3(),40f,1f,120f,waveSpeedMetersPerSecond=5f)
        system.advance(scene,60f)
        assertTrue(system.terrainCells().single().surfaceWaterDepthMeters>0f)
    }

}
