package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable enum class CraneJobStatus { QUEUED, LIFTING, TRAVELLING, LOWERING, COMPLETED, BLOCKED }
@Serializable data class PortCraneRecord(val id:String,val position:Float3,val ratedLoadKg:Float,val liftHeightMeters:Float,val active:Boolean=true) {
 init { require(id.isNotBlank()&&ratedLoadKg>0f&&liftHeightMeters>0f) }
}
@Serializable data class CraneLiftJob(val id:String,val craneId:String,val containerObjectId:String,val origin:Float3,val destination:Float3,val loadKg:Float,val durationSeconds:Float,val elapsedSeconds:Float=0f,val status:CraneJobStatus=CraneJobStatus.QUEUED,val cableObjectId:String?=null) {
 init { require(id.isNotBlank()&&craneId.isNotBlank()&&containerObjectId.isNotBlank()&&loadKg>0f&&durationSeconds>0f&&elapsedSeconds>=0f) }
}
@Serializable data class VesselHydrodynamicState(val vesselId:String,val velocity:Float3=Float3(),val displacement:Float3=Float3(),val current:Float3=Float3(),val waveAmplitudeMeters:Float=0.35f,val wavePeriodSeconds:Float=5f,val waveDirection:Float3=Float3(1f,0f,0f),val phaseSeconds:Float=0f,val dragCoefficient:Float=0.7f) {
 init { require(vesselId.isNotBlank()&&waveAmplitudeMeters>=0f&&wavePeriodSeconds>0f&&dragCoefficient>=0f) }
}
@Serializable data class EvacuationRoute(val id:String,val incidentId:String,val waypointPositions:List<Float3>,val characterIds:List<String>,val speedMetersPerSecond:Float=1.6f,val completedCharacterIds:List<String> = emptyList()) {
 init { require(id.isNotBlank()&&incidentId.isNotBlank()&&waypointPositions.size>=2&&characterIds.distinct().size==characterIds.size&&speedMetersPerSecond>0f) }
}
@Serializable data class FireSuppressionJob(val id:String,val incidentId:String,val fireId:String,val waterLitersPerSecond:Float,val elapsedSeconds:Float=0f,val durationSeconds:Float=10f,val completed:Boolean=false) {
 init { require(id.isNotBlank()&&incidentId.isNotBlank()&&fireId.isNotBlank()&&waterLitersPerSecond>0f&&durationSeconds>0f&&elapsedSeconds>=0f) }
}
@Serializable data class StreetDebrisRecord(val id:String,val sceneObjectId:String,val roadId:String,val massKg:Float,val recyclable:Boolean=false) {
 init { require(id.isNotBlank()&&sceneObjectId.isNotBlank()&&roadId.isNotBlank()&&massKg>0f) }
}
@Serializable data class PortFieldOperationsSnapshot(
 val cranes:List<PortCraneRecord> = emptyList(),
 val liftJobs:List<CraneLiftJob> = emptyList(),
 val vesselHydrodynamics:List<VesselHydrodynamicState> = emptyList(),
 val evacuationRoutes:List<EvacuationRoute> = emptyList(),
 val suppressionJobs:List<FireSuppressionJob> = emptyList(),
 val streetDebris:List<StreetDebrisRecord> = emptyList()
) {
 init {
  require(cranes.map{it.id}.distinct().size==cranes.size&&liftJobs.map{it.id}.distinct().size==liftJobs.size)
  require(vesselHydrodynamics.map{it.vesselId}.distinct().size==vesselHydrodynamics.size&&evacuationRoutes.map{it.id}.distinct().size==evacuationRoutes.size)
  require(suppressionJobs.map{it.id}.distinct().size==suppressionJobs.size&&streetDebris.map{it.id}.distinct().size==streetDebris.size)
 }
}

/** Physical field operations layered onto the port, municipal and emergency simulation. */
class PortFieldOperationsSystem(initial:PortFieldOperationsSnapshot=PortFieldOperationsSnapshot()) {
 private val cranes=linkedMapOf<String,PortCraneRecord>().apply{initial.cranes.forEach{put(it.id,it)}}
 private val lifts=linkedMapOf<String,CraneLiftJob>().apply{initial.liftJobs.forEach{put(it.id,it)}}
 private val hydro=linkedMapOf<String,VesselHydrodynamicState>().apply{initial.vesselHydrodynamics.forEach{put(it.vesselId,it)}}
 private val routes=linkedMapOf<String,EvacuationRoute>().apply{initial.evacuationRoutes.forEach{put(it.id,it)}}
 private val suppression=linkedMapOf<String,FireSuppressionJob>().apply{initial.suppressionJobs.forEach{put(it.id,it)}}
 private val debris=linkedMapOf<String,StreetDebrisRecord>().apply{initial.streetDebris.forEach{put(it.id,it)}}
 fun snapshot()=PortFieldOperationsSnapshot(cranes.values.toList(),lifts.values.toList(),hydro.values.toList(),routes.values.toList(),suppression.values.toList(),debris.values.toList())
 fun crane(id:String)=cranes[id]
 fun liftJob(id:String)=lifts[id]
 fun evacuationRoute(id:String)=routes[id]
 fun debrisRecords()=debris.values.toList()

