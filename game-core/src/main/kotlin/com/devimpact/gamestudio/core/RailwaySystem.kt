package com.devimpact.gamestudio.core

import kotlin.math.*
import kotlinx.serialization.Serializable

@Serializable enum class RailTrackType { STANDARD, HIGH_SPEED, METRO, TRAM, FREIGHT, DEPOT }
@Serializable enum class RailSignalAspect { GREEN, YELLOW, RED }
@Serializable data class RailStation(val name:String,val distance:Float,val platformLength:Float=24f) {
 init { require(name.isNotBlank() && name.length<=100 && distance.isFinite() && distance>=0f && platformLength.isFinite() && platformLength in 4f..500f) }
}
@Serializable data class RailSignal(val distance:Float,val aspect:RailSignalAspect=RailSignalAspect.GREEN) {
 init { require(distance.isFinite() && distance>=0f) }
}
@Serializable data class RailTrackComponent(
 val type:RailTrackType=RailTrackType.STANDARD,val points:List<Float3>,val gauge:Float=1.435f,val speedLimit:Float=35f,
 val stations:List<RailStation> = emptyList(),val signals:List<RailSignal> = emptyList(),
 val connectedTrackIds:List<String> = emptyList(),val selectedBranch:Int=0
) {
 init {
  require(points.size in 2..256 && points.all{listOf(it.x,it.y,it.z).all(Float::isFinite)})
  require(gauge.isFinite() && gauge in 0.5f..2.5f && speedLimit.isFinite() && speedLimit in 1f..160f)
  require(stations.size<=64 && signals.size<=128 && connectedTrackIds.size<=16)
  require(selectedBranch>=0 && (connectedTrackIds.isEmpty() || selectedBranch<connectedTrackIds.size))
 }
}
@Serializable data class RailTrainComponent(
 val trackIds:List<String> = emptyList(),val currentTrackIndex:Int=0,val distance:Float=0f,val speed:Float=0f,val requestedSpeed:Float=20f,
 val acceleration:Float=1.8f,val serviceBrake:Float=3.5f,val dwellRemaining:Float=0f,
 val currentStationIndex:Int=-1,val currentStationTrackIndex:Int=-1,val stoppedBySignal:Boolean=false
) {
 init {
  require(trackIds.size<=128 && currentTrackIndex>=0 && (trackIds.isEmpty() || currentTrackIndex<trackIds.size) && distance.isFinite() && distance>=0f && speed.isFinite() && speed>=0f)
  require(requestedSpeed.isFinite() && requestedSpeed in 0f..160f)
  require(acceleration.isFinite() && acceleration in 0.1f..20f && serviceBrake.isFinite() && serviceBrake in 0.1f..30f)
  require(dwellRemaining.isFinite() && dwellRemaining>=0f && currentStationTrackIndex>=-1)
 }
}
data class RailTrackBuildResult(val trackId:String,val railObjectIds:List<String>,val length:Float)
data class RailTrackSample(val position:Float3,val tangent:Float3,val distance:Float,val length:Float)

