package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable enum class TransportRoadKind { ROAD, BRIDGE, TUNNEL, SIDEWALK, INTERSECTION, PARKING }
@Serializable enum class TrafficAspect { RED, AMBER, GREEN }
@Serializable enum class TransitMode { BUS, TAXI, METRO, RAIL }
@Serializable enum class FlightPhase { SCHEDULED, TAXI_OUT, TAKEOFF, EN_ROUTE, APPROACH, LANDED, CANCELLED }
@Serializable enum class AirportServiceKind { CHECK_IN, BAGGAGE, FUEL, CATERING, MAINTENANCE, SECURITY, GROUND_HANDLING }

@Serializable data class TransportRoad(
    val id:String,val kind:TransportRoadKind,val points:List<Float3>,val width:Float,
    val speedLimit:Float=13.9f,val connectedRoadIds:List<String> = emptyList(),
    val clearanceHeight:Float=5f,val integrity:Float=1f,val open:Boolean=true
) {
    init { require(id.isNotBlank() && points.size>=2 && points.size<=256 && width in 0.5f..100f && speedLimit in 0.5f..90f && clearanceHeight in 1f..100f && integrity in 0f..1f) }
}
@Serializable data class TrafficSignalState(val id:String,val intersectionId:String,val phase:TrafficAspect=TrafficAspect.GREEN,val elapsed:Float=0f,val greenSeconds:Float=18f,val amberSeconds:Float=3f,val redSeconds:Float=18f) {
    init { require(id.isNotBlank() && intersectionId.isNotBlank() && elapsed>=0f && greenSeconds>0f && amberSeconds>0f && redSeconds>0f) }
}
@Serializable data class ParkingFacility(val id:String,val capacity:Int,val occupied:Set<String> = emptySet()) {
    init { require(id.isNotBlank() && capacity>0 && occupied.size<=capacity) }
}
@Serializable data class TransitStop(val id:String,val name:String,val position:Float3,val dwellSeconds:Float=12f) {
    init { require(id.isNotBlank() && name.isNotBlank() && dwellSeconds in 0f..600f) }
}
@Serializable data class TransitRoute(val id:String,val mode:TransitMode,val stopIds:List<String>,val vehicleIds:List<String>,val intervalSeconds:Float=600f) {
    init { require(id.isNotBlank() && stopIds.size>=2 && intervalSeconds in 30f..86400f) }
}
@Serializable data class AirportRecord(val id:String,val name:String,val position:Float3,val elevation:Float=0f,val runwayIds:List<String> = emptyList(),val serviceCapacity:Int=8) {
    init { require(id.isNotBlank() && name.isNotBlank() && serviceCapacity>0) }
}
@Serializable data class RunwayRecord(val id:String,val airportId:String,val start:Float3,val end:Float3,val lengthMeters:Float,val widthMeters:Float=45f,val occupiedBy:String?=null,val operational:Boolean=true) {
    init { require(id.isNotBlank() && airportId.isNotBlank() && lengthMeters>=300f && widthMeters>=15f) }
}
@Serializable data class FlightRecord(
    val id:String,val aircraftObjectId:String,val originAirportId:String,val destinationAirportId:String,
    val departureRunwayId:String,val arrivalRunwayId:String,val phase:FlightPhase=FlightPhase.SCHEDULED,
    val progress:Float=0f,val cruiseAltitude:Float=9000f,val speed:Float=220f,val passengers:Int=0,
    val serviceReady:Boolean=false,val delaySeconds:Float=0f
) { init { require(id.isNotBlank() && aircraftObjectId.isNotBlank() && originAirportId!=destinationAirportId && progress in 0f..1f && cruiseAltitude in 500f..16000f && speed in 30f..350f && passengers>=0) } }
@Serializable data class AirportServiceTask(val id:String,val flightId:String,val kind:AirportServiceKind,val requiredSeconds:Float,val remainingSeconds:Float=requiredSeconds,val completed:Boolean=false) {
    init { require(id.isNotBlank() && flightId.isNotBlank() && requiredSeconds>0f && remainingSeconds>=0f) }
}
@Serializable data class TransportInfrastructureSnapshot(
 val roads:List<TransportRoad> = emptyList(),val signals:List<TrafficSignalState> = emptyList(),
 val parking:List<ParkingFacility> = emptyList(),val stops:List<TransitStop> = emptyList(),
 val routes:List<TransitRoute> = emptyList(),val airports:List<AirportRecord> = emptyList(),
 val runways:List<RunwayRecord> = emptyList(),val flights:List<FlightRecord> = emptyList(),
 val serviceTasks:List<AirportServiceTask> = emptyList()
) {
 init {
  require(roads.map{it.id}.distinct().size==roads.size && signals.map{it.id}.distinct().size==signals.size)
  require(parking.map{it.id}.distinct().size==parking.size && stops.map{it.id}.distinct().size==stops.size)
  require(routes.map{it.id}.distinct().size==routes.size && airports.map{it.id}.distinct().size==airports.size)
  require(runways.map{it.id}.distinct().size==runways.size && flights.map{it.id}.distinct().size==flights.size)
  require(serviceTasks.map{it.id}.distinct().size==serviceTasks.size)
 }
}

