package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable enum class PoliceCustodyStatus { MOVING_TO_CELL, DETAINED, ESCORTING_TO_COURT, AT_COURT, RELEASED }
@Serializable data class PoliceWarrant(val id:String,val caseId:String,val accusedId:String,val issuedBy:String,val reason:String,val issuedAtDay:Long) {
 init { require(id.isNotBlank()&&caseId.isNotBlank()&&accusedId.isNotBlank()&&issuedBy.isNotBlank()&&reason.isNotBlank()&&issuedAtDay>=0L) }
}
@Serializable data class PoliceOfficer(val characterId:String,val patrolWaypoints:List<Float3>,val nextWaypoint:Int=0) {
 init { require(characterId.isNotBlank()&&patrolWaypoints.isNotEmpty()&&nextWaypoint>=0) }
}
@Serializable data class PoliceCustody(val characterId:String,val warrantId:String,val holdingFacilityId:String,val status:PoliceCustodyStatus,val releasedAt:Float3?=null,val courtPosition:Float3?=null)
@Serializable data class PoliceSnapshot(val officers:List<PoliceOfficer> = emptyList(),val warrants:List<PoliceWarrant> = emptyList(),val custody:List<PoliceCustody> = emptyList(),val facilities:List<PoliceHoldingFacility> = emptyList()) {
 init { require(officers.map{it.characterId}.distinct().size==officers.size&&warrants.map{it.id}.distinct().size==warrants.size&&custody.map{it.characterId}.distinct().size==custody.size&&facilities.map{it.id}.distinct().size==facilities.size) }
}
@Serializable data class PoliceHoldingFacility(val id:String,val rootObjectId:String,val cellPosition:Float3,val releasePosition:Float3) {
 init { require(id.isNotBlank()&&rootObjectId.isNotBlank()) }
}

/** Scene-backed police: waypoint patrols, judicial warrants, physical walking to custody and release movement. */
class PoliceSystem(private val scene:GameObjectScene,private val movement:PopulationMovementSystem,initial:PoliceSnapshot=PoliceSnapshot()) {
 private val officers=linkedMapOf<String,PoliceOfficer>().apply{initial.officers.forEach{put(it.characterId,it)}}
 private val warrants=linkedMapOf<String,PoliceWarrant>().apply{initial.warrants.forEach{put(it.id,it)}}
 private val custody=linkedMapOf<String,PoliceCustody>().apply{initial.custody.forEach{put(it.characterId,it)}}
 private val facilities=linkedMapOf<String,PoliceHoldingFacility>().apply{initial.facilities.forEach{put(it.id,it)}}
 fun snapshot()=PoliceSnapshot(officers.values.toList(),warrants.values.toList(),custody.values.toList(),facilities.values.toList())
 fun custodyOf(characterId:String)=custody[characterId]
 fun warrant(id:String)=warrants[id]

 fun createHoldingFacility(id:String,name:String,origin:Float3):PoliceHoldingFacility {
  require(id.isNotBlank()&&id !in facilities&&name.isNotBlank()&&listOf(origin.x,origin.y,origin.z).all{it.isFinite()})
  val root=scene.create(GameObjectType.EMPTY_PARENT,"$name - Police Holding Facility");root.transform=ObjectTransform(origin)
  fun wall(label:String,p:Float3,s:Float3,color:Float3=Float3(0.42f,0.44f,0.47f)) {
   val o=scene.create(GameObjectType.CUBE,label,root.id);o.transform=ObjectTransform(p,scale=s);o.material=MaterialComponent(color=color);o.collider=o.collider!!.copy(shape=ColliderShape.BOX)
  }
  wall("Holding cell floor",Float3(0f,-0.15f,0f),Float3(8f,0.3f,8f))
  wall("Holding cell rear wall",Float3(0f,1.8f,-4f),Float3(8f,3.6f,0.25f))
  wall("Holding cell left wall",Float3(-4f,1.8f,0f),Float3(0.25f,3.6f,8f))
  wall("Holding cell right wall",Float3(4f,1.8f,0f),Float3(0.25f,3.6f,8f))
  wall("Holding cell front lintel",Float3(0f,3.25f,4f),Float3(8f,0.7f,0.25f))
  for(x in -3..3) wall("Holding cell security bar",Float3(x.toFloat(),1.45f,4f),Float3(0.09f,2.9f,0.09f),Float3(0.18f,0.2f,0.22f))
  return PoliceHoldingFacility(id,root.id,Float3(0f,0f,0f),Float3(0f,0f,6f)).also{facilities[id]=it}
 }

