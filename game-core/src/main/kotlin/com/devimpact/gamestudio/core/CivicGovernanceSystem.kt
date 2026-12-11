package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable enum class CivicNegotiationStatus { OPEN, ACCEPTED, REJECTED, EXPIRED }
@Serializable enum class CivicRivalryStatus { ACTIVE, RECONCILED, ESCALATED }
@Serializable enum class CivicWarStatus { ACTIVE, CEASEFIRE, PEACE, ENDED }
@Serializable enum class CivicDecisionStatus { PROPOSED, APPROVED, REJECTED, EXECUTED }
@Serializable enum class CivicDecisionAction { NONE, SET_TAX_RATE, ALLOCATE_BUDGET }
@Serializable enum class CivicPolicyKind { TAX_RATE, BUDGET_ALLOCATION, PUBLIC_SERVICE_PRIORITY, PUBLIC_ORDER, DEVELOPMENT }
@Serializable enum class CivicElectionStatus { REGISTRATION, CAMPAIGN, VOTING, CERTIFIED, CANCELLED }

@Serializable data class CivicGovernment(val id:String,val settlementId:String,val name:String,val foundingOrganizationId:String,val executiveId:String,val councilIds:Set<String> = emptySet()) {
 init { require(listOf(id,settlementId,name,foundingOrganizationId,executiveId).all{it.isNotBlank()}) }
}
@Serializable data class CivicOfficial(val governmentId:String,val characterId:String,val office:String,val appointedBy:String,val appointedAtDay:Long,val elected:Boolean=false,val active:Boolean=true) {
 init { require(listOf(governmentId,characterId,office,appointedBy).all{it.isNotBlank()}&&appointedAtDay>=0L) }
}
@Serializable data class CivicNegotiation(val id:String,val title:String,val parties:Set<String>,val terms:String,val proposedBy:String,val acceptedBy:Set<String> = emptySet(),val status:CivicNegotiationStatus=CivicNegotiationStatus.OPEN,val createdAtDay:Long=0L) {
 init { require(id.isNotBlank()&&title.isNotBlank()&&terms.isNotBlank()&&parties.size>=2&&proposedBy in parties&&acceptedBy.all{it in parties}&&createdAtDay>=0L) }
}
@Serializable data class CivicRivalry(val id:String,val firstOrganizationId:String,val secondOrganizationId:String,val hostility:Int,val reason:String,val status:CivicRivalryStatus=CivicRivalryStatus.ACTIVE) {
 init { require(id.isNotBlank()&&firstOrganizationId.isNotBlank()&&secondOrganizationId.isNotBlank()&&firstOrganizationId!=secondOrganizationId&&hostility in 0..100&&reason.isNotBlank()) }
}
@Serializable data class CivicTradeRelation(val id:String,val firstOrganizationId:String,val secondOrganizationId:String,val marketId:String,val transactions:Long=0L,val volumeMinor:Long=0L,val active:Boolean=true) {
 init { require(listOf(id,firstOrganizationId,secondOrganizationId,marketId).all{it.isNotBlank()}&&firstOrganizationId!=secondOrganizationId&&transactions>=0L&&volumeMinor>=0L) }
}
@Serializable data class CivicWar(val id:String,val socialConflictId:String,val aggressorId:String,val defenderId:String,val declaredAtDay:Long,val status:CivicWarStatus=CivicWarStatus.ACTIVE,val casualties:Int=0) {
 init { require(listOf(id,socialConflictId,aggressorId,defenderId).all{it.isNotBlank()}&&aggressorId!=defenderId&&declaredAtDay>=0L&&casualties>=0) }
}
@Serializable data class CivicDecision(val id:String,val governmentId:String,val title:String,val description:String,val proposedBy:String,val status:CivicDecisionStatus=CivicDecisionStatus.PROPOSED,val votesFor:Int=0,val votesAgainst:Int=0,val executedAtDay:Long?=null,val action:CivicDecisionAction=CivicDecisionAction.NONE,val target:String="",val numericValue:Long=0L) {
 init { require(listOf(id,governmentId,title,description,proposedBy).all{it.isNotBlank()}&&votesFor>=0&&votesAgainst>=0&&executedAtDay?.let{it>=0L}!=false&&numericValue>=0L) }
}
@Serializable data class CivicPolicy(val id:String,val governmentId:String,val title:String,val kind:CivicPolicyKind,val numericValue:Long,val target:String,val active:Boolean=true,val enactedAtDay:Long=0L) {
 init { require(listOf(id,governmentId,title,target).all{it.isNotBlank()}&&enactedAtDay>=0L) }
}
@Serializable data class CivicCandidate(val electionId:String,val characterId:String,val office:String,val campaignWalletId:String,val manifesto:String,val registeredAtDay:Long) {
 init { require(listOf(electionId,characterId,office,campaignWalletId,manifesto).all{it.isNotBlank()}&&registeredAtDay>=0L) }
}
@Serializable data class CivicCampaignEvent(val electionId:String,val candidateId:String,val description:String,val costMinor:Long,val occurredAtDay:Long) {
 init { require(listOf(electionId,candidateId,description).all{it.isNotBlank()}&&costMinor>=0L&&occurredAtDay>=0L) }
}
@Serializable data class CivicElection(val id:String,val governmentId:String,val office:String,val eligibleVoterIds:Set<String>,val candidates:List<CivicCandidate> = emptyList(),val status:CivicElectionStatus=CivicElectionStatus.REGISTRATION,val ballots:Map<String,String> = emptyMap(),val campaignEvents:List<CivicCampaignEvent> = emptyList(),val result:Map<String,Int> = emptyMap(),val winnerId:String?=null,val openedAtDay:Long=0L) {
 init { require(listOf(id,governmentId,office).all{it.isNotBlank()}&&eligibleVoterIds.all{it.isNotBlank()}&&ballots.keys.all{it in eligibleVoterIds}&&ballots.values.all{v->candidates.any{it.characterId==v}}&&result.values.all{it>=0}&&winnerId?.isNotBlank()!=false&&openedAtDay>=0L) }
}
@Serializable data class CivicPowerTransfer(val id:String,val governmentId:String,val office:String,val previousHolderId:String,val newHolderId:String,val reason:String,val transferredAtDay:Long) {
 init { require(listOf(id,governmentId,office,previousHolderId,newHolderId,reason).all{it.isNotBlank()}&&previousHolderId!=newHolderId&&transferredAtDay>=0L) }
}
@Serializable data class CivicGovernanceSnapshot(
 val governments:List<CivicGovernment> = emptyList(),val officials:List<CivicOfficial> = emptyList(),
 val negotiations:List<CivicNegotiation> = emptyList(),val rivalries:List<CivicRivalry> = emptyList(),
 val tradeRelations:List<CivicTradeRelation> = emptyList(),val wars:List<CivicWar> = emptyList(),
 val decisions:List<CivicDecision> = emptyList(),val policies:List<CivicPolicy> = emptyList(),
 val elections:List<CivicElection> = emptyList(),val powerTransfers:List<CivicPowerTransfer> = emptyList(),val currentDay:Long=0L
) {
 init { require(currentDay>=0L&&governments.map{it.id}.distinct().size==governments.size&&elections.map{it.id}.distinct().size==elections.size&&wars.map{it.id}.distinct().size==wars.size) }
}