/** Spline-based railway construction, switch graph, signals, stations and deterministic train movement. */
object RailwaySystem {
 fun createTrack(scene:GameObjectScene,name:String,worldPoints:List<Float3>,type:RailTrackType=RailTrackType.STANDARD,gauge:Float=1.435f,speedLimit:Float=if(type==RailTrackType.HIGH_SPEED)100f else 35f):RailTrackBuildResult {
  require(name.isNotBlank() && worldPoints.size in 2..256)
  val origin=worldPoints.first();val local=worldPoints.map{Float3(it.x-origin.x,it.y-origin.y,it.z-origin.z)}
  val root=scene.create(GameObjectType.EMPTY_PARENT,name);root.transform=ObjectTransform(position=origin)
  root.railTrack=RailTrackComponent(type=type,points=local,gauge=gauge,speedLimit=speedLimit)
  val ids=mutableListOf<String>();val dense=densify(local)
  for(i in 0 until dense.lastIndex) {
   val a=dense[i];val b=dense[i+1];val dx=b.x-a.x;val dz=b.z-a.z
   val len=sqrt(dx*dx+dz*dz).coerceAtLeast(0.001f);val yaw=Math.toDegrees(atan2(dx.toDouble(),dz.toDouble())).toFloat()
   val nx=cos(Math.toRadians(yaw.toDouble())).toFloat();val nz=-sin(Math.toRadians(yaw.toDouble())).toFloat()
   for(side in listOf(-1f,1f)) {
    val rail=scene.create(GameObjectType.CUBE,name+" Rail",root.id)
    rail.transform=ObjectTransform(Float3((a.x+b.x)*0.5f+side*nx*gauge*0.5f,(a.y+b.y)*0.5f+0.12f,(a.z+b.z)*0.5f+side*nz*gauge*0.5f),Float3(0f,yaw,0f),Float3(0.09f,0.12f,len*0.52f))
    rail.material=MaterialComponent(Float3(0.32f,0.34f,0.37f),0.82f,0.28f);rail.collider=ColliderComponent(radius=0.12f,height=len);ids+=rail.id
   }
   val sleeper=scene.create(GameObjectType.CUBE,name+" Sleeper",root.id)
   sleeper.transform=ObjectTransform(Float3((a.x+b.x)*0.5f,(a.y+b.y)*0.5f+0.02f,(a.z+b.z)*0.5f),Float3(0f,yaw,0f),Float3(gauge*0.92f,0.12f,max(0.16f,min(0.28f,len*0.35f))))
   sleeper.material=MaterialComponent(Float3(0.22f,0.14f,0.09f),0.05f,0.88f);ids+=sleeper.id
  }
  return RailTrackBuildResult(root.id,ids,pathLength(local))
 }
 fun addStation(scene:GameObjectScene,trackId:String,name:String,distance:Float,platformLength:Float=24f) {
  val root=scene.find(trackId)?:error("Rail track not found.");val t=root.railTrack?:error("Object is not a rail track.")
  require(distance in 0f..pathLength(t.points))
  root.railTrack=t.copy(stations=(t.stations.filterNot{it.name==name}+RailStation(name,distance,platformLength)).sortedBy{it.distance})
  val p=sample(t.points,distance).position;val platform=scene.create(GameObjectType.CUBE,name+" Platform",trackId)
  platform.transform=ObjectTransform(Float3(p.x,p.y+0.08f,p.z),scale=Float3(2.8f,0.16f,platformLength*0.5f))
  platform.material=MaterialComponent(Float3(0.38f,0.4f,0.43f),0.08f,0.72f);platform.collider=ColliderComponent(radius=1.5f,height=0.2f)
 }
 fun addSignal(scene:GameObjectScene,trackId:String,distance:Float,aspect:RailSignalAspect=RailSignalAspect.GREEN) {
  val root=scene.find(trackId)?:error("Rail track not found.");val t=root.railTrack?:error("Object is not a rail track.")
  require(distance in 0f..pathLength(t.points));root.railTrack=t.copy(signals=(t.signals.filterNot{abs(it.distance-distance)<0.5f}+RailSignal(distance,aspect)).sortedBy{it.distance})
  val p=sample(t.points,distance).position;val post=scene.create(GameObjectType.CYLINDER,"Rail Signal Post",trackId)
  post.transform=ObjectTransform(Float3(p.x+t.gauge,p.y+1.1f,p.z),scale=Float3(0.07f,1.1f,0.07f))
  post.material=MaterialComponent(Float3(0.22f,0.23f,0.24f),0.65f,0.35f)
  val lamp=scene.create(GameObjectType.SPHERE,"Signal at "+distance,trackId);lamp.transform=ObjectTransform(Float3(p.x+t.gauge,p.y+2.1f,p.z),scale=Float3(0.18f,0.18f,0.18f))
  val color=when(aspect){RailSignalAspect.GREEN->Float3(0.05f,0.9f,0.16f);RailSignalAspect.YELLOW->Float3(1f,0.72f,0.04f);RailSignalAspect.RED->Float3(0.95f,0.04f,0.03f)}
  lamp.material=MaterialComponent(color,emissive=color)
 }
 fun connect(scene:GameObjectScene,fromTrackId:String,toTrackId:String,selectedBranch:Int=0) {
  val from=scene.find(fromTrackId)?.railTrack?:error("Source track not found.")
  require(scene.find(toTrackId)?.railTrack!=null && fromTrackId!=toTrackId)
  val links=(from.connectedTrackIds+toTrackId).distinct();require(links.size<=16 && selectedBranch in links.indices)
  scene.find(fromTrackId)!!.railTrack=from.copy(connectedTrackIds=links,selectedBranch=selectedBranch)
 }
 fun selectBranch(scene:GameObjectScene,trackId:String,branchIndex:Int) {
  val o=scene.find(trackId)?:error("Rail track not found.");val t=o.railTrack?:error("Object is not a rail track.")
  require(branchIndex in t.connectedTrackIds.indices);o.railTrack=t.copy(selectedBranch=branchIndex)
 }
 fun setSignal(scene:GameObjectScene,trackId:String,distance:Float,aspect:RailSignalAspect) {
  val o=scene.find(trackId)?:error("Rail track not found.");val t=o.railTrack?:error("Object is not a rail track.")
  require(distance in 0f..pathLength(t.points));o.railTrack=t.copy(signals=t.signals.map{if(abs(it.distance-distance)<0.5f)it.copy(aspect=aspect)else it})
  val color=when(aspect){RailSignalAspect.GREEN->Float3(0.05f,0.9f,0.16f);RailSignalAspect.YELLOW->Float3(1f,0.72f,0.04f);RailSignalAspect.RED->Float3(0.95f,0.04f,0.03f)}
  scene.children(trackId).firstOrNull{it.name=="Signal at "+distance}?.let{it.material=MaterialComponent(color,emissive=color)}
 }
 fun assignRoute(scene:GameObjectScene,trainId:String,trackIds:List<String>,requestedSpeed:Float=20f) {
  val train=scene.find(trainId)?:error("Train not found.");require(train.vehicle?.mobility==VehicleMobility.RAIL){"Route target must be a rail vehicle."}
  require(trackIds.isNotEmpty() && trackIds.size<=128)
  trackIds.forEachIndexed{i,id->val t=scene.find(id)?.railTrack?:error("Invalid route track: "+id);if(i<trackIds.lastIndex)require(t.connectedTrackIds.contains(trackIds[i+1])){"Route tracks are not connected."}}
  train.railTrain=RailTrainComponent(trackIds=trackIds,requestedSpeed=requestedSpeed);place(scene,trainId,trackIds.first(),0f)
 }
 fun advance(scene:GameObjectScene,trainId:String,deltaSeconds:Float):RailTrainComponent {
  require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f);val train=scene.find(trainId)?:error("Train not found.")
  val state=train.railTrain?:error("Vehicle has no assigned rail route.");require(state.trackIds.isNotEmpty());if(deltaSeconds==0f)return state
  var routeIds=state.trackIds
  var index=state.currentTrackIndex;var distance=state.distance;var track=scene.find(routeIds[index])?.railTrack?:error("Route track is missing.")
  var length=pathLength(track.points)
  while(distance>length && index<routeIds.lastIndex){distance-=length;index++;track=scene.find(routeIds[index])?.railTrack?:error("Connected track is missing.");length=pathLength(track.points)}
  if(distance>length && index==routeIds.lastIndex && track.connectedTrackIds.isNotEmpty() && routeIds.size<128) {
   val nextId=track.connectedTrackIds[track.selectedBranch]
   routeIds=routeIds+nextId;distance-=length;index++;track=scene.find(nextId)?.railTrack?:error("Selected switch branch is missing.");length=pathLength(track.points)
  }
  val dwell=(state.dwellRemaining-deltaSeconds).coerceAtLeast(0f)
  val station=track.stations.withIndex().firstOrNull{(i,s)->s.distance>=distance && !(state.currentStationTrackIndex==index && state.currentStationIndex==i) && s.distance-distance<=max(0.5f,state.speed*deltaSeconds+0.5f)}?.value
  val signal=track.signals.firstOrNull{it.distance>=distance && it.distance-distance<=max(1f,state.speed*state.speed/(2f*state.serviceBrake)+2f)}
  val red=signal?.takeIf{it.aspect==RailSignalAspect.RED};val stop=min(station?.distance?:Float.POSITIVE_INFINITY,red?.distance?:Float.POSITIVE_INFINITY)-distance
  val limit=min(train.vehicle!!.maxSpeed,min(track.speedLimit,state.requestedSpeed))
  val brakeTarget=if(stop.isFinite())sqrt(max(0f,2f*state.serviceBrake*max(0f,stop-0.8f)))else limit
  val target=if(dwell>0f || red!=null && stop<=0.5f)0f else min(limit,brakeTarget)
  var speed=if(state.speed<target)min(target,state.speed+state.acceleration*deltaSeconds)else max(target,state.speed-state.serviceBrake*deltaSeconds)
  if(dwell>0f)speed=0f
  var nextDistance=distance+speed*deltaSeconds;var nextDwell=dwell;var stationIndex=state.currentStationIndex
  if(station!=null && stop<=1f && speed<=0.2f){nextDwell=4f;speed=0f;nextDistance=station.distance;stationIndex=track.stations.indexOf(station)}
  val next=state.copy(trackIds=routeIds,currentTrackIndex=index,distance=nextDistance,speed=speed,dwellRemaining=nextDwell,currentStationIndex=stationIndex,currentStationTrackIndex=if(stationIndex>=0)index else state.currentStationTrackIndex,stoppedBySignal=red!=null && speed<=0.01f)
  train.railTrain=next;place(scene,trainId,routeIds[index],nextDistance.coerceAtMost(length))
  train.vehicle=train.vehicle!!.copy(state=train.vehicle!!.state.copy(speed=speed,headingDegrees=train.transform.rotationDegrees.y,grounded=true));return next
 }
 fun length(scene:GameObjectScene,trackId:String)=pathLength(scene.find(trackId)?.railTrack?.points?:error("Rail track not found."))
 fun sample(points:List<Float3>,distance:Float):RailTrackSample {
  require(points.size>=2 && distance.isFinite());val dense=densify(points);val total=pathLength(dense);val d=distance.coerceIn(0f,total);var walked=0f
  for(i in 0 until dense.lastIndex){val a=dense[i];val b=dense[i+1];val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z;val len=sqrt(dx*dx+dy*dy+dz*dz)
   if(walked+len>=d || i==dense.lastIndex-1){val u=if(len>0.00001f)((d-walked)/len).coerceIn(0f,1f)else 0f
    return RailTrackSample(Float3(a.x+dx*u,a.y+dy*u,a.z+dz*u),Float3(dx/len.coerceAtLeast(0.00001f),dy/len.coerceAtLeast(0.00001f),dz/len.coerceAtLeast(0.00001f)),d,total)}
   walked+=len
  }
  return RailTrackSample(points.last(),Float3(0f,0f,1f),d,total)
 }
 private fun place(scene:GameObjectScene,trainId:String,trackId:String,distance:Float){
  val o=scene.find(trackId)?:error("Track missing.");val t=o.railTrack?:error("Track missing.");val s=sample(t.points,distance)
  val yaw=Math.toDegrees(atan2(s.tangent.x.toDouble(),s.tangent.z.toDouble())).toFloat();val p=o.transform.position;val train=scene.find(trainId)?:return
  train.transform=train.transform.copy(position=Float3(p.x+s.position.x,p.y+s.position.y+0.8f,p.z+s.position.z),rotationDegrees=Float3(0f,yaw,0f))
 }
 private fun pathLength(points:List<Float3>):Float=if(points.size<2)0f else densify(points).zipWithNext().sumOf{(a,b)->sqrt(((b.x-a.x).pow(2)+(b.y-a.y).pow(2)+(b.z-a.z).pow(2)).toDouble())}.toFloat()
 private fun densify(points:List<Float3>):List<Float3>{
  if(points.size==2)return points;val out=mutableListOf<Float3>()
  for(i in 0 until points.lastIndex){val p0=points[(i-1).coerceAtLeast(0)];val p1=points[i];val p2=points[i+1];val p3=points[(i+2).coerceAtMost(points.lastIndex)]
   for(step in 0 until 12){val t=step/12f;val t2=t*t;val t3=t2*t
    fun c(a:Float,b:Float,c:Float,d:Float)=0.5f*(2f*b+(-a+c)*t+(2f*a-5f*b+4f*c-d)*t2+(-a+3f*b-3f*c+d)*t3)
    out+=Float3(c(p0.x,p1.x,p2.x,p3.x),c(p0.y,p1.y,p2.y,p3.y),c(p0.z,p1.z,p2.z,p3.z))
   }
  }
  out+=points.last();return out
 }
}
