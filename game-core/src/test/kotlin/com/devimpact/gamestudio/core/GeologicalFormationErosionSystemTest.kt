package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GeologicalFormationErosionSystemTest{
 @Test fun mountainGenerationCreatesEditableTerrainMesh(){
  val scene=GameObjectScene();val system=GeologicalFormationErosionSystem()
  val report=system.generateMountain(scene,MountainFormationSettings("Test Mountain",Float3(),widthMeters=80f,depthMeters=80f,peakHeightMeters=35f,resolution=16))
  val mountain=scene.find(report.objectId)
  assertNotNull(mountain?.editableMesh)
  assertTrue(report.vertexCount==289&&report.triangleCount==512&&report.maximumElevationMeters>20f)
 }
 @Test fun karstCaveCreatesTunnelAndChamberGeometryFromLimestone(){
  val scene=GameObjectScene();val system=GeologicalFormationErosionSystem()
  val mountain=system.generateMountain(scene,MountainFormationSettings("Limestone Mountain",Float3(),widthMeters=80f,depthMeters=80f,peakHeightMeters=35f,resolution=16))
  val geology=MarineHydrologyGeologySystem()
  system.registerMountainStrata(geology,"karst",35f,listOf(StratumKind.TOPSOIL to 2f,StratumKind.LIMESTONE to 40f))
  val report=system.formKarstCave(scene,"cave-1",mountain.objectId,
   listOf(Float3(-8f,12f,0f),Float3(0f,12f,0f),Float3(8f,12f,0f)),2f,
   listOf(CaveChamber(Float3(0f,12f,0f),4f)),geology,"karst")
  assertTrue(report.tunnelObjectIds.size==2&&report.chamberObjectIds.size==1)
  assertTrue(report.tunnelLengthMeters>0f&&report.chamberVolumeCubicMeters>0f)
  assertTrue(scene.all().filter{it.id in report.tunnelObjectIds+report.chamberObjectIds}.all{it.editableMesh!=null})
 }
 @Test fun rainfallAndFreezeThawErodeTerrainVertices(){
  val scene=GameObjectScene();val system=GeologicalFormationErosionSystem()
  val mountain=system.generateMountain(scene,MountainFormationSettings("Eroding Mountain",Float3(),widthMeters=80f,depthMeters=80f,peakHeightMeters=35f,resolution=16))
  val before=scene.find(mountain.objectId)!!.editableMesh!!.vertices
  val report=system.erodeTerrain(scene,mountain.objectId,1000f,1f,windMetersPerSecond=30f,freezeThawCycles=8f,iterations=8)
  val after=scene.find(mountain.objectId)!!.editableMesh!!.vertices
  assertTrue(report.changedVertices>0&&report.erodedVolumeCubicMeters>0f)
  assertTrue(after!=before)
 }
 @Test fun erosionDepositsSedimentOnDownhillNeighborVertices(){
  val scene=GameObjectScene();val system=GeologicalFormationErosionSystem()
  val mountain=system.generateMountain(scene,MountainFormationSettings("Sediment Mountain",Float3(),widthMeters=80f,depthMeters=80f,peakHeightMeters=35f,resolution=16))
  val before=scene.find(mountain.objectId)!!.editableMesh!!.vertices
  system.erodeTerrain(scene,mountain.objectId,1000f,1f,windMetersPerSecond=30f,freezeThawCycles=8f,iterations=8)
  val after=scene.find(mountain.objectId)!!.editableMesh!!.vertices
  assertTrue(after.indices.any{after[it].y>before[it].y})
 }

}
