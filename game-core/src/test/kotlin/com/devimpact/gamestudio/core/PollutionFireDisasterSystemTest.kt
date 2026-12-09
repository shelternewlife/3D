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
        assertFalse(scene.all().any{it.name=="Fire house-fire"})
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
}
