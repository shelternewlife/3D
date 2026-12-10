package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt
import kotlin.math.abs
import kotlin.math.atan2

@Serializable enum class InfantryEquipmentKind {
    HELMET, BODY_ARMOR, EYE_PROTECTION, NIGHT_VISION, BINOCULARS, RADIO, RADIO_JAMMER, CAMOUFLAGE,
    HEADLAMP, RESPIRATOR, GLOVES, BOOTS, BACKPACK, COMPASS, GPS, RANGEFINDER, MAP_CASE,
    MULTITOOL, REPAIR_KIT, MEDICAL_KIT, DETECTOR, ROPE, CLIMBING_HARNESS, BREACH_TOOL
}
@Serializable enum class InfantryEquipmentSlot { HEAD, BODY, HANDS, BACK, SPECIAL }
@Serializable enum class InfantryEquipmentRarity { COMMON, RARE, EPIC, LEGENDARY }

val InfantryEquipmentKind.slot: InfantryEquipmentSlot get() = when(this) {
    InfantryEquipmentKind.HELMET, InfantryEquipmentKind.EYE_PROTECTION, InfantryEquipmentKind.NIGHT_VISION, InfantryEquipmentKind.HEADLAMP, InfantryEquipmentKind.RESPIRATOR, InfantryEquipmentKind.BINOCULARS -> InfantryEquipmentSlot.HEAD
    InfantryEquipmentKind.BODY_ARMOR, InfantryEquipmentKind.CAMOUFLAGE, InfantryEquipmentKind.BOOTS -> InfantryEquipmentSlot.BODY
    InfantryEquipmentKind.GLOVES, InfantryEquipmentKind.MULTITOOL, InfantryEquipmentKind.REPAIR_KIT, InfantryEquipmentKind.BREACH_TOOL -> InfantryEquipmentSlot.HANDS
    InfantryEquipmentKind.BACKPACK, InfantryEquipmentKind.RADIO, InfantryEquipmentKind.MAP_CASE, InfantryEquipmentKind.ROPE -> InfantryEquipmentSlot.BACK
    InfantryEquipmentKind.RADIO_JAMMER, InfantryEquipmentKind.COMPASS, InfantryEquipmentKind.GPS, InfantryEquipmentKind.RANGEFINDER, InfantryEquipmentKind.MEDICAL_KIT, InfantryEquipmentKind.DETECTOR, InfantryEquipmentKind.CLIMBING_HARNESS -> InfantryEquipmentSlot.SPECIAL
}
@Serializable data class InfantryEquipmentItem(
    val kind:InfantryEquipmentKind,
    val protection:Float=0f,
    val visionMultiplier:Float=1f,
    val hearingMultiplier:Float=1f,
    val radioRange:Float=0f,
    val channel:String="command",
    val frequencyMHz:Float=150f,
    val transmitPower:Float=1f,
    val jammerRange:Float=0f,
    val rarity:InfantryEquipmentRarity=InfantryEquipmentRarity.COMMON,
    val durability:Float=100f,
    val maxDurability:Float=100f,
    val slot:InfantryEquipmentSlot=kind.slot
) {
 init {
  require(protection.isFinite()&&protection in 0f..0.8f&&visionMultiplier.isFinite()&&visionMultiplier in 0.5f..4f&&hearingMultiplier.isFinite()&&hearingMultiplier in 0.25f..2f)
  require(radioRange.isFinite()&&radioRange in 0f..5000f&&channel.isNotBlank()&&frequencyMHz.isFinite()&&frequencyMHz in 30f..6000f&&transmitPower.isFinite()&&transmitPower in 0f..100f&&jammerRange.isFinite()&&jammerRange in 0f..5000f)
  require(durability.isFinite()&&maxDurability.isFinite()&&maxDurability in 1f..10000f&&durability in 0f..maxDurability&&slot==kind.slot)
 }
 val condition:Float get()=durability/maxDurability
 val broken:Boolean get()=durability<=0.001f
}
@Serializable data class InfantryEquipmentComponent(val items:List<InfantryEquipmentItem> = emptyList()) {
 init { require(items.map{it.slot}.distinct().size==items.size) }
}
@Serializable data class InfantryEquipmentLoadout(val characterId:String,val items:List<InfantryEquipmentItem>,val visualObjectIds:List<String>) {
 init { require(characterId.isNotBlank()&&items.map{it.slot}.distinct().size==items.size) }
}
@Serializable data class InfantryEquipmentSnapshot(val loadouts:List<InfantryEquipmentLoadout> = emptyList()) {
 init { require(loadouts.map{it.characterId}.distinct().size==loadouts.size) }
}
data class InfantryPerception(val visible:Boolean,val audible:Boolean,val distance:Float,val visibilityScore:Float,val soundLevel:Float)
data class InfantryRadioMessage(val senderId:String,val receiverId:String,val channel:String,val text:String,val delivered:Boolean,val signalQuality:Float=1f,val interferenceSources:Int=0)
data class InfantryNavigationReading(val targetId:String,val distanceMeters:Float,val bearingDegrees:Float,val targetPosition:Float3,val source:String)
data class InfantryDetectionContact(val objectId:String,val name:String,val distanceMeters:Float)

