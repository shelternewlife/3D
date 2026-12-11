package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class RailwaySystemTest {
    @Test fun buildsPhysicalRailMeshesAndStoresSplineTrack() {
        val scene=GameObjectScene()
        val track=scene.createRailTrack("Main line",listOf(Float3(0f,0f,0f),Float3(0f,0f,30f),Float3(12f,0f,55f)))
        val root=scene.find(track.trackId)!!
        assertNotNull(root.railTrack)
        assertTrue(track.length>50f)
        assertTrue(track.railObjectIds.size>10)
        assertTrue(track.railObjectIds.all { scene.find(it)?.collider!=null || scene.find(it)?.mesh!=null })
    }

    @Test fun connectedTracksAcceptOnlyValidTrainRoutesAndSwitchSelection() {
        val scene=GameObjectScene()
        val a=scene.createRailTrack("A",listOf(Float3(),Float3(0f,0f,20f)))
        val b=scene.createRailTrack("B",listOf(Float3(0f,0f,20f),Float3(0f,0f,40f)))
        val c=scene.createRailTrack("C",listOf(Float3(0f,0f,20f),Float3(10f,0f,35f)))
        RailwaySystem.connect(scene,a.trackId,b.trackId)
        RailwaySystem.connect(scene,a.trackId,c.trackId,1)
        RailwaySystem.selectBranch(scene,a.trackId,0)
        assertEquals(0,scene.find(a.trackId)!!.railTrack!!.selectedBranch)
        val train=scene.createVehicle(VehicleKind.METRO)
        scene.assignRailRoute(train.rootId,listOf(a.trackId,b.trackId),18f)
        assertEquals(listOf(a.trackId,b.trackId),scene.find(train.rootId)!!.railTrain!!.trackIds)
        assertTrue(runCatching { scene.assignRailRoute(train.rootId,listOf(a.trackId,c.trackId),18f) }.isSuccess)
    }

    @Test fun trainAcceleratesAlongSplineAndStopsAtRedSignal() {
        val scene=GameObjectScene()
        val track=scene.createRailTrack("Test",listOf(Float3(),Float3(0f,0f,100f)))
        RailwaySystem.addSignal(scene,track.trackId,35f,RailSignalAspect.RED)
        val train=scene.createVehicle(VehicleKind.PASSENGER_TRAIN)
        scene.assignRailRoute(train.rootId,listOf(track.trackId),24f)
        repeat(120) { scene.advanceRailTrain(train.rootId,0.05f) }
        val state=scene.find(train.rootId)!!.railTrain!!
        assertTrue(state.distance<35f)
        assertTrue(state.stoppedBySignal || state.speed<1f)
        assertTrue(scene.find(train.rootId)!!.transform.position.z>0f)
    }

    @Test fun stationsAreSerializedAndTriggerDwellStop() {
        val scene=GameObjectScene()
        val track=scene.createRailTrack("Metro line",listOf(Float3(),Float3(0f,0f,80f)),RailTrackType.METRO)
        RailwaySystem.addStation(scene,track.trackId,"Central",30f)
        val train=scene.createVehicle(VehicleKind.METRO)
        scene.assignRailRoute(train.rootId,listOf(track.trackId),15f)
        repeat(200) { scene.advanceRailTrain(train.rootId,0.05f) }
        val restored=GameObjectScene(scene.document())
        assertEquals("Central",restored.find(track.trackId)!!.railTrack!!.stations.first().name)
        assertTrue(restored.find(train.rootId)!!.railTrain!!.distance>=29f)
    }
}
