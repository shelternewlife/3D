package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable enum class PortCargoKind { GENERAL, CONTAINER, REFRIGERATED, BULK, LIQUID, HAZARDOUS }
@Serializable enum class ContainerStatus { YARD, LOADED, IN_TRANSIT, DELIVERED }
@Serializable enum class CargoOperationKind { LOAD, UNLOAD }
@Serializable enum class CargoOperationStatus { QUEUED, ACTIVE, COMPLETED, BLOCKED }
@Serializable enum class VesselStatus { MOORED, DEPARTING, AT_SEA, ARRIVING, DISABLED }
@Serializable enum class MunicipalTaskKind { WASTE_COLLECTION, STREET_SWEEPING, ROAD_REPAIR, PARK_MAINTENANCE, FACILITY_INSPECTION }
@Serializable enum class MunicipalTaskStatus { OPEN, ASSIGNED, IN_PROGRESS, COMPLETED, FAILED }
@Serializable enum class EmergencyKind { FIRE, FLOOD, MARINE_RESCUE, STRUCTURAL_RESCUE, MEDICAL, HAZMAT, EVACUATION }
@Serializable enum class EmergencyUnitKind { FIRE_ENGINE, CIVIL_DEFENCE, RESCUE_BOAT, AMBULANCE, ENGINEERING_TEAM }
@Serializable enum class MunicipalEmergencyStatus { REPORTED, DISPATCHED, ON_SCENE, CONTAINED, RESOLVED, EVACUATING }
@Serializable enum class EmergencyUnitStatus { AVAILABLE, RESPONDING, WORKING, RETURNING }

