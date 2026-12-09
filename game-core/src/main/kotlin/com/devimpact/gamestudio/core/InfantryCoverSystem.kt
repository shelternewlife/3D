package com.devimpact.gamestudio.core
import kotlinx.serialization.Serializable
import kotlin.math.*
@Serializable enum class InfantryPosture { STANDING, CROUCHING, PRONE }
@Serializable data class InfantryCoverAssignment(val characterId:String,val coverObjectId:String,val position:Float3,val posture:InfantryPosture=InfantryPosture.CROUCHING,val originalScale:Float3=Float3(1f,1f,1f),val arrived:Boolean=false,val peeking:Boolean=false) {
 init { require(characterId.isNotBlank()&&coverObjectId.isNotBlank());require(listOf(position.x,position.y,position.z,originalScale.x,originalScale.y,originalScale.z).all{it.isFinite()}) }
}
@Serializable data class InfantryCoverSnapshot(val assignments:List<InfantryCoverAssignment> = emptyList()) { init { require(assignments.map{it.characterId}.distinct().size==assignments.size) } }
data class InfantryCoverAdvanceResult(val snapshot:InfantryCoverSnapshot,val events:List<String>)
/** Finds real solid scene colliders, moves soldiers behind them and applies crouch/prone exposure rules. */
class InfantryCoverSystem(initial:InfantryCoverSnapshot=InfantryCoverSnapshot()) {
 private val assignments=linkedMapOf<String,InfantryCoverAssignment>().apply{initial.assignments.forEach{put(it.characterId,it)}}
 fun assignment(characterId:String)=assignments[characterId]
 fun snapshot()=InfantryCoverSnapshot(assignments.values.toList())
 fun takeCover(scene:GameObjectScene,characterId:String,threatPosition:Float3,maximumDistance:Float=35f,posture:InfantryPosture=InfantryPosture.CROUCHING):InfantryCoverAssignment {
  require(listOf(threatPosition.x,threatPosition.y,threatPosition.z).all{it.isFinite()});require(maximumDistance.isFinite()&&maximumDistance in 1f..250f);require(posture!=InfantryPosture.STANDING)
  val soldier=scene.find(characterId)?:error("Soldier not found.");require(soldier.active&&soldier.character!=null)
  val origin=soldier.transform.position
  val candidate=scene.all().asSequence().filter{it.id!=characterId&&it.active&&it.type!=GameObjectType.CHARACTER&&it.collider?.let{c->c.enabled&&!c.isTrigger}==true}.mapNotNull{cover->
   val c=cover.collider!!;val hx=(if(c.shape==ColliderShape.SPHERE)c.radius else 0.5f)*cover.transform.scale.x
   val hz=(if(c.shape==ColliderShape.SPHERE)c.radius else 0.5f)*cover.transform.scale.z
   val hy=(if(c.shape==ColliderShape.SPHERE)c.radius else c.height*0.5f)*cover.transform.scale.y
   val dx=cover.transform.position.x-threatPosition.x;val dz=cover.transform.position.z-threatPosition.z;val len=sqrt(dx*dx+dz*dz)
   if(len<0.001f)return@mapNotNull null
   val ux=dx/len;val uz=dz/len;val extent=abs(ux)*hx+abs(uz)*hz
   val point=Float3(cover.transform.position.x+ux*(extent+soldier.character!!.radius+0.2f),origin.y,cover.transform.position.z+uz*(extent+soldier.character!!.radius+0.2f))
   val distance=distanceXZ(origin,point)
   if(distance>maximumDistance||distance<0.2f||!segmentIntersectsAabb(threatPosition,point,cover.transform.position,hx,hy,hz))return@mapNotNull null
   if(scene.environmentCollisionAt(point,Float3(soldier.character!!.radius,soldier.character!!.height*0.45f,soldier.character!!.radius)))return@mapNotNull null
   Triple(cover,point,distance)
  }.sortedWith(compareBy<Triple<GameObject,Float3,Float>>{it.third}.thenBy{it.first.id}).firstOrNull()?:error("No reachable solid cover blocks the threat.")
  assignments.remove(characterId)?.let{restorePosture(scene,it)}
  val result=InfantryCoverAssignment(characterId,candidate.first.id,candidate.second,posture,soldier.transform.scale,distanceXZ(origin,candidate.second)<0.15f)
  assignments[characterId]=result;if(result.arrived)applyPosture(scene,result);return result
 }
 fun setPosture(scene:GameObjectScene,characterId:String,posture:InfantryPosture):InfantryCoverAssignment {
  require(posture!=InfantryPosture.STANDING);val old=assignments[characterId]?:error("Soldier has no cover assignment.")
  val next=old.copy(posture=posture,peeking=false);assignments[characterId]=next;if(next.arrived)applyPosture(scene,next);return next
 }
 fun peek(scene:GameObjectScene,characterId:String):InfantryCoverAssignment {
  val old=assignments[characterId]?:error("Soldier has no cover assignment.");val next=old.copy(peeking=true);assignments[characterId]=next
  if(old.arrived)restorePosture(scene,old);return next
 }
 fun stopPeeking(scene:GameObjectScene,characterId:String):InfantryCoverAssignment {
  val old=assignments[characterId]?:error("Soldier has no cover assignment.");val next=old.copy(peeking=false);assignments[characterId]=next
  if(next.arrived)applyPosture(scene,next);return next
 }
 fun leaveCover(scene:GameObjectScene,characterId:String):Boolean {val old=assignments.remove(characterId)?:return false;restorePosture(scene,old);return true}
 fun advance(scene:GameObjectScene,deltaSeconds:Float):InfantryCoverAdvanceResult {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.25f);val events=mutableListOf<String>()
  assignments.values.toList().forEach{old->
   val soldier=scene.find(old.characterId);val cover=scene.find(old.coverObjectId)
   if(soldier==null||!soldier.active||soldier.character==null||cover==null||!cover.active||cover.collider?.let{it.enabled&&!it.isTrigger}!=true){
    if(soldier!=null)restorePosture(scene,old);assignments.remove(old.characterId);events.add("COVER_LOST:"+old.characterId);return@forEach
   }
   if(old.peeking)return@forEach
   val pos=soldier.transform.position;val dx=old.position.x-pos.x;val dz=old.position.z-pos.z;val distance=sqrt(dx*dx+dz*dz)
   if(distance>0.12f&&deltaSeconds>0f){
    val step=min(distance,soldier.character!!.moveSpeed*deltaSeconds);val next=Float3(pos.x+dx/distance*step,pos.y,pos.z+dz/distance*step)
    if(!scene.environmentCollisionAt(next,Float3(soldier.character!!.radius,soldier.character!!.height*0.45f,soldier.character!!.radius)))soldier.transform=soldier.transform.copy(position=next)
   }
   val arrived=distance<=0.12f||distance<=soldier.character!!.moveSpeed*deltaSeconds
   val updated=old.copy(arrived=arrived);assignments[old.characterId]=updated
   if(arrived&&!old.arrived){applyPosture(scene,updated);events.add("COVER_REACHED:"+old.characterId+":"+old.coverObjectId)}
  }
  return InfantryCoverAdvanceResult(snapshot(),events)
 }
 /** Protection factor for blast/area damage; direct shots are physically occluded by the solid collider. */
 fun incomingDamageMultiplier(scene:GameObjectScene,characterId:String,attackerPosition:Float3):Float {
  val a=assignments[characterId]?:return 1f;val soldier=scene.find(characterId)?:return 1f;val cover=scene.find(a.coverObjectId)?:return 1f
  if(a.peeking)return 0.85f;val c=cover.collider?:return 1f;if(!c.enabled||c.isTrigger)return 1f
  val hx=(if(c.shape==ColliderShape.SPHERE)c.radius else 0.5f)*cover.transform.scale.x;val hz=(if(c.shape==ColliderShape.SPHERE)c.radius else 0.5f)*cover.transform.scale.z
  val hy=(if(c.shape==ColliderShape.SPHERE)c.radius else c.height*0.5f)*cover.transform.scale.y
  if(!segmentIntersectsAabb(attackerPosition,soldier.transform.position,cover.transform.position,hx,hy,hz))return 1f
  return when(a.posture){InfantryPosture.STANDING->0.65f;InfantryPosture.CROUCHING->0.3f;InfantryPosture.PRONE->0.15f}
 }
 private fun applyPosture(scene:GameObjectScene,a:InfantryCoverAssignment){
  val o=scene.find(a.characterId)?:return;if(a.peeking)return
  val factor=when(a.posture){InfantryPosture.STANDING->1f;InfantryPosture.CROUCHING->0.68f;InfantryPosture.PRONE->0.38f}
  val scale=a.originalScale.copy(y=a.originalScale.y*factor);val shift=(a.originalScale.y-scale.y)*(o.character?.height?:1.8f)*0.5f
  o.transform=o.transform.copy(scale=scale,position=o.transform.position.copy(y=a.position.y+shift))
 }
 private fun restorePosture(scene:GameObjectScene,a:InfantryCoverAssignment){
  val o=scene.find(a.characterId)?:return;val shift=(a.originalScale.y-o.transform.scale.y)*(o.character?.height?:1.8f)*0.5f
  o.transform=o.transform.copy(scale=a.originalScale,position=o.transform.position.copy(y=o.transform.position.y-shift))
 }
 private fun distanceXZ(a:Float3,b:Float3):Float {val x=a.x-b.x;val z=a.z-b.z;return sqrt(x*x+z*z)}
 private fun segmentIntersectsAabb(a:Float3,b:Float3,c:Float3,hx:Float,hy:Float,hz:Float):Boolean {
  var loT=0f;var hiT=1f;val starts=floatArrayOf(a.x,a.y,a.z);val ends=floatArrayOf(b.x,b.y,b.z);val centers=floatArrayOf(c.x,c.y,c.z);val halves=floatArrayOf(hx,hy,hz)
  for(i in 0..2){val d=ends[i]-starts[i];val low=centers[i]-halves[i];val high=centers[i]+halves[i]
   if(abs(d)<0.000001f){if(starts[i]<low||starts[i]>high)return false}else{var t1=(low-starts[i])/d;var t2=(high-starts[i])/d;if(t1>t2){val swap=t1;t1=t2;t2=swap};loT=max(loT,t1);hiT=min(hiT,t2);if(loT>hiT)return false}
  };return hiT>=0f&&loT<=1f
 }
}