 fun buildCrane(scene:GameObjectScene,id:String,position:Float3,ratedLoadKg:Float,liftHeightMeters:Float=18f):PortCraneRecord {
  require(id !in cranes)
  val crane=PortCraneRecord(id,position,ratedLoadKg,liftHeightMeters)
  val mast=scene.create(GameObjectType.CUBE,"Port crane $id mast");mast.transform=ObjectTransform(position.copy(y=position.y+liftHeightMeters*.5f),scale=Float3(.45f,liftHeightMeters*.5f,.45f));mast.collider=ColliderComponent(ColliderShape.BOX,radius=.5f,height=liftHeightMeters)
  val boom=scene.create(GameObjectType.CUBE,"Port crane $id boom");boom.transform=ObjectTransform(position.copy(y=position.y+liftHeightMeters),scale=Float3(7f,.3f,.35f));boom.collider=ColliderComponent(ColliderShape.BOX,radius=7f,height=.6f)
  cranes[id]=crane
  return crane
 }

 fun scheduleLift(scene:GameObjectScene,id:String,craneId:String,containerObjectId:String,destination:Float3,loadKg:Float,durationSeconds:Float):CraneLiftJob {
  require(id !in lifts)
  val crane=cranes[craneId]?:error("Crane not found.")
  require(crane.active&&loadKg<=crane.ratedLoadKg){"Crane safe working load exceeded."}
  require(lifts.values.none{it.containerObjectId==containerObjectId&&it.status !in setOf(CraneJobStatus.COMPLETED,CraneJobStatus.BLOCKED)}){"Container already has an active lift."}
  val container=scene.find(containerObjectId)?:error("Container scene object not found.")
  val cable=scene.create(GameObjectType.CUBE,"Crane cable $id")
  cable.transform=ObjectTransform(container.transform.position,scale=Float3(.035f,1f,.035f))
  cable.material=MaterialComponent(Float3(.12f,.12f,.12f),.8f,.5f)
  return CraneLiftJob(id,craneId,containerObjectId,container.transform.position,destination,loadKg,durationSeconds,cableObjectId=cable.id).also{lifts[id]=it}
 }

 fun registerVesselHydrodynamics(vesselId:String,current:Float3=Float3(),waveAmplitudeMeters:Float=.35f,wavePeriodSeconds:Float=5f,waveDirection:Float3=Float3(1f,0f,0f),dragCoefficient:Float=.7f):VesselHydrodynamicState {
  require(vesselId !in hydro)
  return VesselHydrodynamicState(vesselId,current=current,waveAmplitudeMeters=waveAmplitudeMeters,wavePeriodSeconds=wavePeriodSeconds,waveDirection=waveDirection,dragCoefficient=dragCoefficient).also{hydro[vesselId]=it}
 }
 fun setMarineConditions(vesselId:String,current:Float3,waveAmplitudeMeters:Float,wavePeriodSeconds:Float,waveDirection:Float3) {
  val old=hydro[vesselId]?:error("Vessel hydrodynamics not registered.")
  require(waveAmplitudeMeters>=0f&&wavePeriodSeconds>0f)
  hydro[vesselId]=old.copy(current=current,waveAmplitudeMeters=waveAmplitudeMeters,wavePeriodSeconds=wavePeriodSeconds,waveDirection=waveDirection)
 }

 fun createEvacuationRoute(id:String,incidentId:String,waypoints:List<Float3>,characterIds:List<String>,speedMetersPerSecond:Float=1.6f):EvacuationRoute {
  require(id !in routes&&waypoints.size>=2&&characterIds.isNotEmpty())
  return EvacuationRoute(id,incidentId,waypoints,characterIds,speedMetersPerSecond).also{routes[id]=it}
 }

 fun scheduleFireSuppression(id:String,incidentId:String,fireId:String,waterLitersPerSecond:Float,durationSeconds:Float) {
  require(id !in suppression&&waterLitersPerSecond>0f&&durationSeconds>0f)
  suppression[id]=FireSuppressionJob(id,incidentId,fireId,waterLitersPerSecond,durationSeconds=durationSeconds)
 }

 fun registerStreetDebris(scene:GameObjectScene,id:String,roadId:String,position:Float3,massKg:Float,recyclable:Boolean=false):StreetDebrisRecord {
  require(id !in debris)
  val obj=scene.create(GameObjectType.CUBE,"Street debris $id")
  obj.transform=ObjectTransform(position,scale=Float3(.18f,.12f,.18f))
  obj.collider=ColliderComponent(ColliderShape.BOX,radius=.2f,height=.24f)
  return StreetDebrisRecord(id,obj.id,roadId,massKg,recyclable).also{debris[id]=it}
 }

 fun collectStreetDebris(id:String,cleanerObjectId:String,scene:GameObjectScene):StreetDebrisRecord {
  val record=debris[id]?:error("Street debris not found.")
  val cleaner=scene.find(cleanerObjectId)?:error("Cleaning vehicle not found.")
  require(cleaner.vehicle?.mobility==VehicleMobility.ROAD){"Street cleaning requires a road vehicle."}
  scene.remove(record.sceneObjectId)
  debris.remove(id)
  return record
 }