/**
 * Operational transport simulation: collision-bearing road structures, timed signals,
 * capacity-limited parking, scheduled transit, runway reservations, flight phases,
 * ATC separation checks and timed airport ground-service tasks.
 */
class TransportInfrastructureSystem(initial:TransportInfrastructureSnapshot=TransportInfrastructureSnapshot()) {
 private val roads=linkedMapOf<String,TransportRoad>().apply{initial.roads.forEach{put(it.id,it)}}
 private val signals=linkedMapOf<String,TrafficSignalState>().apply{initial.signals.forEach{put(it.id,it)}}
 private val parking=linkedMapOf<String,ParkingFacility>().apply{initial.parking.forEach{put(it.id,it)}}
 private val stops=linkedMapOf<String,TransitStop>().apply{initial.stops.forEach{put(it.id,it)}}
 private val routes=linkedMapOf<String,TransitRoute>().apply{initial.routes.forEach{put(it.id,it)}}
 private val airports=linkedMapOf<String,AirportRecord>().apply{initial.airports.forEach{put(it.id,it)}}
 private val runways=linkedMapOf<String,RunwayRecord>().apply{initial.runways.forEach{put(it.id,it)}}
 private val flights=linkedMapOf<String,FlightRecord>().apply{initial.flights.forEach{put(it.id,it)}}
 private val tasks=linkedMapOf<String,AirportServiceTask>().apply{initial.serviceTasks.forEach{put(it.id,it)}}
 private val routeElapsed=linkedMapOf<String,Float>()

 fun snapshot()=TransportInfrastructureSnapshot(roads.values.toList(),signals.values.toList(),parking.values.toList(),stops.values.toList(),routes.values.toList(),airports.values.toList(),runways.values.toList(),flights.values.toList(),tasks.values.toList())
 fun road(id:String)=roads[id]
 fun flight(id:String)=flights[id]
 fun signal(id:String)=signals[id]
 fun parking(id:String)=parking[id]

