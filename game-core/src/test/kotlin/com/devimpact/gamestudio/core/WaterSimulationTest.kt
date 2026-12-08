package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class WaterSimulationTest {
    @Test fun generatedSurfaceContainsDisplacedVerticesNormalsFoamAndValidIndices() {
        val runtime=WaterSimulationRuntime(
            EnvironmentWorldSettings(waveAmplitude=1.2f,tideAmplitude=0.2f),
            WaterSimulationSettings(gridResolution=12,shorelineFoamDepth=2f),
            terrainHeightAt={ _,_ -> -0.2f }
        )
        val frame=runtime.buildSurfaceFrame(40f,30f)
        assertEquals(169,frame.vertices.size)
        assertEquals(frame.vertices.size,frame.normals.size)
        assertEquals(frame.vertices.size,frame.foam.size)
        assertEquals(12*12*6,frame.indices.size)
        assertTrue(frame.vertices.map { it.y }.distinct().size>10)
        assertTrue(frame.normals.any { it.x!=0f || it.z!=0f })
        assertTrue(frame.foam.all { it in 0f..1f })
    }

    @Test fun shorelineDepthDrivesFoamAndDeepWaterRemainsClearer() {
        val runtime=WaterSimulationRuntime(
            EnvironmentWorldSettings(seaLevel=0f,waveAmplitude=0f,tideAmplitude=0f),
            WaterSimulationSettings(shorelineFoamDepth=2f),
            terrainHeightAt={ x,_ -> if(x<0f) -0.05f else -5f }
        )
        assertTrue(runtime.sample(-2f,0f).foam>runtime.sample(2f,0f).foam)
        assertTrue(runtime.sample(2f,0f).waterDepth>4f)
    }

    @Test fun bodyImpactCreatesTravellingRippleAndExpires() {
        val runtime=WaterSimulationRuntime(
            EnvironmentWorldSettings(waveAmplitude=0f,tideAmplitude=0f),
            WaterSimulationSettings(rippleLifetimeSeconds=1f,rippleSpeed=4f)
        )
        val before=runtime.sample(1f,0f).height
        runtime.addImpulse(0f,0f,4f,0.8f)
        assertEquals(1,runtime.activeRippleCount)
        val disturbed=runtime.sample(1f,0f).height
        assertNotEquals(before,disturbed,0.0001f)
        runtime.advance(1.1f)
        assertEquals(0,runtime.activeRippleCount)
    }

    @Test fun submergedBodyReceivesBuoyancyDragAndCreatesImpactRipple() {
        val runtime=WaterSimulationRuntime(
            EnvironmentWorldSettings(waveAmplitude=0f,tideAmplitude=0f),
            WaterSimulationSettings()
        )
        val body=WaterBodyState(
            "crate",Float3(0f,-0.15f,0f),Float3(0.5f,0.5f,0.5f),
            Float3(0f,-2f,0f),20f
        )
        val response=runtime.interactWithBody(body)
        assertTrue(response.submergedFraction>0.5f)
        assertTrue(response.buoyancyForceNewtons>0f)
        assertTrue(response.dragForce.y>0f)
        assertEquals(1,runtime.activeRippleCount)
    }

    @Test fun bodyAboveWaterReceivesNoBuoyancy() {
        val runtime=WaterSimulationRuntime(EnvironmentWorldSettings(waveAmplitude=0f,tideAmplitude=0f))
        val response=runtime.interactWithBody(
            WaterBodyState("ball",Float3(0f,3f,0f),Float3(0.5f,0.5f,0.5f),Float3(0f,0f,0f),2f)
        )
        assertEquals(0f,response.submergedFraction,0.0001f)
        assertEquals(0f,response.buoyancyForceNewtons,0.0001f)
    }
    @Test fun environmentRuntimeOwnsAndAdvancesInteractiveWater() {
        val runtime=EnvironmentWorldRuntime(EnvironmentWorldSettings(waveAmplitude=0.7f))
        val initial=runtime.waterSample(0f,0f)
        runtime.addWaterImpulse(0f,0f,3f,0.9f)
        runtime.advance(0.5f)
        assertEquals(0.5f,runtime.waterSimulation.elapsedSeconds,0.001f)
        assertEquals(1,runtime.waterSimulation.activeRippleCount)
        val frame=runtime.waterSurfaceFrame(10f,10f)
        assertTrue(frame.vertices.isNotEmpty())
        assertNotEquals(initial.height,runtime.waterSample(0.5f,0f).height,0.0001f)
    }
}
