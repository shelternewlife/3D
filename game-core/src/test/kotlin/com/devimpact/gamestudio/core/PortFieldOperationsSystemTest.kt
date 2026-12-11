package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PortFieldOperationsSystemTest {
 @Test fun craneMovesContainerThroughLiftTravelAndLoweringPhases() {
  val scene=GameObjectScene();val system=scene.portFieldOperationsSystem()
  val container=scene.create(GameObjectType.CUBE,"Container")
  container.transform=ObjectTransform(Float3(1f,0f,0f))
  system.buildCrane(scene,"crane",Float3(),50000f,12f)
  val job=system.scheduleLift(scene,"lift","crane",container.id,Float3(8f,0f,0f),12000f,4f)
  system.advance(scene,.25f)
  assertTrue(container.transform.position.y>0f)
  repeat(16){system.advance(scene,.25f)}
  assertEquals(CraneJobStatus.COMPLETED,system.liftJob(job.id)!!.status)
  assertEquals(8f,container.transform.position.x,.001f)
  assertEquals(0f,container.transform.position.y,.001f)
 }
 @Test fun craneRejectsOverweightLoads() {
  val scene=GameObjectScene();val system=scene.portFieldOperationsSystem()
  val container=scene.create(GameObjectType.CUBE,"Container")
  system.buildCrane(scene,"small",Float3(),1000f,8f)
  assertTrue(runCatching{system.scheduleLift(scene,"bad","small",container.id,Float3(4f,0f,0f),1500f,2f)}.isFailure)
 }
 @Test fun marineCurrentAndWavesDisplaceVesselObject() {
  val scene=GameObjectScene();val system=scene.portFieldOperationsSystem()
  val vessel=scene.create(GameObjectType.CUBE,"Test vessel")
  system.registerVesselHydrodynamics(vessel.id,current=Float3(1f,0f,0f),waveAmplitudeMeters=1f,wavePeriodSeconds=2f)
  system.advance(scene,.25f)
  assertTrue(vessel.transform.position.x>0f)
  assertTrue(vessel.transform.position.y!=0f)
 }
 @Test fun evacuationRouteMovesRealCharactersToSafeWaypoint() {
  val scene=GameObjectScene();val system=scene.portFieldOperationsSystem()
  val survivor=scene.create(GameObjectType.CHARACTER,"Survivor")
  scene.portMunicipalEmergencySystem().reportIncident("incident",EmergencyKind.EVACUATION,Float3(),.5f,10f,peopleAtRisk=1)
  scene.portMunicipalEmergencySystem().beginEvacuation("incident")
  system.createEvacuationRoute("route","incident",listOf(Float3(),Float3(2f,0f,0f)),listOf(survivor.id),2f)
  repeat(4){system.advance(scene,.25f)}
  assertEquals(2f,survivor.transform.position.x,.001f)
  assertEquals(listOf(survivor.id),system.evacuationRoute("route")!!.completedCharacterIds)
  assertEquals(1,scene.portMunicipalEmergencySystem().incident("incident")!!.peopleEvacuated)
 }
 @Test fun suppressionConsumesWaterAndExtinguishesRegisteredFire() {
  val scene=GameObjectScene();val system=scene.portFieldOperationsSystem()
  val hazards=scene.pollutionFireDisasterSystem()
  hazards.ignite(scene,"fire",Float3(),intensity=.8f,fuelAmount=500f)
  system.scheduleFireSuppression("hose","incident","fire",100f,2f)
  repeat(8){system.advance(scene,.25f,hazards)}
  assertTrue(hazards.fires().isEmpty())
 }
 @Test fun fieldOperationsSnapshotRoundTrips() {
  val scene=GameObjectScene();val system=scene.portFieldOperationsSystem()
  system.buildCrane(scene,"crane",Float3(),5000f)
  system.registerVesselHydrodynamics("vessel",current=Float3(1f,0f,0f))
  system.createEvacuationRoute("r","i",listOf(Float3(),Float3(1f,0f,0f)),listOf("npc"))
  val restored=GameObjectScene(scene.document()).portFieldOperationsSystem().snapshot()
  assertEquals(system.snapshot(),restored)
 }
 @Test fun streetCleaningRemovesDebrisWithARealMunicipalVehicle() {
  val scene=GameObjectScene();val system=scene.portFieldOperationsSystem()
  val debris=system.registerStreetDebris(scene,"litter","road-1",Float3(2f,0f,0f),3f)
  val truck=VehicleSystem.create(scene,VehicleKind.GARBAGE_TRUCK,position=Float3())
  val removed=system.collectStreetDebris(debris.id,truck.rootId,scene)
  assertEquals(3f,removed.massKg,.001f)
  assertNull(scene.find(debris.sceneObjectId))
  assertTrue(system.debrisRecords().isEmpty())
 }

}