 fun buildRoad(scene:GameObjectScene,id:String,name:String,points:List<Float3>,kind:TransportRoadKind=TransportRoadKind.ROAD,width:Float=7f,speedLimit:Float=13.9f,clearanceHeight:Float=5f):TransportRoad {
  require(id !in roads && points.size>=2 && points.size<=256)
  val road=TransportRoad(id,kind,points,width,speedLimit,clearanceHeight=clearanceHeight)
  val root=scene.create(GameObjectType.EMPTY_PARENT,name)
  for(i in 0 until points.lastIndex) {
   val a=points[i];val b=points[i+1];val dx=b.x-a.x;val dz=b.z-a.z
   val len=sqrt(dx*dx+dz*dz).coerceAtLeast(0.01f);val yaw=Math.toDegrees(atan2(dx.toDouble(),dz.toDouble())).toFloat()
   val deck=scene.create(GameObjectType.CUBE,name+" segment",root.id)
   deck.transform=ObjectTransform(Float3((a.x+b.x)*.5f,(a.y+b.y)*.5f,(a.z+b.z)*.5f),Float3(0f,yaw,0f),Float3(width*.5f,max(.12f,if(kind==TransportRoadKind.BRIDGE).55f else .18f),len*.51f))
   deck.material=MaterialComponent(when(kind){TransportRoadKind.SIDEWALK->Float3(.55f,.54f,.5f);TransportRoadKind.BRIDGE->Float3(.38f,.4f,.43f);TransportRoadKind.TUNNEL->Float3(.25f,.26f,.28f);else->Float3(.16f,.17f,.18f)},.05f,.86f)
   deck.collider=ColliderComponent(ColliderShape.BOX,radius=width*.5f,height=if(kind==TransportRoadKind.BRIDGE).8f else .35f)
   if(kind==TransportRoadKind.BRIDGE || kind==TransportRoadKind.TUNNEL) {
    val sideX=cos(Math.toRadians(yaw.toDouble())).toFloat()
    val sideZ=-sin(Math.toRadians(yaw.toDouble())).toFloat()
    for(side in listOf(-1f,1f)) {
     val wall=scene.create(GameObjectType.CUBE,if(kind==TransportRoadKind.BRIDGE)"Bridge guardrail" else "Tunnel side wall",root.id)
     wall.transform=ObjectTransform(Float3((a.x+b.x)*.5f+side*sideX*width*.48f,(a.y+b.y)*.5f+(if(kind==TransportRoadKind.BRIDGE)0.75f else 2.1f),(a.z+b.z)*.5f+side*sideZ*width*.48f),Float3(0f,yaw,0f),Float3(.18f,if(kind==TransportRoadKind.BRIDGE).65f else 2.1f,len*.51f))
     wall.material=MaterialComponent(if(kind==TransportRoadKind.BRIDGE)Float3(.34f,.36f,.39f) else Float3(.29f,.3f,.31f),.18f,.65f)
     wall.collider=ColliderComponent(ColliderShape.BOX,radius=.2f,height=if(kind==TransportRoadKind.BRIDGE).65f else 4.2f)
    }
    if(kind==TransportRoadKind.BRIDGE) {
     val pier=scene.create(GameObjectType.CYLINDER,"Bridge pier",root.id)
     pier.transform=ObjectTransform(Float3((a.x+b.x)*.5f,(a.y+b.y)*.5f-2.2f,(a.z+b.z)*.5f),scale=Float3(.65f,2.2f,.65f))
     pier.material=MaterialComponent(Float3(.42f,.43f,.44f),.05f,.82f);pier.collider=ColliderComponent(radius=.65f,height=4.4f)
    } else {
     val roof=scene.create(GameObjectType.CUBE,"Tunnel roof",root.id)
     roof.transform=ObjectTransform(Float3((a.x+b.x)*.5f,(a.y+b.y)*.5f+4.25f,(a.z+b.z)*.5f),Float3(0f,yaw,0f),Float3(width*.58f,.22f,len*.51f))
     roof.material=MaterialComponent(Float3(.27f,.28f,.29f),.02f,.9f);roof.collider=ColliderComponent(ColliderShape.BOX,radius=width*.58f,height=.44f)
    }
   }
  }
  roads[id]=road
  return road
 }
 fun connectRoads(fromId:String,toId:String) {
  val a=roads[fromId]?:error("Road does not exist.");require(toId in roads && fromId!=toId)
  roads[fromId]=a.copy(connectedRoadIds=(a.connectedRoadIds+toId).distinct())
 }
 fun setRoadOpen(id:String,open:Boolean) { val r=roads[id]?:error("Road does not exist.");roads[id]=r.copy(open=open) }
 fun damageRoad(id:String,amount:Float) { require(amount.isFinite() && amount in 0f..1f);val r=roads[id]?:error("Road does not exist.");roads[id]=r.copy(integrity=(r.integrity-amount).coerceAtLeast(0f),open=r.open && r.integrity-amount>0f) }
 fun repairRoad(id:String,amount:Float=1f) { require(amount.isFinite() && amount in 0f..1f);val r=roads[id]?:error("Road does not exist.");val v=(r.integrity+amount).coerceAtMost(1f);roads[id]=r.copy(integrity=v,open=v>0f) }

