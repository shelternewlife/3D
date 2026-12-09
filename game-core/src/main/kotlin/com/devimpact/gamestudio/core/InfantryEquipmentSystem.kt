package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable enum class InfantryEquipmentKind { HELMET, BODY_ARMOR, EYE_PROTECTION, NIGHT_VISION, BINOCULARS, RADIO, RADIO_JAMMER, CAMOUFLAGE }
@Serializable data class InfantryEquipmentItem(val kind:InfantryEquipmentKind,val protection:Float=0f,val visionMultiplier:Float=1f,val hearingMultiplier:Float=1f,val radioRange:Float=0f,val channel:String="command",val frequencyMHz:Float=150f,val transmitPower:Float=1f,val jammerRange:Float=0f) {
 init { require(protection.isFinite()&&protection in 0f..0.8f&&visionMultiplier.isFinite()&&visionMultiplier in 0.5f..4f&&hearingMultiplier.isFinite()&&hearingMultiplier in 0.25f..2f&&radioRange.isFinite()&&radioRange in 0f..5000f&&channel.isNotBlank()&&frequencyMHz.isFinite()&&frequencyMHz in 30f..6000f&&transmitPower.isFinite()&&transmitPower in 0f..100f&&jammerRange.isFinite()&&jammerRange in 0f..5000f) }
}
@Serializable data class InfantryEquipmentComponent(val items:List<InfantryEquipmentItem> = emptyList()) { init { require(items.map{it.kind}.distinct().size==items.size) } }
@Serializable data class InfantryEquipmentLoadout(val characterId:String,val items:List<InfantryEquipmentItem>,val visualObjectIds:List<String>) { init { require(characterId.isNotBlank()&&items.map{it.kind}.distinct().size==items.size) } }
@Serializable data class InfantryEquipmentSnapshot(val loadouts:List<InfantryEquipmentLoadout> = emptyList()) { init { require(loadouts.map{it.characterId}.distinct().size==loadouts.size) } }
data class InfantryPerception(val visible:Boolean,val audible:Boolean,val distance:Float,val visibilityScore:Float,val soundLevel:Float)
data class InfantryRadioMessage(val senderId:String,val receiverId:String,val channel:String,val text:String,val delivered:Boolean,val signalQuality:Float=1f,val interferenceSources:Int=0)