 fun registerOfficer(characterId:String):PoliceOfficer {
  val obj=scene.find(characterId)?:error("Police officer character missing.")
  require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null&&characterId !in officers)
  if(movement.agents().none{it.objectId==characterId})movement.registerResident(characterId,speed=2.2f)
  return PoliceOfficer(characterId,listOf(obj.transform.position)).also{officers[characterId]=it}
 }
 fun assignPatrol(characterId:String,waypoints:List<Float3>):PoliceOfficer {
  require(waypoints.size>=2&&waypoints.all{listOf(it.x,it.y,it.z).all(Float::isFinite)})
  val old=officers[characterId]?:error("Police officer is not registered.")
  return old.copy(patrolWaypoints=waypoints,nextWaypoint=0).also{officers[characterId]=it;movement.setDestination(characterId,waypoints.first())}
 }
 fun issueArrestWarrant(society:SocietySystem,id:String,caseId:String,judgeId:String,reason:String,day:Long):PoliceWarrant {
  require(id !in warrants&&reason.isNotBlank()&&day>=0L)
  val case=society.courtCase(caseId)?:error("Court case does not exist.")
  require(case.status!=CourtCaseStatus.CLOSED){"A warrant cannot be issued for a closed case."}
  val court=society.court(case.courtId)?:error("Court record missing.")
  require(judgeId in court.judges)
  val report=society.crimeReport(case.reportId)?:error("Crime report missing.")
  require(custody[report.accusedId]?.status!=PoliceCustodyStatus.DETAINED)
  return PoliceWarrant(id,caseId,report.accusedId,judgeId,reason,day).also{warrants[id]=it}
 }
 fun executeArrest(warrantId:String,officerId:String,holdingFacilityId:String,interactionRadius:Float=3f):PoliceCustody {
  val warrant=warrants[warrantId]?:error("Arrest warrant missing.")
  require(officerId in officers){"Only a registered police officer can execute an arrest."}
  val facility=facilities[holdingFacilityId]?:error("Holding facility missing.")
  val officer=scene.find(officerId)?:error("Officer missing.")
  val suspect=scene.find(warrant.accusedId)?:error("Accused character missing.")
  require(officer.active&&suspect.active&&suspect.type==GameObjectType.CHARACTER&&suspect.character!=null)
  require(interactionRadius.isFinite()&&interactionRadius>0f&&distance(officer.transform.position,suspect.transform.position)<=interactionRadius)
  require(custody[warrant.accusedId]?.status!=PoliceCustodyStatus.DETAINED)
  if(movement.agents().none{it.objectId==suspect.id})movement.registerResident(suspect.id)
  val root=scene.find(facility.rootObjectId)?:error("Holding facility scene object missing.")
  val target=Float3(root.transform.position.x+facility.cellPosition.x,root.transform.position.y+facility.cellPosition.y,root.transform.position.z+facility.cellPosition.z)
  movement.setDestination(suspect.id,target,speed=1.0f)
  return PoliceCustody(suspect.id,warrantId,holdingFacilityId,PoliceCustodyStatus.MOVING_TO_CELL).also{custody[suspect.id]=it}
 }

 fun escortToCourt(characterId:String,courtPosition:Float3):PoliceCustody {
  val record=custody[characterId]?.takeIf{it.status==PoliceCustodyStatus.DETAINED}?:error("Only a detained person can be escorted to court.")
  require(listOf(courtPosition.x,courtPosition.y,courtPosition.z).all{it.isFinite()})
  movement.setDestination(characterId,courtPosition,speed=1.3f)
  return record.copy(status=PoliceCustodyStatus.ESCORTING_TO_COURT,courtPosition=courtPosition).also{custody[characterId]=it}
 }
 /** Call after movement.advance(): completes arrivals, schedules patrols and releases served detainees. */
 fun advance(society:SocietySystem) {
  officers.values.toList().forEach{officer->
   val agent=movement.agents().firstOrNull{it.objectId==officer.characterId}
   if(agent!=null&&!agent.moving){val next=(officer.nextWaypoint+1)%officer.patrolWaypoints.size;movement.setDestination(officer.characterId,officer.patrolWaypoints[next]);officers[officer.characterId]=officer.copy(nextWaypoint=next)}
  }
  custody.values.toList().forEach{record->
   val obj=scene.find(record.characterId)?:return@forEach
   val facility=facilities[record.holdingFacilityId]?:return@forEach
   val root=scene.find(facility.rootObjectId)?:return@forEach
   val cell=Float3(root.transform.position.x+facility.cellPosition.x,root.transform.position.y+facility.cellPosition.y,root.transform.position.z+facility.cellPosition.z)
   if(record.status==PoliceCustodyStatus.MOVING_TO_CELL) {
    if(distance(obj.transform.position,cell)<=1.5f) custody[record.characterId]=record.copy(status=PoliceCustodyStatus.DETAINED,courtPosition=null)
   } else if(record.status==PoliceCustodyStatus.ESCORTING_TO_COURT) {
    val destination=record.courtPosition?:return@forEach
    if(distance(obj.transform.position,destination)<=1.5f) custody[record.characterId]=record.copy(status=PoliceCustodyStatus.AT_COURT)
   } else if(record.status==PoliceCustodyStatus.DETAINED||record.status==PoliceCustodyStatus.AT_COURT) {
    val warrant=warrants[record.warrantId]?:return@forEach
    val courtCase=society.courtCase(warrant.caseId)
    if(courtCase?.status==CourtCaseStatus.CLOSED) {
     val related=society.snapshot().sentences.filter{it.caseId==warrant.caseId}
     val custodySentences=related.filter{it.type==SentenceType.CUSTODY}
     val mustReturnToCell=courtCase.verdict==Verdict.GUILTY&&custodySentences.any{!it.served}
     if(mustReturnToCell&&record.status==PoliceCustodyStatus.AT_COURT) {
      movement.setDestination(record.characterId,cell,speed=1.0f)
      custody[record.characterId]=record.copy(status=PoliceCustodyStatus.MOVING_TO_CELL,courtPosition=null)
     } else if(!mustReturnToCell) {
      val release=Float3(root.transform.position.x+facility.releasePosition.x,root.transform.position.y+facility.releasePosition.y,root.transform.position.z+facility.releasePosition.z)
      movement.setDestination(record.characterId,release,speed=1.2f)
      custody[record.characterId]=record.copy(status=PoliceCustodyStatus.RELEASED,releasedAt=release,courtPosition=null)
     }
    }
   }
  }
 }
 private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}

