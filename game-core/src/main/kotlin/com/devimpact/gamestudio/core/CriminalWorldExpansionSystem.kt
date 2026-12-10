package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable enum class CriminalDocumentKind { IDENTITY, BUSINESS_LICENSE, CARGO_MANIFEST, CUSTOMS_CLEARANCE }
@Serializable enum class CriminalDocumentStatus { VALID, FORGED, EXPOSED }
@Serializable enum class CriminalConflictStatus { ACTIVE, WON, LOST, CEASEFIRE }
@Serializable enum class CriminalInspectionStatus { CLEARED, CONTRABAND_FOUND, REPORT_FILED }
@Serializable enum class CriminalVehiclePursuitStatus { ACTIVE, ROADBLOCK_DEPLOYED, STOPPED, ESCAPED }
@Serializable data class CriminalIdentityProfile(val characterId:String,val fingerprintCode:String,val dnaProfile:String,val propensity:Float,val notoriety:Float=0f) {
 init { require(characterId.isNotBlank()&&fingerprintCode.isNotBlank()&&dnaProfile.isNotBlank()&&propensity.isFinite()&&propensity in 0f..1f&&notoriety.isFinite()&&notoriety>=0f) }
}
@Serializable data class CriminalDocument(val id:String,val kind:CriminalDocumentKind,val bearerId:String,val issuer:String,val forgedBy:String?,val signature:String,val status:CriminalDocumentStatus,val createdAtSeconds:Float) {
 init { require(listOf(id,bearerId,issuer,signature).all{it.isNotBlank()}&&(forgedBy==null||forgedBy.isNotBlank())&&createdAtSeconds.isFinite()&&createdAtSeconds>=0f) }
}
@Serializable data class CriminalDeception(val id:String,val documentId:String,val actorId:String,val targetId:String,val claimedIdentity:String,val trustBefore:Float,val trustAfter:Float,val exposed:Boolean=false,val reportId:String?=null) {
 init { require(listOf(id,documentId,actorId,targetId,claimedIdentity).all{it.isNotBlank()}&&trustBefore.isFinite()&&trustBefore in 0f..100f&&trustAfter.isFinite()&&trustAfter in 0f..100f) }
}
@Serializable data class CriminalGangConflict(val id:String,val attackerGangId:String,val defenderGangId:String,val territoryCenter:Float3,val startedAtSeconds:Float,val durationSeconds:Float,val progress:Float=0f,val status:CriminalConflictStatus=CriminalConflictStatus.ACTIVE) {
 init { require(listOf(id,attackerGangId,defenderGangId).all{it.isNotBlank()}&&attackerGangId!=defenderGangId&&startedAtSeconds.isFinite()&&startedAtSeconds>=0f&&durationSeconds.isFinite()&&durationSeconds>0f&&progress.isFinite()&&progress in 0f..100f) }
}
@Serializable data class CriminalExtortion(val id:String,val gangId:String,val victimId:String,val payerId:String,val amountMinor:Long,val dueSeconds:Float,val paid:Boolean=false) {
 init { require(listOf(id,gangId,victimId,payerId).all{it.isNotBlank()}&&amountMinor>0L&&dueSeconds.isFinite()&&dueSeconds>=0f) }
}
@Serializable data class CriminalBorderCheckpoint(val id:String,val sceneObjectId:String,val depotId:String,val radius:Float,val controlledGoodIds:Set<String>) {
 init { require(listOf(id,sceneObjectId,depotId).all{it.isNotBlank()}&&radius.isFinite()&&radius in 2f..100f&&controlledGoodIds.isNotEmpty()) }
}
@Serializable data class CriminalCargoInspection(val id:String,val checkpointId:String,val vehicleId:String,val inspectedAtSeconds:Float,val contraband:Map<String,Int>,val status:CriminalInspectionStatus,val reportId:String?=null,val seized:Map<String,Int> = emptyMap()) {
 init { require(listOf(id,checkpointId,vehicleId).all{it.isNotBlank()}&&inspectedAtSeconds.isFinite()&&inspectedAtSeconds>=0f&&contraband.values.all{it>0}) }
}
@Serializable data class CriminalVehiclePursuit(val id:String,val suspectVehicleId:String,val policeVehicleIds:List<String>,val roadblockObjectIds:List<String>,val status:CriminalVehiclePursuitStatus,val startedAtSeconds:Float,val lastKnownPosition:Float3) {
 init { require(listOf(id,suspectVehicleId).all{it.isNotBlank()}&&policeVehicleIds.isNotEmpty()&&startedAtSeconds.isFinite()&&startedAtSeconds>=0f) }
}
@Serializable data class CriminalForensicSample(val id:String,val sceneObjectId:String,val fingerprintCode:String,val dnaProfile:String,val sourceCharacterId:String,val chainOfCustody:List<String>,val contamination:Float=0f) {
 init { require(listOf(id,sceneObjectId,fingerprintCode,dnaProfile,sourceCharacterId).all{it.isNotBlank()}&&chainOfCustody.isNotEmpty()&&contamination.isFinite()&&contamination in 0f..1f) }
}
@Serializable data class CriminalWorldSnapshot(
 val identities:List<CriminalIdentityProfile> = emptyList(),val documents:List<CriminalDocument> = emptyList(),
 val deceptions:List<CriminalDeception> = emptyList(),val conflicts:List<CriminalGangConflict> = emptyList(),
 val extortions:List<CriminalExtortion> = emptyList(),val checkpoints:List<CriminalBorderCheckpoint> = emptyList(),
 val inspections:List<CriminalCargoInspection> = emptyList(),val vehiclePursuits:List<CriminalVehiclePursuit> = emptyList(),
 val forensicSamples:List<CriminalForensicSample> = emptyList(),val health:List<CharacterHealthState> = emptyList(),
 val elapsedSeconds:Float = 0f,val autonomousAccumulator:Float = 0f,
 val criminalEconomy:CriminalActivitySnapshot = CriminalActivitySnapshot()
) {
 init { require(elapsedSeconds.isFinite()&&elapsedSeconds>=0f&&autonomousAccumulator.isFinite()&&autonomousAccumulator>=0f) }
}