/** Wearable equipment drives actual combat protection, visual perception, hearing and radio communications. */
class InfantryEquipmentSystem(initial:InfantryEquipmentSnapshot=InfantryEquipmentSnapshot()) {
 private val loadouts=linkedMapOf<String,InfantryEquipmentLoadout>().apply{initial.loadouts.forEach{put(it.characterId,it)}}
 fun snapshot()=InfantryEquipmentSnapshot(loadouts.values.toList())
 fun hydrate(scene:GameObjectScene) { scene.all().filter{it.infantryEquipment!=null}.forEach{o->val visuals=scene.all().filter{it.parentId==o.id&&it.name.startsWith("gear-")}.map{it.id};loadouts[o.id]=InfantryEquipmentLoadout(o.id,o.infantryEquipment!!.items,visuals)} }
 fun hydrate(scene:GameObjectScene) { scene.all().filter{it.infantryEquipment!=null}.forEach{o->val component=o.infantryEquipment!!;loadouts[o.id]=InfantryEquipmentLoadout(o.id,component.items,loadouts[o.id]?.visualObjectIds.orEmpty().filter{scene.find(it)!=null})} }
 fun loadout(characterId:String)=loadouts[characterId]
 fun armorRating(characterId:String):Float {
  val items=loadouts[characterId]?.items.orEmpty()
  val helmet=items.firstOrNull{it.kind==InfantryEquipmentKind.HELMET}?.protection?:0f
  val vest=items.firstOrNull{it.kind==InfantryEquipmentKind.BODY_ARMOR}?.protection?:0f
  return ((vest*0.7f+helmet*0.3f)*100f).coerceIn(0f,80f)
 }
 fun equip(scene:GameObjectScene,characterId:String,item:InfantryEquipmentItem):InfantryEquipmentLoadout {
  val actor=scene.find(characterId)?:error("Character not found.");require(actor.active&&actor.character!=null&&actor.type==GameObjectType.CHARACTER)
  val old=loadouts[characterId]?:InfantryEquipmentLoadout(characterId,actor.infantryEquipment?.items.orEmpty(),emptyList())
  val retained=old.items.filterNot{it.kind==item.kind}
  old.visualObjectIds.filter{scene.find(it)?.name?.contains(item.kind.name.lowercase())==true}.forEach{scene.remove(it)}
  val visual=installVisual(scene,actor,item.kind)
  return old.copy(items=retained+item,visualObjectIds=old.visualObjectIds.filter{scene.find(it)!=null&&scene.find(it)?.name?.contains(item.kind.name.lowercase())!=true}+visual).also{loadouts[characterId]=it;actor.infantryEquipment=InfantryEquipmentComponent(it.items)}
 }
 fun unequip(scene:GameObjectScene,characterId:String,kind:InfantryEquipmentKind):InfantryEquipmentLoadout {
  val old=loadouts[characterId]?:error("No equipment loadout.")
  old.visualObjectIds.filter{scene.find(it)?.name?.contains(kind.name.lowercase())==true}.forEach{scene.remove(it)}
  return old.copy(items=old.items.filterNot{it.kind==kind},visualObjectIds=old.visualObjectIds.filter{scene.find(it)!=null&&scene.find(it)?.name?.contains(kind.name.lowercase())!=true}).also{loadouts[characterId]=it;scene.find(characterId)?.infantryEquipment=InfantryEquipmentComponent(it.items)}
 }
 fun damageAfterProtection(characterId:String,rawDamage:Float,damageType:String="ballistic"):Float {
  require(rawDamage.isFinite()&&rawDamage>=0f)
  val items=loadouts[characterId]?.items.orEmpty()
  val reduction=when(damageType.lowercase()) {
   "blast" -> (items.firstOrNull{it.kind==InfantryEquipmentKind.BODY_ARMOR}?.protection?:0f)*0.45f
   "head","headshot" -> items.firstOrNull{it.kind==InfantryEquipmentKind.HELMET}?.protection?:0f
   else -> items.firstOrNull{it.kind==InfantryEquipmentKind.BODY_ARMOR}?.protection?:0f
  }
  return rawDamage*(1f-reduction.coerceIn(0f,0.8f))
 }
 fun perceive(scene:GameObjectScene,observerId:String,targetId:String,ambientLight:Float=1f,targetNoise:Float=1f,movementSpeed:Float=0f,cover:InfantryCoverSystem?=null):InfantryPerception {
  require(ambientLight.isFinite()&&ambientLight in 0f..1f&&targetNoise.isFinite()&&targetNoise>=0f&&movementSpeed.isFinite()&&movementSpeed>=0f)
  val observer=scene.find(observerId)?:error("Observer missing.");val target=scene.find(targetId)?:error("Target missing.")
  val a=observer.transform.position;val b=target.transform.position;val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z
  val distance=sqrt(dx*dx+dy*dy+dz*dz);val items=loadouts[observerId]?.items.orEmpty()
  val optics=items.filter{it.kind==InfantryEquipmentKind.BINOCULARS||it.kind==InfantryEquipmentKind.EYE_PROTECTION}.fold(1f){v,i->v*i.visionMultiplier}
  val nightVision=items.any{it.kind==InfantryEquipmentKind.NIGHT_VISION}
  val maxRange=28f*optics*(if(nightVision)1.8f else 1f)
  val blocked=hasOccludingCollider(scene,a,b,observerId,targetId)
  val camouflage=loadouts[targetId]?.items?.firstOrNull{it.kind==InfantryEquipmentKind.CAMOUFLAGE}?.visionMultiplier?:1f
  val posture=cover?.assignment(targetId)?.let{when(it.posture){InfantryPosture.STANDING->1f;InfantryPosture.CROUCHING->0.72f;InfantryPosture.PRONE->0.48f}}?:1f
  val visibility=(1f-distance/(maxRange*camouflage.coerceAtLeast(0.5f))).coerceIn(0f,1f)*posture*(if(nightVision)1f else 0.08f+ambientLight*0.92f)
  val visible=observer.active&&target.active&&!blocked&&distance<=maxRange*camouflage&&visibility>=0.08f
  val hearing=items.firstOrNull{it.kind==InfantryEquipmentKind.HELMET}?.hearingMultiplier?:1f
  val acoustic=acousticTransmission(scene,a,b,observerId,targetId)
  val soundLevel=targetNoise*(0.35f+movementSpeed*0.22f)*acoustic/hearing
  val audible=observer.active&&target.active&&soundLevel>=0.08f&&distance<=42f*sqrt(soundLevel.coerceAtLeast(0f))
  return InfantryPerception(visible,audible,distance,visibility,soundLevel)
 }
 fun sendRadio(scene:GameObjectScene,senderId:String,receiverId:String,text:String):InfantryRadioMessage {
  require(text.isNotBlank()&&text.length<=500)
  val sender=loadouts[senderId]?.items?.firstOrNull{it.kind==InfantryEquipmentKind.RADIO}?:error("Sender has no radio.")
  val receiver=loadouts[receiverId]?.items?.firstOrNull{it.kind==InfantryEquipmentKind.RADIO}?:error("Receiver has no radio.")
  val a=scene.find(senderId)?:error("Sender missing.");val b=scene.find(receiverId)?:error("Receiver missing.")
  val range=minOf(sender.radioRange,receiver.radioRange)
  val separation=distance(a.transform.position,b.transform.position)
  val blockers=scene.all().count{o->o.active&&o.id!=senderId&&o.id!=receiverId&&o.parentId!=senderId&&o.parentId!=receiverId&&o.collider?.let{it.enabled&&!it.isTrigger}==true&&segmentBlocked(a.transform.position,b.transform.position,o.transform.position,0.8f)}
  val jammers=loadouts.values.flatMap{load->load.items.filter{it.kind==InfantryEquipmentKind.RADIO_JAMMER}.map{load.characterId to it}}.count{(id,j)->val jammer=scene.find(id);jammer!=null&&jammer.active&&distance(jammer.transform.position,a.transform.position)<=j.jammerRange&&abs(j.frequencyMHz-sender.frequencyMHz)<=maxOf(0.5f,j.transmitPower*0.15f)}
  val attenuation=(1f-separation/range.coerceAtLeast(1f)).coerceIn(0f,1f)*(1f-0.18f*blockers).coerceIn(0.05f,1f)*(1f-0.35f*jammers).coerceIn(0f,1f)
  val quality=attenuation*(sender.transmitPower/10f).coerceIn(0.1f,1f)
  val delivered=sender.channel==receiver.channel&&a.active&&b.active&&separation<=range&&quality>=0.12f
  return InfantryRadioMessage(senderId,receiverId,sender.channel,text,delivered,quality,jammers)
 }
 private fun installVisual(scene:GameObjectScene,actor:GameObject,kind:InfantryEquipmentKind):String {
  val shape=when(kind){InfantryEquipmentKind.HELMET,InfantryEquipmentKind.BINOCULARS->GameObjectType.SPHERE;InfantryEquipmentKind.RADIO,InfantryEquipmentKind.BODY_ARMOR,InfantryEquipmentKind.CAMOUFLAGE->GameObjectType.CUBE;else->GameObjectType.CYLINDER}
  val visual=scene.create(shape,"gear-${kind.name.lowercase()}-${actor.id}",actor.id);val h=actor.character?.height?:1.8f
  val (offset,scale,color)=when(kind){
   InfantryEquipmentKind.HELMET->Triple(Float3(0f,h*0.43f,0f),Float3(0.25f,0.18f,0.25f),Float3(0.22f,0.28f,0.18f))
   InfantryEquipmentKind.BODY_ARMOR->Triple(Float3(0f,h*0.02f,0f),Float3(0.27f,0.32f,0.17f),Float3(0.22f,0.25f,0.2f))
   InfantryEquipmentKind.EYE_PROTECTION->Triple(Float3(0f,h*0.29f,0.08f),Float3(0.2f,0.055f,0.07f),Float3(0.08f,0.12f,0.14f))
   InfantryEquipmentKind.NIGHT_VISION->Triple(Float3(0f,h*0.3f,0.1f),Float3(0.12f,0.08f,0.08f),Float3(0.12f,0.45f,0.22f))
   InfantryEquipmentKind.BINOCULARS->Triple(Float3(0f,h*0.24f,0.18f),Float3(0.18f,0.09f,0.1f),Float3(0.12f,0.16f,0.18f))
   InfantryEquipmentKind.RADIO,InfantryEquipmentKind.RADIO_JAMMER->Triple(Float3(0.2f,h*0.12f,0f),Float3(0.1f,0.2f,0.07f),if(kind==InfantryEquipmentKind.RADIO)Float3(0.16f,0.2f,0.16f) else Float3(0.65f,0.18f,0.12f))
   InfantryEquipmentKind.CAMOUFLAGE->Triple(Float3(0f,0f,0f),Float3(0.31f,0.42f,0.2f),Float3(0.18f,0.25f,0.16f))
  }
  visual.transform=ObjectTransform(position=offset,scale=scale);visual.material=MaterialComponent(color,0.05f,0.92f)
  visual.collider=ColliderComponent(ColliderShape.BOX,radius=0.1f,height=scale.y*2f,isTrigger=true)
  return visual.id
 }
 private fun acousticTransmission(scene:GameObjectScene,a:Float3,b:Float3,observerId:String,targetId:String):Float { val distance=distance(a,b);val blockers=scene.all().count{o->if(!o.active||o.id==observerId||o.id==targetId||o.parentId==observerId||o.parentId==targetId)return@count false;val c=o.collider?.takeIf{it.enabled&&!it.isTrigger}?:return@count false;val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z;val l=dx*dx+dy*dy+dz*dz;if(l<0.0001f)return@count false;val t=(((o.transform.position.x-a.x)*dx+(o.transform.position.y-a.y)*dy+(o.transform.position.z-a.z)*dz)/l).coerceIn(0f,1f);if(t<=0.02f||t>=0.98f)return@count false;val px=a.x+dx*t;val py=a.y+dy*t;val pz=a.z+dz*t;val radius=when(c.shape){ColliderShape.SPHERE->c.radius;ColliderShape.CAPSULE->c.radius+c.height*0.5f;ColliderShape.BOX->sqrt(o.transform.scale.x*o.transform.scale.x+o.transform.scale.y*o.transform.scale.y+o.transform.scale.z*o.transform.scale.z)*0.5f};val x=o.transform.position.x-px;val y=o.transform.position.y-py;val z=o.transform.position.z-pz;x*x+y*y+z*z<=radius*radius };return (1f/(1f+distance*distance*0.012f))*Math.pow(0.48,blockers.toDouble()).toFloat() }
 private fun hasOccludingCollider(scene:GameObjectScene,a:Float3,b:Float3,observerId:String,targetId:String):Boolean {
  val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z;val length2=dx*dx+dy*dy+dz*dz
  if(length2<0.0001f)return false
  return scene.all().any{o->
   if(!o.active||o.id==observerId||o.id==targetId||o.parentId==observerId||o.parentId==targetId)return@any false
   val c=o.collider?.takeIf{it.enabled&&!it.isTrigger}?:return@any false
   val ox=o.transform.position.x-a.x;val oy=o.transform.position.y-a.y;val oz=o.transform.position.z-a.z
   val t=((ox*dx+oy*dy+oz*dz)/length2).coerceIn(0f,1f);if(t<=0.02f||t>=0.98f)return@any false
   val px=a.x+dx*t;val py=a.y+dy*t;val pz=a.z+dz*t
   val radius=when(c.shape){ColliderShape.SPHERE->c.radius;ColliderShape.CAPSULE->c.radius+c.height*0.5f;ColliderShape.BOX->sqrt(o.transform.scale.x*o.transform.scale.x+o.transform.scale.y*o.transform.scale.y+o.transform.scale.z*o.transform.scale.z)*0.5f}
   val rx=o.transform.position.x-px;val ry=o.transform.position.y-py;val rz=o.transform.position.z-pz
   rx*rx+ry*ry+rz*rz<=radius*radius
  }
 }
 private fun segmentBlocked(a:Float3,b:Float3,p:Float3,radius:Float):Boolean { val d=Float3(b.x-a.x,b.y-a.y,b.z-a.z);val l=d.x*d.x+d.y*d.y+d.z*d.z;if(l<0.0001f)return false;val q=Float3(p.x-a.x,p.y-a.y,p.z-a.z);val t=((q.x*d.x+q.y*d.y+q.z*d.z)/l).coerceIn(0f,1f);val x=a.x+d.x*t-p.x;val y=a.y+d.y*t-p.y;val z=a.z+d.z*t-p.z;return x*x+y*y+z*z<=radius*radius }
 private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
