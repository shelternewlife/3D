package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable enum class DefenseTrapKind { PROXIMITY_MINE, PRESSURE_MINE, TRIPWIRE }
@Serializable enum class DefenseTrapStatus { ARMED, TRIGGERED, DISABLED, DESTROYED }
@Serializable data class DefenseTrapConfig(
 val id:String,val ownerTeamId:String,val kind:DefenseTrapKind,val position:Float3,
 val triggerRadius:Float=3f,val damage:Float=80f,val blastRadius:Float=4f,
 val tripwireEnd:Float3?=null,val rearmSeconds:Float=0f,val triggerOnce:Boolean=true
) {
 init {
  require(id.isNotBlank() && ownerTeamId.isNotBlank())
  require(listOf(position.x,position.y,position.z).all(Float::isFinite))
  require(triggerRadius.isFinite() && triggerRadius in 0.2f..100f)
  require(damage.isFinite() && damage>=0f && blastRadius.isFinite() && blastRadius in 0f..100f)
  require(rearmSeconds.isFinite() && rearmSeconds>=0f)
  if(kind==DefenseTrapKind.TRIPWIRE) requireNotNull(tripwireEnd)
 }
}
@Serializable data class DefenseTrapState(
 val id:String,val ownerTeamId:String,val kind:DefenseTrapKind,val rootObjectId:String,val triggerObjectId:String,
 val position:Float3,val triggerRadius:Float,val damage:Float,val blastRadius:Float,val tripwireEnd:Float3?,
 val rearmSeconds:Float,val triggerOnce:Boolean,val status:DefenseTrapStatus=DefenseTrapStatus.ARMED,
 val cooldownRemaining:Float=0f,val triggerCount:Int=0
)
@Serializable data class DefenseTrapEvent(val trapId:String,val type:String,val intruderId:String?=null,val damageApplied:Float=0f,val position:Float3,val message:String)
data class DefenseTrapUpdate(val traps:List<DefenseTrapState>,val events:List<DefenseTrapEvent>,val battle:WeaponBattleState)