@Serializable data class PortBerth(val id:String,val portId:String,val position:Float3,val lengthMeters:Float,val depthMeters:Float,val occupiedBy:String?=null,val operational:Boolean=true) {
 init { require(id.isNotBlank()&&portId.isNotBlank()&&lengthMeters>=20f&&depthMeters>0f) }
}
@Serializable data class CargoContainer(val id:String,val portId:String,val cargoKind:PortCargoKind,val massKg:Float,val capacityKg:Float,val position:Float3,val status:ContainerStatus=ContainerStatus.YARD,val vesselId:String?=null,val destination:String?=null,val sceneObjectId:String?=null) {
 init { require(id.isNotBlank()&&portId.isNotBlank()&&massKg>=0f&&capacityKg>0f&&massKg<=capacityKg) }
}
@Serializable data class CommercialVessel(val id:String,val objectId:String,val portId:String,val berthId:String?,val position:Float3,val destination:Float3?=null,val speedMetersPerSecond:Float=4f,val status:VesselStatus=VesselStatus.MOORED,val cargoCapacityKg:Float=1000000f,val cargoContainerIds:List<String> = emptyList()) {
 init { require(id.isNotBlank()&&objectId.isNotBlank()&&portId.isNotBlank()&&speedMetersPerSecond>0f&&cargoCapacityKg>0f&&cargoContainerIds.distinct().size==cargoContainerIds.size) }
}
@Serializable data class CargoOperation(val id:String,val kind:CargoOperationKind,val vesselId:String,val containerId:String,val durationSeconds:Float,val remainingSeconds:Float,val status:CargoOperationStatus= CargoOperationStatus.QUEUED) {
 init { require(id.isNotBlank()&&vesselId.isNotBlank()&&containerId.isNotBlank()&&durationSeconds>0f&&remainingSeconds>=0f) }
}
@Serializable data class PortRecord(val id:String,val name:String,val position:Float3,val storageCapacity:Int,val berthIds:List<String> = emptyList(),val containerIds:List<String> = emptyList()) {
 init { require(id.isNotBlank()&&name.isNotBlank()&&storageCapacity>0) }
}
@Serializable data class WasteCollectionPoint(val id:String,val position:Float3,val wasteKg:Float,val capacityKg:Float,val recyclableFraction:Float=0.25f) {
 init { require(id.isNotBlank()&&wasteKg>=0f&&capacityKg>0f&&wasteKg<=capacityKg&&recyclableFraction in 0f..1f) }
}
@Serializable data class MunicipalWorkTask(val id:String,val kind:MunicipalTaskKind,val targetId:String,val position:Float3,val requiredWorkSeconds:Float,val remainingWorkSeconds:Float,val assignedUnitId:String?=null,val status:MunicipalTaskStatus=MunicipalTaskStatus.OPEN,val materialCostMinor:Long=0L) {
 init { require(id.isNotBlank()&&targetId.isNotBlank()&&requiredWorkSeconds>0f&&remainingWorkSeconds>=0f&&materialCostMinor>=0L) }
}
@Serializable data class MunicipalFacilityRecord(val id:String,val name:String,val position:Float3,val capacity:Int,val condition:Float=1f,val active:Boolean=true,val inspectionDueSeconds:Float=86400f,val occupiedUnits:Int=0) {
 init { require(id.isNotBlank()&&name.isNotBlank()&&capacity>0&&condition in 0f..1f&&inspectionDueSeconds>=0f&&occupiedUnits in 0..capacity) }
}
@Serializable data class PublicParkRecord(val id:String,val name:String,val position:Float3,val areaSquareMeters:Float,val cleanliness:Float=1f,val vegetationHealth:Float=1f,val visitorCount:Int=0) {
 init { require(id.isNotBlank()&&name.isNotBlank()&&areaSquareMeters>0f&&cleanliness in 0f..1f&&vegetationHealth in 0f..1f&&visitorCount>=0) }
}
@Serializable data class EmergencyIncident(val id:String,val kind:EmergencyKind,val position:Float3,val severity:Float,val radiusMeters:Float,val status:MunicipalEmergencyStatus=MunicipalEmergencyStatus.REPORTED,val elapsedSeconds:Float=0f,val peopleAtRisk:Int=0,val peopleEvacuated:Int=0,val progress:Float=0f,val assignedUnitIds:List<String> = emptyList()) {
 init { require(id.isNotBlank()&&severity in 0f..1f&&radiusMeters>0f&&elapsedSeconds>=0f&&peopleAtRisk>=0&&peopleEvacuated in 0..peopleAtRisk&&progress in 0f..1f) }
}
@Serializable data class EmergencyResponseUnit(val id:String,val objectId:String,val kind:EmergencyUnitKind,val position:Float3,val speedMetersPerSecond:Float=8f,val capability:Float=0.7f,val status:EmergencyUnitStatus=EmergencyUnitStatus.AVAILABLE,val incidentId:String?=null,val homePosition:Float3=position) {
 init { require(id.isNotBlank()&&objectId.isNotBlank()&&speedMetersPerSecond>0f&&capability in 0f..1f) }
}
@Serializable data class PortMunicipalEmergencySnapshot(
 val ports:List<PortRecord> = emptyList(),val berths:List<PortBerth> = emptyList(),val containers:List<CargoContainer> = emptyList(),
 val vessels:List<CommercialVessel> = emptyList(),val cargoOperations:List<CargoOperation> = emptyList(),
 val wastePoints:List<WasteCollectionPoint> = emptyList(),val municipalTasks:List<MunicipalWorkTask> = emptyList(),
 val facilities:List<MunicipalFacilityRecord> = emptyList(),val parks:List<PublicParkRecord> = emptyList(),
 val incidents:List<EmergencyIncident> = emptyList(),val responseUnits:List<EmergencyResponseUnit> = emptyList()
) {
 init {
  require(ports.map{it.id}.distinct().size==ports.size&&berths.map{it.id}.distinct().size==berths.size)
  require(containers.map{it.id}.distinct().size==containers.size&&vessels.map{it.id}.distinct().size==vessels.size)
  require(cargoOperations.map{it.id}.distinct().size==cargoOperations.size&&wastePoints.map{it.id}.distinct().size==wastePoints.size)
  require(municipalTasks.map{it.id}.distinct().size==municipalTasks.size&&facilities.map{it.id}.distinct().size==facilities.size)
  require(parks.map{it.id}.distinct().size==parks.size&&incidents.map{it.id}.distinct().size==incidents.size&&responseUnits.map{it.id}.distinct().size==responseUnits.size)
 }
}