/** Slot-based equipment with persisted item condition, rarity, real wear, breakage and service operations. */
class InfantryEquipmentSystem(initial:InfantryEquipmentSnapshot=InfantryEquipmentSnapshot()) {
 private val loadouts=linkedMapOf<String,InfantryEquipmentLoadout>().apply{initial.loadouts.forEach{put(it.characterId,it)}}
 fun snapshot()=InfantryEquipmentSnapshot(loadouts.values.toList())
 fun hydrate(scene:GameObjectScene) { scene.all().filter{it.infantryEquipment!=null}.forEach{o->val c=o.infantryEquipment!!;loadouts[o.id]=InfantryEquipmentLoadout(o.id,c.items,loadouts[o.id]?.visualObjectIds.orEmpty().filter{scene.find(it)!=null})} }
 fun loadout(characterId:String)=loadouts[characterId]
 fun armorRating(characterId:String):Float {
  val items=usable(characterId)
  val helmet=items.firstOrNull{it.kind==InfantryEquipmentKind.HELMET}?.let{it.protection*it.condition*rarityFactor(it.rarity)}?:0f
  val vest=items.firstOrNull{it.kind==InfantryEquipmentKind.BODY_ARMOR}?.let{it.protection*it.condition}?:0f
  return (vest*0.7f+helmet*0.3f).coerceIn(0f,0.8f)
 }
 fun equip(scene:GameObjectScene,characterId:String,item:InfantryEquipmentItem):InfantryEquipmentLoadout {
  val actor=scene.find(characterId)?:error("Character not found.")
  require(actor.active&&actor.character!=null&&actor.type==GameObjectType.CHARACTER)
  val old=loadouts[characterId]?:InfantryEquipmentLoadout(characterId,actor.infantryEquipment?.items.orEmpty(),emptyList())
  val replaced=old.items.firstOrNull{it.slot==item.slot}
  old.visualObjectIds.filter{id->scene.find(id)?.name?.contains(replaced?.kind?.name?.lowercase().orEmpty())==true}.forEach{scene.remove(it)}
  if(replaced!=null) scene.all().filter{it.parentId==characterId&&it.name.contains("gear-"+replaced.kind.name.lowercase())}.forEach{scene.remove(it.id)}
  val retained=old.items.filterNot{it.slot==item.slot}
  val visual=installVisual(scene,actor,item.kind)
  val next=old.copy(items=retained+item,visualObjectIds=old.visualObjectIds.filter{scene.find(it)!=null}+visual)
  return persist(actor,next)
 }
 fun unequip(scene:GameObjectScene,characterId:String,kind:InfantryEquipmentKind):InfantryEquipmentLoadout {
  val old=loadouts[characterId]?:error("No equipment loadout.")
  old.visualObjectIds.filter{scene.find(it)?.name?.contains(kind.name.lowercase())==true}.forEach{scene.remove(it)}
  scene.all().filter{it.parentId==characterId&&it.name.contains("gear-"+kind.name.lowercase())}.forEach{scene.remove(it.id)}
  return persist(scene.find(characterId)?:error("Character missing."),old.copy(items=old.items.filterNot{it.kind==kind},visualObjectIds=old.visualObjectIds.filter{scene.find(it)!=null&&scene.find(it)?.name?.contains(kind.name.lowercase())!=true}))
 }
 /** Consume durability from a concrete equipped item; reaching zero disables its effects. */
 fun consumeDurability(scene:GameObjectScene,characterId:String,kind:InfantryEquipmentKind,amount:Float):InfantryEquipmentItem {
  require(amount.isFinite()&&amount>0f)
  val actor=scene.find(characterId)?:error("Character missing.")
  val old=loadouts[characterId]?:error("No loadout.")
  val item=old.items.firstOrNull{it.kind==kind}?:error("Item is not equipped.")
  val worn=item.copy(durability=(item.durability-amount).coerceAtLeast(0f))
  persist(actor,old.copy(items=old.items.map{if(it.kind==kind)worn else it}))
  return worn
 }
 /** Workshop repair restores condition; broken items need a repair kit or service action. */
 fun repair(scene:GameObjectScene,characterId:String,kind:InfantryEquipmentKind,amount:Float):InfantryEquipmentItem {
  require(amount.isFinite()&&amount>0f)
  val actor=scene.find(characterId)?:error("Character missing.")
  val old=loadouts[characterId]?:error("No loadout.")
  val item=old.items.firstOrNull{it.kind==kind}?:error("Item is not equipped.")
  val fixed=item.copy(durability=(item.durability+amount).coerceAtMost(item.maxDurability))
  persist(actor,old.copy(items=old.items.map{if(it.kind==kind)fixed else it}))
  return fixed
 }
 fun maintain(scene:GameObjectScene,characterId:String,kind:InfantryEquipmentKind):InfantryEquipmentItem {
  val item=loadout(characterId)?.items?.firstOrNull{it.kind==kind}?:error("Item is not equipped.")
  require(!item.broken) { "A broken item must be repaired before maintenance." }
  return repair(scene,characterId,kind,item.maxDurability*0.15f)
 }
 /** Replacement is an atomic slot swap; the previous item is returned for inventory handling. */
 fun replace(scene:GameObjectScene,characterId:String,item:InfantryEquipmentItem):InfantryEquipmentItem? {
  val previous=loadout(characterId)?.items?.firstOrNull{it.slot==item.slot}
  equip(scene,characterId,item)
  return previous
 }
 fun navigationReading(scene:GameObjectScene,characterId:String,targetId:String):InfantryNavigationReading {
  val tools=usable(characterId);val gps=tools.firstOrNull{it.kind==InfantryEquipmentKind.GPS};val compass=tools.firstOrNull{it.kind==InfantryEquipmentKind.COMPASS};val rangefinder=tools.firstOrNull{it.kind==InfantryEquipmentKind.RANGEFINDER};require(gps!=null||compass!=null||rangefinder!=null) { "Equip a GPS, compass or rangefinder to navigate." }
  val actor=scene.find(characterId)?:error("Navigator missing.");val target=scene.find(targetId)?:error("Target missing.");val dx=target.transform.position.x-actor.transform.position.x;val dz=target.transform.position.z-actor.transform.position.z
  val bearing=(Math.toDegrees(atan2(dx.toDouble(),dz.toDouble()))+360.0)%360.0
  val distance=sqrt(dx*dx+dz*dz+(target.transform.position.y-actor.transform.position.y)*(target.transform.position.y-actor.transform.position.y))
  val source=when { gps!=null->"GPS";compass!=null->"COMPASS";else->"RANGEFINDER" }
  val used=when { gps!=null->gps;compass!=null->compass;else->rangefinder!! };consumeDurability(scene,characterId,used.kind,0.02f)
  return InfantryNavigationReading(targetId,distance,bearing.toFloat(),target.transform.position,source)
 }
 fun damageAfterProtection(characterId:String,rawDamage:Float,damageType:String="ballistic"):Float {
  require(rawDamage.isFinite()&&rawDamage>=0f)
  val items=usable(characterId)
  val kind=if(damageType.equals("head",true)||damageType.equals("headshot",true))InfantryEquipmentKind.HELMET else InfantryEquipmentKind.BODY_ARMOR
  val reduction=if(damageType.equals("blast",true))(items.firstOrNull{it.kind==InfantryEquipmentKind.BODY_ARMOR}?.let{it.protection*it.condition}?:0f)*0.45f else items.firstOrNull{it.kind==kind}?.let{it.protection*it.condition}?:0f
  val absorbed=rawDamage*reduction.coerceIn(0f,0.8f)
  val protective=items.firstOrNull{it.kind==kind}
  if(protective!=null&&absorbed>0f) { /* caller can persist wear through applyImpact */ }
  return rawDamage-absorbed
 }
 fun applyImpact(scene:GameObjectScene,characterId:String,rawDamage:Float,damageType:String="ballistic"):Float {
  val result=damageAfterProtection(characterId,rawDamage,damageType)
  val kind=if(damageType.equals("head",true)||damageType.equals("headshot",true))InfantryEquipmentKind.HELMET else InfantryEquipmentKind.BODY_ARMOR
  val item=loadout(characterId)?.items?.firstOrNull{it.kind==kind}
  if(item!=null&&result<rawDamage)consumeDurability(scene,characterId,kind,(rawDamage-result)*0.35f)
  return result
 }
 fun perceive(scene:GameObjectScene,observerId:String,targetId:String,ambientLight:Float=1f,targetNoise:Float=1f,movementSpeed:Float=0f,cover:InfantryCoverSystem?=null):InfantryPerception {
  require(ambientLight.isFinite()&&ambientLight in 0f..1f&&targetNoise.isFinite()&&targetNoise>=0f&&movementSpeed.isFinite()&&movementSpeed>=0f)
  val observer=scene.find(observerId)?:error("Observer missing.");val target=scene.find(targetId)?:error("Target missing.")
  val a=observer.transform.position;val b=target.transform.position;val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z
  val distance=sqrt(dx*dx+dy*dy+dz*dz);val items=usable(observerId)
  val optics=items.filter{it.kind in setOf(InfantryEquipmentKind.BINOCULARS,InfantryEquipmentKind.EYE_PROTECTION,InfantryEquipmentKind.RANGEFINDER)}.fold(1f){v,i->v*(1f+(i.visionMultiplier-1f)*i.condition)*rarityFactor(i.rarity)}
  val nightVision=items.any{it.kind==InfantryEquipmentKind.NIGHT_VISION}
  val maxRange=28f*optics*(if(nightVision)1.8f else 1f)
  val blocked=hasOccludingCollider(scene,a,b,observerId,targetId)
  val camouflage=usable(targetId).firstOrNull{it.kind==InfantryEquipmentKind.CAMOUFLAGE}?.let{1f+(it.visionMultiplier-1f)*it.condition}?:1f
  val posture=cover?.assignment(targetId)?.let{when(it.posture){InfantryPosture.STANDING->1f;InfantryPosture.CROUCHING->0.72f;InfantryPosture.PRONE->0.48f}}?:1f
  val visibility=(1f-distance/(maxRange*camouflage.coerceAtLeast(0.5f))).coerceIn(0f,1f)*posture*(if(nightVision)1f else 0.08f+ambientLight*0.92f)
  val visible=observer.active&&target.active&&!blocked&&distance<=maxRange*camouflage&&visibility>=0.08f
  val hearing=items.firstOrNull{it.kind==InfantryEquipmentKind.HELMET}?.let{1f+(it.hearingMultiplier-1f)*it.condition}?:1f
  val acoustic=acousticTransmission(scene,a,b,observerId,targetId)
  val stealth=target.fieldStealth;val soundLevel=targetNoise*(0.35f+movementSpeed*0.22f)*acoustic/hearing*(stealth?.noiseSignature?:1f)*(stealth?.movementNoise?:1f)
  val audible=observer.active&&target.active&&soundLevel>=0.08f&&distance<=42f*sqrt(soundLevel.coerceAtLeast(0f))
  if(items.any{it.kind in setOf(InfantryEquipmentKind.BINOCULARS,InfantryEquipmentKind.RANGEFINDER,InfantryEquipmentKind.NIGHT_VISION)}) {
   val used=items.firstOrNull{it.kind in setOf(InfantryEquipmentKind.BINOCULARS,InfantryEquipmentKind.RANGEFINDER,InfantryEquipmentKind.NIGHT_VISION)}
   if(used!=null) consumeDurability(scene,observerId,used.kind,0.015f)
  }
  return InfantryPerception(visible,audible,distance,visibility,soundLevel)
 }
 fun sendRadio(scene:GameObjectScene,senderId:String,receiverId:String,text:String):InfantryRadioMessage {
  require(text.isNotBlank()&&text.length<=500)
  val sender=usable(senderId).firstOrNull{it.kind==InfantryEquipmentKind.RADIO}?:error("Sender has no working radio.")
  val receiver=usable(receiverId).firstOrNull{it.kind==InfantryEquipmentKind.RADIO}?:error("Receiver has no working radio.")
  val a=scene.find(senderId)?:error("Sender missing.");val b=scene.find(receiverId)?:error("Receiver missing.")
  val range=minOf(sender.radioRange,receiver.radioRange);val separation=distance(a.transform.position,b.transform.position)
  val blockers=scene.all().count{o->o.active&&o.id!=senderId&&o.id!=receiverId&&o.parentId!=senderId&&o.parentId!=receiverId&&o.collider?.let{it.enabled&&!it.isTrigger}==true&&segmentBlocked(a.transform.position,b.transform.position,o.transform.position,0.8f)}
  val jammers=loadouts.values.flatMap{load->load.items.filter{it.kind==InfantryEquipmentKind.RADIO_JAMMER&&!it.broken}.map{load.characterId to it}}.count{(id,j)->val jammer=scene.find(id);jammer!=null&&jammer.active&&distance(jammer.transform.position,a.transform.position)<=j.jammerRange*j.condition&&abs(j.frequencyMHz-sender.frequencyMHz)<=maxOf(0.5f,j.transmitPower*0.15f)*j.condition*rarityFactor(j.rarity)}
  val attenuation=(1f-separation/range.coerceAtLeast(1f)).coerceIn(0f,1f)*(1f-0.18f*blockers).coerceIn(0.05f,1f)*(1f-0.35f*jammers).coerceIn(0f,1f)
  val quality=attenuation*(sender.transmitPower/10f).coerceIn(0.1f,1f)*sender.condition*receiver.condition*rarityFactor(sender.rarity)*rarityFactor(receiver.rarity)
  val delivered=sender.channel==receiver.channel&&a.active&&b.active&&separation<=range&&quality>=0.12f
  consumeDurability(scene,senderId,InfantryEquipmentKind.RADIO,0.03f)
  consumeDurability(scene,receiverId,InfantryEquipmentKind.RADIO,0.01f)
  return InfantryRadioMessage(senderId,receiverId,sender.channel,text,delivered,quality,jammers)
 }

