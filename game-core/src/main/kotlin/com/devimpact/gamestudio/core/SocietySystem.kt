package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.floor

@Serializable enum class SocialClass { UNDERCLASS, WORKING, MIDDLE, UPPER_MIDDLE, ELITE }
@Serializable enum class Lifestyle { SUBSISTENCE, RURAL, URBAN, COMMERCIAL, ACADEMIC, ARTISAN, MILITARY, GOVERNANCE }
@Serializable enum class CivilizationStage { SETTLEMENT, VILLAGE, TOWN, CITY, STATE, CIVILIZATION }
@Serializable enum class CrimeSeverity { MINOR, MODERATE, SERIOUS, SEVERE }
@Serializable enum class CourtCaseStatus { FILED, UNDER_REVIEW, HEARD, CLOSED }
@Serializable enum class Verdict { GUILTY, NOT_GUILTY, DISMISSED }
@Serializable enum class SentenceType { WARNING, FINE, COMMUNITY_SERVICE, CUSTODY }
@Serializable enum class CourtSessionStatus { IN_PROGRESS, COMPLETED }

@Serializable data class CulturalTradition(val id:String,val name:String,val description:String,val importance:Float=1f,val practicedBy:Set<String> = emptySet()) {
 init { require(id.isNotBlank()&&name.isNotBlank()&&description.length<=512&&importance.isFinite()&&importance in 0f..10f) }
}
@Serializable data class CommunityCulture(val language:String,val values:Set<String>,val traditions:List<CulturalTradition>,val heritageScore:Float=0f) {
 init { require(language.isNotBlank()&&values.all{it.isNotBlank()}&&traditions.map{it.id}.distinct().size==traditions.size&&heritageScore.isFinite()&&heritageScore in 0f..100f) }
}
@Serializable data class CommunityMember(val characterId:String,val wealthIndex:Float=25f,val occupation:String="UNEMPLOYED",val lifestyle:Lifestyle=Lifestyle.SUBSISTENCE,val socialClass:SocialClass=SocialClass.WORKING,val joinedAtDay:Long=0L) {
 init { require(characterId.isNotBlank()&&wealthIndex.isFinite()&&wealthIndex>=0f&&occupation.isNotBlank()&&joinedAtDay>=0L) }
}
@Serializable data class Community(
 val id:String,val name:String,val members:List<CommunityMember>,val culture:CommunityCulture,
 val infrastructureLevel:Float=0f,val publicOrder:Float=100f,val educationLevel:Float=0f,
 val civilizationStage:CivilizationStage=CivilizationStage.SETTLEMENT,val civilizationScore:Float=0f
) {
 init { require(id.isNotBlank()&&name.isNotBlank()&&members.map{it.characterId}.distinct().size==members.size)
  require(listOf(infrastructureLevel,publicOrder,educationLevel,civilizationScore).all{it.isFinite()&&it in 0f..100f}) }
}
@Serializable data class CommunityLaw(val id:String,val title:String,val description:String,val severity:CrimeSeverity,val fine:Float,val custodyDays:Int,val communityServiceHours:Float,val enabled:Boolean=true) {
 init { require(id.isNotBlank()&&title.isNotBlank()&&description.length<=1024&&fine.isFinite()&&fine>=0f&&fine<=Long.MAX_VALUE.toFloat()&&fine%1f==0f&&custodyDays>=0&&communityServiceHours.isFinite()&&communityServiceHours>=0f) }
}
@Serializable data class CrimeEvidence(val id:String,val description:String,val reliability:Float,val submittedBy:String) {
 init { require(id.isNotBlank()&&description.isNotBlank()&&reliability.isFinite()&&reliability in 0f..1f&&submittedBy.isNotBlank()) }
}
@Serializable data class CrimeReport(val id:String,val communityId:String,val lawId:String,val accusedId:String,val victimId:String?,val reportedBy:String,val reportedAtDay:Long,val evidence:List<CrimeEvidence>,val investigationNotes:List<String> = emptyList()) {
 init { require(listOf(id,communityId,lawId,accusedId,reportedBy).all{it.isNotBlank()}&&(victimId==null||victimId.isNotBlank())&&reportedAtDay>=0L&&evidence.map{it.id}.distinct().size==evidence.size) }
}
@Serializable data class CourtRecord(val id:String,val communityId:String,val courtObjectId:String,val judges:Set<String>,val capacity:Int) {
 init { require(id.isNotBlank()&&communityId.isNotBlank()&&courtObjectId.isNotBlank()&&judges.isNotEmpty()&&capacity>0) }
}
@Serializable data class CourtCase(val id:String,val reportId:String,val courtId:String,val status:CourtCaseStatus=CourtCaseStatus.FILED,val verdict:Verdict?=null,val judgeId:String?=null,val reasoning:String="",val decidedAtDay:Long?=null)
@Serializable data class CourtSession(val id:String,val caseId:String,val judgeId:String,val accusedId:String,val reporterId:String,val startedAtDay:Long,val status:CourtSessionStatus=CourtSessionStatus.IN_PROGRESS) { init { require(listOf(id,caseId,judgeId,accusedId,reporterId).all{it.isNotBlank()}&&startedAtDay>=0L) } }
@Serializable data class Sentence(val id:String,val caseId:String,val characterId:String,val type:SentenceType,val amount:Float=0f,val remainingDays:Int=0,val remainingServiceHours:Float=0f,val served:Boolean=false,val paidAmountMinor:Long=0L,val elapsedSeconds:Float=0f) {
 init { require(id.isNotBlank()&&caseId.isNotBlank()&&characterId.isNotBlank()&&amount.isFinite()&&amount>=0f&&remainingDays>=0&&remainingServiceHours.isFinite()&&remainingServiceHours>=0f&&paidAmountMinor>=0L&&elapsedSeconds.isFinite()&&elapsedSeconds>=0f) }
}
@Serializable data class SocietySnapshot(
 val communities:List<Community> = emptyList(),val laws:List<CommunityLaw> = emptyList(),
 val reports:List<CrimeReport> = emptyList(),val courts:List<CourtRecord> = emptyList(),
 val cases:List<CourtCase> = emptyList(),val sentences:List<Sentence> = emptyList(),val sessions:List<CourtSession> = emptyList()
) {
 init { require(communities.map{it.id}.distinct().size==communities.size&&laws.map{it.id}.distinct().size==laws.size&&reports.map{it.id}.distinct().size==reports.size&&courts.map{it.id}.distinct().size==courts.size&&cases.map{it.id}.distinct().size==cases.size&&sentences.map{it.id}.distinct().size==sentences.size&&sessions.map{it.id}.distinct().size==sessions.size) }
}
@Serializable data class SocietyEvent(val type:String,val communityId:String,val subjectId:String,val detail:String)
data class SocietyUpdate(val snapshot:SocietySnapshot,val events:List<SocietyEvent>)

