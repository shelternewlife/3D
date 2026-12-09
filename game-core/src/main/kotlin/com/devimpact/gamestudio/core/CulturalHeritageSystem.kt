package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable enum class CulturalEventKind { CUSTOM, FESTIVAL, HOLIDAY, FOLK_ART }
@Serializable enum class CulturalEventStatus { SCHEDULED, ACTIVE, COMPLETED, CANCELLED }
@Serializable data class CulturalCustom(val id:String,val communityId:String,val name:String,val description:String,val practiceIntervalDays:Int,val lastPracticedDay:Long=0L,val participants:Set<String> = emptySet()) {
 init { require(listOf(id,communityId,name,description).all{it.isNotBlank()}&&practiceIntervalDays>0&&lastPracticedDay>=0L) }
}
@Serializable data class CulturalEvent(val id:String,val communityId:String,val name:String,val kind:CulturalEventKind,val startDay:Long,val durationDays:Int,val status:CulturalEventStatus=CulturalEventStatus.SCHEDULED,val participants:Set<String> = emptySet(),val attendance:Int=0) {
 init { require(listOf(id,communityId,name).all{it.isNotBlank()}&&startDay>=0L&&durationDays>0&&attendance>=0) }
}
@Serializable data class FolkArtRecord(val id:String,val communityId:String,val name:String,val medium:String,val description:String,val practitioners:Set<String> = emptySet(),val audienceCount:Int=0) {
 init { require(listOf(id,communityId,name,medium,description).all{it.isNotBlank()}&&audienceCount>=0) }
}
@Serializable data class HeritageMonument(val id:String,val communityId:String,val name:String,val description:String,val sceneObjectId:String,val originDay:Long,val condition:Float=100f,val protected:Boolean=true,val visitorCount:Long=0L) {
 init { require(listOf(id,communityId,name,description,sceneObjectId).all{it.isNotBlank()}&&originDay>=0L&&condition.isFinite()&&condition in 0f..100f&&visitorCount>=0L) }
}
@Serializable data class CulturalHeritageSnapshot(val customs:List<CulturalCustom> = emptyList(),val events:List<CulturalEvent> = emptyList(),val folkArts:List<FolkArtRecord> = emptyList(),val monuments:List<HeritageMonument> = emptyList(),val currentDay:Long=0L,val elapsedSeconds:Double=currentDay*86400.0) {
 init { require(customs.map{it.id}.distinct().size==customs.size&&events.map{it.id}.distinct().size==events.size&&folkArts.map{it.id}.distinct().size==folkArts.size&&monuments.map{it.id}.distinct().size==monuments.size&&currentDay>=0L&&elapsedSeconds.isFinite()&&elapsedSeconds>=currentDay*86400.0) }
}
data class CulturalHeritageUpdate(val snapshot:CulturalHeritageSnapshot,val events:List<String>)

