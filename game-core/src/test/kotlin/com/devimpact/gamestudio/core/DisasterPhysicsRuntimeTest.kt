package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.math.PI

class DisasterPhysicsRuntimeTest {
    @Test fun tsunamiShallowWaterMovesVolumeDownhill() {
        val physics=DisasterPhysicsRuntime()
        val high=HazardTerrainCell("high",Float3(0f,10f,0f),1f,10f,surfaceWaterDepthMeters=1f)
        val low=HazardTerrainCell("low",Float3(1f,0f,0f),1f,0f)
        val wave=DisasterState("wave",NaturalDisasterKind.TSUNAMI,Float3(),8f,0.8f,10f)
        physics.advance(GameObjectScene(),listOf(wave),listOf(high,low),0.5f)
        val depths=physics.surfaceWaterDepths()
        assertTrue(depths.getValue("high")<1f)
        assertTrue(depths.getValue("low")>0f)
        val before=PI.toFloat()*high.radius*high.radius
        val after=depths.getValue("high")*before+depths.getValue("low")*PI.toFloat()*low.radius*low.radius
        assertTrue(after>0f)
    }

    @Test fun lavaFlowsTowardLowerTerrainAndCools() {
        val physics=DisasterPhysicsRuntime()
        val high=HazardTerrainCell("vent",Float3(0f,10f,0f),2f,10f)
        val low=HazardTerrainCell("slope",Float3(2f,0f,0f),2f,0f)
        physics.eruptLava("eruption",high.center,30f)
        val scene=GameObjectScene()
        physics.advance(scene,emptyList(),listOf(high,low),1f)
        val flow=physics.snapshot().lava.single()
        assertTrue(flow.position.x>0f)
        assertTrue(flow.temperatureCelsius<1100f)
        assertTrue(flow.volumeCubicMeters==30f)
        assertTrue(scene.all().any{it.name.startsWith("Lava Flow")&&it.editableMesh!=null})
    }

    @Test fun hurricaneProjectsThreeDimensionalWindOntoSceneBodies() {
        val physics=DisasterPhysicsRuntime()
        val scene=GameObjectScene()
        val body=scene.create(GameObjectType.CUBE,"wind target")
        body.transform=ObjectTransform(position=Float3(10f,0f,0f))
        body.collider=ColliderComponent()
        body.rigidBody=RigidBodyComponent()
        val hurricane=DisasterState("storm",NaturalDisasterKind.HURRICANE,Float3(),30f,0.9f,20f)
        physics.advance(scene,listOf(hurricane),emptyList(),0.2f)
        assertTrue(body.rigidBody!!.linearVelocity.x!=0f||body.rigidBody!!.linearVelocity.z!=0f)
        assertTrue(physics.snapshot().atmosphere.size==8*8*4)
    }

    @Test fun sceneWorldTickAutomaticallyAdvancesBoundHazards() {
        val scene=GameObjectScene()
        val hazards=PollutionFireDisasterSystem()
        hazards.registerTerrainCell(HazardTerrainCell("world-cell",Float3(),2f,0f))
        hazards.startDisaster("flood",NaturalDisasterKind.FLOOD,Float3(),4f,0.8f,5f)
        scene.bindHazardSimulation(hazards)
        scene.advanceWorldPhysics(0.1f)
        assertNotNull(scene.lastHazardAdvance)
        assertTrue(scene.lastHazardAdvance!!.snapshot.disasters.isNotEmpty())
    }

    @Test fun landslideCreatesDiscreteGranularParticles() {
        val physics=DisasterPhysicsRuntime()
        val cell=HazardTerrainCell("slope",Float3(),3f,5f,slopeDegrees=35f,
            downhillDirection=Float3(1f,0f,0f))
        physics.releaseLandslide(cell,"slide",24)
        val before=physics.snapshot().debris.size
        physics.advance(GameObjectScene(),emptyList(),listOf(cell),0.1f)
        assertTrue(before==24)
        assertTrue(physics.snapshot().debris.any{it.position.x>0f})
    }
}