 fun backpackCapacityBonusKg(characterId:String):Float = usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.BACKPACK}?.let{12f*it.condition*rarityFactor(it.rarity)}?:0f
 fun applyBackpackCapacity(inventory:InventoryCapacitySystem,characterId:String):CarryResult =
  inventory.setCapacityBonus(characterId,backpackCapacityBonusKg(characterId))
 fun bootMovementMultiplier(characterId:String):Float = usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.BOOTS}?.let{1f+0.12f*it.condition*rarityFactor(it.rarity)}?:1f
 fun headlampRadiusMeters(characterId:String):Float = usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.HEADLAMP}?.let{18f*it.condition*rarityFactor(it.rarity)}?:0f
 fun respiratorExposureMultiplier(characterId:String):Float = usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.RESPIRATOR}?.let{1f-0.75f*it.condition*rarityFactor(it.rarity)}?.coerceIn(0.1f,1f)?:1f
 fun handToolEfficiency(characterId:String):Float = usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.GLOVES}?.let{1f+0.1f*it.condition*rarityFactor(it.rarity)}?:1f
 fun climbingSafetyMultiplier(characterId:String):Float {
  val harness=usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.CLIMBING_HARNESS}?:return 1f
  val rope=usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.ROPE}?:return 1f
  return (1f+0.65f*harness.condition*rope.condition).coerceAtMost(1.65f)
 }
 fun detectNearby(scene:GameObjectScene,characterId:String,radius:Float=45f):List<InfantryDetectionContact> {
  require(radius.isFinite()&&radius in 1f..500f)
  val detector=usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.DETECTOR}?:error("Equip a working detector.")
  val origin=scene.find(characterId)?:error("Detector carrier missing.")
  val contacts=scene.all().filter{it.active&&it.id!=characterId}.mapNotNull{o->
   val d=distance(origin.transform.position,o.transform.position)
   if(d<=radius*detector.condition*rarityFactor(detector.rarity)) InfantryDetectionContact(o.id,o.name,d) else null
  }.sortedBy{it.distanceMeters}
  consumeDurability(scene,characterId,InfantryEquipmentKind.DETECTOR,0.08f)
  return contacts
 }
 fun repairWithKit(scene:GameObjectScene,characterId:String,targetKind:InfantryEquipmentKind,amount:Float=30f):InfantryEquipmentItem {
  require(targetKind!=InfantryEquipmentKind.REPAIR_KIT&&targetKind!=InfantryEquipmentKind.MULTITOOL)
  val kit=usable(characterId).firstOrNull{it.kind==InfantryEquipmentKind.REPAIR_KIT||it.kind==InfantryEquipmentKind.MULTITOOL}?:error("Equip a working repair kit or multitool.")
  val repaired=repair(scene,characterId,targetKind,amount*handToolEfficiency(characterId))
  consumeDurability(scene,characterId,kit.kind,5f)
  return repaired
 }
 fun useMedicalKit(scene:GameObjectScene,carrierId:String,targetState:CharacterHealthState,injuryId:String?=null):HealthUpdate {
  val kit=usable(carrierId).firstOrNull{it.kind==InfantryEquipmentKind.MEDICAL_KIT}?:error("Equip a working medical kit.")
  val result=if(injuryId!=null) HealthInjuryDiseaseSystem.treatInjury(targetState,injuryId,20f*kit.condition) else HealthInjuryDiseaseSystem.restoreHealth(targetState,12f*kit.condition)
  consumeDurability(scene,carrierId,InfantryEquipmentKind.MEDICAL_KIT,8f)
  return result
 }

 private fun usable(characterId:String)=loadouts[characterId]?.items.orEmpty().filter{!it.broken}
 private fun rarityFactor(r:InfantryEquipmentRarity)=when(r){InfantryEquipmentRarity.COMMON->1f;InfantryEquipmentRarity.RARE->1.05f;InfantryEquipmentRarity.EPIC->1.1f;InfantryEquipmentRarity.LEGENDARY->1.15f}
 private fun persist(actor:GameObject,next:InfantryEquipmentLoadout):InfantryEquipmentLoadout {
  loadouts[actor.id]=next;actor.infantryEquipment=InfantryEquipmentComponent(next.items);return next
 }
 private fun installVisual(scene:GameObjectScene,actor:GameObject,kind:InfantryEquipmentKind):String {
  val shape=when(kind){InfantryEquipmentKind.HELMET,InfantryEquipmentKind.BINOCULARS->GameObjectType.SPHERE;InfantryEquipmentKind.RADIO,InfantryEquipmentKind.BODY_ARMOR,InfantryEquipmentKind.CAMOUFLAGE,InfantryEquipmentKind.BACKPACK->GameObjectType.CUBE;else->GameObjectType.CYLINDER}
  val visual=scene.create(shape,"gear-${kind.name.lowercase()}-${actor.id}",actor.id);val h=actor.character?.height?:1.8f
  val (offset,scale,color)=when(kind){
   InfantryEquipmentKind.HELMET->Triple(Float3(0f,h*0.43f,0f),Float3(0.25f,0.18f,0.25f),Float3(0.22f,0.28f,0.18f))
   InfantryEquipmentKind.BODY_ARMOR->Triple(Float3(0f,h*0.02f,0f),Float3(0.27f,0.32f,0.17f),Float3(0.22f,0.25f,0.2f))
   InfantryEquipmentKind.EYE_PROTECTION,InfantryEquipmentKind.NIGHT_VISION,InfantryEquipmentKind.HEADLAMP,InfantryEquipmentKind.BINOCULARS,InfantryEquipmentKind.RANGEFINDER->Triple(Float3(0f,h*0.3f,0.1f),Float3(0.16f,0.07f,0.08f),Float3(0.08f,0.22f,0.18f))
   InfantryEquipmentKind.RADIO,InfantryEquipmentKind.RADIO_JAMMER->Triple(Float3(0.2f,h*0.12f,0f),Float3(0.1f,0.2f,0.07f),if(kind==InfantryEquipmentKind.RADIO)Float3(0.16f,0.2f,0.16f) else Float3(0.65f,0.18f,0.12f))
   InfantryEquipmentKind.CAMOUFLAGE->Triple(Float3(0f,0f,0f),Float3(0.31f,0.42f,0.2f),Float3(0.18f,0.25f,0.16f))
   InfantryEquipmentKind.BACKPACK,InfantryEquipmentKind.MAP_CASE,InfantryEquipmentKind.ROPE,InfantryEquipmentKind.CLIMBING_HARNESS->Triple(Float3(0f,h*0.02f,-0.22f),Float3(0.28f,0.36f,0.14f),Float3(0.24f,0.2f,0.12f))
   else->Triple(Float3(0.22f,h*0.02f,0.08f),Float3(0.12f,0.12f,0.12f),Float3(0.35f,0.32f,0.2f))
  }
  visual.transform=ObjectTransform(position=offset,scale=scale);visual.material=MaterialComponent(color,0.05f,0.92f)
  visual.collider=ColliderComponent(ColliderShape.BOX,radius=0.1f,height=scale.y*2f,isTrigger=true)
  return visual.id
 }
 private fun acousticTransmission(scene:GameObjectScene,a:Float3,b:Float3,observerId:String,targetId:String):Float { val d=distance(a,b);val blockers=scene.all().count{o->if(!o.active||o.id==observerId||o.id==targetId||o.parentId==observerId||o.parentId==targetId)return@count false;val c=o.collider?.takeIf{it.enabled&&!it.isTrigger}?:return@count false;val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z;val l=dx*dx+dy*dy+dz*dz;if(l<0.0001f)return@count false;val t=(((o.transform.position.x-a.x)*dx+(o.transform.position.y-a.y)*dy+(o.transform.position.z-a.z)*dz)/l).coerceIn(0f,1f);if(t<=0.02f||t>=0.98f)return@count false;val px=a.x+dx*t;val py=a.y+dy*t;val pz=a.z+dz*t;val radius=when(c.shape){ColliderShape.SPHERE->c.radius;ColliderShape.CAPSULE->c.radius+c.height*0.5f;ColliderShape.BOX->sqrt(o.transform.scale.x*o.transform.scale.x+o.transform.scale.y*o.transform.scale.y+o.transform.scale.z*o.transform.scale.z)*0.5f};val x=o.transform.position.x-px;val y=o.transform.position.y-py;val z=o.transform.position.z-pz;x*x+y*y+z*z<=radius*radius};return (1f/(1f+d*d*0.012f))*Math.pow(0.48,blockers.toDouble()).toFloat() }
 private fun hasOccludingCollider(scene:GameObjectScene,a:Float3,b:Float3,observerId:String,targetId:String):Boolean {
  val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z;val l=dx*dx+dy*dy+dz*dz;if(l<0.0001f)return false
  return scene.all().any{o->if(!o.active||o.id==observerId||o.id==targetId||o.parentId==observerId||o.parentId==targetId)return@any false;val c=o.collider?.takeIf{it.enabled&&!it.isTrigger}?:return@any false;val t=(((o.transform.position.x-a.x)*dx+(o.transform.position.y-a.y)*dy+(o.transform.position.z-a.z)*dz)/l).coerceIn(0f,1f);if(t<=0.02f||t>=0.98f)return@any false;val px=a.x+dx*t;val py=a.y+dy*t;val pz=a.z+dz*t;val radius=when(c.shape){ColliderShape.SPHERE->c.radius;ColliderShape.CAPSULE->c.radius+c.height*0.5f;ColliderShape.BOX->sqrt(o.transform.scale.x*o.transform.scale.x+o.transform.scale.y*o.transform.scale.y+o.transform.scale.z*o.transform.scale.z)*0.5f};val x=o.transform.position.x-px;val y=o.transform.position.y-py;val z=o.transform.position.z-pz;x*x+y*y+z*z<=radius*radius}
 }
 private fun segmentBlocked(a:Float3,b:Float3,p:Float3,radius:Float):Boolean {val d=Float3(b.x-a.x,b.y-a.y,b.z-a.z);val l=d.x*d.x+d.y*d.y+d.z*d.z;if(l<0.0001f)return false;val q=Float3(p.x-a.x,p.y-a.y,p.z-a.z);val t=((q.x*d.x+q.y*d.y+q.z*d.z)/l).coerceIn(0f,1f);val x=a.x+d.x*t-p.x;val y=a.y+d.y*t-p.y;val z=a.z+d.z*t-p.z;return x*x+y*y+z*z<=radius*radius}
 private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