/** Operational port logistics, municipal field work and emergency-response simulation. */
class PortMunicipalEmergencySystem(initial:PortMunicipalEmergencySnapshot=PortMunicipalEmergencySnapshot()) {
 private val ports=linkedMapOf<String,PortRecord>().apply{initial.ports.forEach{put(it.id,it)}}
 private val berths=linkedMapOf<String,PortBerth>().apply{initial.berths.forEach{put(it.id,it)}}
 private val containers=linkedMapOf<String,CargoContainer>().apply{initial.containers.forEach{put(it.id,it)}}
 private val vessels=linkedMapOf<String,CommercialVessel>().apply{initial.vessels.forEach{put(it.id,it)}}
 private val operations=linkedMapOf<String,CargoOperation>().apply{initial.cargoOperations.forEach{put(it.id,it)}}
 private val waste=linkedMapOf<String,WasteCollectionPoint>().apply{initial.wastePoints.forEach{put(it.id,it)}}
 private val tasks=linkedMapOf<String,MunicipalWorkTask>().apply{initial.municipalTasks.forEach{put(it.id,it)}}
 private val facilities=linkedMapOf<String,MunicipalFacilityRecord>().apply{initial.facilities.forEach{put(it.id,it)}}
 private val parks=linkedMapOf<String,PublicParkRecord>().apply{initial.parks.forEach{put(it.id,it)}}
 private val incidents=linkedMapOf<String,EmergencyIncident>().apply{initial.incidents.forEach{put(it.id,it)}}
 private val units=linkedMapOf<String,EmergencyResponseUnit>().apply{initial.responseUnits.forEach{put(it.id,it)}}
 fun snapshot()=PortMunicipalEmergencySnapshot(ports.values.toList(),berths.values.toList(),containers.values.toList(),vessels.values.toList(),operations.values.toList(),waste.values.toList(),tasks.values.toList(),facilities.values.toList(),parks.values.toList(),incidents.values.toList(),units.values.toList())
 fun port(id:String)=ports[id]
 fun vessel(id:String)=vessels[id]
 fun incident(id:String)=incidents[id]
 fun task(id:String)=tasks[id]
 fun container(id:String)=containers[id]