 fun addIntersectionSignal(scene:GameObjectScene,id:String,intersectionId:String,position:Float3,greenSeconds:Float=18f,amberSeconds:Float=3f,redSeconds:Float=18f):TrafficSignalState {
  require(id !in signals)
  val state=TrafficSignalState(id,intersectionId,greenSeconds=greenSeconds,amberSeconds=amberSeconds,redSeconds=redSeconds)
  val post=scene.create(GameObjectType.CYLINDER,"Traffic signal post $id");post.transform=ObjectTransform(Float3(position.x,position.y+1.5f,position.z),scale=Float3(.12f,1.5f,.12f));post.collider=ColliderComponent(radius=.15f,height=3f)
  val lamp=scene.create(GameObjectType.SPHERE,"Traffic signal lamp $id");lamp.transform=ObjectTransform(Float3(position.x,position.y+3f,position.z),scale=Float3(.35f,.35f,.35f))
  applyLamp(lamp,state.phase);signals[id]=state;return state
 }
 fun canEnterIntersection(intersectionId:String):Boolean = signals.values.filter{it.intersectionId==intersectionId}.all{it.phase==TrafficAspect.GREEN}
 fun setSignalPhase(scene:GameObjectScene,id:String,phase:TrafficAspect) { val s=signals[id]?:error("Signal does not exist.");signals[id]=s.copy(phase=phase,elapsed=0f);scene.all().firstOrNull{it.name=="Traffic signal lamp $id"}?.let{applyLamp(it,phase)} }
 private fun applyLamp(obj:GameObject,phase:TrafficAspect) { val c=when(phase){TrafficAspect.RED->Float3(.95f,.03f,.02f);TrafficAspect.AMBER->Float3(1f,.55f,.02f);TrafficAspect.GREEN->Float3(.02f,.85f,.08f)};obj.material=MaterialComponent(c,emissive=c) }

 fun createParking(id:String,capacity:Int):ParkingFacility { require(id !in parking);return ParkingFacility(id,capacity).also{parking[id]=it} }
 fun buildParking(scene:GameObjectScene,id:String,position:Float3,capacity:Int,stallWidth:Float=2.8f,stallLength:Float=5.8f):ParkingFacility {
  require(id !in parking && capacity in 1..500 && stallWidth in 2f..4f && stallLength in 4f..9f)
  val columns=min(capacity,20);val rows=ceil(capacity/columns.toFloat()).toInt()
  val width=columns*stallWidth+2f;val length=rows*(stallLength+1.2f)+2f
  val lot=scene.create(GameObjectType.CUBE,"Parking lot $id")
  lot.transform=ObjectTransform(Float3(position.x,position.y-0.08f,position.z),scale=Float3(width*.5f,.08f,length*.5f))
  lot.material=MaterialComponent(Float3(.19f,.2f,.21f),.02f,.92f);lot.collider=ColliderComponent(ColliderShape.BOX,radius=max(width,length)*.5f,height=.16f)
  repeat(capacity) { index ->
   val col=index%columns;val row=index/columns
   val stripe=scene.create(GameObjectType.CUBE,"Parking stall $id $index")
   stripe.transform=ObjectTransform(Float3(position.x-width*.5f+stallWidth*(col+.5f),position.y+.015f,position.z-length*.5f+1f+stallLength*.5f+row*(stallLength+1.2f)),scale=Float3(.035f,.025f,stallLength*.5f))
   stripe.material=MaterialComponent(Float3(.9f,.88f,.72f),emissive=Float3(.02f,.02f,.01f))
  }
  return createParking(id,capacity)
 }
 fun park(facilityId:String,vehicleId:String):ParkingFacility { val p=parking[facilityId]?:error("Parking facility not found.");require(vehicleId !in p.occupied && p.occupied.size<p.capacity);return p.copy(occupied=p.occupied+vehicleId).also{parking[facilityId]=it} }
 fun leaveParking(facilityId:String,vehicleId:String):ParkingFacility { val p=parking[facilityId]?:error("Parking facility not found.");require(vehicleId in p.occupied);return p.copy(occupied=p.occupied-vehicleId).also{parking[facilityId]=it} }

