package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AdvancedGeoscienceCombustionRuntimeTest {
 @Test fun voxelExcavationRemovesRockAndRebuildsCavityWalls(){
  val scene=GameObjectScene()
  val mountain=GeologicalFormationErosionSystem().generateMountain(scene,MountainFormationSettings("Voxel Mountain",Float3(),80f,80f,0f,35f,16))
  val voxels=VoxelGeologyRuntime()
  val initial=voxels.voxelizeTerrain(scene,mountain.objectId,VoxelVolumeSettings(24,20,24,1f))
  val report=voxels.excavateCave(scene,mountain.objectId,listOf(Float3(-8f,12f,0f),Float3(8f,12f,0f)),2.5f,listOf(CaveChamber(Float3(),4f)))
  assertTrue(report.removedVoxels>0&&report.exposedFaces>0)
  assertTrue(voxels.snapshot(mountain.objectId).solidVoxels<initial.solidVoxels)
  assertNotNull(scene.find(mountain.objectId)?.editableMesh)
 }
 @Test fun plateMotionDeformsTerrainMeshAcrossElapsedGeologicTime(){
  val scene=GameObjectScene()
  val mountain=GeologicalFormationErosionSystem().generateMountain(scene,MountainFormationSettings("Tectonic Mountain",Float3(),80f,80f,0f,35f,12))
  val before=scene.find(mountain.objectId)!!.editableMesh!!.vertices
  val plates=PlateTectonicsRuntime()
  plates.setPlates(listOf(
   TectonicPlate("west",listOf(Float3(-50f,0f,-50f),Float3(0f,0f,-50f),Float3(0f,0f,50f),Float3(-50f,0f,50f)),Float3(0f,0.02f,0f)),
   TectonicPlate("east",listOf(Float3(0f,0f,-50f),Float3(50f,0f,-50f),Float3(50f,0f,50f),Float3(0f,0f,50f)),Float3(0f,0f,0f))
  ))
  val report=plates.advance(scene,mountain.objectId,1000f)
  val after=scene.find(mountain.objectId)!!.editableMesh!!.vertices
  assertTrue(report.upliftedVertices>0&&after!=before)
 }
 @Test fun hydraulicSedimentTransportChangesTerrainAndReportsMass(){
  val scene=GameObjectScene()
  val mountain=GeologicalFormationErosionSystem().generateMountain(scene,MountainFormationSettings("Runoff Mountain",Float3(),80f,80f,0f,35f,16))
  val before=scene.find(mountain.objectId)!!.editableMesh!!.vertices
  val report=HydraulicSedimentTransportRuntime().advance(scene,mountain.objectId,2f,SedimentTransportSettings(0.02f,0.9f,0.8f,0.4f,12))
  val after=scene.find(mountain.objectId)!!.editableMesh!!.vertices
  assertTrue(report.erodedMassKg>0f&&report.transportedMassKg>=0f&&after!=before)
 }
 @Test fun sceneBindingAutoRegistersTaggedMaterialsAndAdvancesCombustionField(){
  val scene=GameObjectScene()
  val wood=scene.create(GameObjectType.CUBE,"oak wood plank")
  val system=ThermalCombustionSystem()
  scene.bindCombustionSimulation(system)
  assertTrue(scene.lastMaterialAutoRegistration!!.registered.contains(wood.id))
  system.applyHeat(wood.id,3000f)
  system.ignite(scene,"oak-fire",wood.id)
  scene.advanceWorldPhysics(0.1f)
  assertTrue(scene.lastCombustionFieldReports.isNotEmpty())
  assertTrue(system.materialState(wood.id)!!.surfaceTemperatureC>20f)
 }
}