 fun buildPort(scene:GameObjectScene,id:String,name:String,position:Float3,storageCapacity:Int=500):PortRecord {
  require(id !in ports)
  val root=scene.create(GameObjectType.EMPTY_PARENT,"Port $name");root.transform=ObjectTransform(position)
  val quay=scene.create(GameObjectType.CUBE,"$name quay",root.id);quay.transform=ObjectTransform(Float3(0f,.4f,0f),scale=Float3(35f,.8f,8f));quay.material=MaterialComponent(Float3(.38f,.4f,.42f),.1f,.8f);quay.collider=ColliderComponent(ColliderShape.BOX,radius=35f,height=1.6f)
  val apron=scene.create(GameObjectType.CUBE,"$name cargo yard",root.id);apron.transform=ObjectTransform(Float3(0f,.05f,18f),scale=Float3(35f,.1f,22f));apron.material=MaterialComponent(Float3(.25f,.27f,.28f),.05f,.9f);apron.collider=ColliderComponent(ColliderShape.BOX,radius=35f,height=.2f)
  return PortRecord(id,name,position,storageCapacity).also{ports[id]=it}
 }
 fun buildBerth(scene:GameObjectScene,id:String,portId:String,position:Float3,lengthMeters:Float,depthMeters:Float):PortBerth {
  require(id !in berths);val port=ports[portId]?:error("Port not found.")
  val berth=PortBerth(id,portId,position,lengthMeters,depthMeters)
  val deck=scene.create(GameObjectType.CUBE,"Berth $id");deck.transform=ObjectTransform(position,scale=Float3(lengthMeters*.5f,.45f,7f));deck.material=MaterialComponent(Float3(.42f,.43f,.44f),.08f,.8f);deck.collider=ColliderComponent(ColliderShape.BOX,radius=lengthMeters*.5f,height=.9f)
  berths[id]=berth;ports[portId]=port.copy(berthIds=port.berthIds+id);return berth
 }
 fun createVessel(scene:GameObjectScene,id:String,portId:String,kind:VehicleKind=VehicleKind.CARGO_SHIP,position:Float3=ports[portId]?.position?:Float3(),capacityKg:Float=1000000f,speed:Float=4f):CommercialVessel {
  require(id !in vessels && portId in ports);require(kind in setOf(VehicleKind.CARGO_SHIP,VehicleKind.BOAT,VehicleKind.FERRY))
  val built=VehicleSystem.create(scene,kind,name="Commercial vessel $id",position=position)
  require(scene.find(built.rootId)?.vehicle?.mobility==VehicleMobility.WATER)
  return CommercialVessel(id,built.rootId,portId,null,position,speedMetersPerSecond=speed,cargoCapacityKg=capacityKg).also{vessels[id]=it}
 }
 fun moorVessel(vesselId:String,berthId:String) {
  val v=vessels[vesselId]?:error("Vessel not found.");val b=berths[berthId]?:error("Berth not found.")
  require(b.portId==v.portId&&b.operational&&b.occupiedBy==null&&v.status==VesselStatus.MOORED)
  berths[berthId]=b.copy(occupiedBy=vesselId);vessels[vesselId]=v.copy(berthId=berthId,position=b.position,status=VesselStatus.MOORED)
 }
 fun createContainer(id:String,portId:String,cargoKind:PortCargoKind,massKg:Float,capacityKg:Float,position:Float3,destination:String?=null):CargoContainer {
  require(id !in containers);val p=ports[portId]?:error("Port not found.")
  require(p.containerIds.size<p.storageCapacity){"Port container yard is full."}
  val c=CargoContainer(id,portId,cargoKind,massKg,capacityKg,position,destination=destination)
  containers[id]=c;ports[portId]=p.copy(containerIds=p.containerIds+id);return c
 }
 fun createContainer(scene:GameObjectScene,id:String,portId:String,cargoKind:PortCargoKind,massKg:Float,capacityKg:Float,position:Float3,destination:String?=null):CargoContainer {
  val container=createContainer(id,portId,cargoKind,massKg,capacityKg,position,destination)
  val obj=scene.create(GameObjectType.CUBE,"Cargo container $id")
  obj.transform=ObjectTransform(position,scale=Float3(1.2f,1.3f,3f))
  obj.material=MaterialComponent(if(cargoKind==PortCargoKind.HAZARDOUS)Float3(.8f,.55f,.12f) else Float3(.18f,.38f,.68f),.12f,.72f)
  obj.collider=ColliderComponent(ColliderShape.BOX,radius=3f,height=2.6f)
  return container.copy(sceneObjectId=obj.id).also{containers[id]=it}
 }
 fun scheduleCargoOperation(id:String,kind:CargoOperationKind,vesselId:String,containerId:String,durationSeconds:Float):CargoOperation {
  require(id !in operations);val v=vessels[vesselId]?:error("Vessel not found.");val c=containers[containerId]?:error("Container not found.")
  require(v.portId==c.portId&&v.berthId!=null&&berths[v.berthId]?.occupiedBy==vesselId){"Vessel must be moored at the container port."}
  require(c.status==if(kind==CargoOperationKind.LOAD)ContainerStatus.YARD else ContainerStatus.LOADED)
  if(kind==CargoOperationKind.UNLOAD)require(c.vesselId==vesselId){"Container is not aboard this vessel."}
  if(kind==CargoOperationKind.LOAD)require(v.cargoContainerIds.size<10000 && v.cargoContainerIds.sumOf{containers[it]?.massKg?.toDouble()?:0.0}+c.massKg<=v.cargoCapacityKg)
  return CargoOperation(id,kind,vesselId,containerId,durationSeconds,durationSeconds).also{operations[id]=it}
 }
 fun setVesselDestination(scene:GameObjectScene,vesselId:String,destination:Float3) {
  val v=vessels[vesselId]?:error("Vessel not found.");require(v.status!=VesselStatus.DISABLED)
  v.berthId?.let{berthId->berths[berthId]?.let{b->berths[berthId]=b.copy(occupiedBy=null)}}
  vessels[vesselId]=v.copy(berthId=null,destination=destination,status=VesselStatus.DEPARTING)
 }
 fun addWaste(scene:GameObjectScene,id:String,position:Float3,massKg:Float,capacityKg:Float=1000f,recyclableFraction:Float=.25f):WasteCollectionPoint {
  require(id !in waste);val point=WasteCollectionPoint(id,position,massKg,capacityKg,recyclableFraction)
  val bin=scene.create(GameObjectType.CUBE,"Municipal waste container $id");bin.transform=ObjectTransform(position,scale=Float3(.65f,.8f,.65f));bin.collider=ColliderComponent(ColliderShape.BOX,radius=.65f,height=1.6f)
  waste[id]=point;return point
 }
 fun createMunicipalTask(id:String,kind:MunicipalTaskKind,targetId:String,position:Float3,workSeconds:Float,materialCostMinor:Long=0L):MunicipalWorkTask {
  require(id !in tasks)
  when(kind){MunicipalTaskKind.WASTE_COLLECTION, MunicipalTaskKind.STREET_SWEEPING->require(targetId in waste)
   MunicipalTaskKind.PARK_MAINTENANCE->require(targetId in parks)
   MunicipalTaskKind.FACILITY_INSPECTION->require(targetId in facilities)
   MunicipalTaskKind.ROAD_REPAIR->require(targetId.isNotBlank())}
  return MunicipalWorkTask(id,kind,targetId,position,workSeconds,workSeconds,materialCostMinor=materialCostMinor).also{tasks[id]=it}
 }
 fun buildPublicPark(scene:GameObjectScene,id:String,name:String,position:Float3,areaSquareMeters:Float):PublicParkRecord {
  require(id !in parks)
  val side=sqrt(areaSquareMeters)
  val ground=scene.create(GameObjectType.CUBE,"Public park $name");ground.transform=ObjectTransform(position.copy(y=position.y-.08f),scale=Float3(side*.5f,.08f,side*.5f));ground.material=MaterialComponent(Float3(.17f,.42f,.2f),.05f,.92f);ground.collider=ColliderComponent(ColliderShape.BOX,radius=side*.5f,height=.16f)
  return PublicParkRecord(id,name,position,areaSquareMeters).also{parks[id]=it}
 }
 fun registerFacility(scene:GameObjectScene,id:String,name:String,position:Float3,capacity:Int):MunicipalFacilityRecord {
  require(id !in facilities);val obj=scene.create(GameObjectType.CUBE,"Municipal facility $name");obj.transform=ObjectTransform(position,scale=Float3(3f,2f,3f));obj.collider=ColliderComponent(ColliderShape.BOX,radius=3f,height=4f)
  return MunicipalFacilityRecord(id,name,position,capacity).also{facilities[id]=it}
 }
 fun occupyFacility(id:String,serviceId:String,units:Int=1):MunicipalFacilityRecord {
  require(serviceId.isNotBlank()&&units>0);val f=facilities[id]?:error("Facility not found.")
  require(f.active&&f.condition>=.2f&&f.occupiedUnits+units<=f.capacity){"Facility is unavailable or at capacity."}
  return f.copy(occupiedUnits=f.occupiedUnits+units).also{facilities[id]=it}
 }
 fun releaseFacility(id:String,units:Int=1):MunicipalFacilityRecord {
  require(units>0);val f=facilities[id]?:error("Facility not found.");require(f.occupiedUnits>=units)
  return f.copy(occupiedUnits=f.occupiedUnits-units).also{facilities[id]=it}
 }
 fun enterPark(id:String,visitors:Int=1):PublicParkRecord {
  require(visitors>0);val p=parks[id]?:error("Park not found.")
  return p.copy(visitorCount=Math.addExact(p.visitorCount,visitors)).also{parks[id]=it}
 }
 fun leavePark(id:String,visitors:Int=1):PublicParkRecord {
  require(visitors>0);val p=parks[id]?:error("Park not found.");require(p.visitorCount>=visitors)
  return p.copy(visitorCount=p.visitorCount-visitors).also{parks[id]=it}
 }
 fun addResponseUnit(scene:GameObjectScene,id:String,kind:EmergencyUnitKind,position:Float3,speed:Float=8f,capability:Float=.7f):EmergencyResponseUnit {
  require(id !in units)
  val vehicleKind=when(kind){EmergencyUnitKind.FIRE_ENGINE->VehicleKind.FIRE_ENGINE;EmergencyUnitKind.CIVIL_DEFENCE->VehicleKind.CIVIL_DEFENCE;EmergencyUnitKind.RESCUE_BOAT->VehicleKind.BOAT;EmergencyUnitKind.AMBULANCE->VehicleKind.AMBULANCE;EmergencyUnitKind.ENGINEERING_TEAM->VehicleKind.TOW_TRUCK}
  val obj=VehicleSystem.create(scene,vehicleKind,name="Response unit $id",position)
  return EmergencyResponseUnit(id,obj.rootId,kind,position,speed,capability).also{units[id]=it}
 }
 fun reportIncident(id:String,kind:EmergencyKind,position:Float3,severity:Float,radiusMeters:Float,peopleAtRisk:Int=0):EmergencyIncident {
  require(id !in incidents);return EmergencyIncident(id,kind,position,severity,radiusMeters,peopleAtRisk=peopleAtRisk).also{incidents[id]=it}
 }
 fun dispatchUnit(scene:GameObjectScene,incidentId:String,unitId:String) {
  val incident=incidents[incidentId]?:error("Incident not found.");val unit=units[unitId]?:error("Response unit not found.")
  require(unit.status==EmergencyUnitStatus.AVAILABLE && incident.status !in setOf(MunicipalEmergencyStatus.RESOLVED,MunicipalEmergencyStatus.CONTAINED))
  val target=scene.find(unit.objectId)?:error("Response vehicle missing.")
  units[unitId]=unit.copy(status=EmergencyUnitStatus.RESPONDING,incidentId=incidentId)
  incidents[incidentId]=incident.copy(status=MunicipalEmergencyStatus.DISPATCHED,assignedUnitIds=(incident.assignedUnitIds+unitId).distinct())
 }
 fun recordEvacuation(incidentId:String,people:Int) {
  require(people>=0)
  val incident=incidents[incidentId]?:error("Incident not found.")
  require(incident.status==MunicipalEmergencyStatus.EVACUATING)
  val evacuated=(incident.peopleEvacuated+people).coerceAtMost(incident.peopleAtRisk)
  incidents[incidentId]=incident.copy(peopleEvacuated=evacuated,status=if(evacuated>=incident.peopleAtRisk)MunicipalEmergencyStatus.RESOLVED else MunicipalEmergencyStatus.EVACUATING)
 }
 fun beginEvacuation(incidentId:String) {
  val i=incidents[incidentId]?:error("Incident not found.");require(i.peopleAtRisk>0 && i.status !in setOf(MunicipalEmergencyStatus.RESOLVED,MunicipalEmergencyStatus.CONTAINED))
  incidents[incidentId]=i.copy(status=MunicipalEmergencyStatus.EVACUATING)
 }
 fun advance(scene:GameObjectScene,dt:Float) {
  require(dt.isFinite()&&dt in 0f..0.25f)
  operations.values.toList().forEach{o->
   if(o.status in setOf(CargoOperationStatus.COMPLETED,CargoOperationStatus.BLOCKED))return@forEach
   val v=vessels[o.vesselId]?:return@forEach;val c=containers[o.containerId]?:return@forEach
   if(v.berthId==null || berths[v.berthId]?.occupiedBy!=v.id){operations[o.id]=o.copy(status=CargoOperationStatus.BLOCKED);return@forEach}
   val left=(o.remainingSeconds-dt).coerceAtLeast(0f)
   if(left<=0f) {
    if(o.kind==CargoOperationKind.LOAD){containers[c.id]=c.copy(status=ContainerStatus.LOADED,vesselId=v.id,position=v.position);vessels[v.id]=v.copy(cargoContainerIds=v.cargoContainerIds+c.id);c.sceneObjectId?.let{scene.find(it)?.let{obj->obj.transform=obj.transform.copy(position=Float3(v.position.x,v.position.y+3f,v.position.z))}}}
    else {containers[c.id]=c.copy(status=ContainerStatus.DELIVERED,vesselId=null,position=ports.getValue(c.portId).position);vessels[v.id]=v.copy(cargoContainerIds=v.cargoContainerIds-c.id);c.sceneObjectId?.let{scene.find(it)?.let{obj->obj.transform=obj.transform.copy(position=ports.getValue(c.portId).position)}}}
    operations[o.id]=o.copy(remainingSeconds=0f,status=CargoOperationStatus.COMPLETED)
   } else operations[o.id]=o.copy(remainingSeconds=left,status=CargoOperationStatus.ACTIVE)
  }
  vessels.values.toList().forEach{v->
   if(v.destination!=null && v.status in setOf(VesselStatus.DEPARTING,VesselStatus.AT_SEA,VesselStatus.ARRIVING)) {
    val dest=v.destination;val dx=dest.x-v.position.x;val dy=dest.y-v.position.y;val dz=dest.z-v.position.z;val dist=sqrt(dx*dx+dy*dy+dz*dz)
    val step=v.speedMetersPerSecond*dt
    val next=if(dist<=step||dist<.01f)dest else Float3(v.position.x+dx/dist*step,v.position.y+dy/dist*step,v.position.z+dz/dist*step)
    val status=if(next==dest)VesselStatus.ARRIVING else VesselStatus.AT_SEA
    vessels[v.id]=v.copy(position=next,status=status,destination=if(status==VesselStatus.ARRIVING)null else dest)
    scene.find(v.objectId)?.let{obj->obj.transform=obj.transform.copy(position=next)}
   }
  }
  tasks.values.toList().forEach{t->
   if(t.status !in setOf(MunicipalTaskStatus.COMPLETED,MunicipalTaskStatus.FAILED) && t.assignedUnitId==null) return@forEach
   if(t.status==MunicipalTaskStatus.ASSIGNED || t.status==MunicipalTaskStatus.IN_PROGRESS) {
    val left=(t.remainingWorkSeconds-dt).coerceAtLeast(0f)
    if(left<=0f){completeMunicipalTask(t,scene);tasks[t.id]=t.copy(remainingWorkSeconds=0f,status=MunicipalTaskStatus.COMPLETED)}
    else tasks[t.id]=t.copy(remainingWorkSeconds=left,status=MunicipalTaskStatus.IN_PROGRESS)
   }
  }
  units.values.toList().forEach{u->
   if(u.status==EmergencyUnitStatus.RETURNING) {
    val dx=u.homePosition.x-u.position.x;val dy=u.homePosition.y-u.position.y;val dz=u.homePosition.z-u.position.z
    val dist=sqrt(dx*dx+dy*dy+dz*dz);val step=u.speedMetersPerSecond*dt
    val pos=if(dist<=step||dist<.01f)u.homePosition else Float3(u.position.x+dx/dist*step,u.position.y+dy/dist*step,u.position.z+dz/dist*step)
    scene.find(u.objectId)?.let{it.transform=it.transform.copy(position=pos)}
    units[u.id]=if(pos==u.homePosition)u.copy(position=pos,status=EmergencyUnitStatus.AVAILABLE,incidentId=null) else u.copy(position=pos)
    return@forEach
   }
   val incident=u.incidentId?.let{incidents[it]}?:return@forEach
   val obj=scene.find(u.objectId)
   if(u.status==EmergencyUnitStatus.RESPONDING) {
    val dx=incident.position.x-u.position.x;val dy=incident.position.y-u.position.y;val dz=incident.position.z-u.position.z;val dist=sqrt(dx*dx+dy*dy+dz*dz);val step=u.speedMetersPerSecond*dt
    val pos=if(dist<=step||dist<.01f)incident.position else Float3(u.position.x+dx/dist*step,u.position.y+dy/dist*step,u.position.z+dz/dist*step)
    obj?.let{it.transform=it.transform.copy(position=pos)}
    if(pos==incident.position){units[u.id]=u.copy(position=pos,status=EmergencyUnitStatus.WORKING);incidents[incident.id]=incident.copy(status=if(incident.status==MunicipalEmergencyStatus.EVACUATING)MunicipalEmergencyStatus.EVACUATING else MunicipalEmergencyStatus.ON_SCENE)}
    else units[u.id]=u.copy(position=pos)
   } else if(u.status==EmergencyUnitStatus.WORKING) {
    val progress=(incident.progress+dt*(.004f+u.capability*.012f)*(if(incident.kind==EmergencyKind.FIRE||incident.kind==EmergencyKind.HAZMAT)1f else .8f)).coerceAtMost(1f)
    val evac=if(incident.status==MunicipalEmergencyStatus.EVACUATING)min(incident.peopleAtRisk-incident.peopleEvacuated,ceil(dt*u.capability*1.5f).toInt()) else 0
    val evacuated=incident.peopleEvacuated+evac
    val resolved=progress>=1f || (incident.status==MunicipalEmergencyStatus.EVACUATING&&evacuated>=incident.peopleAtRisk)
    incidents[incident.id]=incident.copy(progress=progress,peopleEvacuated=evacuated,status=if(resolved)MunicipalEmergencyStatus.RESOLVED else if(incident.status==MunicipalEmergencyStatus.EVACUATING)MunicipalEmergencyStatus.EVACUATING else MunicipalEmergencyStatus.ON_SCENE)
    if(resolved)units[u.id]=u.copy(status=EmergencyUnitStatus.RETURNING)
   }
  }
 }
 fun assignMunicipalTask(taskId:String,unitId:String) {
  val t=tasks[taskId]?:error("Task not found.");require(t.status==MunicipalTaskStatus.OPEN)
  tasks[taskId]=t.copy(assignedUnitId=unitId,status=MunicipalTaskStatus.ASSIGNED)
 }
 private fun completeMunicipalTask(t:MunicipalWorkTask,scene:GameObjectScene) {
  when(t.kind) {
   MunicipalTaskKind.WASTE_COLLECTION,MunicipalTaskKind.STREET_SWEEPING -> waste[t.targetId]?.let{waste[t.targetId]=it.copy(wasteKg=if(t.kind==MunicipalTaskKind.WASTE_COLLECTION)0f else (it.wasteKg*.25f))}
   MunicipalTaskKind.PARK_MAINTENANCE -> parks[t.targetId]?.let{parks[t.targetId]=it.copy(cleanliness=1f,vegetationHealth=(it.vegetationHealth+.2f).coerceAtMost(1f))}
   MunicipalTaskKind.FACILITY_INSPECTION -> facilities[t.targetId]?.let{facilities[t.targetId]=it.copy(inspectionDueSeconds=86400f)}
   MunicipalTaskKind.ROAD_REPAIR -> scene.transportInfrastructureSystem().repairRoad(t.targetId,1f)
  }
 }
 fun serviceWasteTruck(taskId:String,truckObjectId:String,scene:GameObjectScene) {
  val t=tasks[taskId]?:error("Task not found.");require(t.kind==MunicipalTaskKind.WASTE_COLLECTION||t.kind==MunicipalTaskKind.STREET_SWEEPING)
  val truck=scene.find(truckObjectId)?:error("Waste truck not found.");require(truck.vehicle?.mobility==VehicleMobility.ROAD){"Waste collection requires a road vehicle."};tasks[taskId]=t.copy(assignedUnitId=truckObjectId,status=MunicipalTaskStatus.IN_PROGRESS)
 }
}
