package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable enum class CriminalActivityKind { THEFT, FRAUD, SMUGGLING, BLACK_MARKET_PURCHASE }
@Serializable enum class CriminalActivityStatus { ACTIVE, COMPLETED, DETECTED }
@Serializable enum class CriminalPursuitStatus { ACTIVE, CONTACT, ARRESTED, LOST }
@Serializable data class CriminalGang(val id:String,val communityId:String,val name:String,val leaderId:String,val memberIds:Set<String>,val territoryCenter:Float3,val territoryRadius:Float=30f,val influence:Float=0f,val policeHeat:Float=0f) {
 init { require(listOf(id,communityId,name,leaderId).all{it.isNotBlank()}&&leaderId in memberIds&&memberIds.isNotEmpty()&&territoryRadius.isFinite()&&territoryRadius in 2f..500f&&influence.isFinite()&&influence>=0f&&policeHeat.isFinite()&&policeHeat in 0f..100f) }
}
@Serializable data class CriminalBlackMarket(val id:String,val communityId:String,val gangId:String?,val marketId:String,val sceneObjectId:String,val illicitGoodIds:Set<String>) {
 init { require(listOf(id,communityId,marketId,sceneObjectId).all{it.isNotBlank()}&&illicitGoodIds.isNotEmpty()) }
}
@Serializable data class CriminalActivity(val id:String,val communityId:String,val actorId:String,val kind:CriminalActivityKind,val victimId:String?=null,val gangId:String?=null,val marketId:String?=null,val goodId:String?=null,val quantity:Int=0,val amountMinor:Long=0L,val durationSeconds:Float=1f,val elapsedSeconds:Float=0f,val detectionRisk:Float=0.25f,val status:CriminalActivityStatus=CriminalActivityStatus.ACTIVE,val reportId:String?=null) {
 init { require(listOf(id,communityId,actorId).all{it.isNotBlank()}&&quantity>=0&&amountMinor>=0L&&durationSeconds.isFinite()&&durationSeconds in 0.1f..86400f&&elapsedSeconds.isFinite()&&elapsedSeconds>=0f&&detectionRisk.isFinite()&&detectionRisk in 0f..1f) }
}
@Serializable data class CriminalPursuit(val id:String,val reportId:String,val suspectId:String,val officerId:String,val status:CriminalPursuitStatus,val lastKnownPosition:Float3)
@Serializable data class CriminalActivitySnapshot(val gangs:List<CriminalGang> = emptyList(),val blackMarkets:List<CriminalBlackMarket> = emptyList(),val activities:List<CriminalActivity> = emptyList(),val pursuits:List<CriminalPursuit> = emptyList()) {
 init { require(gangs.map{it.id}.distinct().size==gangs.size&&blackMarkets.map{it.id}.distinct().size==blackMarkets.size&&activities.map{it.id}.distinct().size==activities.size&&pursuits.map{it.id}.distinct().size==pursuits.size) }
}

/** Executable crime-economy simulation with real wallet/inventory transactions, scene markets, gang state and police pursuit. */
class CriminalActivitySystem(private val scene:GameObjectScene,private val economy:EconomyMarketSystem,private val society:SocietySystem,private val police:PoliceSystem,private val movement:PopulationMovementSystem,initial:CriminalActivitySnapshot=CriminalActivitySnapshot()) {
 private val gangs=linkedMapOf<String,CriminalGang>().apply{initial.gangs.forEach{put(it.id,it)}}
 private val markets=linkedMapOf<String,CriminalBlackMarket>().apply{initial.blackMarkets.forEach{put(it.id,it)}}
 private val activities=linkedMapOf<String,CriminalActivity>().apply{initial.activities.forEach{put(it.id,it)}}
 private val pursuits=linkedMapOf<String,CriminalPursuit>().apply{initial.pursuits.forEach{put(it.id,it)}}
 fun snapshot()=CriminalActivitySnapshot(gangs.values.toList(),markets.values.toList(),activities.values.toList(),pursuits.values.toList())
 fun gang(id:String)=gangs[id]
 fun captureGangTerritory(id:String,center:Float3):CriminalGang {
  require(listOf(center.x,center.y,center.z).all{it.isFinite()})
  val old=gangs[id]?:error("Gang missing.")
  return old.copy(territoryCenter=center).also{gangs[id]=it}
 }
 fun applyGangPressure(id:String,influenceDelta:Float,policeHeatDelta:Float):CriminalGang {
  require(influenceDelta.isFinite()&&influenceDelta>=0f&&policeHeatDelta.isFinite()&&policeHeatDelta>=0f)
  val old=gangs[id]?:error("Gang missing.")
  return old.copy(influence=old.influence+influenceDelta,policeHeat=(old.policeHeat+policeHeatDelta).coerceAtMost(100f)).also{gangs[id]=it}
 }
 fun activity(id:String)=activities[id]
 fun gangsInCommunity(id:String)=gangs.values.filter{it.communityId==id}