 fun addTransitStop(id:String,name:String,position:Float3,dwellSeconds:Float=12f):TransitStop { require(id !in stops);return TransitStop(id,name,position,dwellSeconds).also{stops[id]=it} }
 fun createTransitRoute(id:String,mode:TransitMode,stopIds:List<String>,vehicleIds:List<String>,intervalSeconds:Float=600f):TransitRoute {
  require(id !in routes && stopIds.all{it in stops} && vehicleIds.isNotEmpty())
  val route=TransitRoute(id,mode,stopIds,vehicleIds,intervalSeconds);routes[id]=route;routeElapsed[id]=0f;return route
 }
 fun dispatchRoadJourney(scene:GameObjectScene,vehicleId:String,roadIds:List<String>,targetSpeed:Float=9f) {
  require(roadIds.isNotEmpty() && roadIds.size<=128)
  roadIds.forEachIndexed { i,id ->
   val road=roads[id]?:error("Road segment not found: $id")
   require(road.open && road.integrity>0f){"Road $id is closed or destroyed."}
   if(i<roadIds.lastIndex)require(road.connectedRoadIds.contains(roadIds[i+1])){"Road route is disconnected."}
  }
  val waypoints=roadIds.flatMapIndexed { i,id -> roads.getValue(id).points.let{if(i==0)it else it.drop(1)} }
  VehicleNavigationSystem.start(scene,vehicleId,waypoints,targetSpeed)
 }
 fun dispatchTransitVehicle(scene:GameObjectScene,routeId:String,vehicleId:String,targetSpeed:Float=9f) {
  val route=routes[routeId]?:error("Transit route not found.");require(vehicleId in route.vehicleIds)
  val vehicle=scene.find(vehicleId)?:error("Transit vehicle not found.")
  require(vehicle.vehicle!=null && vehicle.vehicle!!.mobility !in setOf(VehicleMobility.RAIL,VehicleMobility.SPACE))
  val first=stops.getValue(route.stopIds.first())
  require(distanceXZTransport(vehicle.transform.position,first.position)<=15f){"Vehicle must be at the first stop."}
  VehicleNavigationSystem.start(scene,vehicleId,route.stopIds.drop(1).map{stops.getValue(it).position}+first.position,targetSpeed)
 }