/**
 * Functional community simulation: membership, socioeconomic strata, culture, customs,
 * civilization metrics, law enforcement records, court decisions and sentence execution.
 * Call advance() from the simulation tick to progress custody and community-service time.
 */
class SocietySystem(initial:SocietySnapshot=SocietySnapshot()) {
 private val communities=linkedMapOf<String,Community>().apply{initial.communities.forEach{put(it.id,it)}}
 private val laws=linkedMapOf<String,CommunityLaw>().apply{initial.laws.forEach{put(it.id,it)}}
 private val reports=linkedMapOf<String,CrimeReport>().apply{initial.reports.forEach{put(it.id,it)}}
 private val courts=linkedMapOf<String,CourtRecord>().apply{initial.courts.forEach{put(it.id,it)}}
 private val cases=linkedMapOf<String,CourtCase>().apply{initial.cases.forEach{put(it.id,it)}}
 private val sentences=linkedMapOf<String,Sentence>().apply{initial.sentences.forEach{put(it.id,it)}}
 private val sessions=linkedMapOf<String,CourtSession>().apply{initial.sessions.forEach{put(it.id,it)}}
 fun snapshot()=SocietySnapshot(communities.values.toList(),laws.values.toList(),reports.values.toList(),courts.values.toList(),cases.values.toList(),sentences.values.toList(),sessions.values.toList())
 fun community(id:String)=communities[id]
 fun court(id:String)=courts[id]
 fun courtCase(id:String)=cases[id]
 fun crimeReport(id:String)=reports[id]
 fun memberOf(characterId:String)=communities.values.firstOrNull{c->c.members.any{it.characterId==characterId}}
 fun lawsFor(communityId:String)=laws.values.filter{it.enabled&&communityId in communities}
 fun openCases(characterId:String)=cases.values.filter{it.status!=CourtCaseStatus.CLOSED&&reports[it.reportId]?.accusedId==characterId}
 fun activeSentence(characterId:String)=sentences.values.firstOrNull{it.characterId==characterId&&!it.served}