object DefenseTrapSystem {
 fun install(scene:GameObjectScene,teams:TeamSystem,c:DefenseTrapConfig):DefenseTrapState {
  require(teams.team(c.ownerTeamId)!=null)
  require(scene.all().none{it.name==c.id})
  val root=scene.create(GameObjectType.EMPTY_PARENT,c.id); root.transform=ObjectTransform(position=c.position)
  val body=scene.create(if(c.kind==DefenseTrapKind.TRIPWIRE) GameObjectType.CYLINDER else GameObjectType.CUBE,c.id+"-body",root.id)
  body.transform=ObjectTransform(position=Float3(0f,-0.12f,0f),scale=if(c.kind==DefenseTrapKind.TRIPWIRE) Float3(0.12f,0.12f,0.12f) else Float3(0.55f,0.18f,0.55f))
  body.material=MaterialComponent(Float3(0.28f,0.3f,0.22f),0.65f,0.8f)
  body.collider=ColliderComponent(ColliderShape.BOX,isTrigger=true,radius=c.triggerRadius,height=0.3f)
  val trigger=scene.create(GameObjectType.SPHERE,c.id+"-trigger",root.id)
  trigger.transform=ObjectTransform(position=Float3(0f,0.15f,0f),scale=Float3(c.triggerRadius*2f,0.12f,c.triggerRadius*2f))
  trigger.material=MaterialComponent(Float3(0.9f,0.18f,0.05f),0f,1f,Float3(0.35f,0.04f,0.01f))
  trigger.collider=ColliderComponent(ColliderShape.SPHERE,isTrigger=true,radius=c.triggerRadius,height=0.3f)
  c.tripwireEnd?.let { end ->
   val dx=end.x-c.position.x; val dz=end.z-c.position.z; val len=sqrt(dx*dx+dz*dz).coerceAtLeast(0.01f)
   val wire=scene.create(GameObjectType.CYLINDER,c.id+"-wire",root.id)
   wire.transform=ObjectTransform(position=Float3(dx/2f,0.65f,dz/2f),rotationDegrees=Float3(90f,0f,-Math.toDegrees(kotlin.math.atan2(dz.toDouble(),dx.toDouble())).toFloat()),scale=Float3(0.025f,len/2f,0.025f))
   wire.material=MaterialComponent(Float3(0.9f,0.2f,0.08f),0.1f,0.45f)
  }
  teams.assign(scene,root.id,c.ownerTeamId)
  return DefenseTrapState(c.id,c.ownerTeamId,c.kind,root.id,trigger.id,c.position,c.triggerRadius,c.damage,c.blastRadius,c.tripwireEnd,c.rearmSeconds,c.triggerOnce)
 }
 fun update(scene:GameObjectScene,teams:TeamSystem,traps:List<DefenseTrapState>,previous:Map<String,Float3>,battle:WeaponBattleState,dt:Float):DefenseTrapUpdate {
  require(dt.isFinite() && dt in 0f..1f)
  var state=battle; val events=mutableListOf<DefenseTrapEvent>()
  val result=traps.map { initial ->
   var t=initial
   if(t.status==DefenseTrapStatus.DISABLED || t.status==DefenseTrapStatus.DESTROYED) return@map t
   if(t.status==DefenseTrapStatus.TRIGGERED) {
    val cd=(t.cooldownRemaining-dt).coerceAtLeast(0f); t=t.copy(cooldownRemaining=cd)
    if(cd<=0f && !t.triggerOnce && t.rearmSeconds>0f) t=t.copy(status=DefenseTrapStatus.ARMED) else return@map t
   }
   if(t.status!=DefenseTrapStatus.ARMED || scene.find(t.rootObjectId)?.active!=true) return@map t
   val target=scene.all().firstOrNull { o ->
    if(!o.active || !teams.areHostile(t.rootObjectId,o.id)) return@firstOrNull false
    when(t.kind) {
     DefenseTrapKind.PROXIMITY_MINE -> dist(o.transform.position,t.position)<=t.triggerRadius
     DefenseTrapKind.PRESSURE_MINE -> {
      val dx=o.transform.position.x-t.position.x; val dz=o.transform.position.z-t.position.z
      sqrt(dx*dx+dz*dz)<=t.triggerRadius && kotlin.math.abs(o.transform.position.y-t.position.y)<=0.65f
     }
     DefenseTrapKind.TRIPWIRE -> previous[o.id]?.let { crosses(it,o.transform.position,t.position,requireNotNull(t.tripwireEnd)) } ?: false
    }
   } ?: return@map t
   val victims=scene.all().filter { o ->
    o.active && teams.areHostile(t.rootObjectId,o.id) && o.id in state.health &&
    (if(t.blastRadius>0f) dist(o.transform.position,t.position)<=t.blastRadius else o.id==target.id)
   }
   var applied=0f
   victims.forEach { v ->
    val before=state.health[v.id]?.current ?: return@forEach
    state=WeaponSystem.applyDamage(scene,state,v.id,t.damage,WeaponDamageType.EXPLOSIVE)
    applied+=before-(state.health[v.id]?.current ?: before)
   }
   scene.find(t.rootObjectId)?.active=false
   events+=DefenseTrapEvent(t.id,"TRIGGERED",target.id,applied,target.transform.position,"Hostile triggered "+t.kind.name)
   t.copy(status=DefenseTrapStatus.TRIGGERED,cooldownRemaining=t.rearmSeconds,triggerCount=t.triggerCount+1)
  }
  return DefenseTrapUpdate(result,events,state)
 }
 fun setEnabled(scene:GameObjectScene,t:DefenseTrapState,enabled:Boolean):DefenseTrapState {
  scene.find(t.rootObjectId)?.active=enabled
  return t.copy(status=if(enabled) DefenseTrapStatus.ARMED else DefenseTrapStatus.DISABLED,cooldownRemaining=0f)
 }
 fun destroy(scene:GameObjectScene,t:DefenseTrapState):DefenseTrapState { scene.find(t.rootObjectId)?.active=false; return t.copy(status=DefenseTrapStatus.DESTROYED) }
 private fun dist(a:Float3,b:Float3):Float { val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z) }
 private fun orient(a:Float3,b:Float3,c:Float3)=(b.x-a.x)*(c.z-a.z)-(b.z-a.z)*(c.x-a.x)
 private fun crosses(a:Float3,b:Float3,c:Float3,d:Float3):Boolean { val x=orient(a,b,c);val y=orient(a,b,d);val z=orient(c,d,a);val w=orient(c,d,b);return x*y<=0f && z*w<=0f }
}

@Serializable data class DefenseIntrusionConfig(val id:String,val teamId:String,val perimeter:List<Float3>,val alarmRange:Float=0f,val minimumMovementSpeed:Float=0.15f) {
 init { require(id.isNotBlank()&&teamId.isNotBlank()&&perimeter.size>=3);require(alarmRange.isFinite()&&alarmRange>=0f&&minimumMovementSpeed.isFinite()&&minimumMovementSpeed>=0f) }
}
@Serializable data class DefenseIntrusionState(val id:String,val teamId:String,val perimeter:List<Float3>,val rootObjectId:String,val alarmObjectId:String,val alarmRange:Float,val minimumMovementSpeed:Float,val enabled:Boolean=true,val intruderIds:Set<String> = emptySet(),val elapsedSeconds:Float=0f)
@Serializable data class DefenseIntrusionEvent(val systemId:String,val intruderId:String,val position:Float3,val type:String,val message:String)
data class DefenseIntrusionUpdate(val state:DefenseIntrusionState,val events:List<DefenseIntrusionEvent>)