/** One fixed-step owner for society, fines, police, population and civilization progression. */
class SocietySimulationRuntime(
 private val scene:GameObjectScene,
 private val society:SocietySystem,
 private val economy:EconomyMarketSystem,
 private val movement:PopulationMovementSystem,
 private val police:PoliceSystem,
 private val settlements:CitySettlementSystem,
 private val production:CraftingProductionSystem?=null,
 private val advancePopulation:Boolean=true
) {
 private val communitySettlements=linkedMapOf<String,String>()
 private val treasuryWallets=linkedMapOf<String,String>()
 private var elapsedSeconds=0.0
 private var metricsAccumulator=0f
 fun bindCommunityToSettlement(communityId:String,settlementId:String,treasuryWalletId:String?=null) {
  val settlement=settlements.settlement(settlementId)?:error("Settlement does not exist.")
  require(society.community(communityId)!=null)
  val walletId=treasuryWalletId?:settlement.treasuryOwnerId
  require(walletId.isNotBlank())
  if(economy.snapshot().wallets.none{it.ownerId==walletId}) economy.openWallet(walletId,0L)
  communitySettlements[communityId]=settlementId;treasuryWallets[communityId]=walletId
 }
 fun advance(deltaSeconds:Float):SocietyUpdate {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
  if(deltaSeconds==0f)return SocietyUpdate(society.snapshot(),emptyList())
  if(advancePopulation) movement.advance(deltaSeconds)
  production?.advance(scene,deltaSeconds)
  police.advance(society)
  elapsedSeconds+=deltaSeconds.toDouble()
  val update=society.advance((elapsedSeconds/86400.0).toLong(),deltaSeconds,economy,treasuryWallets)
  metricsAccumulator+=deltaSeconds
  if(metricsAccumulator>=5f){metricsAccumulator%=5f;updateCivilizations()}
  return update
 }
 private fun updateCivilizations() {
  communitySettlements.forEach{(communityId,settlementId)->
   var community=society.community(communityId)?:return@forEach
   val settlement=settlements.settlement(settlementId)?:return@forEach
   val gameDay=(elapsedSeconds/86400.0).toLong()
   settlement.residents.forEach{resident->
    val wealth=(kotlin.math.ln(1.0+economy.wallet(resident.characterId).balanceMinor.toDouble())*12.0).toFloat().coerceIn(0f,100f)
    val existing=community.members.firstOrNull{it.characterId==resident.characterId}
    if(existing==null && society.memberOf(resident.characterId)==null) {
     society.addMember(scene,communityId,resident.characterId,wealth,"RESIDENT",Lifestyle.URBAN,gameDay)
    } else if(existing!=null) {
     society.updateMemberEconomy(communityId,resident.characterId,wealth,existing.occupation,existing.lifestyle)
    }
   }
   community=society.community(communityId)?:return@forEach
   val report=settlements.report(settlementId)
   val averageCoverage=if(report.services.isEmpty())0f else report.services.map{it.coverageRatio}.average().toFloat()
   val facilityScore=(report.facilityCount*5f+report.roadCount*3f+averageCoverage*25f+report.population.coerceAtMost(100)*0.1f).coerceAtMost(70f)
   val treasury=economy.wallet(treasuryWallets.getValue(communityId)).balanceMinor
   val residentWallets=community.members.map{it.characterId}.toSet()
   val turnover=economy.tradeHistory().filter{it.ownerId in residentWallets}.fold(0.0){sum,trade->sum+trade.totalMinor.toDouble()}
   val claimedProduction=production?.snapshot()?.jobs?.count{it.status==ProductionJobStatus.CLAIMED&&it.characterId in residentWallets}?:0
   val economicScore=(kotlin.math.ln(1.0+treasury.toDouble())*1.5+kotlin.math.ln(1.0+turnover)*2.0+claimedProduction*0.2).toFloat().coerceIn(0f,30f)
   val infrastructure=(facilityScore+economicScore).coerceIn(0f,100f)
   val education=report.services.firstOrNull{it.service==CityServiceKind.EDUCATION}?.coverageRatio?.times(100.0)?.toFloat()?:0f
   society.setDevelopmentMetrics(communityId,infrastructure,community.publicOrder,education)
  }
 }
}