 fun createGang(id:String,communityId:String,name:String,leaderId:String,members:Set<String>,territoryCenter:Float3,territoryRadius:Float=30f):CriminalGang {
  require(id.isNotBlank()&&id !in gangs&&name.isNotBlank()&&members.isNotEmpty()&&leaderId in members)
  val community=society.community(communityId)?:error("Community missing.")
  require(members.all{m->community.members.any{it.characterId==m}&&isCharacter(m)})
  require(gangs.values.none{g->g.memberIds.any{it in members}}){"A character cannot belong to two gangs."}
  return CriminalGang(id,communityId,name,leaderId,members,territoryCenter,territoryRadius).also{gangs[id]=it}
 }
 fun recruit(gangId:String,characterId:String):CriminalGang {
  val g=gangs[gangId]?:error("Gang missing.")
  require(society.community(g.communityId)?.members?.any{it.characterId==characterId}==true&&isCharacter(characterId))
  require(gangs.values.none{it.id!=gangId&&characterId in it.memberIds})
  return g.copy(memberIds=g.memberIds+characterId).also{gangs[gangId]=it}
 }
 fun registerBlackMarket(id:String,communityId:String,name:String,position:Float3,goodIds:Set<String>,initialStock:Int=20,treasuryMinor:Long=100_000L,gangId:String?=null):CriminalBlackMarket {
  require(id.isNotBlank()&&id !in markets&&name.isNotBlank()&&goodIds.isNotEmpty()&&initialStock>=0&&treasuryMinor>=0L)
  require(society.community(communityId)!=null&&goodIds.all{economy.good(it)!=null}&&(gangId==null||gangs[gangId]?.communityId==communityId))
  val root=scene.create(GameObjectType.EMPTY_PARENT,name+" - Unlicensed Exchange");root.transform=ObjectTransform(position)
  val counter=scene.create(GameObjectType.CUBE,"Black market trading counter",root.id)
  counter.transform=ObjectTransform(Float3(0f,0.65f,0f),scale=Float3(4f,1.3f,1.2f))
  counter.material=MaterialComponent(color=Float3(0.22f,0.19f,0.16f),roughness=0.8f)
  counter.collider=counter.collider!!.copy(shape=ColliderShape.BOX)
  val marketId="black-market:"+id
  economy.registerMarket(scene,marketId,name,root.id,goodIds.associateWith{initialStock},goodIds.associateWith{initialStock.coerceAtLeast(1)*2},treasuryMinor,0.8,0.0)
  return CriminalBlackMarket(id,communityId,gangId,marketId,root.id,goodIds).also{markets[id]=it}
 }
 fun beginTheft(id:String,communityId:String,actorId:String,victimId:String,amountMinor:Long,gangId:String?=null,durationSeconds:Float=1f,detectionRisk:Float=0.35f)=beginTransfer(id,communityId,actorId,victimId,amountMinor,CriminalActivityKind.THEFT,gangId,durationSeconds,detectionRisk,2.5f)
 fun beginFraud(id:String,communityId:String,actorId:String,victimId:String,amountMinor:Long,gangId:String?=null,durationSeconds:Float=2f,detectionRisk:Float=0.55f)=beginTransfer(id,communityId,actorId,victimId,amountMinor,CriminalActivityKind.FRAUD,gangId,durationSeconds,detectionRisk,6f)
 private fun beginTransfer(id:String,communityId:String,actorId:String,victimId:String,amount:Long,kind:CriminalActivityKind,gangId:String?,duration:Float,risk:Float,radius:Float):CriminalActivity {
  require(amount>0L&&actorId!=victimId);requireMember(communityId,actorId);requireMember(communityId,victimId)
  require(distance(pos(actorId),pos(victimId))<=radius&&economy.wallet(victimId).balanceMinor>=amount)
  validateGang(gangId,communityId,actorId)
  return add(CriminalActivity(id,communityId,actorId,kind,victimId,gangId=gangId,amountMinor=amount,durationSeconds=duration,detectionRisk=risk))
 }
 fun beginSmuggling(id:String,communityId:String,actorId:String,blackMarketId:String,goodId:String,quantity:Int,gangId:String?=null,durationSeconds:Float=3f,detectionRisk:Float=0.45f):CriminalActivity {
  requireMember(communityId,actorId);validateGang(gangId,communityId,actorId)
  val market=markets[blackMarketId]?:error("Black market missing.")
  require(market.communityId==communityId&&goodId in market.illicitGoodIds&&quantity>0&&economy.inventory(actorId).quantities[goodId]?.let{it>=quantity}==true)
  require(distance(pos(actorId),pos(market.sceneObjectId))<=4f)
  return add(CriminalActivity(id,communityId,actorId,CriminalActivityKind.SMUGGLING,gangId=gangId,marketId=market.marketId,goodId=goodId,quantity=quantity,durationSeconds=durationSeconds,detectionRisk=detectionRisk))
 }
 fun beginBlackMarketPurchase(id:String,communityId:String,actorId:String,blackMarketId:String,goodId:String,quantity:Int,gangId:String?=null,durationSeconds:Float=1.5f,detectionRisk:Float=0.3f):CriminalActivity {
  requireMember(communityId,actorId);validateGang(gangId,communityId,actorId)
  val market=markets[blackMarketId]?:error("Black market missing.")
  require(market.communityId==communityId&&goodId in market.illicitGoodIds&&quantity>0&&economy.market(market.marketId)?.stock?.firstOrNull{it.goodId==goodId}?.quantity?.let{it>=quantity}==true)
  require(distance(pos(actorId),pos(market.sceneObjectId))<=4f)
  val total=Math.multiplyExact(economy.quote(market.marketId,goodId),quantity.toLong())
  require(economy.wallet(actorId).balanceMinor>=total)
  return add(CriminalActivity(id,communityId,actorId,CriminalActivityKind.BLACK_MARKET_PURCHASE,gangId=gangId,marketId=market.marketId,goodId=goodId,quantity=quantity,amountMinor=total,durationSeconds=durationSeconds,detectionRisk=detectionRisk))
 }
 private fun add(a:CriminalActivity):CriminalActivity {require(a.id !in activities);activities[a.id]=a;return a}
 private fun isCharacter(id:String)=scene.find(id)?.let{it.active&&it.type==GameObjectType.CHARACTER&&it.character!=null}==true
 private fun requireMember(communityId:String,id:String){require(society.community(communityId)?.members?.any{it.characterId==id}==true&&isCharacter(id))}
 private fun validateGang(gangId:String?,communityId:String,actorId:String){if(gangId!=null)require(gangs[gangId]?.let{it.communityId==communityId&&actorId in it.memberIds}==true)}
 private fun pos(id:String)=scene.find(id)?.transform?.position?:error("Scene object missing: "+id)
 private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
 fun advance(deltaSeconds:Float) {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
  activities.values.toList().filter{it.status==CriminalActivityStatus.ACTIVE}.forEach{old->
   val next=old.copy(elapsedSeconds=(old.elapsedSeconds+deltaSeconds).coerceAtMost(old.durationSeconds))
   if(next.elapsedSeconds<next.durationSeconds){activities[old.id]=next;return@forEach}
   when(next.kind){
    CriminalActivityKind.THEFT,CriminalActivityKind.FRAUD->economy.transfer(next.victimId!!,next.actorId,next.amountMinor)
    CriminalActivityKind.SMUGGLING->economy.sell(scene,next.actorId,next.marketId!!,next.goodId!!,next.quantity,4f)
    CriminalActivityKind.BLACK_MARKET_PURCHASE->economy.buy(scene,next.actorId,next.marketId!!,next.goodId!!,next.quantity,4f)
   }
   val roll=((next.id.hashCode() xor next.actorId.hashCode()) and Int.MAX_VALUE).toDouble()/Int.MAX_VALUE.toDouble()
   if(roll<next.detectionRisk.toDouble()){
    val reporter=next.victimId?:society.community(next.communityId)!!.members.firstOrNull{it.characterId!=next.actorId}?.characterId?:next.actorId
    val lawId="crime-"+next.kind.name.lowercase()
    if(society.law(lawId)==null)society.defineLaw(CommunityLaw(lawId,next.kind.name.replace('_',' '),"Simulated criminal offense.",when(next.kind){CriminalActivityKind.FRAUD,CriminalActivityKind.SMUGGLING->CrimeSeverity.SERIOUS;else->CrimeSeverity.MODERATE},next.amountMinor.coerceAtMost(100_000L).toFloat(),if(next.kind==CriminalActivityKind.FRAUD||next.kind==CriminalActivityKind.SMUGGLING)3 else 1,0f))
    val report=society.fileCrime(scene,"crime-report:"+next.id,next.communityId,lawId,next.actorId,next.victimId,reporter,0L,listOf(CrimeEvidence("crime-evidence:"+next.id,"Detected "+next.kind.name.lowercase().replace('_',' ')+" activity and transaction trail.",next.detectionRisk.coerceAtLeast(0.5f),reporter)))
    val trace=scene.create(GameObjectType.CUBE,"Crime scene trace "+next.id)
    trace.transform=ObjectTransform(pos(next.actorId))
    trace.collider=trace.collider!!.copy(shape=ColliderShape.BOX)
    police.registerEvidenceTarget(society,"crime-scene-evidence:"+next.id,report.id,trace.id,"Physical trace recorded at the simulated offense location.",next.detectionRisk.coerceAtLeast(0.5f),reporter)
    val dispatched=police.dispatchVehicleToReport(society,report.id)
    startPursuit(report.id,dispatched?.officerId)
    val pursuitOfficer=pursuits.values.firstOrNull{it.reportId==report.id}?.officerId
    val investigator=police.snapshot().officers.firstOrNull{it.characterId!=pursuitOfficer&&pursuits.values.none{p->p.officerId==it.characterId&&(p.status==CriminalPursuitStatus.ACTIVE||p.status==CriminalPursuitStatus.CONTACT)}}
    if(investigator!=null)police.startInvestigation(society,"auto-investigation:"+next.id,report.id,investigator.characterId)
    next.gangId?.let{g->gangs[g]?.let{gangs[g]=it.copy(policeHeat=(it.policeHeat+12f).coerceAtMost(100f))}}
    activities[old.id]=next.copy(status=CriminalActivityStatus.DETECTED,reportId=report.id)
   }else{
    next.gangId?.let{g->gangs[g]?.let{gangs[g]=it.copy(influence=it.influence+1f)}}
    activities[old.id]=next.copy(status=CriminalActivityStatus.COMPLETED)
   }
  }
  pursuits.values.toList().filter{it.status==CriminalPursuitStatus.ACTIVE||it.status==CriminalPursuitStatus.CONTACT}.forEach{p->
   if(police.custodyOf(p.suspectId)?.status?.let{it!=PoliceCustodyStatus.RELEASED}==true){pursuits[p.id]=p.copy(status=CriminalPursuitStatus.ARRESTED);return@forEach}
   val suspect=scene.find(p.suspectId);val officer=scene.find(p.officerId)
   if(suspect==null||!suspect.active||officer==null||!officer.active){pursuits[p.id]=p.copy(status=CriminalPursuitStatus.LOST);return@forEach}
   if(distance(officer.transform.position,suspect.transform.position)<=2.5f){movement.clearDestination(p.officerId);pursuits[p.id]=p.copy(status=CriminalPursuitStatus.CONTACT,lastKnownPosition=suspect.transform.position)}
   else if(distance(p.lastKnownPosition,suspect.transform.position)>1.5f||movement.agents().none{it.objectId==p.officerId&&it.moving}){movement.setDestination(p.officerId,suspect.transform.position,speed=2.8f);pursuits[p.id]=p.copy(status=CriminalPursuitStatus.ACTIVE,lastKnownPosition=suspect.transform.position)}
  }
 }
 private fun startPursuit(reportId:String,excludedOfficerId:String?=null) {
  val report=society.crimeReport(reportId)?:return
  val suspect=scene.find(report.accusedId)?:return
  val assigned=pursuits.values.filter{it.status==CriminalPursuitStatus.ACTIVE||it.status==CriminalPursuitStatus.CONTACT}.map{it.officerId}.toSet()
  val officer=police.snapshot().officers.filter{it.characterId !in assigned&&it.characterId!=excludedOfficerId}.minByOrNull{distance(pos(it.characterId),suspect.transform.position)}?:return
  if(movement.agents().none{it.objectId==officer.characterId})movement.registerResident(officer.characterId,speed=2.8f)
  movement.setDestination(officer.characterId,suspect.transform.position,speed=2.8f)
  val pursuit=CriminalPursuit("pursuit:"+reportId,reportId,suspect.id,officer.characterId,CriminalPursuitStatus.ACTIVE,suspect.transform.position)
  pursuits[pursuit.id]=pursuit
 }
}
