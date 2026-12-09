package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable enum class PoliceCustodyStatus { MOVING_TO_CELL, DETAINED, ESCORTING_TO_COURT, AT_COURT, RELEASING, RELEASED }
@Serializable enum class PoliceResponseStatus { PATROL, EN_ROUTE, ON_SCENE }
@Serializable enum class PoliceInvestigationStatus { AWAITING_LEADS, TRAVELLING, SEARCHING, COMPLETED }
@Serializable data class PoliceWarrant(val id:String,val caseId:String,val accusedId:String,val issuedBy:String,val reason:String,val issuedAtDay:Long) {
 init { require(id.isNotBlank()&&caseId.isNotBlank()&&accusedId.isNotBlank()&&issuedBy.isNotBlank()&&reason.isNotBlank()&&issuedAtDay>=0L) }
}
@Serializable data class PoliceOfficer(val characterId:String,val patrolWaypoints:List<Float3>,val nextWaypoint:Int=0) {
 init { require(characterId.isNotBlank()&&patrolWaypoints.isNotEmpty()&&nextWaypoint>=0) }
}
@Serializable data class PoliceCustody(val characterId:String,val warrantId:String,val holdingFacilityId:String,val status:PoliceCustodyStatus,val releasedAt:Float3?=null,val courtPosition:Float3?=null,val cellIndex:Int=0)
@Serializable data class PolicePatrolVehicle(val vehicleId:String,val officerId:String,val patrolRoute:List<Float3>,val activeCaseId:String?=null,val status:PoliceResponseStatus=PoliceResponseStatus.PATROL) {
 init { require(vehicleId.isNotBlank()&&officerId.isNotBlank()&&patrolRoute.isNotEmpty()&&patrolRoute.size<=128&&(activeCaseId==null||activeCaseId.isNotBlank())) }
}
@Serializable data class PoliceEvidenceTarget(val id:String,val reportId:String,val sceneObjectId:String,val description:String,val reliability:Float,val submittedBy:String,val collected:Boolean=false) {
 init { require(listOf(id,reportId,sceneObjectId,description,submittedBy).all{it.isNotBlank()}&&reliability.isFinite()&&reliability in 0f..1f) }
}
@Serializable data class PoliceInvestigation(val id:String,val reportId:String,val officerId:String,val currentTargetId:String?=null,val status:PoliceInvestigationStatus=PoliceInvestigationStatus.AWAITING_LEADS) {
 init { require(listOf(id,reportId,officerId).all{it.isNotBlank()}&&(currentTargetId==null||currentTargetId.isNotBlank())) }
}
@Serializable data class PoliceSnapshot(
 val officers:List<PoliceOfficer> = emptyList(),
 val warrants:List<PoliceWarrant> = emptyList(),
 val custody:List<PoliceCustody> = emptyList(),
 val facilities:List<PoliceHoldingFacility> = emptyList(),
 val patrolVehicles:List<PolicePatrolVehicle> = emptyList(),
 val evidenceTargets:List<PoliceEvidenceTarget> = emptyList(),
 val investigations:List<PoliceInvestigation> = emptyList(),
 val transport:VehicleTransportSnapshot = VehicleTransportSnapshot()
) {
 init { require(officers.map{it.characterId}.distinct().size==officers.size&&warrants.map{it.id}.distinct().size==warrants.size&&custody.map{it.characterId}.distinct().size==custody.size&&facilities.map{it.id}.distinct().size==facilities.size&&patrolVehicles.map{it.vehicleId}.distinct().size==patrolVehicles.size&&evidenceTargets.map{it.id}.distinct().size==evidenceTargets.size&&investigations.map{it.id}.distinct().size==investigations.size) }
}
@Serializable data class PoliceHoldingFacility(val id:String,val rootObjectId:String,val cellPosition:Float3,val releasePosition:Float3,val cellSlots:List<Float3> = listOf(cellPosition),val cellDoorIds:List<String> = emptyList(),val entranceGateObjectId:String?=null) {
 init { require(id.isNotBlank()&&rootObjectId.isNotBlank()&&cellSlots.isNotEmpty()&&cellSlots.all{listOf(it.x,it.y,it.z).all(Float::isFinite)}&&cellDoorIds.size<=cellSlots.size&&(entranceGateObjectId==null||entranceGateObjectId.isNotBlank())) }
}

/** Scene-backed police: waypoint patrols, judicial warrants, physical walking to custody and release movement. */
class PoliceSystem(private val scene:GameObjectScene,private val movement:PopulationMovementSystem,initial:PoliceSnapshot=PoliceSnapshot()) {
 private val officers=linkedMapOf<String,PoliceOfficer>().apply{initial.officers.forEach{put(it.characterId,it)}}
 private val warrants=linkedMapOf<String,PoliceWarrant>().apply{initial.warrants.forEach{put(it.id,it)}}
 private val custody=linkedMapOf<String,PoliceCustody>().apply{initial.custody.forEach{put(it.characterId,it)}}
 private val facilities=linkedMapOf<String,PoliceHoldingFacility>().apply{initial.facilities.forEach{put(it.id,it)}}
 private val patrolVehicles=linkedMapOf<String,PolicePatrolVehicle>().apply{initial.patrolVehicles.forEach{put(it.vehicleId,it)}}
 private val evidenceTargets=linkedMapOf<String,PoliceEvidenceTarget>().apply{initial.evidenceTargets.forEach{put(it.id,it)}}
 private val investigations=linkedMapOf<String,PoliceInvestigation>().apply{initial.investigations.forEach{put(it.id,it)}}
 val transport=VehicleTransportLogisticsSystem(initial.transport)
 fun snapshot()=PoliceSnapshot(officers.values.toList(),warrants.values.toList(),custody.values.toList(),facilities.values.toList(),patrolVehicles.values.toList(),evidenceTargets.values.toList(),investigations.values.toList(),transport.snapshot())
 fun custodyOf(characterId:String)=custody[characterId]
 fun warrant(id:String)=warrants[id]

