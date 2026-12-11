package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.sin

@Serializable enum class CulturalEventKind { CUSTOM, FESTIVAL, HOLIDAY, FOLK_ART }
@Serializable enum class CulturalEventStatus { SCHEDULED, ACTIVE, COMPLETED, CANCELLED }
@Serializable data class CulturalCustom(val id:String,val communityId:String,val name:String,val description:String,val practiceIntervalDays:Int,val lastPracticedDay:Long=0L,val participants:Set<String> = emptySet()) {
 init { require(listOf(id,communityId,name,description).all{it.isNotBlank()}&&practiceIntervalDays>0&&lastPracticedDay>=0L) }
}
@Serializable data class CulturalEvent(val id:String,val communityId:String,val name:String,val kind:CulturalEventKind,val startDay:Long,val durationDays:Int,val status:CulturalEventStatus=CulturalEventStatus.SCHEDULED,val participants:Set<String> = emptySet(),val attendance:Int=0,val venue:Float3=Float3(),val sceneObjectIds:List<String> = emptyList()) {
 init { require(listOf(id,communityId,name).all{it.isNotBlank()}&&startDay>=0L&&durationDays>0&&attendance>=0&&listOf(venue.x,venue.y,venue.z).all{it.isFinite()}) }
}
@Serializable data class FolkArtRecord(val id:String,val communityId:String,val name:String,val medium:String,val description:String,val practitioners:Set<String> = emptySet(),val audienceCount:Int=0,val performanceRemainingSeconds:Float=0f,val performanceElapsedSeconds:Float=0f) {
 init { require(listOf(id,communityId,name,medium,description).all{it.isNotBlank()}&&audienceCount>=0&&performanceRemainingSeconds.isFinite()&&performanceRemainingSeconds>=0f&&performanceElapsedSeconds.isFinite()&&performanceElapsedSeconds>=0f) }
}
@Serializable data class HeritageMonument(val id:String,val communityId:String,val name:String,val description:String,val sceneObjectId:String,val originDay:Long,val condition:Float=100f,val protected:Boolean=true,val visitorCount:Long=0L,val componentObjectIds:List<String> = emptyList()) {
 init { require(listOf(id,communityId,name,description,sceneObjectId).all{it.isNotBlank()}&&originDay>=0L&&condition.isFinite()&&condition in 0f..100f&&visitorCount>=0L) }
}
@Serializable data class CulturalHeritageSnapshot(val customs:List<CulturalCustom> = emptyList(),val events:List<CulturalEvent> = emptyList(),val folkArts:List<FolkArtRecord> = emptyList(),val monuments:List<HeritageMonument> = emptyList(),val currentDay:Long=0L,val elapsedSeconds:Double=currentDay*86400.0) {
 init { require(customs.map{it.id}.distinct().size==customs.size&&events.map{it.id}.distinct().size==events.size&&folkArts.map{it.id}.distinct().size==folkArts.size&&monuments.map{it.id}.distinct().size==monuments.size&&currentDay>=0L&&elapsedSeconds.isFinite()&&elapsedSeconds>=currentDay*86400.0) }
}
data class CulturalHeritageUpdate(val snapshot:CulturalHeritageSnapshot,val events:List<String>)