/** Community culture with persisted practice, scheduled celebrations, folk-art participation and scene-backed heritage sites. */
class CulturalHeritageSystem(private val scene:GameObjectScene,private val society:SocietySystem,initial:CulturalHeritageSnapshot=CulturalHeritageSnapshot()) {
 private val customs=linkedMapOf<String,CulturalCustom>().apply{initial.customs.forEach{put(it.id,it)}}
 private val events=linkedMapOf<String,CulturalEvent>().apply{initial.events.forEach{put(it.id,it)}}
 private val arts=linkedMapOf<String,FolkArtRecord>().apply{initial.folkArts.forEach{put(it.id,it)}}
 private val monuments=linkedMapOf<String,HeritageMonument>().apply{initial.monuments.forEach{put(it.id,it)}}
 private var day=initial.currentDay\n private var elapsed=initial.elapsedSeconds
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
  else society.updateCulture(old.communityId,community.culture.copy(
   traditions=traditions+ CulturalTradition(traditionId,old.name,old.description,1f,participants),
   heritageScore=(community.culture.heritageScore+participants.size*0.25f).coerceAtMost(100f)))
  return next
 }
 fun scheduleCelebration(id:String,communityId:String,name:String,kind:CulturalEventKind,startDay:Long,durationDays:Int):CulturalEvent {
  require(id !in events&&society.community(communityId)!=null&&startDay>=day)
  return CulturalEvent(id,communityId,name,kind,startDay,durationDays).also{events[id]=it}
 }
 fun attendCelebration(id:String,characterId:String):CulturalEvent {
  val old=events[id]?:error("Cultural event missing.");require(old.status==CulturalEventStatus.ACTIVE||day>=old.startDay&&day<old.startDay+old.durationDays)
  val community=society.community(old.communityId)?:error("Community missing.")
  require(community.members.any{it.characterId==characterId})
  val next=old.copy(status=CulturalEventStatus.ACTIVE,participants=old.participants+characterId,attendance=(old.participants+characterId).size)
  events[id]=next;return next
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
  return old.copy(audienceCount=Math.addExact(old.audienceCount,audience.size)).also{arts[id]=it}
 }
 fun buildMonument(id:String,communityId:String,name:String,description:String,position:Float3,size:Float3,originDay:Long=day):HeritageMonument {
  require(id !in monuments&&society.community(communityId)!=null&&originDay<=day)
  require(listOf(position.x,position.y,position.z,size.x,size.y,size.z).all{it.isFinite()}&&size.x>0f&&size.y>0f&&size.z>0f)
  val root=scene.create(GameObjectType.EMPTY_PARENT,name+" - Heritage Monument");root.transform=ObjectTransform(position)
  val body=scene.create(GameObjectType.CUBE,name+" - Protected Historic Structure",root.id)
  body.transform=ObjectTransform(Float3(0f,size.y/2f,0f),scale=size)
  body.material=MaterialComponent(color=Float3(0.62f,0.54f,0.39f),roughness=0.94f)
  body.collider=body.collider!!.copy(shape=ColliderShape.BOX)
  return HeritageMonument(id,communityId,name,description,root.id,originDay).also{monuments[id]=it}
 }
 fun visitMonument(id:String,visitorId:String):HeritageMonument {
  val old=monuments[id]?:error("Monument missing.");val community=society.community(old.communityId)?:error("Community missing.")
  require(community.members.any{it.characterId==visitorId}&&scene.find(old.sceneObjectId)?.active==true)
  return old.copy(visitorCount=Math.addExact(old.visitorCount,1L)).also{monuments[id]=it}
 }
 fun damageMonument(id:String,damage:Float):HeritageMonument {
  val old=monuments[id]?:error("Monument missing.");require(damage.isFinite()&&damage>=0f)
  return old.copy(condition=(old.condition-damage).coerceAtLeast(0f)).also{monuments[id]=it}
 }
 fun restoreMonument(id:String,amount:Float):HeritageMonument {
  val old=monuments[id]?:error("Monument missing.");require(amount.isFinite()&&amount>0f)
  require(old.condition<100f&&scene.find(old.sceneObjectId)!=null)
  return old.copy(condition=(old.condition+amount).coerceAtMost(100f)).also{monuments[id]=it}
 }
 fun advance(deltaSeconds:Float):CulturalHeritageUpdate {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
  elapsed+=deltaSeconds.toDouble();day=(elapsed/86400.0).toLong()
  val emitted=mutableListOf<String>()
  events.values.toList().forEach{e->
   val status=when{e.status==CulturalEventStatus.CANCELLED||e.status==CulturalEventStatus.COMPLETED->e.status
    day>=e.startDay+e.durationDays->CulturalEventStatus.COMPLETED
    day>=e.startDay->CulturalEventStatus.ACTIVE
    else->CulturalEventStatus.SCHEDULED}
   if(status!=e.status){events[e.id]=e.copy(status=status);emitted+="${e.id}:${status.name}"}
  }
  customs.values.toList().forEach{c->if(day-c.lastPracticedDay>=c.practiceIntervalDays)emitted+="CUSTOM_DUE:${c.id}"}
  return CulturalHeritageUpdate(snapshot(),emitted)
 }
}