 fun advance(scene:GameObjectScene,dt:Float,hazards:PollutionFireDisasterSystem?=null,municipal:PortMunicipalEmergencySystem?=null) {
  require(dt.isFinite()&&dt in 0f..0.25f)
  lifts.values.toList().forEach{job->
   if(job.status in setOf(CraneJobStatus.COMPLETED,CraneJobStatus.BLOCKED))return@forEach
   val crane=cranes[job.craneId];val container=scene.find(job.containerObjectId)
   if(crane==null||!crane.active||job.loadKg>crane.ratedLoadKg||container==null){lifts[job.id]=job.copy(status=CraneJobStatus.BLOCKED);return@forEach}
   val elapsed=(job.elapsedSeconds+dt).coerceAtMost(job.durationSeconds)
   val t=elapsed/job.durationSeconds
   val lift=crane.liftHeightMeters
   val p=when {
    t<.25f -> {val q=t/.25f;Float3(job.origin.x,job.origin.y+lift*q,job.origin.z)}
    t<.75f -> {val q=(t-.25f)/.5f;Float3(job.origin.x+(job.destination.x-job.origin.x)*q,job.origin.y+lift,job.origin.z+(job.destination.z-job.origin.z)*q)}
    else -> {val q=(t-.75f)/.25f;Float3(job.destination.x,job.destination.y+lift*(1f-q),job.destination.z)}
   }
   container.transform=container.transform.copy(position=p)
   job.cableObjectId?.let{cableId->scene.find(cableId)?.let{cable->val mid=Float3(p.x,(p.y+crane.position.y+lift)*.5f,p.z);cable.transform=ObjectTransform(mid,scale=Float3(.035f,abs(p.y-(crane.position.y+lift))*.5f,.035f))}}
   lifts[job.id]=job.copy(elapsedSeconds=elapsed,status=if(t>=1f)CraneJobStatus.COMPLETED else if(t<.25f)CraneJobStatus.LIFTING else if(t<.75f)CraneJobStatus.TRAVELLING else CraneJobStatus.LOWERING)
   if(t>=1f)job.cableObjectId?.let{scene.remove(it)}
  }
  hydro.values.toList().forEach{state->
   val vesselObject=scene.find(state.vesselId)?:return@forEach
   val relative=Float3(state.current.x-state.velocity.x,state.current.y-state.velocity.y,state.current.z-state.velocity.z)
   val drag=exp(-state.dragCoefficient*dt)
   val velocity=Float3(state.velocity.x*drag+relative.x*(1f-drag),state.velocity.y*drag+relative.y*(1f-drag),state.velocity.z*drag+relative.z*(1f-drag))
   val phase=state.phaseSeconds+dt
   val wave=sin(phase*2f*PI.toFloat()/state.wavePeriodSeconds)*state.waveAmplitudeMeters
   val offset=Float3(state.displacement.x+velocity.x*dt,state.displacement.y,state.displacement.z+velocity.z*dt)
   val base=vesselObject.transform.position
   vesselObject.transform=vesselObject.transform.copy(position=Float3(base.x+offset.x,base.y+wave,base.z+offset.z))
   hydro[state.vesselId]=state.copy(velocity=velocity,displacement=offset,phaseSeconds=phase)
  }
  routes.values.toList().forEach{route->
   val completed=route.completedCharacterIds.toMutableSet()
   route.characterIds.filterNot{it in completed}.forEach{characterId->
    val character=scene.find(characterId)?:run{completed+=characterId;return@forEach}
    var position=character.transform.position
    var remaining=route.speedMetersPerSecond*dt
    var waypoint=0
    while(waypoint<route.waypointPositions.lastIndex&&distance(position,route.waypointPositions[waypoint])<.15f)waypoint++
    while(remaining>0f&&waypoint<route.waypointPositions.size){
     val target=route.waypointPositions[waypoint]
     val d=distance(position,target)
     if(d<=remaining||d<.001f){position=target;remaining-=d;waypoint++}
     else {val q=remaining/d;position=Float3(position.x+(target.x-position.x)*q,position.y+(target.y-position.y)*q,position.z+(target.z-position.z)*q);remaining=0f}
    }
    character.transform=character.transform.copy(position=position)
    if(waypoint>=route.waypointPositions.size)completed+=characterId
   }
   val newlyEvacuated=completed.size-route.completedCharacterIds.size
   if(newlyEvacuated>0)runCatching{municipal?.recordEvacuation(route.incidentId,newlyEvacuated)}
   routes[route.id]=route.copy(completedCharacterIds=completed.toList())
  }
  suppression.values.toList().forEach{job->
   if(job.completed)return@forEach
   val elapsed=(job.elapsedSeconds+dt).coerceAtMost(job.durationSeconds)
   val applied=hazards?.extinguish(scene,job.fireId,job.waterLitersPerSecond*dt)
   suppression[job.id]=job.copy(elapsedSeconds=elapsed,completed=applied==false||elapsed>=job.durationSeconds)
  }
 }
 private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