 fun createHoldingFacility(id:String,name:String,origin:Float3):PoliceHoldingFacility {
  require(id.isNotBlank()&&id !in facilities&&name.isNotBlank()&&listOf(origin.x,origin.y,origin.z).all{it.isFinite()})
  val root=scene.create(GameObjectType.EMPTY_PARENT,name+" - Secure Police Detention Centre");root.transform=ObjectTransform(origin)
  fun part(label:String,p:Float3,s:Float3,color:Float3,solid:Boolean=true):GameObject {
   val o=scene.create(GameObjectType.CUBE,label,root.id);o.transform=ObjectTransform(p,scale=s);o.material=MaterialComponent(color=color,roughness=0.84f)
   if(solid)o.collider=o.collider!!.copy(shape=ColliderShape.BOX) else o.collider=o.collider?.copy(enabled=false)
   return o
  }
  val concrete=Float3(0.39f,0.42f,0.45f);val steel=Float3(0.16f,0.19f,0.22f);val floor=Float3(0.55f,0.56f,0.54f)
  part("Detention foundation",Float3(0f,-0.18f,0f),Float3(24f,0.36f,24f),floor)
  part("Perimeter rear wall",Float3(0f,2.5f,-12f),Float3(24f,5f,0.45f),concrete)
  part("Perimeter west wall",Float3(-12f,2.5f,0f),Float3(0.45f,5f,24f),concrete)
  part("Perimeter east wall",Float3(12f,2.5f,0f),Float3(0.45f,5f,24f),concrete)
  part("Perimeter front wall west",Float3(-8f,2.5f,12f),Float3(8f,5f,0.45f),concrete)
  part("Perimeter front wall east",Float3(8f,2.5f,12f),Float3(8f,5f,0.45f),concrete)
  part("Secure vehicle sally port roof",Float3(0f,5.2f,10.4f),Float3(8f,0.35f,3.2f),steel)
  for(x in listOf(-3.7f,3.7f))part("Sally port gate pillar",Float3(x,2.5f,10.4f),Float3(0.55f,5f,0.55f),steel)
  part("Central custody corridor",Float3(0f,0.03f,0f),Float3(3.5f,0.12f,18f),Float3(0.28f,0.3f,0.32f))
  val slots=mutableListOf<Float3>();val doors=mutableListOf<String>()
  for(row in 0..1) for(col in 0..1) {
   val x=if(col==0)-6f else 6f;val z=if(row==0)-5.0f else 5.0f
   part("Cell "+(row*2+col+1)+" floor",Float3(x,0.05f,z),Float3(7.2f,0.16f,7.2f),floor)
   part("Cell "+(row*2+col+1)+" rear wall",Float3(x,2.0f,z-3.6f),Float3(7.2f,4f,0.25f),concrete)
   part("Cell "+(row*2+col+1)+" side wall",Float3(x-3.6f,2.0f,z),Float3(0.25f,4f,7.2f),concrete)
   part("Cell "+(row*2+col+1)+" side wall",Float3(x+3.6f,2.0f,z),Float3(0.25f,4f,7.2f),concrete)
   part("Cell "+(row*2+col+1)+" ceiling",Float3(x,4.0f,z),Float3(7.2f,0.18f,7.2f),steel)
   part("Cell "+(row*2+col+1)+" bunk",Float3(x-1.8f,0.75f,z-1.8f),Float3(2.8f,0.45f,1.0f),steel)
   part("Cell "+(row*2+col+1)+" wash basin",Float3(x+1.7f,0.55f,z-2.2f),Float3(0.8f,0.65f,0.65f),Float3(0.68f,0.7f,0.72f))
   val door=part("Cell "+(row*2+col+1)+" electronically controlled barred door",Float3(x,1.65f,z+3.55f),Float3(2.5f,3.3f,0.12f),steel,false)
   door.collider=door.collider!!.copy(shape=ColliderShape.BOX,enabled=false)
   doors+=door.id;slots+=Float3(x,0.2f,z)
  }
  part("Guard control room floor",Float3(0f,0.08f,-10.0f),Float3(7f,0.16f,3.2f),steel)
  part("Guard control desk",Float3(0f,0.85f,-10.4f),Float3(4.8f,1.3f,0.9f),Float3(0.22f,0.24f,0.27f))
  part("Control room observation window",Float3(0f,2.4f,-11.68f),Float3(5.5f,1.5f,0.08f),Float3(0.2f,0.42f,0.55f),false)
  part("Medical examination room partition",Float3(9.0f,1.6f,-3.0f),Float3(0.2f,3.2f,6f),concrete)
  part("Interview room partition",Float3(-9.0f,1.6f,-3.0f),Float3(0.2f,3.2f,6f),concrete)
  part("Perimeter watch tower",Float3(10.0f,4.5f,-9.0f),Float3(3.2f,9f,3.2f),steel)
  part("Watch tower observation deck",Float3(10.0f,9.2f,-9.0f),Float3(4.2f,0.4f,4.2f),concrete)
  val gate=part("Motorized secure sally port gate",Float3(0f,2.5f,10.4f),Float3(7.0f,4.5f,0.22f),steel,false)
  val floodlight=scene.create(GameObjectType.LIGHT,"Detention perimeter floodlights",root.id)
  floodlight.transform=ObjectTransform(Float3(0f,4.8f,0f));floodlight.light=LightComponent(kind="AREA",color=Float3(0.82f,0.9f,1f),intensity=3.5f,range=32f,enabled=true)
  val facility=PoliceHoldingFacility(id,root.id,slots.first(),Float3(0f,0f,14f),slots,doors,gate.id)
  facilities[id]=facility
  setHoldingGate(id,false)
  return facility
 }
 fun setHoldingGate(facilityId:String,open:Boolean) {
  val facility=facilities[facilityId]?:error("Holding facility missing.")
  val gateId=facility.entranceGateObjectId?:return
  val gate=scene.find(gateId)?:error("Holding gate scene object is missing.")
  gate.collider=gate.collider?.copy(enabled=!open)
  gate.transform=gate.transform.copy(rotationDegrees=Float3(0f,if(open)90f else 0f,0f))
 }
 private fun refreshHoldingGate(facilityId:String) {
  val moving=custody.values.any{it.holdingFacilityId==facilityId&&it.status in setOf(PoliceCustodyStatus.MOVING_TO_CELL,PoliceCustodyStatus.ESCORTING_TO_COURT,PoliceCustodyStatus.RELEASING)}
  setHoldingGate(facilityId,moving)
 }
 fun registerOfficer(characterId:String):PoliceOfficer {
  val obj=scene.find(characterId)?:error("Police officer character missing.")
  require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null&&characterId !in officers)
  if(movement.agents().none{it.objectId==characterId})movement.registerResident(characterId,speed=2.2f)
  return PoliceOfficer(characterId,listOf(obj.transform.position)).also{officers[characterId]=it}
 }
 fun assignPatrol(characterId:String,waypoints:List<Float3>):PoliceOfficer {
  require(waypoints.size>=2&&waypoints.all{listOf(it.x,it.y,it.z).all(Float::isFinite)})
  val old=officers[characterId]?:error("Police officer is not registered.")
  return old.copy(patrolWaypoints=waypoints,nextWaypoint=0).also{officers[characterId]=it;movement.setDestination(characterId,waypoints.first())}
 }
 fun createPatrolVehicle(name:String,position:Float3,officerId:String,patrolRoute:List<Float3>):PolicePatrolVehicle {
  require(officerId in officers&&patrolRoute.isNotEmpty()&&patrolRoute.size<=128)
  val officer=scene.find(officerId)?:error("Patrol officer is missing.")
  require(distance(officer.transform.position,position)<=10f){"Place the patrol vehicle within boarding distance of its assigned officer."}
  val build=scene.createVehicle(VehicleKind.POLICE_SUV,name,position)
  transport.board(scene,build.rootId,officerId,radius=10f)
  scene.setVehicleLighting(build.rootId,headlights=true,emergency=false)
  scene.setVehicleSiren(build.rootId,false)
  scene.startVehicleAutopilot(build.rootId,patrolRoute,targetSpeed=11f,waypointRadius=3f)
  return PolicePatrolVehicle(build.rootId,officerId,patrolRoute).also{patrolVehicles[build.rootId]=it}
 }
 fun dispatchVehicleToReport(society:SocietySystem,reportId:String):PolicePatrolVehicle? {
  val report=society.crimeReport(reportId)?:error("Crime report missing.")
  val suspect=scene.find(report.accusedId)?:error("Accused character is missing.")
  val available=patrolVehicles.values.filter{it.activeCaseId==null&&it.status==PoliceResponseStatus.PATROL}
  val vehicle=available.minByOrNull{record->distance(scene.find(record.vehicleId)?.transform?.position?:Float3(Float.MAX_VALUE,0f,Float.MAX_VALUE),suspect.transform.position)}?:return null
  val target=evidenceTargets.values.firstOrNull{it.reportId==reportId}?.let{scene.find(it.sceneObjectId)?.transform?.position}?:scene.find(report.reportedBy)?.transform?.position?:suspect.transform.position
  scene.startVehicleAutopilot(vehicle.vehicleId,listOf(target),targetSpeed=14f,waypointRadius=3f)
  scene.setVehicleLighting(vehicle.vehicleId,headlights=true,emergency=true)
  scene.setVehicleSiren(vehicle.vehicleId,true)
  return vehicle.copy(activeCaseId=reportId,status=PoliceResponseStatus.EN_ROUTE).also{patrolVehicles[vehicle.vehicleId]=it}
 }
 fun registerEvidenceTarget(society:SocietySystem,id:String,reportId:String,sceneObjectId:String,description:String,reliability:Float,submittedBy:String):PoliceEvidenceTarget {
  require(id !in evidenceTargets&&society.crimeReport(reportId)!=null)
  val physical=scene.find(sceneObjectId)?:error("Evidence object is not present in the scene.")
  require(physical.active&&physical.type!=GameObjectType.CHARACTER&&physical.vehicle==null&&physical.collider?.let{it.enabled&&!it.isTrigger}==true)
  val witness=scene.find(submittedBy)?:error("Evidence submitter is missing.")
  require(witness.active&&witness.type==GameObjectType.CHARACTER&&witness.character!=null)
  return PoliceEvidenceTarget(id,reportId,sceneObjectId,description,reliability,submittedBy).also{evidenceTargets[id]=it}
 }
 fun startInvestigation(society:SocietySystem,id:String,reportId:String,officerId:String):PoliceInvestigation {
  require(id !in investigations&&society.crimeReport(reportId)!=null&&officerId in officers)
  require(investigations.values.none{it.reportId==reportId&&it.status!=PoliceInvestigationStatus.COMPLETED})
  return PoliceInvestigation(id,reportId,officerId).also{investigations[id]=it}
 }
 fun issueArrestWarrant(society:SocietySystem,id:String,caseId:String,judgeId:String,reason:String,day:Long):PoliceWarrant {
  require(id !in warrants&&reason.isNotBlank()&&day>=0L)
  val case=society.courtCase(caseId)?:error("Court case does not exist.")
  require(case.status!=CourtCaseStatus.CLOSED){"A warrant cannot be issued for a closed case."}
  val court=society.court(case.courtId)?:error("Court record missing.")
  require(judgeId in court.judges)
  val report=society.crimeReport(case.reportId)?:error("Crime report missing.")
  require(custody[report.accusedId]?.status!=PoliceCustodyStatus.DETAINED)
  return PoliceWarrant(id,caseId,report.accusedId,judgeId,reason,day).also{warrants[id]=it}
 }
 fun executeArrest(warrantId:String,officerId:String,holdingFacilityId:String,interactionRadius:Float=3f):PoliceCustody {
  val warrant=warrants[warrantId]?:error("Arrest warrant missing.")
  require(officerId in officers){"Only a registered police officer can execute an arrest."}
  val facility=facilities[holdingFacilityId]?:error("Holding facility missing.")
  val officer=scene.find(officerId)?:error("Officer missing.")
  val suspect=scene.find(warrant.accusedId)?:error("Accused character missing.")
  require(officer.active&&suspect.active&&suspect.type==GameObjectType.CHARACTER&&suspect.character!=null)
  require(interactionRadius.isFinite()&&interactionRadius>0f&&distance(officer.transform.position,suspect.transform.position)<=interactionRadius)
  require(custody[warrant.accusedId]?.status==null||custody[warrant.accusedId]?.status==PoliceCustodyStatus.RELEASED)
  if(movement.agents().none{it.objectId==suspect.id})movement.registerResident(suspect.id)
  val root=scene.find(facility.rootObjectId)?:error("Holding facility scene object missing.")
  val occupied=custody.values.filter{it.holdingFacilityId==holdingFacilityId&&it.status!=PoliceCustodyStatus.RELEASED}.map{it.cellIndex}.toSet()
  val cellIndex=facility.cellSlots.indices.firstOrNull{it !in occupied}?:error("All detention cells are occupied.")
  facility.cellDoorIds.getOrNull(cellIndex)?.let{doorId->scene.find(doorId)?.let{door->door.collider=door.collider?.copy(enabled=false)}}
  val slot=facility.cellSlots[cellIndex]
  val target=Float3(root.transform.position.x+slot.x,root.transform.position.y+slot.y,root.transform.position.z+slot.z)
  movement.setDestination(suspect.id,target,speed=1.0f)
  val record=PoliceCustody(suspect.id,warrantId,holdingFacilityId,PoliceCustodyStatus.MOVING_TO_CELL,cellIndex=cellIndex)
  custody[suspect.id]=record
  refreshHoldingGate(holdingFacilityId)
  return record
 }

 fun escortToCourt(characterId:String,courtPosition:Float3):PoliceCustody {
  val record=custody[characterId]?.takeIf{it.status==PoliceCustodyStatus.DETAINED}?:error("Only a detained person can be escorted to court.")
  require(listOf(courtPosition.x,courtPosition.y,courtPosition.z).all{it.isFinite()})
  facilities[record.holdingFacilityId]?.cellDoorIds?.getOrNull(record.cellIndex)?.let{doorId->scene.find(doorId)?.let{door->door.collider=door.collider?.copy(enabled=false)}}
  movement.setDestination(characterId,courtPosition,speed=1.3f)
  val next=record.copy(status=PoliceCustodyStatus.ESCORTING_TO_COURT,courtPosition=courtPosition)
  custody[characterId]=next
  refreshHoldingGate(record.holdingFacilityId)
  return next
 }
 private fun advanceInvestigations(society:SocietySystem) {
  investigations.values.toList().forEach{investigation->
   if(investigation.status==PoliceInvestigationStatus.COMPLETED)return@forEach
   val officer=scene.find(investigation.officerId)?:return@forEach
   val target=investigation.currentTargetId?.let{evidenceTargets[it]}?:evidenceTargets.values.filter{it.reportId==investigation.reportId&&!it.collected}.minByOrNull{distance(officer.transform.position,scene.find(it.sceneObjectId)?.transform?.position?:Float3(Float.MAX_VALUE,0f,Float.MAX_VALUE))}
   if(target==null) {
    investigations[investigation.id]=investigation.copy(currentTargetId=null,status=if(evidenceTargets.values.any{it.reportId==investigation.reportId&&it.collected})PoliceInvestigationStatus.COMPLETED else PoliceInvestigationStatus.AWAITING_LEADS)
    return@forEach
   }
   val evidenceObject=scene.find(target.sceneObjectId)
   if(evidenceObject==null||!evidenceObject.active) {
    evidenceTargets[target.id]=target.copy(collected=true)
    investigations[investigation.id]=investigation.copy(currentTargetId=null,status=PoliceInvestigationStatus.SEARCHING)
    return@forEach
   }
   if(distance(officer.transform.position,evidenceObject.transform.position)>2.2f) {
    val agent=movement.agents().firstOrNull{it.objectId==investigation.officerId}
    if(agent==null||!agent.moving)movement.setDestination(investigation.officerId,evidenceObject.transform.position,speed=2.0f)
    investigations[investigation.id]=investigation.copy(currentTargetId=target.id,status=PoliceInvestigationStatus.TRAVELLING)
   } else {
    society.addInvestigationEvidence(investigation.reportId,CrimeEvidence("forensic:"+target.id,target.description,target.reliability,target.submittedBy),"Forensic officer "+investigation.officerId+" collected physical evidence from scene object "+target.sceneObjectId+".")
    evidenceTargets[target.id]=target.copy(collected=true)
    investigations[investigation.id]=investigation.copy(currentTargetId=null,status=PoliceInvestigationStatus.SEARCHING)
   }
  }
 }
 /** Call after movement.advance(): completes arrivals, schedules patrols and releases served detainees. */
 fun advance(society:SocietySystem,deltaSeconds:Float=0f) {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
  transport.advance(scene,deltaSeconds.coerceAtMost(0.25f))
  society.snapshot().cases.filter{it.status!=CourtCaseStatus.CLOSED}.forEach{case->
   val report=society.crimeReport(case.reportId)?:return@forEach
   if(patrolVehicles.values.none{it.activeCaseId==report.id})dispatchVehicleToReport(society,report.id)
   if(evidenceTargets.values.any{it.reportId==report.id&&!it.collected}&&investigations.values.none{it.reportId==report.id&&it.status!=PoliceInvestigationStatus.COMPLETED}) {
    val response=patrolVehicles.values.firstOrNull{it.activeCaseId==report.id}
    val officerStillInVehicle=response?.let{transport.passengers(it.vehicleId).any{passenger->passenger.characterId==it.officerId}}==true
    if(response==null||response.status==PoliceResponseStatus.ON_SCENE||!officerStillInVehicle) {
     if(response?.status==PoliceResponseStatus.ON_SCENE&&officerStillInVehicle)runCatching{transport.exit(scene,response.vehicleId,response.officerId,4f)}
     val assigned=investigations.values.map{it.officerId}.toSet()
     val investigator=officers.values.firstOrNull{it.characterId !in assigned&&transport.passengers(patrolVehicles.values.firstOrNull{vehicle->vehicle.officerId==it.characterId}?.vehicleId.orEmpty()).isEmpty()}
     if(investigator!=null)startInvestigation(society,"auto-investigation:"+report.id+":"+investigations.size,report.id,investigator.characterId)
    }
   }
  }
  patrolVehicles.values.toList().forEach{record->
   val vehicle=scene.find(record.vehicleId)?:return@forEach
   val nav=vehicle.vehicle?.navigation
   if(record.status==PoliceResponseStatus.EN_ROUTE&&nav?.status=="ARRIVED") {
    scene.setVehicleSiren(record.vehicleId,false)
    runCatching{transport.exit(scene,record.vehicleId,record.officerId,4f)}
    patrolVehicles[record.vehicleId]=record.copy(status=PoliceResponseStatus.ON_SCENE)
   } else if(record.status==PoliceResponseStatus.PATROL&&nav?.status=="ARRIVED") {
    scene.startVehicleAutopilot(record.vehicleId,record.patrolRoute,targetSpeed=11f,waypointRadius=3f)
   }
  }
  patrolVehicles.values.toList().filter{it.status==PoliceResponseStatus.ON_SCENE}.forEach{record->
   val completed=society.snapshot().cases.none{it.reportId==record.activeCaseId&&it.status!=CourtCaseStatus.CLOSED}
   if(completed) {
    scene.setVehicleSiren(record.vehicleId,false)
    scene.setVehicleLighting(record.vehicleId,headlights=true,emergency=false)
    runCatching{transport.board(scene,record.vehicleId,record.officerId,10f)}
    scene.startVehicleAutopilot(record.vehicleId,record.patrolRoute,targetSpeed=11f,waypointRadius=3f)
    patrolVehicles[record.vehicleId]=record.copy(activeCaseId=null,status=PoliceResponseStatus.PATROL)
   }
  }
  advanceInvestigations(society)
  val vehiclePassengers=patrolVehicles.values.flatMap{record->transport.passengers(record.vehicleId).map{it.characterId}}.toSet()
  val assignedOfficers=investigations.values.filter{it.status!=PoliceInvestigationStatus.COMPLETED}.map{it.officerId}.toSet()+vehiclePassengers
  officers.values.toList().filter{it.characterId !in assignedOfficers}.forEach{officer->
   val agent=movement.agents().firstOrNull{it.objectId==officer.characterId}
   if(agent!=null&&!agent.moving){val next=(officer.nextWaypoint+1)%officer.patrolWaypoints.size;movement.setDestination(officer.characterId,officer.patrolWaypoints[next]);officers[officer.characterId]=officer.copy(nextWaypoint=next)}
  }
  custody.values.toList().forEach{record->
   val obj=scene.find(record.characterId)?:return@forEach
   val facility=facilities[record.holdingFacilityId]?:return@forEach
   val root=scene.find(facility.rootObjectId)?:return@forEach
   val cellSlot=facility.cellSlots.getOrNull(record.cellIndex)?:facility.cellPosition
   val cell=Float3(root.transform.position.x+cellSlot.x,root.transform.position.y+cellSlot.y,root.transform.position.z+cellSlot.z)
   if(record.status==PoliceCustodyStatus.MOVING_TO_CELL) {
    if(distance(obj.transform.position,cell)<=1.5f) {
     facility.cellDoorIds.getOrNull(record.cellIndex)?.let{doorId->scene.find(doorId)?.let{door->door.collider=door.collider?.copy(enabled=true)}}
     custody[record.characterId]=record.copy(status=PoliceCustodyStatus.DETAINED,courtPosition=null)
    }
   } else if(record.status==PoliceCustodyStatus.RELEASING) {
    val exit=record.releasedAt?:return@forEach
    if(distance(obj.transform.position,cell)>1.5f)facility.cellDoorIds.getOrNull(record.cellIndex)?.let{doorId->scene.find(doorId)?.let{door->door.collider=door.collider?.copy(enabled=true)}}
    if(distance(obj.transform.position,exit)<=1.5f)custody[record.characterId]=record.copy(status=PoliceCustodyStatus.RELEASED)
   } else if(record.status==PoliceCustodyStatus.ESCORTING_TO_COURT) {
    val destination=record.courtPosition?:return@forEach
    if(distance(obj.transform.position,cell)>1.5f)facility.cellDoorIds.getOrNull(record.cellIndex)?.let{doorId->scene.find(doorId)?.let{door->door.collider=door.collider?.copy(enabled=true)}}
    if(distance(obj.transform.position,destination)<=1.5f) custody[record.characterId]=record.copy(status=PoliceCustodyStatus.AT_COURT)
   } else if(record.status==PoliceCustodyStatus.DETAINED||record.status==PoliceCustodyStatus.AT_COURT) {
    val warrant=warrants[record.warrantId]?:return@forEach
    val courtCase=society.courtCase(warrant.caseId)
    if(courtCase?.status==CourtCaseStatus.CLOSED) {
     val related=society.snapshot().sentences.filter{it.caseId==warrant.caseId}
     val custodySentences=related.filter{it.type==SentenceType.CUSTODY}
     val mustReturnToCell=courtCase.verdict==Verdict.GUILTY&&custodySentences.any{!it.served}
     if(mustReturnToCell&&record.status==PoliceCustodyStatus.AT_COURT) {
      facility.cellDoorIds.getOrNull(record.cellIndex)?.let{doorId->scene.find(doorId)?.let{door->door.collider=door.collider?.copy(enabled=false)}}
      movement.setDestination(record.characterId,cell,speed=1.0f)
      custody[record.characterId]=record.copy(status=PoliceCustodyStatus.MOVING_TO_CELL,courtPosition=null)
     } else if(!mustReturnToCell) {
      facility.cellDoorIds.getOrNull(record.cellIndex)?.let{doorId->scene.find(doorId)?.let{door->door.collider=door.collider?.copy(enabled=false)}}
      val release=Float3(root.transform.position.x+facility.releasePosition.x,root.transform.position.y+facility.releasePosition.y,root.transform.position.z+facility.releasePosition.z)
      movement.setDestination(record.characterId,release,speed=1.2f)
      custody[record.characterId]=record.copy(status=PoliceCustodyStatus.RELEASING,releasedAt=release,courtPosition=null)
     }
    }
   }
  }
  facilities.keys.toList().forEach(::refreshHoldingGate)
 }
 private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}