/**
 * Autonomous criminal population, document fraud, gang conflict/extortion, border cargo inspection,
 * coordinated vehicle interception and simulated forensic profile matching.
 */
class CriminalWorldExpansionSystem(
 private val scene:GameObjectScene,private val society:SocietySystem,private val economy:EconomyMarketSystem,
 private val police:PoliceSystem,private val movement:PopulationMovementSystem,initial:CriminalWorldSnapshot=CriminalWorldSnapshot(),
 private val populationCapPerCommunity:Int=24,private val transport:VehicleTransportLogisticsSystem=police.transport
) {
 private val identities=linkedMapOf<String,CriminalIdentityProfile>().apply{initial.identities.forEach{put(it.characterId,it)}}
 private val documents=linkedMapOf<String,CriminalDocument>().apply{initial.documents.forEach{put(it.id,it)}}
 private val deceptions=linkedMapOf<String,CriminalDeception>().apply{initial.deceptions.forEach{put(it.id,it)}}
 private val conflicts=linkedMapOf<String,CriminalGangConflict>().apply{initial.conflicts.forEach{put(it.id,it)}}
 private val extortions=linkedMapOf<String,CriminalExtortion>().apply{initial.extortions.forEach{put(it.id,it)}}
 private val checkpoints=linkedMapOf<String,CriminalBorderCheckpoint>().apply{initial.checkpoints.forEach{put(it.id,it)}}
 private val inspections=linkedMapOf<String,CriminalCargoInspection>().apply{initial.inspections.forEach{put(it.id,it)}}
 private val pursuits=linkedMapOf<String,CriminalVehiclePursuit>().apply{initial.vehiclePursuits.forEach{put(it.id,it)}}
 private val samples=linkedMapOf<String,CriminalForensicSample>().apply{initial.forensicSamples.forEach{put(it.id,it)}}
 private val health=linkedMapOf<String,CharacterHealthState>().apply{initial.health.forEach{put(it.characterId,it)}}
 private val criminalActivities=CriminalActivitySystem(scene,economy,society,police,movement,initial.criminalEconomy)
 private var elapsed=initial.elapsedSeconds
 private var autonomousAccumulator=initial.autonomousAccumulator
 init { require(populationCapPerCommunity in 1..500) }
 fun snapshot()=CriminalWorldSnapshot(identities.values.toList(),documents.values.toList(),deceptions.values.toList(),conflicts.values.toList(),extortions.values.toList(),checkpoints.values.toList(),inspections.values.toList(),pursuits.values.toList(),samples.values.toList(),health.values.toList(),elapsed,autonomousAccumulator,criminalActivities.snapshot())
 fun profile(characterId:String)=identities[characterId]
 fun document(id:String)=documents[id]
 fun inspection(id:String)=inspections[id]
 fun pursuit(id:String)=pursuits[id]
 private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
 private fun profileFor(characterId:String,propensity:Float=0.15f):CriminalIdentityProfile=identities.getOrPut(characterId){
  val seed=characterId.hashCode().toUInt().toString(16)
  CriminalIdentityProfile(characterId,"FP-"+seed.take(8),"DNA-"+(characterId.hashCode()*31).toUInt().toString(16),propensity.coerceIn(0f,1f))
 }
 fun registerProfile(characterId:String,propensity:Float):CriminalIdentityProfile {
  val obj=scene.find(characterId)?:error("Character not found.")
  require(obj.active&&obj.character!=null&&propensity.isFinite()&&propensity in 0f..1f)
  return profileFor(characterId,propensity)
 }

 /** Spawns actual Character scene objects and community records; low-wealth residents gain risk, not a fixed criminal label. */
 fun advance(deltaSeconds:Float,autoPopulation:Boolean=true) {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
  elapsed+=deltaSeconds;autonomousAccumulator+=deltaSeconds
  if(autoPopulation&&autonomousAccumulator>=20f){autonomousAccumulator%=20f;spawnAndSocialize()}
  criminalActivities.advance(deltaSeconds)
  advanceConflicts(deltaSeconds)
  advanceExtortions()
  advanceVehiclePursuits()
  checkpoints.values.forEach{checkpoint->inspectNearbyVehicles(checkpoint)}
 }
 private fun spawnAndSocialize() {
  society.snapshot().communities.forEach{community->
   val members=society.community(community.id)?.members?:return@forEach
   val anchor=members.firstNotNullOfOrNull{scene.find(it.characterId)?.takeIf{obj->obj.active}?.transform?.position}?:return@forEach
   if(members.size<populationCapPerCommunity){
    val ordinal=members.size
    val angle=ordinal*2.3999632f
    val radius=1.2f+ordinal%3*0.3f
    val position=Float3(anchor.x+cos(angle)*radius,anchor.y,anchor.z+sin(angle)*radius)
    val resident=scene.create(GameObjectType.CHARACTER,"Resident "+community.id+" "+ordinal)
    resident.transform=ObjectTransform(position)
    val wealth=(8f+(ordinal*13%65)).coerceIn(1f,80f)
    society.addMember(scene,community.id,resident.id,wealth,"CIVILIAN",Lifestyle.URBAN,(elapsed/86400f).toLong())
    if(economy.snapshot().wallets.none{it.ownerId==resident.id})economy.openWallet(resident.id,(wealth*80f).toLong())
    movement.registerResident(resident.id)
    val risk=(0.12f+(55f-wealth).coerceAtLeast(0f)/80f).coerceIn(0.08f,0.82f)
    profileFor(resident.id,risk)
   }
   val current=society.community(community.id)!!.members
   current.forEach{member->
    val obj=scene.find(member.characterId)?:return@forEach
    if(economy.snapshot().wallets.none{it.ownerId==member.characterId})economy.openWallet(member.characterId,2_000L)
    val risk=(0.12f+(35f-member.wealthIndex).coerceAtLeast(0f)/70f).coerceIn(0.05f,0.8f)
    profileFor(member.characterId,risk)
   }
   val candidates=current.filter{m->profileFor(m.characterId).propensity>=0.58f&&scene.find(m.characterId)?.active==true}
   val gangId="auto-gang:"+community.id
   if(candidates.size>=3&&criminalActivities.gangsInCommunity(community.id).isEmpty()){
    val leader=candidates.first()
    val center=scene.find(leader.characterId)!!.transform.position
    runCatching{criminalActivities.createGang(gangId,community.id,"Local Crew",leader.characterId,candidates.take(3).map{it.characterId}.toSet(),center)}
   }
   var gang=criminalActivities.gangsInCommunity(community.id).firstOrNull()
   gang?.let{g->candidates.filter{it.characterId !in g.memberIds}.take(2).forEach{candidate->runCatching{gang=criminalActivities.recruit(g.id,candidate.characterId)}}}
   val actor=candidates.firstOrNull{a->current.any{v->v.characterId!=a.characterId&&economy.wallet(v.characterId).balanceMinor>=100L&&scene.find(v.characterId)?.let{distance(scene.find(a.characterId)!!.transform.position,it.transform.position)<=6f}==true}}
   if(actor!=null){
    val victim=current.firstOrNull{v->v.characterId!=actor.characterId&&economy.wallet(v.characterId).balanceMinor>=100L&&scene.find(v.characterId)?.let{distance(scene.find(actor.characterId)!!.transform.position,it.transform.position)<=6f}==true}
    if(victim!=null&&gang?.memberIds?.contains(actor.characterId)==true){
     val id="autonomous-fraud:"+community.id+":"+elapsed.toLong()
     runCatching{criminalActivities.beginFraud(id,community.id,actor.characterId,victim.characterId,100L,gang.id,0.5f,0.25f)}
    }
   }
  }
 }
 fun createGang(id:String,communityId:String,name:String,leaderId:String,members:Set<String>,territoryCenter:Float3,territoryRadius:Float=30f):CriminalGang = criminalActivities.createGang(id,communityId,name,leaderId,members,territoryCenter,territoryRadius)
 fun recruitGangMember(gangId:String,characterId:String):CriminalGang = criminalActivities.recruit(gangId,characterId)
 fun issueForgedDocument(id:String,kind:CriminalDocumentKind,bearerId:String,issuer:String,forgerId:String):CriminalDocument {
  require(id.isNotBlank()&&id !in documents&&scene.find(bearerId)?.active==true&&scene.find(forgerId)?.active==true&&issuer.isNotBlank())
  val signature="SIG-"+(id+issuer+forgerId).hashCode().toUInt().toString(16)
  return CriminalDocument(id,kind,bearerId,issuer,forgerId,signature,CriminalDocumentStatus.FORGED,elapsed).also{documents[id]=it}
 }
 fun issueLegitimateDocument(id:String,kind:CriminalDocumentKind,bearerId:String,issuer:String,signature:String):CriminalDocument {
  require(id.isNotBlank()&&id !in documents&&scene.find(bearerId)?.active==true&&issuer.isNotBlank()&&signature.isNotBlank())
  return CriminalDocument(id,kind,bearerId,issuer,null,signature,CriminalDocumentStatus.VALID,elapsed).also{documents[id]=it}
 }
 fun presentDocument(id:String,actorId:String,targetId:String,claimedIdentity:String,trust:Float=50f):CriminalDeception {
  require(id !in deceptions&&trust.isFinite()&&trust in 0f..100f&&scene.find(actorId)?.active==true&&scene.find(targetId)?.active==true)
  val doc=documents.values.firstOrNull{it.bearerId==actorId&&it.kind.name.contains("IDENTITY")}?:error("No identity document carried by actor.")
  val verification=((doc.signature.hashCode() xor targetId.hashCode()) and Int.MAX_VALUE)%100
  val exposed=doc.status==CriminalDocumentStatus.EXPOSED||verification<25
  val next=(trust+if(exposed)-35f else 18f).coerceIn(0f,100f)
  val result=CriminalDeception(id,doc.id,actorId,targetId,claimedIdentity,trust,next,exposed)
  deceptions[id]=result
  if(exposed)documents[doc.id]=doc.copy(status=CriminalDocumentStatus.EXPOSED)
  return result
 }
 /** Completes a successful forged-document confidence scam with an actual wallet transfer and police report. */
 fun executeDocumentFraud(deceptionId:String,amountMinor:Long):CriminalDeception {
  require(amountMinor>0L)
  val deception=deceptions[deceptionId]?:error("Deception interaction missing.")
  require(!deception.exposed&&deception.trustAfter>=60f){"Target did not trust the forged claim."}
  require(society.memberOf(deception.targetId)!=null&&society.memberOf(deception.actorId)?.id==society.memberOf(deception.targetId)?.id)
  require(economy.wallet(deception.targetId).balanceMinor>=amountMinor)
  economy.transfer(deception.targetId,deception.actorId,amountMinor)
  val communityId=society.memberOf(deception.actorId)!!.id
  val lawId="forged-document-fraud"
  if(society.law(lawId)==null)society.defineLaw(CommunityLaw(lawId,"Forged document fraud","Obtaining funds through deceptive identity documents.",CrimeSeverity.SERIOUS,amountMinor.coerceAtMost(100_000L).toFloat(),2,0f))
  val report=society.fileCrime(scene,"document-fraud:"+deception.id,communityId,lawId,deception.actorId,deception.targetId,deception.targetId,0L,listOf(CrimeEvidence("document-fraud-evidence:"+deception.id,"Forged document "+deception.documentId+" used to obtain funds.",0.9f,deception.targetId)))
  val updated=deception.copy(reportId=report.id)
  deceptions[deceptionId]=updated
  return updated
 }
 fun beginExtortion(id:String,gangId:String,victimId:String,payerId:String,amountMinor:Long,dueSeconds:Float):CriminalExtortion {
  require(id.isNotBlank()&&id !in extortions&&amountMinor>0L&&scene.find(victimId)?.active==true&&economy.wallet(payerId).balanceMinor>=amountMinor)
  val gang=criminalActivities.gangsInCommunity(society.memberOf(victimId)?.id?:"").firstOrNull{it.id==gangId}?:error("Gang not found.")
  require(gang.memberIds.any{scene.find(it)?.active==true})
  val victimPosition=scene.find(victimId)!!.transform.position
  gang.memberIds.forEach{member->scene.find(member)?.takeIf{it.active}?.let{obj->if(movement.agents().none{it.objectId==member})movement.registerResident(member,2.5f);movement.setDestination(member,victimPosition,2.5f)}}
  return CriminalExtortion(id,gangId,victimId,payerId,amountMinor,dueSeconds).also{extortions[id]=it}
 }
 private fun advanceExtortions(){
  extortions.values.filter{!it.paid&&it.dueSeconds<=elapsed}.toList().forEach{e->
   val gang=criminalActivities.gangsInCommunity(society.memberOf(e.victimId)?.id?:"").firstOrNull{it.id==e.gangId}
   val recipient=gang?.leaderId?:return@forEach
   val victimPosition=scene.find(e.victimId)?.transform?.position?:return@forEach
   val intimidationReached=gang.memberIds.any{member->scene.find(member)?.let{it.active&&distance(it.transform.position,victimPosition)<=3f}==true}
   if(intimidationReached&&economy.wallet(e.payerId).balanceMinor>=e.amountMinor){economy.transfer(e.payerId,recipient,e.amountMinor);extortions[e.id]=e.copy(paid=true)}
  }
 }
 fun startTerritoryConflict(id:String,attackerGangId:String,defenderGangId:String,center:Float3,durationSeconds:Float=45f):CriminalGangConflict {
  require(id.isNotBlank()&&id !in conflicts)
  val allGangs=society.snapshot().communities.flatMap{criminalActivities.gangsInCommunity(it.id)}.associateBy{it.id}
  require(allGangs.containsKey(attackerGangId)&&allGangs.containsKey(defenderGangId))
  return CriminalGangConflict(id,attackerGangId,defenderGangId,center,elapsed,durationSeconds).also{conflicts[id]=it}
 }
 private fun advanceConflicts(delta:Float){
  conflicts.values.filter{it.status==CriminalConflictStatus.ACTIVE}.toList().forEach{c->
   val allGangs=society.snapshot().communities.flatMap{criminalActivities.gangsInCommunity(it.id)}
   val a=allGangs.firstOrNull{it.id==c.attackerGangId};val d=allGangs.firstOrNull{it.id==c.defenderGangId}
   if(a==null||d==null){conflicts[c.id]=c.copy(status=CriminalConflictStatus.CEASEFIRE);return@forEach}
   val activeAttackers=a.memberIds.mapNotNull{scene.find(it)?.takeIf{obj->obj.active}}
   val activeDefenders=d.memberIds.mapNotNull{scene.find(it)?.takeIf{obj->obj.active}}
   (activeAttackers+activeDefenders).forEach{fighter->
    if(movement.agents().none{it.objectId==fighter.id})movement.registerResident(fighter.id,2.0f)
    if(distance(fighter.transform.position,c.territoryCenter)>2.2f)movement.setDestination(fighter.id,c.territoryCenter,2.0f)
   }
   activeAttackers.forEach{attacker->activeDefenders.forEach{defender->
    if(distance(attacker.transform.position,defender.transform.position)<=2.2f){
     val aState=health.getOrPut(attacker.id){HealthInjuryDiseaseSystem.create(attacker.id)}
     val dState=health.getOrPut(defender.id){HealthInjuryDiseaseSystem.create(defender.id)}
     if(aState.alive)health[attacker.id]=HealthInjuryDiseaseSystem.applyDamage(aState,delta*5f,BodyRegion.TORSO,WeaponDamageType.MELEE).state
     if(dState.alive)health[defender.id]=HealthInjuryDiseaseSystem.applyDamage(dState,delta*5f,BodyRegion.TORSO,WeaponDamageType.MELEE).state
    }
   }}
   val attackHealth=activeAttackers.sumOf{(health[it.id]?.health?:100f).toDouble()}
   val defendHealth=activeDefenders.sumOf{(health[it.id]?.health?:100f).toDouble()}
   val eliminated=activeAttackers.isEmpty()||activeDefenders.isEmpty()||activeAttackers.all{health[it.id]?.alive==false}||activeDefenders.all{health[it.id]?.alive==false}
   val progress=(c.progress+delta/c.durationSeconds*100f).coerceAtMost(100f)
   val finished=eliminated||progress>=100f
   val attackerWon=when{activeAttackers.isEmpty()->false;activeDefenders.isEmpty()->true;attackHealth==defendHealth->a.influence>=d.influence;else->attackHealth>defendHealth}
   val status=if(!finished)CriminalConflictStatus.ACTIVE else if(attackerWon)CriminalConflictStatus.WON else CriminalConflictStatus.LOST
   if(finished){val winner=if(attackerWon)a.id else d.id;criminalActivities.applyGangPressure(winner,8f,10f);criminalActivities.captureGangTerritory(winner,c.territoryCenter)}
   conflicts[c.id]=c.copy(progress=progress,status=status)
  }
 }
 fun registerBorderCheckpoint(id:String,position:Float3,controlledGoodIds:Set<String>,radius:Float=8f):CriminalBorderCheckpoint {
  require(id.isNotBlank()&&id !in checkpoints&&controlledGoodIds.isNotEmpty()&&controlledGoodIds.all{economy.good(it)!=null})
  val root=scene.create(GameObjectType.EMPTY_PARENT,"Customs checkpoint "+id);root.transform=ObjectTransform(position)
  val barrier=scene.create(GameObjectType.CUBE,"Customs inspection barrier",root.id)
  barrier.transform=ObjectTransform(Float3(0f,1.2f,0f),scale=Float3(12f,2.4f,0.6f));barrier.collider=ColliderComponent(ColliderShape.BOX)
  val depotId="customs-depot:"+id
  transport.createDepot(scene,depotId,position)
  return CriminalBorderCheckpoint(id,root.id,depotId,radius,controlledGoodIds).also{checkpoints[id]=it}
 }
 private fun inspectNearbyVehicles(checkpoint:CriminalBorderCheckpoint){
  // Read live physical cargo from the same logistics instance used by the vehicle fleet.
  val cargo=transport.snapshot().cargo
  scene.all().filter{it.active&&it.vehicle!=null&&distance(it.transform.position,scene.find(checkpoint.sceneObjectId)!!.transform.position)<=checkpoint.radius}.forEach{vehicle->
   if(inspections.values.any{it.checkpointId==checkpoint.id&&it.vehicleId==vehicle.id})return@forEach
   val contraband=cargo[vehicle.id].orEmpty().filter{it.itemId in checkpoint.controlledGoodIds}.associate{it.itemId to it.quantity}
   val id="inspection:"+checkpoint.id+":"+vehicle.id
   var reportId:String?=null
   val seized=linkedMapOf<String,Int>()
   contraband.forEach{(goodId,quantity)->runCatching{transport.unloadCargo(scene,vehicle.id,checkpoint.depotId,goodId,quantity,checkpoint.radius+2f);seized[goodId]=quantity}}
   var status=if(contraband.isEmpty())CriminalInspectionStatus.CLEARED else CriminalInspectionStatus.CONTRABAND_FOUND
   if(contraband.isNotEmpty()){
    val driver=transport.snapshot().passengers[vehicle.id]?.firstOrNull()?.characterId
    val communityId=driver?.let{society.memberOf(it)?.id}
    if(driver!=null&&communityId!=null){
     val lawId="customs-smuggling"
     if(society.law(lawId)==null)society.defineLaw(CommunityLaw(lawId,"Undeclared contraband","Transport of controlled undeclared cargo.",CrimeSeverity.SERIOUS,500f,2,0f))
     val report=society.fileCrime(scene,"customs-report:"+id,communityId,lawId,driver,null,driver,0L,listOf(CrimeEvidence("customs-evidence:"+id,"Checkpoint scan found controlled cargo: "+contraband.entries.joinToString{it.key+" x"+it.value},0.95f,driver)))
     reportId=report.id;police.dispatchVehicleToReport(society,report.id);status=CriminalInspectionStatus.REPORT_FILED
    }
   }
   inspections[id]=CriminalCargoInspection(id,checkpoint.id,vehicle.id,elapsed,contraband,status,reportId,seized)
  }
 }
 fun beginVehiclePursuit(id:String,suspectVehicleId:String):CriminalVehiclePursuit {
  require(id.isNotBlank()&&id !in pursuits)
  val suspect=scene.find(suspectVehicleId)?:error("Suspect vehicle missing.")
  require(suspect.active&&suspect.vehicle!=null)
  val available=police.snapshot().patrolVehicles.filter{p->p.activeCaseId==null&&scene.find(p.vehicleId)?.active==true}
  val assigned=available.sortedBy{distance(scene.find(it.vehicleId)!!.transform.position,suspect.transform.position)}.take(2)
  require(assigned.isNotEmpty()){"No available patrol vehicles."}
  val policeIds=assigned.map{it.vehicleId}
  val target=suspect.transform.position
  assigned.forEach{scene.startVehicleAutopilot(it.vehicleId,listOf(target),targetSpeed=18f,waypointRadius=3f)}
  val heading=suspect.vehicle!!.state.headingDegrees*Math.PI/180.0
  val blockPosition=Float3(target.x-sin(heading).toFloat()*14f,target.y,target.z-cos(heading).toFloat()*14f)
  val block=scene.create(GameObjectType.CUBE,"Police roadblock "+id)
  block.transform=ObjectTransform(blockPosition,rotationDegrees=Float3(0f,suspect.vehicle!!.state.headingDegrees,0f),scale=Float3(9f,2.5f,0.7f))
  block.collider=ColliderComponent(ColliderShape.BOX)
  return CriminalVehiclePursuit(id,suspectVehicleId,policeIds,listOf(block.id),CriminalVehiclePursuitStatus.ACTIVE,elapsed,target).also{pursuits[id]=it}
 }
 private fun advanceVehiclePursuits(){
  pursuits.values.filter{it.status==CriminalVehiclePursuitStatus.ACTIVE||it.status==CriminalVehiclePursuitStatus.ROADBLOCK_DEPLOYED}.toList().forEach{p->
   val suspect=scene.find(p.suspectVehicleId)
   if(suspect==null||!suspect.active||suspect.vehicle==null){pursuits[p.id]=p.copy(status=CriminalVehiclePursuitStatus.ESCAPED);return@forEach}
   val d=p.policeVehicleIds.mapNotNull{scene.find(it)?.takeIf{v->v.active}?.let{v->distance(v.transform.position,suspect.transform.position)}}.minOrNull()
   val roadblockReached=p.roadblockObjectIds.any{id->scene.find(id)?.let{distance(it.transform.position,suspect.transform.position)<=4.5f}==true}
   if((d!=null&&d<=7f)||roadblockReached){VehicleNavigationSystem.stop(scene,p.suspectVehicleId);p.policeVehicleIds.forEach{VehicleNavigationSystem.stop(scene,it)};pursuits[p.id]=p.copy(status=CriminalVehiclePursuitStatus.STOPPED)}
   else pursuits[p.id]=p.copy(status=CriminalVehiclePursuitStatus.ROADBLOCK_DEPLOYED,lastKnownPosition=suspect.transform.position)
  }
 }
 fun collectForensicSample(id:String,sceneObjectId:String,sourceCharacterId:String,collectorId:String,contamination:Float=0f,reportId:String?=null):CriminalForensicSample {
  require(id.isNotBlank()&&id !in samples&&contamination.isFinite()&&contamination in 0f..1f)
  val obj=scene.find(sceneObjectId)?:error("Physical evidence object missing.")
  require(obj.active&&obj.collider?.let{it.enabled&&!it.isTrigger}==true&&scene.find(sourceCharacterId)?.active==true&&scene.find(collectorId)?.active==true)
  val source=profileFor(sourceCharacterId)
  val sample=CriminalForensicSample(id,obj.id,source.fingerprintCode,source.dnaProfile,sourceCharacterId,listOf("COLLECTED:"+collectorId,"SEALED:"+id),contamination)
  samples[id]=sample
  if(reportId!=null)police.registerEvidenceTarget(society,"forensic-sample:"+id,reportId,obj.id,"Collected simulated fingerprint and DNA profile; chain of custody sealed.",(1f-contamination).coerceAtLeast(0.1f),collectorId)
  return sample
 }
 fun matchForensicSample(sampleId:String,characterId:String):Float {
  val sample=samples[sampleId]?:error("Forensic sample missing.")
  val profile=identities[characterId]?:return 0f
  val fingerprint=sample.fingerprintCode==profile.fingerprintCode
  val dna=sample.dnaProfile==profile.dnaProfile
  return ((if(fingerprint)0.4f else 0f)+(if(dna)0.6f else 0f))*(1f-sample.contamination)
 }
}
