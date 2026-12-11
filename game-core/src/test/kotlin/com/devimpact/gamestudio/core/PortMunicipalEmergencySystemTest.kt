package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PortMunicipalEmergencySystemTest {
 @Test fun portBerthVesselAndContainerLoadingUnloading() {
  val scene=GameObjectScene();val system=scene.portMunicipalEmergencySystem()
  system.buildPort(scene,"p","Harbor",Float3(),20)
  system.buildBerth(scene,"b","p",Float3(20f,0f,0f),180f,12f)
  val ship=system.createVessel(scene,"ship","p",position=Float3(20f,0f,0f))
  system.moorVessel("ship","b")
  system.createContainer(scene,"c","p",PortCargoKind.CONTAINER,10000f,20000f,Float3())
  system.scheduleCargoOperation("load",CargoOperationKind.LOAD,"ship","c",.25f)
  system.advance(scene,.25f)
  assertEquals(ContainerStatus.LOADED,system.container("c")!!.status)
  system.scheduleCargoOperation("unload",CargoOperationKind.UNLOAD,"ship","c",.25f)
  system.advance(scene,.25f)
  assertEquals(ContainerStatus.DELIVERED,system.container("c")!!.status)
  assertTrue(system.vessel("ship")!!.cargoContainerIds.isEmpty())
 }
 @Test fun vesselNavigatesToDestinationAndWasteCollectionChangesMass() {
  val scene=GameObjectScene();val system=scene.portMunicipalEmergencySystem()
  system.buildPort(scene,"p","Harbor",Float3())
  system.createVessel(scene,"ship","p",position=Float3(),speed=20f)
  system.setVesselDestination(scene,"ship",Float3(0f,0f,10f))
  repeat(3){system.advance(scene,.25f)}
  assertTrue(system.vessel("ship")!!.position.z>0f)
  system.addWaste(scene,"bin",Float3(),80f)
  system.createMunicipalTask("clean","WASTE_COLLECTION".let{MunicipalTaskKind.WASTE_COLLECTION},"bin",Float3(),.25f)
  val truck=VehicleSystem.create(scene,VehicleKind.GARBAGE_TRUCK,position=Float3())
  system.serviceWasteTruck("clean",truck.rootId,scene)
  system.advance(scene,.25f)
  assertEquals(0f,system.snapshot().wastePoints.single().wasteKg,0.001f)
 }
 @Test fun parkMaintenanceAndFacilityInspectionAreOperational() {
  val scene=GameObjectScene();val system=scene.portMunicipalEmergencySystem()
  val park=system.buildPublicPark(scene,"park","Central Park",Float3(),10000f)
  system.registerFacility(scene,"clinic","Clinic",Float3(10f,0f,0f),100)
  system.createMunicipalTask("grass",MunicipalTaskKind.PARK_MAINTENANCE,"park",park.position,.25f)
  system.assignMunicipalTask("grass","mower")
  system.advance(scene,.25f)
  assertEquals(1f,system.snapshot().parks.single().cleanliness,0.001f)
  system.createMunicipalTask("inspect",MunicipalTaskKind.FACILITY_INSPECTION,"clinic",Float3(),.25f)
  system.assignMunicipalTask("inspect","inspector");system.advance(scene,.25f)
  assertTrue(system.snapshot().facilities.single().condition<1f)
 }
 @Test fun fireCivilDefenceAndEvacuationDispatchAndResolve() {
  val scene=GameObjectScene();val system=scene.portMunicipalEmergencySystem()
  system.addResponseUnit(scene,"fire",EmergencyUnitKind.FIRE_ENGINE,Float3(),speed=100f,capability=1f)
  system.addResponseUnit(scene,"civil",EmergencyUnitKind.CIVIL_DEFENCE,Float3(),speed=100f,capability=1f)
  system.reportIncident("fire-1",EmergencyKind.FIRE,Float3(1f,0f,0f),.9f,20f,peopleAtRisk=4)
  system.dispatchUnit(scene,"fire-1","fire")
  system.dispatchUnit(scene,"fire-1","civil")
  system.beginEvacuation("fire-1")
  repeat(100){system.advance(scene,.25f)}
  assertEquals(MunicipalEmergencyStatus.RESOLVED,system.incident("fire-1")!!.status)
  assertEquals(4,system.incident("fire-1")!!.peopleEvacuated)
  repeat(10){system.advance(scene,.25f)}
  assertEquals(EmergencyUnitStatus.AVAILABLE,system.snapshot().responseUnits.first{it.id=="fire"}.status)
 }
 @Test fun snapshotsPersistPortMunicipalAndEmergencyState() {
  val scene=GameObjectScene();val system=scene.portMunicipalEmergencySystem()
  system.buildPort(scene,"p","Harbor",Float3())
  system.buildPublicPark(scene,"park","Park",Float3(),500f)
  system.reportIncident("i",EmergencyKind.MARINE_RESCUE,Float3(),.5f,10f,2)
  val restored=GameObjectScene(scene.document()).portMunicipalEmergencySystem().snapshot()
  assertEquals(1,restored.ports.size);assertEquals(1,restored.parks.size);assertEquals(1,restored.incidents.size)
 }

 @Test fun facilityCapacityParkVisitorsAndRoadRepairAreEnforced() {
  val scene=GameObjectScene();val system=scene.portMunicipalEmergencySystem()
  val facility=system.registerFacility(scene,"station","Public station",Float3(),2)
  system.occupyFacility(facility.id,"service-a",2)
  assertTrue(runCatching{system.occupyFacility(facility.id,"service-b")}.isFailure)
  system.releaseFacility(facility.id,1)
  assertEquals(2,system.occupyFacility(facility.id,"service-b").occupiedUnits)
  val park=system.buildPublicPark(scene,"p","Park",Float3(),400f)
  system.enterPark(park.id,3);system.leavePark(park.id,2)
  assertEquals(1,system.snapshot().parks.single().visitorCount)
  val roads=scene.transportInfrastructureSystem()
  roads.buildRoad(scene,"damaged","Damaged road",listOf(Float3(),Float3(0f,0f,20f)))
  roads.damageRoad("damaged",1f)
  system.createMunicipalTask("repair",MunicipalTaskKind.ROAD_REPAIR,"damaged",Float3(),.25f)
  system.assignMunicipalTask("repair","road-crew");system.advance(scene,.25f)
  assertTrue(roads.road("damaged")!!.open)
 }
}