object DefenseIntrusionSystem {
 fun install(scene:GameObjectScene,teams:TeamSystem,c:DefenseIntrusionConfig):DefenseIntrusionState {
  require(teams.team(c.teamId)!=null)
  val root=scene.create(GameObjectType.EMPTY_PARENT,c.id+"-perimeter")
  val alarm=scene.create(GameObjectType.LIGHT,c.id+"-alarm",root.id)
  alarm.transform=ObjectTransform(position=c.perimeter.first())
  alarm.light=LightComponent(kind="POINT",color=Float3(1f,0.03f,0.01f),intensity=0f,range=24f,enabled=false)
  c.perimeter.indices.forEach { i ->
   val a=c.perimeter[i];val b=c.perimeter[(i+1)%c.perimeter.size];val dx=b.x-a.x;val dz=b.z-a.z
   val edge=scene.create(GameObjectType.CYLINDER,c.id+"-boundary-"+i,root.id)
   edge.transform=ObjectTransform(position=Float3((a.x+b.x)/2f,(a.y+b.y)/2f,(a.z+b.z)/2f),rotationDegrees=Float3(90f,0f,-Math.toDegrees(kotlin.math.atan2(dz.toDouble(),dx.toDouble())).toFloat()),scale=Float3(0.035f,sqrt(dx*dx+dz*dz)/2f,0.035f))
   edge.material=MaterialComponent(Float3(0.85f,0.12f,0.06f),0f,0.8f,Float3(0.3f,0.02f,0f))
  }
  teams.assign(scene,root.id,c.teamId)
  return DefenseIntrusionState(c.id,c.teamId,c.perimeter,root.id,alarm.id,c.alarmRange,c.minimumMovementSpeed)
 }
 fun update(scene:GameObjectScene,teams:TeamSystem,s:DefenseIntrusionState,previous:Map<String,Float3>,dt:Float):DefenseIntrusionUpdate {
  require(dt.isFinite()&&dt in 0f..1f)
  if(!s.enabled) return DefenseIntrusionUpdate(s.copy(intruderIds=emptySet()),emptyList())
  val events=mutableListOf<DefenseIntrusionEvent>();val present=mutableSetOf<String>()
  scene.all().forEach { o ->
   if(!o.active||!teams.areHostile(s.rootObjectId,o.id)) return@forEach
   val p=previous[o.id]?:return@forEach
   val dx=o.transform.position.x-p.x;val dy=o.transform.position.y-p.y;val dz=o.transform.position.z-p.z
   val speed=if(dt>0f) sqrt(dx*dx+dy*dy+dz*dz)/dt else 0f
   if(speed<s.minimumMovementSpeed) return@forEach
   val crossed=inside(o.transform.position,s.perimeter)!=inside(p,s.perimeter)
   val nearby=s.alarmRange>0f && edgeDistance(o.transform.position,s.perimeter)<=s.alarmRange
   if(crossed||nearby) { present+=o.id;if(o.id !in s.intruderIds) events+=DefenseIntrusionEvent(s.id,o.id,o.transform.position,if(crossed)"PERIMETER_BREACH" else "MOTION_INTRUSION",if(crossed)"Hostile crossed protected perimeter" else "Hostile motion detected near perimeter") }
  }
  scene.find(s.alarmObjectId)?.let { a -> a.light=a.light?.copy(enabled=present.isNotEmpty(),intensity=if(present.isNotEmpty())8f else 0f) }
  return DefenseIntrusionUpdate(s.copy(intruderIds=present,elapsedSeconds=s.elapsedSeconds+dt),events)
 }
 fun setEnabled(scene:GameObjectScene,s:DefenseIntrusionState,enabled:Boolean):DefenseIntrusionState {
  scene.find(s.alarmObjectId)?.let { a -> a.light=a.light?.copy(enabled=enabled&&s.intruderIds.isNotEmpty()) }
  return s.copy(enabled=enabled,intruderIds=if(enabled)s.intruderIds else emptySet())
 }
 private fun inside(p:Float3,poly:List<Float3>):Boolean {
  var result=false;var j=poly.lastIndex
  for(i in poly.indices) { val a=poly[i];val b=poly[j];if((a.z>p.z)!=(b.z>p.z)&&p.x<(b.x-a.x)*(p.z-a.z)/(b.z-a.z)+a.x)result=!result;j=i }
  return result
 }
 private fun edgeDistance(p:Float3,poly:List<Float3>):Float=poly.indices.minOf { i ->
  val a=poly[i];val b=poly[(i+1)%poly.size];val x=b.x-a.x;val z=b.z-a.z
  val t=(((p.x-a.x)*x+(p.z-a.z)*z)/(x*x+z*z).coerceAtLeast(0.0001f)).coerceIn(0f,1f)
  val dx=p.x-a.x-t*x;val dz=p.z-a.z-t*z;sqrt(dx*dx+dz*dz)
 }
}