 fun createAirport(id:String,name:String,position:Float3,elevation:Float=0f,serviceCapacity:Int=8):AirportRecord {
  require(id !in airports);val a=AirportRecord(id,name,position,elevation,serviceCapacity=serviceCapacity);airports[id]=a
  return a
 }
 fun buildAirport(scene:GameObjectScene,id:String,name:String,position:Float3,elevation:Float=0f,serviceCapacity:Int=8):AirportRecord {
  val a=createAirport(id,name,position,elevation,serviceCapacity)
  val terminal=scene.create(GameObjectType.CUBE,"$name Terminal");terminal.transform=ObjectTransform(Float3(position.x,position.y+2f,position.z),scale=Float3(18f,4f,12f));terminal.collider=ColliderComponent(ColliderShape.BOX,radius=9f,height=4f)
  return a
 }
 fun buildRunway(scene:GameObjectScene,id:String,airportId:String,start:Float3,end:Float3,widthMeters:Float=45f):RunwayRecord {
  require(id !in runways && airportId in airports);val dx=end.x-start.x;val dz=end.z-start.z;val length=sqrt(dx*dx+dz*dz);require(length>=300f)
  val yaw=Math.toDegrees(atan2(dx.toDouble(),dz.toDouble())).toFloat()
  val deck=scene.create(GameObjectType.CUBE,"Runway $id");deck.transform=ObjectTransform(Float3((start.x+end.x)*.5f,(start.y+end.y)*.5f,(start.z+end.z)*.5f),Float3(0f,yaw,0f),Float3(widthMeters*.5f,.16f,length*.5f));deck.material=MaterialComponent(Float3(.12f,.13f,.14f),.02f,.9f);deck.collider=ColliderComponent(ColliderShape.BOX,radius=widthMeters*.5f,height=.3f)
  val r=RunwayRecord(id,airportId,start,end,length,widthMeters);runways[id]=r;val a=airports.getValue(airportId);airports[airportId]=a.copy(runwayIds=a.runwayIds+id);return r
 }
 fun scheduleFlight(scene:GameObjectScene,id:String,aircraftObjectId:String,originAirportId:String,destinationAirportId:String,departureRunwayId:String,arrivalRunwayId:String,passengers:Int=0,cruiseAltitude:Float=9000f,speed:Float=220f):FlightRecord {
  require(id !in flights && airports.containsKey(originAirportId) && airports.containsKey(destinationAirportId))
  require(runways[departureRunwayId]?.airportId==originAirportId && runways[arrivalRunwayId]?.airportId==destinationAirportId)
  val aircraft=scene.find(aircraftObjectId)?:error("Aircraft object not found.")
  require(aircraft.vehicle?.mobility==VehicleMobility.AIR){"A flight requires an actual aircraft vehicle."}
  val f=FlightRecord(id,aircraftObjectId,originAirportId,destinationAirportId,departureRunwayId,arrivalRunwayId,passengers=passengers,cruiseAltitude=cruiseAltitude,speed=speed)
  flights[id]=f;return f
 }
 fun requestAirportService(flightId:String,kind:AirportServiceKind,requiredSeconds:Float):AirportServiceTask {
  val f=flights[flightId]?:error("Flight not found.");require(f.phase==FlightPhase.SCHEDULED || f.phase==FlightPhase.TAXI_OUT)
  val airport=airports[f.originAirportId]?:error("Origin airport not found.")
  val activeAtAirport=tasks.values.count{!it.completed && flights[it.flightId]?.originAirportId==airport.id}
  require(activeAtAirport<airport.serviceCapacity){"Airport ground-service capacity is exhausted."}
  val id="$flightId:${kind.name}";require(id !in tasks);return AirportServiceTask(id,flightId,kind,requiredSeconds).also{tasks[id]=it}
 }
 fun clearFlightForDeparture(flightId:String) {
  val f=flights[flightId]?:error("Flight not found.")
  val required=AirportServiceKind.values().toSet()
  val done=tasks.values.filter{it.flightId==flightId}.map{it.kind}.toSet()
  require(done.containsAll(required) || tasks.values.none{it.flightId==flightId}){"Requested airport services are not complete."}
  val runway=runways[f.departureRunwayId]?:error("Departure runway missing.");require(runway.operational && runway.occupiedBy==null)
  require(flights.values.none{it.id!=flightId && it.phase in setOf(FlightPhase.TAXI_OUT,FlightPhase.TAKEOFF) && it.departureRunwayId==runway.id})
  runways[runway.id]=runway.copy(occupiedBy=flightId);flights[flightId]=f.copy(phase=FlightPhase.TAXI_OUT,serviceReady=true)
 }
 fun cancelFlight(flightId:String) { val f=flights[flightId]?:error("Flight not found.");flights[flightId]=f.copy(phase=FlightPhase.CANCELLED);runways[f.departureRunwayId]?.let{if(it.occupiedBy==flightId)runways[it.id]=it.copy(occupiedBy=null)} }

