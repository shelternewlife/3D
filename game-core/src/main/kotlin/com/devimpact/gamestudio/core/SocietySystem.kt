package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable enum class SocialClass { UNDERCLASS, WORKING, MIDDLE, UPPER_MIDDLE, ELITE }
@Serializable enum class Lifestyle { SUBSISTENCE, RURAL, URBAN, COMMERCIAL, ACADEMIC, ARTISAN, MILITARY, GOVERNANCE }
@Serializable enum class CivilizationStage { SETTLEMENT, VILLAGE, TOWN, CITY, STATE, CIVILIZATION }
@Serializable enum class CrimeSeverity { MINOR, MODERATE, SERIOUS, SEVERE }
@Serializable enum class CourtCaseStatus { FILED, UNDER_REVIEW, HEARD, CLOSED }
@Serializable enum class Verdict { GUILTY, NOT_GUILTY, DISMISSED }
@Serializable enum class SentenceType { WARNING, FINE, COMMUNITY_SERVICE, CUSTODY }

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
 init { require(id.isNotBlank()&&title.isNotBlank()&&description.length<=1024&&fine.isFinite()&&fine>=0f&&custodyDays>=0&&communityServiceHours.isFinite()&&communityServiceHours>=0f) }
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
@Serializable data class Sentence(val id:String,val caseId:String,val characterId:String,val type:SentenceType,val amount:Float=0f,val remainingDays:Int=0,val remainingServiceHours:Float=0f,val served:Boolean=false) {
 init { require(id.isNotBlank()&&caseId.isNotBlank()&&characterId.isNotBlank()&&amount.isFinite()&&amount>=0f&&remainingDays>=0&&remainingServiceHours.isFinite()&&remainingServiceHours>=0f) }
}
@Serializable data class SocietySnapshot(
 val communities:List<Community> = emptyList(),val laws:List<CommunityLaw> = emptyList(),
 val reports:List<CrimeReport> = emptyList(),val courts:List<CourtRecord> = emptyList(),
 val cases:List<CourtCase> = emptyList(),val sentences:List<Sentence> = emptyList()
) {
 init { require(communities.map{it.id}.distinct().size==communities.size&&laws.map{it.id}.distinct().size==laws.size&&reports.map{it.id}.distinct().size==reports.size&&courts.map{it.id}.distinct().size==courts.size&&cases.map{it.id}.distinct().size==cases.size&&sentences.map{it.id}.distinct().size==sentences.size) }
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
 fun snapshot()=SocietySnapshot(communities.values.toList(),laws.values.toList(),reports.values.toList(),courts.values.toList(),cases.values.toList(),sentences.values.toList())
 fun community(id:String)=communities[id]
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
 fun registerCourt(scene:GameObjectScene,id:String,communityId:String,courtObjectId:String,judges:Set<String>,capacity:Int):CourtRecord {
  require(id !in courts&&communities.containsKey(communityId)&&capacity>0&&judges.isNotEmpty())
  val building=scene.find(courtObjectId)?:error("Court building object missing."); require(building.active)
  judges.forEach{requireCharacter(scene,it)}
  return CourtRecord(id,communityId,courtObjectId,judges,capacity).also{courts[id]=it}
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
  val events=mutableListOf(SocietyEvent("COURT_VERDICT",report.communityId,caseId,"Verdict: "+verdict))
  if(verdict==Verdict.GUILTY) {
   val law=laws.getValue(report.lawId); val type=when {law.custodyDays>0->SentenceType.CUSTODY;law.fine>0f->SentenceType.FINE;law.communityServiceHours>0f->SentenceType.COMMUNITY_SERVICE;else->SentenceType.WARNING}
   val sentence=Sentence("sentence:"+caseId,caseId,report.accusedId,type,law.fine,law.custodyDays,law.communityServiceHours)
   sentences[sentence.id]=sentence; events+=SocietyEvent("SENTENCE_ISSUED",report.communityId,sentence.id,"Applied "+type+" under "+law.title)
   val community=communities.getValue(report.communityId)
   communities[report.communityId]=community.copy(publicOrder=(community.publicOrder-when(law.severity){CrimeSeverity.MINOR->0.2f;CrimeSeverity.MODERATE->0.8f;CrimeSeverity.SERIOUS->1.8f;CrimeSeverity.SEVERE->3f}).coerceAtLeast(0f))
  }
  return SocietyUpdate(snapshot(),events)
 }
 /** Advances custody and service sentences in simulation time. Fines remain recorded obligations until a finance adapter settles them. */
 fun advance(gameDay:Long,deltaSeconds:Float):SocietyUpdate {
  require(gameDay>=0L&&deltaSeconds.isFinite()&&deltaSeconds in 0f..86400f)
  val events=mutableListOf<SocietyEvent>()
  sentences.values.filter{!it.served}.toList().forEach{s->
   val next=when(s.type){
    SentenceType.CUSTODY->{val days=(deltaSeconds/86400f).toInt();s.copy(remainingDays=(s.remainingDays-days).coerceAtLeast(0),served=s.remainingDays-days<=0)}
    SentenceType.COMMUNITY_SERVICE->{val hours=(deltaSeconds/3600f);s.copy(remainingServiceHours=(s.remainingServiceHours-hours).coerceAtLeast(0f),served=s.remainingServiceHours-hours<=0f)}
    SentenceType.FINE,SentenceType.WARNING->s
   }
   sentences[s.id]=next
   if(next.served)events+=SocietyEvent("SENTENCE_COMPLETED",reports.getValue(cases.getValue(s.caseId).reportId).communityId,s.id,"Sentence completed.")
  }
  return SocietyUpdate(snapshot(),events)
 }
 private fun classify(wealth:Float)=when{wealth<10f->SocialClass.UNDERCLASS;wealth<30f->SocialClass.WORKING;wealth<60f->SocialClass.MIDDLE;wealth<85f->SocialClass.UPPER_MIDDLE;else->SocialClass.ELITE}
 private fun requireCharacter(scene:GameObjectScene,id:String) { val obj=scene.find(id)?:error("Character missing."); require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null) }
}