/**
 * City government, diplomacy and civic democracy. Mutations are backed by settlement records,
 * municipal treasury transfers, public facilities, organization conflicts and one-person-one-vote ballots.
 */
class CivicGovernanceSystem(
 private val scene:GameObjectScene,private val society:SocietySystem,private val economy:EconomyMarketSystem,
 private val settlements:CitySettlementSystem,private val finance:MunicipalFinanceSystem,
 private val organizations:SocialOrganizationSystem,initial:CivicGovernanceSnapshot=CivicGovernanceSnapshot()
) {
 private val governments=linkedMapOf<String,CivicGovernment>().apply{initial.governments.forEach{put(it.id,it)}}
 private val officials=linkedMapOf<Pair<String,String>,CivicOfficial>().apply{initial.officials.forEach{put(it.governmentId to it.office,it)}}
 private val negotiations=linkedMapOf<String,CivicNegotiation>().apply{initial.negotiations.forEach{put(it.id,it)}}
 private val rivalries=linkedMapOf<String,CivicRivalry>().apply{initial.rivalries.forEach{put(it.id,it)}}
 private val tradeRelations=linkedMapOf<String,CivicTradeRelation>().apply{initial.tradeRelations.forEach{put(it.id,it)}}
 private val wars=linkedMapOf<String,CivicWar>().apply{initial.wars.forEach{put(it.id,it)}}
 private val decisions=linkedMapOf<String,CivicDecision>().apply{initial.decisions.forEach{put(it.id,it)}}
 private val policies=linkedMapOf<String,CivicPolicy>().apply{initial.policies.forEach{put(it.id,it)}}
 private val elections=linkedMapOf<String,CivicElection>().apply{initial.elections.forEach{put(it.id,it)}}
 private val transfers=initial.powerTransfers.toMutableList()
 private var currentDay=initial.currentDay
 private var dayClockSeconds=initial.currentDay.toDouble()*86400.0

 fun snapshot()=CivicGovernanceSnapshot(governments.values.toList(),officials.values.toList(),negotiations.values.toList(),rivalries.values.toList(),tradeRelations.values.toList(),wars.values.toList(),decisions.values.toList(),policies.values.toList(),elections.values.toList(),transfers.toList(),currentDay)
 fun government(id:String)=governments[id]
 fun official(governmentId:String,office:String)=officials[governmentId to office]
 fun election(id:String)=elections[id]

 fun establishGovernment(id:String,name:String,settlementId:String,foundingOrganizationId:String,executiveId:String):CivicGovernment {
  require(id !in governments)
  val city=settlements.settlement(settlementId)?.takeIf{it.active}?:error("Active settlement does not exist.")
  val org=organizations.organization(foundingOrganizationId)?:error("Founding organization does not exist.")
  require(org.leaderId==executiveId&&org.communityId.isNotBlank())
  require(scene.find(executiveId)?.let{it.active&&it.character!=null}==true)
  organizations.registerInstitution(id)
  return CivicGovernment(id,city.id,name,foundingOrganizationId,executiveId).also{governments[id]=it}
 }

 fun appointOfficial(governmentId:String,actorId:String,characterId:String,office:String,hourlyWageMinor:Long):CivicOfficial {
  val gov=governments[governmentId]?:error("Government does not exist.")
  require(actorId==gov.executiveId||officials[governmentId to "EXECUTIVE"]?.characterId==actorId)
  require(office.isNotBlank()&&officials[governmentId to office]?.active!=true)
  require(society.memberOf(characterId)!=null&&scene.find(characterId)?.let{it.active&&it.character!=null}==true)
  val city=settlements.settlement(gov.settlementId)?:error("Government settlement missing.")
  finance.hirePublicStaff(scene,city,characterId,office,hourlyWageMinor)
  return CivicOfficial(governmentId,characterId,office,actorId,currentDay).also{officials[governmentId to office]=it}
 }

 fun removeOfficial(governmentId:String,actorId:String,office:String):CivicOfficial {
  val gov=governments[governmentId]?:error("Government missing.")
  require(actorId==gov.executiveId)
  val old=officials[governmentId to office]?.takeIf{it.active}?:error("Active official does not exist.")
  finance.terminatePublicStaff(old.characterId)
  return old.copy(active=false).also{officials[governmentId to office]=it}
 }

 fun proposeNegotiation(id:String,title:String,parties:Set<String>,terms:String,proposedBy:String):CivicNegotiation {
  require(id !in negotiations&&parties.size>=2&&parties.all{organizations.organization(it)!=null}&&proposedBy in parties)
  require(parties.map{organizations.organization(it)!!.communityId}.distinct().size==1)
  return CivicNegotiation(id,title,parties,terms,proposedBy,createdAtDay=currentDay).also{negotiations[id]=it}
 }
 fun respondNegotiation(id:String,organizationId:String,accept:Boolean):CivicNegotiation {
  val old=negotiations[id]?:error("Negotiation missing.")
  check(old.status==CivicNegotiationStatus.OPEN&&organizationId in old.parties&&organizationId!=old.proposedBy)
  val next=if(!accept)old.copy(status=CivicNegotiationStatus.REJECTED) else {
   val accepted=old.acceptedBy+organizationId
   old.copy(acceptedBy=accepted,status=if(accepted+old.proposedBy==old.parties)CivicNegotiationStatus.ACCEPTED else CivicNegotiationStatus.OPEN)
  }
  negotiations[id]=next
  if(next.status==CivicNegotiationStatus.ACCEPTED) {
   val agreementId="negotiated:"+id
   val agreement=organizations.proposeAgreement(agreementId,next.title,next.parties,next.terms)
   next.parties.forEach{organizations.signAgreement(agreement.id,it)}
  }
  return next
 }

 fun createRivalry(id:String,firstId:String,secondId:String,hostility:Int,reason:String):CivicRivalry {
  require(id !in rivalries&&organizations.organization(firstId)!=null&&organizations.organization(secondId)!=null)
  return CivicRivalry(id,firstId,secondId,hostility,reason).also{rivalries[id]=it}
 }
 fun reconcileRivalry(id:String):CivicRivalry {
  val old=rivalries[id]?:error("Rivalry missing.")
  return old.copy(hostility=0,status=CivicRivalryStatus.RECONCILED).also{rivalries[id]=it}
 }
 fun escalateRivalryToWar(rivalryId:String,warId:String):CivicWar {
  val rivalry=rivalries[rivalryId]?:error("Rivalry missing.")
  check(rivalry.status==CivicRivalryStatus.ACTIVE&&rivalry.hostility>=50)
  val conflict=organizations.declareConflict("war:"+warId,rivalry.firstOrganizationId,rivalry.secondOrganizationId)
  rivalries[rivalryId]=rivalry.copy(status=CivicRivalryStatus.ESCALATED)
  return CivicWar(warId,conflict.id,rivalry.firstOrganizationId,rivalry.secondOrganizationId,currentDay).also{wars[warId]=it}
 }

 fun establishTradeRelation(id:String,firstId:String,secondId:String,marketId:String):CivicTradeRelation {
  require(id !in tradeRelations&&organizations.organization(firstId)!=null&&organizations.organization(secondId)!=null)
  require(economy.market(marketId)!=null)
  return CivicTradeRelation(id,firstId,secondId,marketId).also{tradeRelations[id]=it}
 }
 fun executeTrade(relationId:String,buyerOrganizationId:String,goodId:String,quantity:Int,buy:Boolean=true):SocialTradeResult {
  val relation=tradeRelations[relationId]?.takeIf{it.active}?:error("Active trade relation missing.")
  require(buyerOrganizationId==relation.firstOrganizationId||buyerOrganizationId==relation.secondOrganizationId)
  val buyer=organizations.organization(buyerOrganizationId)!!
  val sellerId=if(buyerOrganizationId==relation.firstOrganizationId)relation.secondOrganizationId else relation.firstOrganizationId
  val seller=organizations.organization(sellerId)!!
  val result=if(buy)organizations.buy(scene,buyer.leaderId,relation.marketId,goodId,quantity,sellerId)
             else organizations.sell(scene,buyer.leaderId,relation.marketId,goodId,quantity,sellerId)
  val updated=relation.copy(transactions=relation.transactions+1,volumeMinor=Math.addExact(relation.volumeMinor,result.trade.trade.totalMinor))
  tradeRelations[relationId]=updated
  return result
 }

 fun declareWar(id:String,aggressorId:String,defenderId:String):CivicWar {
  require(id !in wars)
  val conflict=organizations.declareConflict("war:"+id,aggressorId,defenderId)
  return CivicWar(id,conflict.id,aggressorId,defenderId,currentDay).also{wars[id]=it}
 }
 fun declareTruce(warId:String):CivicWar {
  val old=wars[warId]?:error("War missing.")
  check(old.status==CivicWarStatus.ACTIVE)
  organizations.declareCeasefire(old.socialConflictId)
  return old.copy(status=CivicWarStatus.CEASEFIRE).also{wars[warId]=it}
 }
 fun resumeWar(warId:String):CivicWar {
  val old=wars[warId]?:error("War missing.")
  check(old.status==CivicWarStatus.CEASEFIRE)
  organizations.resumeConflict(old.socialConflictId)
  return old.copy(status=CivicWarStatus.ACTIVE).also{wars[warId]=it}
 }
 fun signPeace(warId:String):CivicWar {
  val old=wars[warId]?:error("War missing.")
  check(old.status==CivicWarStatus.CEASEFIRE||old.status==CivicWarStatus.ACTIVE)
  organizations.settleConflict(old.socialConflictId)
  return old.copy(status=CivicWarStatus.PEACE).also{wars[warId]=it}
 }

 fun proposeDecision(id:String,governmentId:String,actorId:String,title:String,description:String,action:CivicDecisionAction=CivicDecisionAction.NONE,target:String="",numericValue:Long=0L):CivicDecision {
  val gov=governments[governmentId]?:error("Government missing.")
  require(actorId==gov.executiveId||officials.values.any{it.governmentId==governmentId&&it.characterId==actorId&&it.active})
  require(id !in decisions)
  return CivicDecision(id,governmentId,title,description,actorId,action=action,target=target,numericValue=numericValue).also{decisions[id]=it}
 }
 fun voteDecision(id:String,officialId:String,approve:Boolean):CivicDecision {
  val old=decisions[id]?:error("Decision missing.")
  check(old.status==CivicDecisionStatus.PROPOSED)
  require(officials.values.any{it.governmentId==old.governmentId&&it.characterId==officialId&&it.active}||governments[old.governmentId]?.executiveId==officialId)
  val next=if(approve)old.copy(votesFor=old.votesFor+1) else old.copy(votesAgainst=old.votesAgainst+1)
  decisions[id]=next
  return next
 }
 fun finalizeDecision(id:String):CivicDecision {
  val old=decisions[id]?:error("Decision missing.")
  check(old.status==CivicDecisionStatus.PROPOSED)
  val next=old.copy(status=if(old.votesFor>old.votesAgainst)CivicDecisionStatus.APPROVED else CivicDecisionStatus.REJECTED)
  decisions[id]=next
  return next
 }
 fun executeDecision(id:String):CivicDecision {
  val old=decisions[id]?:error("Decision missing.")
  check(old.status==CivicDecisionStatus.APPROVED)
  val gov=governments[old.governmentId]?:error("Government missing.")
  val city=settlements.settlement(gov.settlementId)?:error("Settlement missing.")
  when(old.action) {
   CivicDecisionAction.NONE -> Unit
   CivicDecisionAction.SET_TAX_RATE -> settlements.setTaxRate(city.id,old.numericValue.toInt().also{require(it in 0..3000)})
   CivicDecisionAction.ALLOCATE_BUDGET -> {
    val category=MunicipalBudgetCategory.valueOf(old.target)
    finance.allocateBudget(economy,city,category,old.numericValue)
   }
  }
  return old.copy(status=CivicDecisionStatus.EXECUTED,executedAtDay=currentDay).also{decisions[id]=it}
 }

 fun enactTaxPolicy(id:String,governmentId:String,title:String,taxBasisPoints:Int):CivicPolicy {
  val gov=governments[governmentId]?:error("Government missing.")
  require(id !in policies&&taxBasisPoints in 0..3000)
  val city=settlements.settlement(gov.settlementId)?:error("Settlement missing.")
  settlements.setTaxRate(city.id,taxBasisPoints)
  return CivicPolicy(id,governmentId,title,CivicPolicyKind.TAX_RATE,taxBasisPoints.toLong(),city.id,true,currentDay).also{policies[id]=it}
 }
 fun enactBudgetPolicy(id:String,governmentId:String,title:String,category:MunicipalBudgetCategory,amountMinor:Long):CivicPolicy {
  val gov=governments[governmentId]?:error("Government missing.")
  require(id !in policies&&amountMinor>=0L)
  val city=settlements.settlement(gov.settlementId)?:error("Settlement missing.")
  finance.allocateBudget(economy,city,category,amountMinor)
  return CivicPolicy(id,governmentId,title,CivicPolicyKind.BUDGET_ALLOCATION,amountMinor,category.name,true,currentDay).also{policies[id]=it}
 }
 fun commissionPublicService(governmentId:String,category:MunicipalBudgetCategory,contractorWalletId:String,amountMinor:Long,
  facilityId:String,districtId:String,name:String,service:CityServiceKind,center:Float3,capacity:Int,coverageRadius:Float):CityFacility {
  val gov=governments[governmentId]?:error("Government missing.")
  require(economy.snapshot().wallets.any{it.ownerId==contractorWalletId})
  val city=settlements.settlement(gov.settlementId)?:error("Settlement missing.")
  require(city.districts.any{it.id==districtId}&&city.facilities.none{it.id==facilityId})
  finance.spend(economy,city,category,contractorWalletId,amountMinor)
  return settlements.constructPublicFacility(city.id,facilityId,districtId,name,service,center,capacity,coverageRadius)
 }

 fun openElection(id:String,governmentId:String,office:String):CivicElection {
  val gov=governments[governmentId]?:error("Government missing.")
  require(id !in elections&&office.isNotBlank())
  val city=settlements.settlement(gov.settlementId)?:error("Settlement missing.")
  val eligible=city.residents.map{it.characterId}.filter{scene.find(it)?.let{o->o.active&&o.character!=null}==true}.toSet()
  require(eligible.isNotEmpty()){"No eligible registered residents."}
  return CivicElection(id,governmentId,office,eligible,openedAtDay=currentDay).also{elections[id]=it}
 }
 fun registerCandidate(electionId:String,characterId:String,manifesto:String):CivicCandidate {
  val old=elections[electionId]?:error("Election missing.")
  check(old.status==CivicElectionStatus.REGISTRATION||old.status==CivicElectionStatus.CAMPAIGN)
  require(characterId in old.eligibleVoterIds&&old.candidates.none{it.characterId==characterId})
  val wallet="election:"+electionId+":candidate:"+characterId
  if(economy.snapshot().wallets.none{it.ownerId==wallet})economy.openWallet(wallet,0L)
  val candidate=CivicCandidate(electionId,characterId,old.office,wallet,manifesto,currentDay)
  elections[electionId]=old.copy(candidates=old.candidates+candidate)
  return candidate
 }
 fun contributeCampaign(electionId:String,candidateId:String,donorWalletId:String,amountMinor:Long):CivicCampaignEvent {
  val old=elections[electionId]?:error("Election missing.")
  check(old.status==CivicElectionStatus.REGISTRATION||old.status==CivicElectionStatus.CAMPAIGN)
  val candidate=old.candidates.firstOrNull{it.characterId==candidateId}?:error("Candidate missing.")
  require(amountMinor>0L&&economy.snapshot().wallets.any{it.ownerId==donorWalletId})
  economy.transfer(donorWalletId,candidate.campaignWalletId,amountMinor)
  val event=CivicCampaignEvent(electionId,candidateId,"Campaign contribution",amountMinor,currentDay)
  elections[electionId]=old.copy(status=CivicElectionStatus.CAMPAIGN,campaignEvents=old.campaignEvents+event)
  return event
 }
 fun spendCampaignBudget(electionId:String,candidateId:String,recipientWalletId:String,amountMinor:Long,description:String):CivicCampaignEvent {
  val old=elections[electionId]?:error("Election missing.")
  check(old.status==CivicElectionStatus.REGISTRATION||old.status==CivicElectionStatus.CAMPAIGN)
  val candidate=old.candidates.firstOrNull{it.characterId==candidateId}?:error("Candidate missing.")
  require(recipientWalletId.isNotBlank()&&amountMinor>0L&&description.isNotBlank())
  economy.transfer(candidate.campaignWalletId,recipientWalletId,amountMinor)
  val event=CivicCampaignEvent(electionId,candidateId,description,amountMinor,currentDay)
  elections[electionId]=old.copy(status=CivicElectionStatus.CAMPAIGN,campaignEvents=old.campaignEvents+event)
  return event
 }
 fun startVoting(electionId:String):CivicElection {
  val old=elections[electionId]?:error("Election missing.")
  check(old.candidates.size>=2&&old.status in setOf(CivicElectionStatus.REGISTRATION,CivicElectionStatus.CAMPAIGN))
  return old.copy(status=CivicElectionStatus.VOTING).also{elections[electionId]=it}
 }
 fun castVote(electionId:String,voterId:String,candidateId:String):CivicElection {
  val old=elections[electionId]?:error("Election missing.")
  check(old.status==CivicElectionStatus.VOTING)
  require(voterId in old.eligibleVoterIds&&candidateId in old.candidates.map{it.characterId})
  require(voterId !in old.ballots){"One ballot per registered resident."}
  return old.copy(ballots=old.ballots+(voterId to candidateId)).also{elections[electionId]=it}
 }
 fun certifyElection(electionId:String):CivicElection {
  val old=elections[electionId]?:error("Election missing.")
  check(old.status==CivicElectionStatus.VOTING&&old.ballots.isNotEmpty())
  val counts=old.candidates.associate{candidate->candidate.characterId to old.ballots.values.count{it==candidate.characterId}}
  val winner=counts.entries.sortedWith(compareByDescending<Map.Entry<String,Int>>{it.value}.thenBy{it.key}).first().key
  val certified=old.copy(status=CivicElectionStatus.CERTIFIED,result=counts,winnerId=winner)
  elections[electionId]=certified
  transferPower(old.governmentId,old.office,winner,"CERTIFIED_ELECTION:"+electionId)
  return certified
 }
 fun transferPower(governmentId:String,office:String,newHolderId:String,reason:String):CivicPowerTransfer {
  val gov=governments[governmentId]?:error("Government missing.")
  require(scene.find(newHolderId)?.let{it.active&&it.character!=null}==true)
  val key=governmentId to office
  val previous=officials[key]?.characterId?:if(office=="EXECUTIVE")gov.executiveId else error("No current holder for office.")
  require(previous!=newHolderId)
  val old=officials[key]
  old?.let{finance.terminatePublicStaff(it.characterId);officials[key]=it.copy(active=false)}
  val transfer=CivicPowerTransfer("power:"+transfers.size,governmentId,office,previous,newHolderId,reason,currentDay)
  officials[key]=CivicOfficial(governmentId,newHolderId,office,previous,currentDay,elected=true)
  if(office=="EXECUTIVE")governments[governmentId]=gov.copy(executiveId=newHolderId)
  transfers+=transfer
  return transfer
 }

 fun advance(deltaSeconds:Float) {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
  dayClockSeconds+=deltaSeconds.toDouble()
  currentDay=kotlin.math.floor(dayClockSeconds/86400.0).toLong()
 }
 fun setWorldDay(day:Long){require(day>=currentDay);currentDay=day}
}
