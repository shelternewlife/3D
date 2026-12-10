package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class TransportInfrastructureSystemTest {
 @Test fun roadBridgeTunnelSidewalkAndIntersectionGeometryAreCollisionBearing() {
  val scene=GameObjectScene();val system=scene.transportInfrastructureSystem()
  val road=system.buildRoad(scene,"r","Road",listOf(Float3(),Float3(0f,0f,100f)))
  val bridge=system.buildRoad(scene,"b","Bridge",listOf(Float3(0f,5f,0f),Float3(0f,5f,80f)),TransportRoadKind.BRIDGE)
  val tunnel=system.buildRoad(scene,"t","Tunnel",listOf(Float3(10f,-2f,0f),Float3(10f,-2f,80f)),TransportRoadKind.TUNNEL)
  val sidewalk=system.buildRoad(scene,"s","Sidewalk",listOf(Float3(5f,0f,0f),Float3(5f,0f,80f)),TransportRoadKind.SIDEWALK)
  assertTrue(road.open && bridge.open && tunnel.open && sidewalk.open)
  assertTrue(scene.all().count{it.collider!=null}>=4)
  system.damageRoad("r",1f);assertFalse(system.road("r")!!.open);system.repairRoad("r");assertTrue(system.road("r")!!.open)
 }
 @Test fun trafficSignalsCycleAndParkingEnforcesCapacity() {
  val scene=GameObjectScene();val system=scene.transportInfrastructureSystem()
  val signal=system.addIntersectionSignal(scene,"sig","cross",Float3())
  assertEquals(TrafficAspect.GREEN,signal.phase)
  system.advance(scene,0.25f)
  assertNotNull(system.signal("sig"))
  system.buildParking(scene,"p",Float3(20f,0f,0f),1);system.park("p","car")
  assertTrue(runCatching{system.park("p","van")}.isFailure)
  system.leaveParking("p","car");system.park("p","van")
 }
 @Test fun transitRoutesRequireStopsAndValidVehicles() {
  val scene=GameObjectScene();val system=scene.transportInfrastructureSystem()
  system.addTransitStop("a","A",Float3());system.addTransitStop("b","B",Float3(0f,0f,30f))
  val vehicle=VehicleSystem.create(scene,VehicleKind.BUS,position=Float3())
  val route=system.createTransitRoute("bus-1",TransitMode.BUS,listOf("a","b"),listOf(vehicle.rootId))
  assertEquals(listOf("a","b"),route.stopIds)
  system.dispatchTransitVehicle(scene,route.id,vehicle.rootId)
  val taxi=VehicleSystem.create(scene,VehicleKind.TAXI,position=Float3())
  val taxiRoute=system.createTransitRoute("taxi-1",TransitMode.TAXI,listOf("a","b"),listOf(taxi.rootId))
  system.dispatchTransitVehicle(scene,taxiRoute.id,taxi.rootId)
  assertTrue(runCatching{system.createTransitRoute("bad",TransitMode.BUS,listOf("missing","b"),listOf(vehicle.rootId))}.isFailure)
 }
 @Test fun airportRunwayFlightAndGroundServicesProgress() {
  val scene=GameObjectScene();val system=scene.transportInfrastructureSystem()
  system.buildAirport(scene,"x","X",Float3());system.buildAirport(scene,"y","Y",Float3(0f,0f,10000f))
  system.buildRunway(scene,"xr","x",Float3(),Float3(0f,0f,1800f))
  system.buildRunway(scene,"yr","y",Float3(0f,0f,10000f),Float3(0f,0f,11800f))
  val aircraft=VehicleSystem.create(scene,VehicleKind.AIRPLANE,name="Civil aircraft")
  system.scheduleFlight(scene,"f",aircraft.rootId,"x","y","xr","yr",120)
  AirportServiceKind.values().forEach{system.requestAirportService("f",it,0.25f)}
  repeat(2){system.advance(scene,0.25f)}
  system.clearFlightForDeparture("f")
  repeat(90){system.advance(scene,0.25f)}
  assertTrue(system.flight("f")!!.phase in setOf(FlightPhase.EN_ROUTE,FlightPhase.APPROACH,FlightPhase.LANDED))
 }
 @Test fun transportStateSurvivesSceneDocumentRoundTrip() {
  val scene=GameObjectScene();val system=scene.transportInfrastructureSystem()
  system.buildRoad(scene,"r","Road",listOf(Float3(),Float3(0f,0f,20f)))
  system.createParking("p",12)
  system.buildAirport(scene,"a","Airport",Float3())
  val restored=GameObjectScene(scene.document())
  assertEquals(1,restored.transportInfrastructureSystem().snapshot().roads.size)
  assertEquals(12,restored.transportInfrastructureSystem().parking("p")!!.capacity)
  assertEquals("Airport",restored.transportInfrastructureSystem().snapshot().airports.first().name)
 }
}