 fun createCommunity(scene:GameObjectScene,id:String,name:String,founderId:String,culture:CommunityCulture):Community {
  require(id !in communities); requireCharacter(scene,founderId); require(memberOf(founderId)==null)
  return Community(id,name,listOf(CommunityMember(founderId,joinedAtDay=0L)),culture).also{communities[id]=it}
 }
 fun addMember(scene:GameObjectScene,communityId:String,characterId:String,wealthIndex:Float,occupation:String,lifestyle:Lifestyle,gameDay:Long):Community {
  val old=communities[communityId]?:error("Community does not exist."); requireCharacter(scene,characterId)
  require(memberOf(characterId)==null&&gameDay>=0L&&wealthIndex.isFinite()&&wealthIndex>=0f)
  val member=CommunityMember(characterId,wealthIndex,occupation,lifestyle,classify(wealthIndex),gameDay)
  return old.copy(members=old.members+member).also{communities[communityId]=it}
 }
 fun updateMemberEconomy(communityId:String,characterId:String,wealthIndex:Float,occupation:String,lifestyle:Lifestyle):Community {
  val old=communities[communityId]?:error("Community missing."); require(wealthIndex.isFinite()&&wealthIndex>=0f)
  require(old.members.any{it.characterId==characterId})
  val next=old.copy(members=old.members.map{if(it.characterId==characterId)it.copy(wealthIndex=wealthIndex,occupation=occupation,lifestyle=lifestyle,socialClass=classify(wealthIndex))else it})
  communities[communityId]=next; return next
 }
 fun updateCulture(communityId:String,culture:CommunityCulture):Community {
  val old=communities[communityId]?:error("Community missing."); val next=old.copy(culture=culture); communities[communityId]=next; return next
 }
 fun practiceTradition(communityId:String,traditionId:String,characterIds:Set<String>):SocietyUpdate {
  val old=communities[communityId]?:error("Community missing."); require(characterIds.isNotEmpty()&&characterIds.all{id->old.members.any{it.characterId==id}})
  val tradition=old.culture.traditions.firstOrNull{it.id==traditionId}?:error("Tradition missing.")
  val updated=tradition.copy(practicedBy=tradition.practicedBy+characterIds)
  val culture=old.culture.copy(traditions=old.culture.traditions.map{if(it.id==traditionId)updated else it},heritageScore=(old.culture.heritageScore+0.5f*characterIds.size).coerceAtMost(100f))
  communities[communityId]=old.copy(culture=culture)
  return SocietyUpdate(snapshot(),listOf(SocietyEvent("TRADITION_PRACTICED",communityId,traditionId,"Recorded participation by "+characterIds.size+" community members.")))
 }
 fun setDevelopmentMetrics(communityId:String,infrastructure:Float,publicOrder:Float,education:Float):Community {
  val old=communities[communityId]?:error("Community missing.")
  require(listOf(infrastructure,publicOrder,education).all{it.isFinite()&&it in 0f..100f})
  val score=(old.members.size.coerceAtMost(1000)/10f+infrastructure*0.3f+publicOrder*0.2f+education*0.2f+old.culture.heritageScore*0.1f).coerceIn(0f,100f)
  val stage=when{score>=85f->CivilizationStage.CIVILIZATION;score>=70f->CivilizationStage.STATE;score>=55f->CivilizationStage.CITY;score>=35f->CivilizationStage.TOWN;score>=15f->CivilizationStage.VILLAGE;else->CivilizationStage.SETTLEMENT}
  val next=old.copy(infrastructureLevel=infrastructure,publicOrder=publicOrder,educationLevel=education,civilizationScore=score,civilizationStage=stage)
  communities[communityId]=next; return next
 }
 fun law(id:String)=laws[id]
 fun defineLaw(law:CommunityLaw) { require(law.id !in laws); laws[law.id]=law }
 fun updateLaw(law:CommunityLaw) { require(law.id in laws); laws[law.id]=law }
 fun fileCrime(scene:GameObjectScene,id:String,communityId:String,lawId:String,accusedId:String,victimId:String?,reportedBy:String,day:Long,evidence:List<CrimeEvidence>):CrimeReport {
  require(id !in reports); val community=communities[communityId]?:error("Community missing.")
  require(laws[lawId]?.enabled==true); require(community.members.any{it.characterId==accusedId}&&community.members.any{it.characterId==reportedBy})
  require(victimId==null||community.members.any{it.characterId==victimId})
  requireCharacter(scene,accusedId); requireCharacter(scene,reportedBy); require(day>=0L&&evidence.isNotEmpty())
  return CrimeReport(id,communityId,lawId,accusedId,victimId,reportedBy,day,evidence).also{reports[id]=it}
 }
 fun addInvestigationEvidence(reportId:String,evidence:CrimeEvidence,note:String):CrimeReport {
  val old=reports[reportId]?:error("Crime report missing."); require(old.evidence.none{it.id==evidence.id}&&note.isNotBlank())
  return old.copy(evidence=old.evidence+evidence,investigationNotes=old.investigationNotes+note).also{reports[reportId]=it}
 }
 fun createCourtroom(scene:GameObjectScene,id:String,communityId:String,name:String,position:Float3,judges:Set<String>,capacity:Int):CourtRecord {
  require(id !in courts && communityId in communities && name.isNotBlank() && capacity>0)
  require(listOf(position.x,position.y,position.z).all{it.isFinite()})
  val root=scene.create(GameObjectType.EMPTY_PARENT,"$name - Courtroom")
  root.transform=ObjectTransform(position)
  fun part(label:String,at:Float3,size:Float3,color:Float3):GameObject {
   val obj=scene.create(GameObjectType.CUBE,label,root.id)
   obj.transform=ObjectTransform(at,scale=size)
   obj.material=MaterialComponent(color=color,roughness=0.86f)
   obj.collider=obj.collider!!.copy(shape=ColliderShape.BOX)
   return obj
  }
  val wood=Float3(0.34f,0.19f,0.10f); val stone=Float3(0.58f,0.59f,0.61f); val wall=Float3(0.72f,0.69f,0.61f)
  part("Court floor",Float3(0f,0f,0f),Float3(18f,0.35f,14f),stone)
  part("Rear courtroom wall",Float3(0f,2.2f,-7f),Float3(18f,4.4f,0.3f),wall)
  part("Left courtroom wall",Float3(-9f,2.2f,0f),Float3(0.3f,4.4f,14f),wall)
  part("Right courtroom wall",Float3(9f,2.2f,0f),Float3(0.3f,4.4f,14f),wall)
  part("Judge dais",Float3(0f,0.55f,-4.6f),Float3(7f,0.8f,1.8f),wood)
  part("Judge bench",Float3(0f,1.55f,-5.4f),Float3(5.5f,1.2f,0.65f),wood)
  part("Prosecution table",Float3(-3.2f,0.65f,-1.5f),Float3(2.8f,0.8f,1.1f),wood)
  part("Defense table",Float3(3.2f,0.65f,-1.5f),Float3(2.8f,0.8f,1.1f),wood)
  part("Accused dock",Float3(0f,0.55f,1.1f),Float3(2.4f,1.1f,1.2f),wood)
  for(row in 0..2) for(side in 0..3) part("Public gallery seat",Float3(-6f+side*4f,0.48f,3f+row*1.1f),Float3(2.4f,0.55f,0.55f),wood)
  // Jury enclosure, witness stand, clerk station and secure accused dock.
  part("Jury platform",Float3(-6.2f,0.32f,-3.6f),Float3(4.6f,0.55f,2.4f),stone)
  for(i in 0..5) part("Jury chair",Float3(-7.8f+(i%3)*1.5f,0.62f,-4.2f+(i/3)*1.1f),Float3(0.72f,0.9f,0.72f),wood)
  part("Witness platform",Float3(6.1f,0.32f,-3.6f),Float3(3.8f,0.55f,2.2f),stone)
  part("Witness stand",Float3(6.1f,0.9f,-3.6f),Float3(1.8f,1.1f,1.0f),wood)
  part("Clerk desk",Float3(0f,0.58f,-2.9f),Float3(2.4f,0.85f,0.9f),wood)
  part("Court seal backing",Float3(0f,3.25f,-6.78f),Float3(2.2f,1.4f,0.12f),wood)
  part("Court seal",Float3(0f,3.25f,-6.68f),Float3(0.75f,0.75f,0.08f),Float3(0.78f,0.68f,0.32f))
  part("Front entrance portico roof",Float3(0f,4.7f,8.4f),Float3(12f,0.45f,4.2f),stone)
  for(x in listOf(-5f,5f)) {
   part("Entrance portico column",Float3(x,2.2f,8.8f),Float3(0.65f,4.4f,0.65f),stone)
   part("Column capital",Float3(x,4.45f,8.8f),Float3(1.0f,0.3f,1.0f),stone)
  }
  part("Entrance steps",Float3(0f,-0.2f,9.3f),Float3(8f,0.35f,2.4f),stone)
  part("Security screening desk",Float3(-6.5f,0.62f,5.5f),Float3(2.4f,1.0f,0.9f),wood)
  part("Court security scanner",Float3(-6.5f,1.2f,6.7f),Float3(1.1f,2.4f,0.16f),Float3(0.22f,0.28f,0.34f))
  for(x in listOf(-6.4f,6.4f)) for(z in listOf(-5.2f,5.2f))
   part("Courtroom window",Float3(x,2.6f,z),Float3(0.12f,1.5f,2.0f),Float3(0.26f,0.48f,0.62f))
  part("Courtroom roof",Float3(0f,4.65f,0f),Float3(18.2f,0.35f,14.2f),stone)
  val ceiling=scene.create(GameObjectType.LIGHT,"Courtroom ceiling lights",root.id)
  ceiling.transform=ObjectTransform(Float3(0f,4.1f,0f))
  ceiling.light=LightComponent(kind="AREA",color=Float3(1f,0.91f,0.76f),intensity=2.4f,range=22f,enabled=true)
  return registerCourt(scene,id,communityId,root.id,judges,capacity)
 }
 fun registerCourt(scene:GameObjectScene,id:String,communityId:String,courtObjectId:String,judges:Set<String>,capacity:Int):CourtRecord {
  require(id !in courts&&communities.containsKey(communityId)&&capacity>0&&judges.isNotEmpty())
  val building=scene.find(courtObjectId)?:error("Court building object missing."); require(building.active)
  judges.forEach{requireCharacter(scene,it)}
  return CourtRecord(id,communityId,courtObjectId,judges,capacity).also{courts[id]=it}
 }
 fun startHearing(scene:GameObjectScene,movement:PopulationMovementSystem,caseId:String,judgeId:String,day:Long,police:PoliceSystem?=null):CourtSession {
  val courtCase=cases[caseId]?:error("Case missing.")
  require(courtCase.status!=CourtCaseStatus.CLOSED&&day>=0L)
  require(sessions.values.none{it.caseId==caseId&&it.status==CourtSessionStatus.IN_PROGRESS})
  val court=courts.getValue(courtCase.courtId);require(judgeId in court.judges);requireCharacter(scene,judgeId)
  val report=reports.getValue(courtCase.reportId)
  requireCharacter(scene,report.accusedId);requireCharacter(scene,report.reportedBy)
  val room=scene.find(court.courtObjectId)?:error("Courtroom object missing.")
  require(room.active)
  fun stage(characterId:String,local:Float3,speed:Float) {
   if(movement.agents().none{it.objectId==characterId})movement.registerResident(characterId,speed)
   movement.setDestination(characterId,Float3(room.transform.position.x+local.x,room.transform.position.y+local.y,room.transform.position.z+local.z),speed)
  }
  stage(judgeId,Float3(0f,0f,-5.4f),1.0f)
  val detainee=police?.custodyOf(report.accusedId)
  if(detainee?.status==PoliceCustodyStatus.DETAINED) {
   police.escortToCourt(report.accusedId,Float3(room.transform.position.x,room.transform.position.y,room.transform.position.z+1.1f))
  } else {
   require(detainee==null||detainee.status==PoliceCustodyStatus.RELEASED){"Accused is currently being transported by police."}
   stage(report.accusedId,Float3(0f,0f,1.1f),1.0f)
  }
  stage(report.reportedBy,Float3(-3.2f,0f,-1.5f),1.0f)
  val session=CourtSession("session:"+caseId,caseId,judgeId,report.accusedId,report.reportedBy,day)
  sessions[session.id]=session
  cases[caseId]=courtCase.copy(status=CourtCaseStatus.UNDER_REVIEW)
  return session
 }
 fun openCourtCase(id:String,reportId:String,courtId:String):CourtCase {
  require(id !in cases); val report=reports[reportId]?:error("Crime report missing."); val court=courts[courtId]?:error("Court missing.")
  require(report.communityId==court.communityId&&cases.values.count{it.courtId==courtId&&it.status!=CourtCaseStatus.CLOSED}<court.capacity)
  return CourtCase(id,reportId,courtId).also{cases[id]=it}
 }
 fun hearCase(scene:GameObjectScene,caseId:String,judgeId:String,day:Long,reasoning:String,verdict:Verdict,minimumEvidence:Float=0.55f):SocietyUpdate {
  val old=cases[caseId]?:error("Case missing."); require(old.status!=CourtCaseStatus.CLOSED&&day>=0L&&reasoning.isNotBlank())
  val court=courts.getValue(old.courtId); require(judgeId in court.judges); requireCharacter(scene,judgeId)
  val report=reports.getValue(old.reportId); val evidence=if(report.evidence.isEmpty())0f else report.evidence.map{it.reliability}.average().toFloat()
  require(minimumEvidence.isFinite()&&minimumEvidence in 0f..1f)
  require(verdict!=Verdict.GUILTY||evidence>=minimumEvidence){"Evidence threshold not met; guilty verdict is not permitted."}
  val decided=old.copy(status=CourtCaseStatus.CLOSED,verdict=verdict,judgeId=judgeId,reasoning=reasoning,decidedAtDay=day)
  cases[caseId]=decided
  sessions.values.firstOrNull{it.caseId==caseId&&it.status==CourtSessionStatus.IN_PROGRESS}?.let{sessions[it.id]=it.copy(status=CourtSessionStatus.COMPLETED)}
  val events=mutableListOf(SocietyEvent("COURT_VERDICT",report.communityId,caseId,"Verdict: "+verdict))
  if(verdict==Verdict.GUILTY) {
   val law=laws.getValue(report.lawId)
   val sanctions=mutableListOf<Sentence>()
   if(law.fine>0f) sanctions+=Sentence("sentence:"+caseId+":fine",caseId,report.accusedId,SentenceType.FINE,law.fine)
   if(law.custodyDays>0) sanctions+=Sentence("sentence:"+caseId+":custody",caseId,report.accusedId,SentenceType.CUSTODY,remainingDays=law.custodyDays)
   if(law.communityServiceHours>0f) sanctions+=Sentence("sentence:"+caseId+":service",caseId,report.accusedId,SentenceType.COMMUNITY_SERVICE,remainingServiceHours=law.communityServiceHours)
   if(sanctions.isEmpty()) sanctions+=Sentence("sentence:"+caseId+":warning",caseId,report.accusedId,SentenceType.WARNING)
   sanctions.forEach { sentence->sentences[sentence.id]=sentence;events+=SocietyEvent("SENTENCE_ISSUED",report.communityId,sentence.id,"Applied "+sentence.type+" under "+law.title) }
   val community=communities.getValue(report.communityId)
   communities[report.communityId]=community.copy(publicOrder=(community.publicOrder-when(law.severity){CrimeSeverity.MINOR->0.2f;CrimeSeverity.MODERATE->0.8f;CrimeSeverity.SERIOUS->1.8f;CrimeSeverity.SEVERE->3f}).coerceAtLeast(0f))
  }
  return SocietyUpdate(snapshot(),events)
 }
 /** Advances custody and service sentences in simulation time. Fines remain recorded obligations until a finance adapter settles them. */
 fun advance(gameDay:Long,deltaSeconds:Float,economy:EconomyMarketSystem?=null,treasuryWallets:Map<String,String> = emptyMap()):SocietyUpdate {
  require(gameDay>=0L&&deltaSeconds.isFinite()&&deltaSeconds in 0f..604800f)
  val events=mutableListOf<SocietyEvent>()
  sentences.values.filter{!it.served}.toList().forEach{s->
   var next=when(s.type){
    SentenceType.CUSTODY->{val accumulated=s.elapsedSeconds+deltaSeconds;val days=(accumulated/86400f).toInt();val remaining=(s.remainingDays-days).coerceAtLeast(0);s.copy(remainingDays=remaining,elapsedSeconds=if(remaining==0)0f else accumulated-days*86400f,served=remaining==0)}
    SentenceType.COMMUNITY_SERVICE->{val left=(s.remainingServiceHours-deltaSeconds/3600f).coerceAtLeast(0f);s.copy(remainingServiceHours=left,served=left<=0f)}
    SentenceType.FINE,SentenceType.WARNING->s
   }
   if(next.type==SentenceType.FINE && !next.served && economy!=null) {
    val report=reports.getValue(cases.getValue(next.caseId).reportId)
    val treasury=treasuryWallets[report.communityId]
    if(treasury!=null) {
     val total=next.amount.toLong().coerceAtLeast(0L);val owed=(total-next.paidAmountMinor).coerceAtLeast(0L)
     val available=economy.wallet(next.characterId).balanceMinor;val payment=minOf(owed,available)
     if(payment>0L){
      economy.transfer(next.characterId,treasury,payment)
      val paid=Math.addExact(next.paidAmountMinor,payment)
      next=next.copy(paidAmountMinor=paid,served=paid>=total)
      events+=SocietyEvent("FINE_PAID",report.communityId,next.id,"Collected "+payment+" minor currency units from the convicted resident.")
     } else if(owed==0L) next=next.copy(served=true)
    }
   }
   sentences[s.id]=next
   if(next.served)events+=SocietyEvent("SENTENCE_COMPLETED",reports.getValue(cases.getValue(s.caseId).reportId).communityId,s.id,"Sentence completed.")
  }
  return SocietyUpdate(snapshot(),events)
 }
 private fun classify(wealth:Float)=when{wealth<10f->SocialClass.UNDERCLASS;wealth<30f->SocialClass.WORKING;wealth<60f->SocialClass.MIDDLE;wealth<85f->SocialClass.UPPER_MIDDLE;else->SocialClass.ELITE}
 private fun requireCharacter(scene:GameObjectScene,id:String) { val obj=scene.find(id)?:error("Character missing."); require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null) }
}