 fun advance(scene:GameObjectScene,dt:Float) {
  require(dt.isFinite() && dt in 0f..0.25f)
  signals.values.toList().forEach { s ->
   val elapsed=s.elapsed+dt;val duration=when(s.phase){TrafficAspect.GREEN->s.greenSeconds;TrafficAspect.AMBER->s.amberSeconds;TrafficAspect.RED->s.redSeconds}
   if(elapsed>=duration){val next=when(s.phase){TrafficAspect.GREEN->TrafficAspect.AMBER;TrafficAspect.AMBER->TrafficAspect.RED;TrafficAspect.RED->TrafficAspect.GREEN};signals[s.id]=s.copy(phase=next,elapsed=elapsed-duration)}
   else signals[s.id]=s.copy(elapsed=elapsed)
  }
  tasks.values.filter{!it.completed}.toList().forEach{t->val remaining=(t.remainingSeconds-dt).coerceAtLeast(0f);tasks[t.id]=t.copy(remainingSeconds=remaining,completed=remaining<=0f)}
  routeElapsed.keys.toList().forEach{id->routeElapsed[id]=(routeElapsed[id]?:0f)+dt}
  flights.values.toList().forEach { f ->
   when(f.phase) {
    FlightPhase.SCHEDULED,FlightPhase.CANCELLED,FlightPhase.LANDED -> Unit
    FlightPhase.TAXI_OUT -> { val runway=runways[f.departureRunwayId]?:return@forEach;val next=(f.delaySeconds+dt);if(next>=20f){flights[f.id]=f.copy(phase=FlightPhase.TAKEOFF,delaySeconds=0f)}else flights[f.id]=f.copy(delaySeconds=next) }
    FlightPhase.TAKEOFF -> { flights[f.id]=f.copy(phase=FlightPhase.EN_ROUTE,progress=0f);runways[f.departureRunwayId]?.let{runways[it.id]=it.copy(occupiedBy=null)} }
    FlightPhase.EN_ROUTE,FlightPhase.APPROACH -> {
     val distance=distanceXZTransport(airports.getValue(f.originAirportId).position,airports.getValue(f.destinationAirportId).position).coerceAtLeast(1f)
     val next=(f.progress+f.speed*dt/distance).coerceAtMost(1f)
     val phase=if(next>=.9f)FlightPhase.APPROACH else FlightPhase.EN_ROUTE
     val origin=airports.getValue(f.originAirportId).position;val dest=airports.getValue(f.destinationAirportId).position
     val peers=flights.values.filter{it.id!=f.id && it.phase in setOf(FlightPhase.EN_ROUTE,FlightPhase.APPROACH)}
     val conflict=peers.any{other->val op=interpolatedFlightPosition(other);val np=Float3(origin.x+(dest.x-origin.x)*next,f.cruiseAltitude,origin.z+(dest.z-origin.z)*next);sqrt((op.x-np.x).pow(2)+(op.y-np.y).pow(2)+(op.z-np.z).pow(2))<900f}
     if(conflict)flights[f.id]=f.copy(delaySeconds=f.delaySeconds+dt)
     else {
      val obj=scene.find(f.aircraftObjectId);if(obj!=null)obj.transform=obj.transform.copy(position=Float3(origin.x+(dest.x-origin.x)*next,origin.y+(dest.y-origin.y)*next+f.cruiseAltitude,origin.z+(dest.z-origin.z)*next))
      if(next>=1f){val arrival=runways[f.arrivalRunwayId];if(arrival!=null && arrival.operational && arrival.occupiedBy==null){runways[arrival.id]=arrival.copy(occupiedBy=f.id);flights[f.id]=f.copy(progress=1f,phase=FlightPhase.LANDED);runways[arrival.id]=runways.getValue(arrival.id).copy(occupiedBy=null)}else flights[f.id]=f.copy(progress=.99f,phase=FlightPhase.APPROACH)}
      else flights[f.id]=f.copy(progress=next,phase=phase)
     }
    }
   }
  }
 }
 private fun interpolatedFlightPosition(f:FlightRecord):Float3 { val a=airports[f.originAirportId]?.position?:Float3();val b=airports[f.destinationAirportId]?.position?:Float3();return Float3(a.x+(b.x-a.x)*f.progress,a.y+(b.y-a.y)*f.progress+f.cruiseAltitude,a.z+(b.z-a.z)*f.progress) }
 private fun distanceXZTransport(a:Float3,b:Float3)=sqrt((a.x-b.x).pow(2)+(a.z-b.z).pow(2))
}