/** One fixed-step owner for society, fines, police, population and civilization progression. */
class SocietySimulationRuntime(
 private val scene:GameObjectScene,
 private val society:SocietySystem,
 private val economy:EconomyMarketSystem,
 private val movement:PopulationMovementSystem,
 private val police:PoliceSystem,
 private val settlements:CitySettlementSystem,
 private val production:CraftingProductionSystem?=null,
 private val advancePopulation:Boolean=true,
 private val autoConstruction:Boolean=true,
 private val criminalActivities:CriminalActivitySystem?=null,
 private val criminalWorld:CriminalWorldExpansionSystem?=null,
 private val socialOrganizations:SocialOrganizationSystem?=null,
 private val socialConflictCombat:SocialConflictCombatSystem?=null,
 private val socialReactionBehavior:SocialReactionBehaviorSystem?=null,
 private val civicGovernance:CivicGovernanceSystem?=null,
 private val culturalHeritage:CulturalHeritageSystem?=null,
 private val militaryCommand:MilitaryCommandSystem?=null,
 private val militaryTheater:MilitaryTheaterSystem?=null
) {
 private val communitySettlements=linkedMapOf<String,String>()
 private val treasuryWallets=linkedMapOf<String,String>()
 private var elapsedSeconds=0.0
 private var metricsAccumulator=0f
 private var constructionAccumulator=0f
 fun bindCommunityToSettlement(communityId:String,settlementId:String,treasuryWalletId:String?=null) {
  val settlement=settlements.settlement(settlementId)?:error("Settlement does not exist.")
  require(society.community(communityId)!=null)
  val walletId=treasuryWalletId?:settlement.treasuryOwnerId
  require(walletId.isNotBlank())
  if(economy.snapshot().wallets.none{it.ownerId==walletId}) economy.openWallet(walletId,0L)
  communitySettlements[communityId]=settlementId;treasuryWallets[communityId]=walletId
 }
 fun advance(deltaSeconds:Float):SocietyUpdate {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
  if(deltaSeconds==0f)return SocietyUpdate(society.snapshot(),emptyList())
  if(advancePopulation) movement.advance(deltaSeconds)
  settlements.advanceClock(deltaSeconds)
  production?.advance(scene,deltaSeconds)
  police.advance(society,deltaSeconds)
  criminalActivities?.advance(deltaSeconds)
  criminalWorld?.advance(deltaSeconds)
  criminalWorld?.snapshot()?.criminalEconomy?.gangs?.forEach { gang -> socialOrganizations?.synchronizeGang(gang) }
  socialOrganizations?.advance(deltaSeconds)
  civicGovernance?.advance(deltaSeconds)
  culturalHeritage?.attachMovement(movement)
  culturalHeritage?.advance(deltaSeconds)
  militaryCommand?.bindCombat(socialOrganizations,socialConflictCombat)
  militaryCommand?.advance(deltaSeconds)
  if(socialOrganizations!=null) {
   socialConflictCombat?.advance(scene,movement,socialOrganizations,deltaSeconds)
   socialReactionBehavior?.advance(scene,movement,society,socialOrganizations,deltaSeconds)
  }
  militaryTheater?.let { theater -> var remaining=deltaSeconds; while(remaining>0f){val step=remaining.coerceAtMost(0.25f);theater.advance(step);remaining-=step} }
  elapsedSeconds+=deltaSeconds.toDouble()
  val update=society.advance((elapsedSeconds/86400.0).toLong(),deltaSeconds,economy,treasuryWallets)
  metricsAccumulator+=deltaSeconds
  if(metricsAccumulator>=5f){metricsAccumulator%=5f;updateCivilizations()}
  if(autoConstruction) {
   constructionAccumulator+=deltaSeconds
   if(constructionAccumulator>=30f){constructionAccumulator%=30f;advanceConstruction()}
  }
  return update
 }
 private fun advanceConstruction() {
  settlements.settlements().filter{it.active}.forEach{initial->
   val city=settlements.settlement(initial.id)?:return@forEach
   val treasury=economy.wallet(city.treasuryOwnerId).balanceMinor
   fun spend(cost:Long,build:()->Unit):Boolean {
    if(treasury<cost)return false
    build()
    economy.transfer(city.treasuryOwnerId,"world:construction",cost)
    return true
   }
   val districts=listOf(
    Triple("residential",CityZoneKind.RESIDENTIAL,Float3(-30f,0f,-24f)),
    Triple("civic",CityZoneKind.CIVIC,Float3(0f,0f,-8f)),
    Triple("commercial",CityZoneKind.COMMERCIAL,Float3(30f,0f,-24f)),
    Triple("industrial",CityZoneKind.INDUSTRIAL,Float3(30f,0f,24f)),
    Triple("logistics",CityZoneKind.LOGISTICS,Float3(-30f,0f,24f))
   )
   val missingDistrict=districts.firstOrNull{entry->city.districts.none{it.id=="auto-"+entry.first}}
   if(missingDistrict!=null) {
    spend(2500L){settlements.ensureDistrict(city.id,"auto-"+missingDistrict.first,missingDistrict.first.replaceFirstChar{it.uppercase()}+" District",missingDistrict.second,missingDistrict.third,24f,24f)}
    return@forEach
   }
   val current=settlements.settlement(city.id)?:return@forEach
   val centers=current.districts.map{it.center}.distinctBy{it.x.toString()+":"+it.z.toString()}
   val requiredRoads=centers.size.coerceAtLeast(1)
   if(current.roads.size<requiredRoads) {
    var end=centers.getOrNull(current.roads.size)?:return@forEach
    val start=if(current.roads.isEmpty())Float3(0f,0f,0f) else centers[current.roads.size-1]
    val dx=end.x-start.x;val dz=end.z-start.z
    if(kotlin.math.sqrt(dx*dx+dz*dz)<2f)end=end.copy(x=end.x+12f)
    spend(6000L){settlements.buildRoad(city.id,"auto-road-"+current.roads.size,start,end,6f)}
    return@forEach
   }
   val servicePlan=listOf(
    Triple(CityServiceKind.SECURITY,"civic",18000L),
    Triple(CityServiceKind.MARKET,"commercial",22000L),
    Triple(CityServiceKind.HEALTH,"civic",26000L),
    Triple(CityServiceKind.EDUCATION,"civic",24000L),
    Triple(CityServiceKind.FIRE,"civic",20000L),
    Triple(CityServiceKind.WATER,"industrial",18000L),
    Triple(CityServiceKind.POWER,"industrial",22000L),
    Triple(CityServiceKind.FOOD,"commercial",16000L),
    Triple(CityServiceKind.STORAGE,"logistics",18000L),
    Triple(CityServiceKind.GOVERNMENT,"civic",30000L)
   )
   val missingService=servicePlan.firstOrNull{entry->current.facilities.none{it.service==entry.first&&it.active}}
   if(current.residents.isNotEmpty()&&missingService!=null) {
    val zone=when(missingService.second){"commercial"->CityZoneKind.COMMERCIAL;"industrial"->CityZoneKind.INDUSTRIAL;"logistics"->CityZoneKind.LOGISTICS;else->CityZoneKind.CIVIC}
    val district=current.districts.firstOrNull{it.zone==zone}?:return@forEach
    val id="auto-facility-"+missingService.first.name.lowercase()
    val offset=(current.facilities.size%3)*2.5f
    val position=Float3(district.center.x+offset,0f,district.center.z)
    spend(missingService.third){
     settlements.constructPublicFacility(city.id,id,district.id,missingService.first.name.lowercase().replaceFirstChar{it.uppercase()}+" Centre",missingService.first,position,when(missingService.first){CityServiceKind.HEALTH->80;CityServiceKind.EDUCATION->120;CityServiceKind.MARKET->60;else->100},120f)
    }
    return@forEach
   }
   val residential=current.districts.firstOrNull{it.zone==CityZoneKind.RESIDENTIAL}
   if(current.residents.size>=4&&residential!=null&&residential.buildingIds.none{scene.find(it)?.name?.startsWith("Automatic Residential Block")==true}) {
    spend(30000L){settlements.constructResidentialBlock(city.id,"auto-residential-1",residential.id,"Automatic Residential Block 1",residential.center)}
   }
  }
 }

 private fun updateCivilizations() {
  communitySettlements.forEach{(communityId,settlementId)->
   var community=society.community(communityId)?:return@forEach
   val settlement=settlements.settlement(settlementId)?:return@forEach
   val gameDay=(elapsedSeconds/86400.0).toLong()
   settlement.residents.forEach{resident->
    val wealth=(kotlin.math.ln(1.0+economy.wallet(resident.characterId).balanceMinor.toDouble())*12.0).toFloat().coerceIn(0f,100f)
    val existing=community.members.firstOrNull{it.characterId==resident.characterId}
    if(existing==null && society.memberOf(resident.characterId)==null) {
     society.addMember(scene,communityId,resident.characterId,wealth,"RESIDENT",Lifestyle.URBAN,gameDay)
    } else if(existing!=null) {
     society.updateMemberEconomy(communityId,resident.characterId,wealth,existing.occupation,existing.lifestyle)
    }
   }
   community=society.community(communityId)?:return@forEach
   val report=settlements.report(settlementId)
   val averageCoverage=if(report.services.isEmpty())0f else report.services.map{it.coverageRatio}.average().toFloat()
   val facilityScore=(report.facilityCount*5f+report.roadCount*3f+averageCoverage*25f+report.population.coerceAtMost(100)*0.1f).coerceAtMost(70f)
   val treasury=economy.wallet(treasuryWallets.getValue(communityId)).balanceMinor
   val residentWallets=community.members.map{it.characterId}.toSet()
   val turnover=economy.tradeHistory().filter{it.ownerId in residentWallets}.fold(0.0){sum,trade->sum+trade.totalMinor.toDouble()}
   val claimedProduction=production?.snapshot()?.jobs?.count{it.status==ProductionJobStatus.CLAIMED&&it.characterId in residentWallets}?:0
   val economicScore=(kotlin.math.ln(1.0+treasury.toDouble())*1.5+kotlin.math.ln(1.0+turnover)*2.0+claimedProduction*0.2).toFloat().coerceIn(0f,30f)
   val infrastructure=(facilityScore+economicScore).coerceIn(0f,100f)
   val education=report.services.firstOrNull{it.service==CityServiceKind.EDUCATION}?.coverageRatio?.times(100.0)?.toFloat()?:0f
   society.setDevelopmentMetrics(communityId,infrastructure,community.publicOrder,education)
  }
 }
}