/** Scene-backed cultural activity: scheduled gatherings move residents, stage objects are built, and folk performers animate. */
class CulturalHeritageSystem(private val scene:GameObjectScene,private val society:SocietySystem,private val movement:PopulationMovementSystem?=null,initial:CulturalHeritageSnapshot=CulturalHeritageSnapshot()) {
 private val customs=linkedMapOf<String,CulturalCustom>().apply{initial.customs.forEach{put(it.id,it)}}
 private val events=linkedMapOf<String,CulturalEvent>().apply{initial.events.forEach{put(it.id,it)}}
 private val arts=linkedMapOf<String,FolkArtRecord>().apply{initial.folkArts.forEach{put(it.id,it)}}
 private val monuments=linkedMapOf<String,HeritageMonument>().apply{initial.monuments.forEach{put(it.id,it)}}
 private val performerOrigins=linkedMapOf<String,Float3>()
 private var movementRef:PopulationMovementSystem?=movement
 fun attachMovement(value:PopulationMovementSystem){movementRef=value}
 private var day=initial.currentDay
 private var elapsed=initial.elapsedSeconds
 fun snapshot()=CulturalHeritageSnapshot(customs.values.toList(),events.values.toList(),arts.values.toList(),monuments.values.toList(),day,elapsed)
 fun custom(id:String)=customs[id]
 fun event(id:String)=events[id]
 fun monument(id:String)=monuments[id]
 fun registerCustom(id:String,communityId:String,name:String,description:String,intervalDays:Int):CulturalCustom {
  require(id !in customs&&society.community(communityId)!=null)
  return CulturalCustom(id,communityId,name,description,intervalDays,day).also{customs[id]=it}
 }
 fun practiceCustom(id:String,participants:Set<String>):CulturalCustom {
  val old=customs[id]?:error("Custom not found.");val community=society.community(old.communityId)?:error("Community missing.")
  require(participants.isNotEmpty()&&participants.all{p->community.members.any{it.characterId==p}})
  val next=old.copy(lastPracticedDay=day,participants=old.participants+participants);customs[id]=next
  val traditionId="custom:"+id
  val traditions=community.culture.traditions
  if(traditions.any{it.id==traditionId}) society.practiceTradition(old.communityId,traditionId,participants)
  else society.updateCulture(old.communityId,community.culture.copy(traditions=traditions+CulturalTradition(traditionId,old.name,old.description,1f,participants),heritageScore=(community.culture.heritageScore+participants.size*0.25f).coerceAtMost(100f)))
  return next
 }
 fun scheduleCelebration(id:String,communityId:String,name:String,kind:CulturalEventKind,startDay:Long,durationDays:Int,venue:Float3=Float3()):CulturalEvent {
  require(id !in events&&society.community(communityId)!=null&&startDay>=day&&listOf(venue.x,venue.y,venue.z).all{it.isFinite()})
  return CulturalEvent(id,communityId,name,kind,startDay,durationDays,venue=venue).also{events[id]=it}
 }
 fun cancelCelebration(id:String):CulturalEvent {
  val old=events[id]?:error("Cultural event missing.");require(old.status==CulturalEventStatus.SCHEDULED||old.status==CulturalEventStatus.ACTIVE)
  old.participants.forEach{p->movementRef?.agents()?.firstOrNull{it.objectId==p}?.let{movementRef?.clearDestination(p)}}
  old.sceneObjectIds.forEach{scene.find(it)?.active=false}
  return old.copy(status=CulturalEventStatus.CANCELLED).also{events[id]=it}
 }
 fun attendCelebration(id:String,characterId:String):CulturalEvent {
  val old=events[id]?:error("Cultural event missing.");require(old.status==CulturalEventStatus.ACTIVE||day>=old.startDay&&day<old.startDay+old.durationDays)
  val community=society.community(old.communityId)?:error("Community missing.")
  require(community.members.any{it.characterId==characterId})
  val next=old.copy(status=CulturalEventStatus.ACTIVE,participants=old.participants+characterId,attendance=(old.participants+characterId).size)
  events[id]=next
  val actor=scene.find(characterId)
  if(actor!=null&&actor.active&&movementRef!=null){if(movementRef!!.agents().none{it.objectId==characterId})movementRef!!.registerResident(characterId,1.8f);val index=next.participants.indexOf(characterId);movementRef!!.setDestination(characterId,Float3(old.venue.x+(index%5-2)*1.8f,old.venue.y,old.venue.z+(index/5)*1.8f))}
  return next
 }
 fun registerFolkArt(id:String,communityId:String,name:String,medium:String,description:String,practitioners:Set<String>):FolkArtRecord {
  require(id !in arts&&society.community(communityId)!=null&&practitioners.isNotEmpty())
  val community=society.community(communityId)!!
  require(practitioners.all{p->community.members.any{it.characterId==p}})
  return FolkArtRecord(id,communityId,name,medium,description,practitioners).also{arts[id]=it}
 }
 fun performFolkArt(id:String,performerId:String,audience:Set<String>):FolkArtRecord {
  val old=arts[id]?:error("Folk art record missing.");val community=society.community(old.communityId)?:error("Community missing.")
  require(performerId in old.practitioners&&audience.isNotEmpty()&&audience.all{a->community.members.any{it.characterId==a}})
  val performer=scene.find(performerId)?:error("Performer scene object missing.");require(performer.active&&performer.character!=null)
  if(movementRef!=null){if(movementRef!!.agents().none{it.objectId==performerId})movementRef!!.registerResident(performerId,1.4f);audience.forEachIndexed{index,a->val actor=scene.find(a);if(actor?.active==true){if(movementRef!!.agents().none{it.objectId==a})movementRef!!.registerResident(a,1.2f);movementRef!!.setDestination(a,Float3(performer.transform.position.x+(index%4-2)*1.2f,performer.transform.position.y,performer.transform.position.z+3f+(index/4)*1.2f))}}}
  performerOrigins.putIfAbsent(performerId,performer.transform.position)
  return old.copy(audienceCount=Math.addExact(old.audienceCount,audience.size),performanceRemainingSeconds=old.performanceRemainingSeconds+12f).also{arts[id]=it}
 }
 fun buildMonument(id:String,communityId:String,name:String,description:String,position:Float3,size:Float3,originDay:Long=day):HeritageMonument {
  require(id !in monuments&&society.community(communityId)!=null&&originDay<=day)
  require(listOf(position.x,position.y,position.z,size.x,size.y,size.z).all{it.isFinite()}&&size.x>0f&&size.y>0f&&size.z>0f)
  val root=scene.create(GameObjectType.EMPTY_PARENT,name+" - Heritage Monument");root.transform=ObjectTransform(position)
  val parts=mutableListOf<String>()
  fun part(label:String,kind:GameObjectType,at:Float3,scale:Float3,color:Float3,solid:Boolean=true) {
   val obj=scene.create(kind,label,root.id);obj.transform=ObjectTransform(at,scale=scale);obj.material=MaterialComponent(color=color,roughness=0.88f)
   if(solid)obj.collider=obj.collider!!.copy(shape=ColliderShape.BOX)
   parts+=obj.id
  }
  val stone=Float3(0.62f,0.56f,0.45f);val trim=Float3(0.34f,0.30f,0.24f)
  part(name+" stepped foundation",GameObjectType.CUBE,Float3(0f,size.y*0.05f,0f),Float3(size.x*1.2f,size.y*0.1f,size.z*1.2f),trim)
  part(name+" podium",GameObjectType.CUBE,Float3(0f,size.y*0.18f,0f),Float3(size.x,size.y*0.26f,size.z),stone)
  part(name+" central structure",GameObjectType.CUBE,Float3(0f,size.y*0.57f,0f),Float3(size.x*0.78f,size.y*0.55f,size.z*0.78f),stone)
  part(name+" upper cornice",GameObjectType.CUBE,Float3(0f,size.y*0.88f,0f),Float3(size.x*0.95f,size.y*0.08f,size.z*0.95f),trim)
  for(side in listOf(-1f,1f)) for(front in listOf(-1f,1f)) part(name+" corner column",GameObjectType.CYLINDER,Float3(side*size.x*0.36f,size.y*0.57f,front*size.z*0.36f),Float3(size.x*0.09f,size.y*0.58f,size.z*0.09f),trim)
  part(name+" crown",GameObjectType.CUBE,Float3(0f,size.y*0.98f,0f),Float3(size.x*0.55f,size.y*0.08f,size.z*0.55f),stone)
  return HeritageMonument(id,communityId,name,description,root.id,originDay,componentObjectIds=parts).also{monuments[id]=it}
 }
 fun visitMonument(id:String,visitorId:String):HeritageMonument {
  val old=monuments[id]?:error("Monument missing.");val community=society.community(old.communityId)?:error("Community missing.")
  require(community.members.any{it.characterId==visitorId}&&scene.find(old.sceneObjectId)?.active==true)
  return old.copy(visitorCount=Math.addExact(old.visitorCount,1L)).also{monuments[id]=it}
 }
 fun damageMonument(id:String,damage:Float):HeritageMonument {
  val old=monuments[id]?:error("Monument missing.");require(damage.isFinite()&&damage>=0f)
  val next=old.copy(condition=(old.condition-damage).coerceAtLeast(0f));monuments[id]=next
  if(next.condition<=0f)old.componentObjectIds.forEach{scene.find(it)?.active=false}
  return next
 }
 fun restoreMonument(id:String,amount:Float):HeritageMonument {
  val old=monuments[id]?:error("Monument missing.");require(amount.isFinite()&&amount>0f&&old.condition<100f)
  old.componentObjectIds.forEach{scene.find(it)?.active=true}
  return old.copy(condition=(old.condition+amount).coerceAtMost(100f)).also{monuments[id]=it}
 }
 private fun buildCelebrationStage(event:CulturalEvent):List<String> {
  val root=scene.create(GameObjectType.EMPTY_PARENT,event.name+" Celebration Stage");root.transform=ObjectTransform(event.venue)
  val ids=mutableListOf(root.id)
  fun part(label:String,kind:GameObjectType,position:Float3,scale:Float3,color:Float3) {
   val obj=scene.create(kind,label,root.id);obj.transform=ObjectTransform(position,scale=scale);obj.material=MaterialComponent(color=color,roughness=0.65f);obj.collider=obj.collider!!.copy(shape=ColliderShape.BOX);ids+=obj.id
  }
  val wood=Float3(0.38f,0.20f,0.10f);val cloth=Float3(0.72f,0.16f,0.12f)
  part(event.name+" platform",GameObjectType.CUBE,Float3(0f,0.35f,0f),Float3(12f,0.7f,7f),wood)
  part(event.name+" canopy",GameObjectType.CUBE,Float3(0f,5f,0f),Float3(13f,0.35f,7.5f),cloth)
  for(x in listOf(-5.5f,5.5f))for(z in listOf(-3f,3f))part(event.name+" stage pillar",GameObjectType.CYLINDER,Float3(x,2.65f,z),Float3(0.45f,5f,0.45f),wood)
  for(x in listOf(-7f,7f)){val lamp=scene.create(GameObjectType.LIGHT,event.name+" festival lantern",root.id);lamp.transform=ObjectTransform(Float3(x,3.2f,0f));lamp.light=LightComponent(kind="POINT",color=Float3(1f,0.65f,0.25f),intensity=2.2f,range=14f);ids+=lamp.id}
  return ids
 }
 fun advance(deltaSeconds:Float):CulturalHeritageUpdate {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
  elapsed+=deltaSeconds.toDouble();day=(elapsed/86400.0).toLong()
  val emitted=mutableListOf<String>()
  events.values.toList().forEach{e->
   var current=e
   val status=when{e.status==CulturalEventStatus.CANCELLED||e.status==CulturalEventStatus.COMPLETED->e.status;day>=e.startDay+e.durationDays->CulturalEventStatus.COMPLETED;day>=e.startDay->CulturalEventStatus.ACTIVE;else->CulturalEventStatus.SCHEDULED}
   if(status!=e.status){current=e.copy(status=status);if(status==CulturalEventStatus.ACTIVE){current=current.copy(sceneObjectIds=buildCelebrationStage(e));events[e.id]=current;val community=society.community(e.communityId);community?.members?.forEach{member->if(scene.find(member.characterId)?.active==true)runCatching{attendCelebration(e.id,member.characterId)}};current=events[e.id]?:current};if(status==CulturalEventStatus.COMPLETED){e.sceneObjectIds.forEach{scene.find(it)?.active=false};e.participants.forEach{p->movementRef?.agents()?.firstOrNull{it.objectId==p}?.let{movementRef?.clearDestination(p)}}};emitted+="${e.id}:${status.name}"}
   if(current!=e)events[e.id]=current
  }
  arts.values.toList().forEach artLoop@{art->
   if(art.performanceRemainingSeconds>0f){val remaining=(art.performanceRemainingSeconds-deltaSeconds).coerceAtLeast(0f);art.practitioners.forEach performerLoop@{id->val actor=scene.find(id)?:return@performerLoop;val base=performerOrigins[id]?:actor.transform.position.also{performerOrigins[id]=it};val phase=(art.performanceElapsedSeconds*PI.toFloat()*2.4f)% (PI.toFloat()*2f);actor.transform=actor.transform.copy(position=base.copy(y=base.y+sin(phase)*0.22f),rotationDegrees=actor.transform.rotationDegrees.copy(y=actor.transform.rotationDegrees.y+deltaSeconds*90f))};arts[art.id]=art.copy(performanceRemainingSeconds=remaining,performanceElapsedSeconds=art.performanceElapsedSeconds+deltaSeconds);if(remaining==0f)art.practitioners.forEach{id->performerOrigins[id]?.let{base->scene.find(id)?.let{actor->actor.transform=actor.transform.copy(position=base)}}}}
  }
  customs.values.forEach{c->if(day-c.lastPracticedDay>=c.practiceIntervalDays)emitted+="CUSTOM_DUE:${c.id}"}
  return CulturalHeritageUpdate(snapshot(),emitted)
 }
}
