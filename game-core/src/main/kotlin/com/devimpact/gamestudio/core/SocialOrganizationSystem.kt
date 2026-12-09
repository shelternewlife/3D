package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

@Serializable enum class SocialSubjectKind { PLAYER, CHARACTER, INSTITUTION, ORGANIZATION }
@Serializable enum class SocialOrganizationKind { FACTION, GANG, UNION, ORGANIZATION, INSTITUTION }
@Serializable enum class SocialReactionKind { WELCOME, TRUST, RESPECT, CAUTION, BOYCOTT, HOSTILITY }
@Serializable enum class SocialConflictStatus { ACTIVE, RESOLVED, CEASEFIRE }
@Serializable enum class SocialAgreementStatus { PROPOSED, ACTIVE, COMPLETED, BREACHED, CANCELLED }

@Serializable data class SocialStanding(
    val subjectId:String,
    val kind:SocialSubjectKind,
    val reputation:Int=0,
    val fame:Int=0,
    val lastChangeReason:String="INITIAL"
) {
    init { require(subjectId.isNotBlank()&&reputation in -100..100&&fame in 0..100&&lastChangeReason.isNotBlank()) }
}
@Serializable data class SocialOrganization(
    val id:String,val name:String,val kind:SocialOrganizationKind,val communityId:String,
    val leaderId:String,val memberIds:Set<String>,val influence:Float=0f,val territory:Float3?=null,
    val parentGangId:String?=null
) {
    init { require(listOf(id,name,communityId,leaderId).all{it.isNotBlank()}&&leaderId in memberIds&&memberIds.isNotEmpty()&&influence.isFinite()&&influence>=0f) }
}
@Serializable data class SocialMembership(
    val organizationId:String,val characterId:String,val rank:String,val rankLevel:Int,
    val joinedAtDay:Long,val contribution:Float=0f
) {
    init { require(listOf(organizationId,characterId,rank).all{it.isNotBlank()}&&rankLevel in 0..100&&joinedAtDay>=0L&&contribution.isFinite()&&contribution>=0f) }
}
@Serializable data class SocialAlliance(val id:String,val firstOrganizationId:String,val secondOrganizationId:String,val strength:Float,val formedAtDay:Long) {
    init { require(id.isNotBlank()&&firstOrganizationId.isNotBlank()&&secondOrganizationId.isNotBlank()&&firstOrganizationId!=secondOrganizationId&&strength.isFinite()&&strength in 0f..100f&&formedAtDay>=0L) }
}
@Serializable data class SocialConflict(
    val id:String,val aggressorOrganizationId:String,val defenderOrganizationId:String,
    val status:SocialConflictStatus=SocialConflictStatus.ACTIVE,val aggressorScore:Float=0f,
    val defenderScore:Float=0f,val elapsedDays:Float=0f,val winnerOrganizationId:String?=null
) {
    init { require(id.isNotBlank()&&aggressorOrganizationId.isNotBlank()&&defenderOrganizationId.isNotBlank()&&aggressorOrganizationId!=defenderOrganizationId&&listOf(aggressorScore,defenderScore,elapsedDays).all{it.isFinite()&&it>=0f}&&winnerOrganizationId?.isNotBlank()!=false) }
}
@Serializable data class SocialAgreement(
    val id:String,val title:String,val partyOrganizationIds:Set<String>,val terms:String,
    val status:SocialAgreementStatus=SocialAgreementStatus.PROPOSED,val signedBy:Set<String> = emptySet(),
    val durationDays:Float=30f,val elapsedDays:Float=0f
) {
    init { require(id.isNotBlank()&&title.isNotBlank()&&terms.isNotBlank()&&partyOrganizationIds.size>=2&&partyOrganizationIds.all{it.isNotBlank()}&&signedBy.all{it in partyOrganizationIds}&&durationDays.isFinite()&&durationDays>0f&&elapsedDays.isFinite()&&elapsedDays>=0f) }
}
@Serializable data class SocialReaction(
    val id:String,val communityId:String,val subjectId:String,val kind:SocialReactionKind,
    val intensity:Float,val reason:String,val createdAtDay:Long
) {
    init { require(listOf(id,communityId,subjectId,reason).all{it.isNotBlank()}&&intensity.isFinite()&&intensity in 0f..100f&&createdAtDay>=0L) }
}
@Serializable data class SocialOrganizationSnapshot(
    val standings:List<SocialStanding> = emptyList(),
    val organizations:List<SocialOrganization> = emptyList(),
    val memberships:List<SocialMembership> = emptyList(),
    val alliances:List<SocialAlliance> = emptyList(),
    val conflicts:List<SocialConflict> = emptyList(),
    val agreements:List<SocialAgreement> = emptyList(),
    val reactions:List<SocialReaction> = emptyList(),
    val currentDay:Long=0L
) {
    init {
        require(standings.map{it.subjectId}.distinct().size==standings.size)
        require(organizations.map{it.id}.distinct().size==organizations.size)
        require(memberships.map{it.organizationId+":"+it.characterId}.distinct().size==memberships.size)
        require(alliances.map{it.id}.distinct().size==alliances.size&&conflicts.map{it.id}.distinct().size==conflicts.size&&agreements.map{it.id}.distinct().size==agreements.size&&reactions.map{it.id}.distinct().size==reactions.size&&currentDay>=0L)
    }
}
data class SocialTradeResult(val trade:EconomyTradeResult,val reputationMultiplier:Double,val reputationUsed:Int)

/**
 * Persistent social simulation: reputation/fame, community reactions, price modifiers,
 * memberships and ranks, factions/gangs/unions, alliances, conflicts and binding agreements.
 * Call advance() from the world simulation tick. All values are deterministic and serializable.
 */
class SocialOrganizationSystem(
    private val scene:GameObjectScene,
    private val society:SocietySystem,
    private val economy:EconomyMarketSystem?=null,
    initial:SocialOrganizationSnapshot=SocialOrganizationSnapshot()
) {
    private val standings=linkedMapOf<String,SocialStanding>().apply{initial.standings.forEach{put(it.subjectId,it)}}
    private val organizations=linkedMapOf<String,SocialOrganization>().apply{initial.organizations.forEach{put(it.id,it)}}
    private val memberships=linkedMapOf<Pair<String,String>,SocialMembership>().apply{initial.memberships.forEach{put(it.organizationId to it.characterId,it)}}
    private val alliances=linkedMapOf<String,SocialAlliance>().apply{initial.alliances.forEach{put(it.id,it)}}
    private val conflicts=linkedMapOf<String,SocialConflict>().apply{initial.conflicts.forEach{put(it.id,it)}}
    private val agreements=linkedMapOf<String,SocialAgreement>().apply{initial.agreements.forEach{put(it.id,it)}}
    private val reactions=linkedMapOf<String,SocialReaction>().apply{initial.reactions.forEach{put(it.id,it)}}
    private var currentDay=initial.currentDay

    fun snapshot()=SocialOrganizationSnapshot(standings.values.toList(),organizations.values.toList(),memberships.values.toList(),alliances.values.toList(),conflicts.values.toList(),agreements.values.toList(),reactions.values.toList(),currentDay)
    fun standing(subjectId:String)=standings[subjectId]
    fun organization(id:String)=organizations[id]
    fun organizationsInCommunity(communityId:String)=organizations.values.filter{it.communityId==communityId}
    fun membership(organizationId:String,characterId:String)=memberships[organizationId to characterId]
    fun membershipsOf(characterId:String)=memberships.values.filter{it.characterId==characterId}
    fun reactionsFor(subjectId:String)=reactions.values.filter{it.subjectId==subjectId}
    fun reputation(subjectId:String)=standings[subjectId]?.reputation?:0
    fun fame(subjectId:String)=standings[subjectId]?.fame?:0

    fun registerPlayer(playerId:String):SocialStanding {
        val obj=scene.find(playerId)?:error("Player character does not exist.")
        require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null)
        return ensureStanding(playerId,SocialSubjectKind.PLAYER)
    }
    fun registerCharacter(characterId:String):SocialStanding {
        val obj=scene.find(characterId)?:error("Character does not exist.")
        require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null)
        return ensureStanding(characterId,SocialSubjectKind.CHARACTER)
    }
    fun registerInstitution(institutionId:String):SocialStanding {
        require(institutionId.isNotBlank())
        return ensureStanding(institutionId,SocialSubjectKind.INSTITUTION)
    }
    fun changeReputation(subjectId:String,delta:Int,reason:String,communityId:String?=null):SocialStanding {
        require(subjectId.isNotBlank()&&delta in -100..100&&reason.isNotBlank())
        val old=standings[subjectId]?:ensureStanding(subjectId,if(scene.find(subjectId)?.character!=null)SocialSubjectKind.CHARACTER else SocialSubjectKind.INSTITUTION)
        val next=old.copy(reputation=(old.reputation+delta).coerceIn(-100,100),lastChangeReason=reason)
        standings[subjectId]=next
        val community=communityId?:society.memberOf(subjectId)?.id
        if(community!=null)publishReaction(community,subjectId,reason)
        return next
    }
    fun recordPublicEvent(subjectId:String,communityId:String,reason:String,reputationDelta:Int,fameDelta:Int):SocialStanding {
        require(communityId.isNotBlank()&&society.community(communityId)!=null&&fameDelta in -100..100)
        val changed=changeReputation(subjectId,reputationDelta,reason,communityId)
        val next=changed.copy(fame=(changed.fame+fameDelta).coerceIn(0,100))
        standings[subjectId]=next
        return next
    }
    fun createOrganization(
        id:String,name:String,kind:SocialOrganizationKind,communityId:String,leaderId:String,
        territory:Float3?=null,influence:Float=0f,parentGangId:String?=null
    ):SocialOrganization {
        require(id.isNotBlank()&&id !in organizations&&name.isNotBlank()&&society.community(communityId)!=null)
        require(society.community(communityId)!!.members.any{it.characterId==leaderId})
        require(scene.find(leaderId)?.let{it.active&&it.character!=null}==true)
        require(influence.isFinite()&&influence>=0f)
        require(territory==null||listOf(territory.x,territory.y,territory.z).all{it.isFinite()})
        require(parentGangId==null||organizations[parentGangId]?.kind==SocialOrganizationKind.GANG)
        val org=SocialOrganization(id,name,kind,communityId,leaderId,setOf(leaderId),influence,territory,parentGangId)
        organizations[id]=org
        memberships[id to leaderId]=SocialMembership(id,leaderId,"FOUNDER",100,currentDay)
        registerCharacter(leaderId)
        return org
    }
    /** Imports an existing criminal gang without creating a duplicate gang simulation. */
    fun synchronizeGang(gang:CriminalGang):SocialOrganization {
        val existing=organizations[gang.id]
        if(existing!=null) {
            require(existing.kind==SocialOrganizationKind.GANG)
            val next=existing.copy(leaderId=gang.leaderId,memberIds=gang.memberIds,influence=gang.influence,territory=gang.territoryCenter)
            organizations[gang.id]=next
            gang.memberIds.forEach{member->if(memberships[gang.id to member]==null)memberships[gang.id to member]=SocialMembership(gang.id,member,if(member==gang.leaderId)"LEADER" else "MEMBER",if(member==gang.leaderId)100 else 10,currentDay)}
            return next
        }
        require(society.community(gang.communityId)!=null&&gang.memberIds.all{society.community(gang.communityId)!!.members.any{m->m.characterId==it}})
        val org=SocialOrganization(gang.id,gang.name,SocialOrganizationKind.GANG,gang.communityId,gang.leaderId,gang.memberIds,gang.influence,gang.territoryCenter)
        organizations[gang.id]=org
        gang.memberIds.forEach{member->memberships[gang.id to member]=SocialMembership(gang.id,member,if(member==gang.leaderId)"LEADER" else "MEMBER",if(member==gang.leaderId)100 else 10,currentDay);registerCharacter(member)}
        return org
    }
    fun join(organizationId:String,characterId:String,rank:String="MEMBER",rankLevel:Int=1):SocialMembership {
        val org=organizations[organizationId]?:error("Organization does not exist.")
        require(rank.isNotBlank()&&rankLevel in 0..99)
        require(society.community(org.communityId)?.members?.any{it.characterId==characterId}==true)
        require(scene.find(characterId)?.let{it.active&&it.character!=null}==true)
        require(memberships[organizationId to characterId]==null)
        val member=SocialMembership(organizationId,characterId,rank,rankLevel,currentDay)
        memberships[organizationId to characterId]=member
        organizations[organizationId]=org.copy(memberIds=org.memberIds+characterId)
        registerCharacter(characterId)
        publishReaction(org.communityId,characterId,"JOINED:"+org.name)
        return member
    }
    fun leave(organizationId:String,characterId:String):Boolean {
        val org=organizations[organizationId]?:error("Organization does not exist.")
        require(characterId!=org.leaderId){"The leader must transfer leadership before leaving."}
        if(memberships.remove(organizationId to characterId)==null)return false
        organizations[organizationId]=org.copy(memberIds=org.memberIds-characterId)
        return true
    }
    fun promote(organizationId:String,actorId:String,characterId:String,newRank:String,newLevel:Int):SocialMembership {
        val org=organizations[organizationId]?:error("Organization does not exist.")
        require(actorId==org.leaderId||memberships[organizationId to actorId]?.rankLevel==100)
        require(newRank.isNotBlank()&&newLevel in 0..100)
        val old=memberships[organizationId to characterId]?:error("Target is not a member.")
        require(newLevel>old.rankLevel&&newLevel<=memberships[organizationId to actorId]!!.rankLevel.coerceAtLeast(100))
        return old.copy(rank=newRank,rankLevel=newLevel).also{memberships[organizationId to characterId]=it}
    }
    fun transferLeadership(organizationId:String,currentLeaderId:String,newLeaderId:String):SocialOrganization {
        val org=organizations[organizationId]?:error("Organization does not exist.")
        require(org.leaderId==currentLeaderId&&newLeaderId in org.memberIds)
        memberships[organizationId to currentLeaderId]?.let{memberships[organizationId to currentLeaderId]=it.copy(rank="OFFICER",rankLevel=90)}
        memberships[organizationId to newLeaderId]?.let{memberships[organizationId to newLeaderId]=it.copy(rank="LEADER",rankLevel=100)}
        return org.copy(leaderId=newLeaderId).also{organizations[organizationId]=it}
    }
    fun formAlliance(id:String,firstId:String,secondId:String,strength:Float=50f):SocialAlliance {
        require(id !in alliances&&firstId in organizations&&secondId in organizations)
        require(organizations[firstId]!!.communityId==organizations[secondId]!!.communityId)
        require(!isAtWar(firstId,secondId))
        return SocialAlliance(id,firstId,secondId,strength,currentDay).also{alliances[id]=it}
    }
    fun declareConflict(id:String,aggressorId:String,defenderId:String):SocialConflict {
        require(id !in conflicts&&aggressorId in organizations&&defenderId in organizations&&aggressorId!=defenderId)
        require(organizations[aggressorId]!!.communityId==organizations[defenderId]!!.communityId)
        require(conflicts.values.none{it.status==SocialConflictStatus.ACTIVE&&setOf(it.aggressorOrganizationId,it.defenderOrganizationId)==setOf(aggressorId,defenderId)})
        alliances.values.filter{setOf(it.firstOrganizationId,it.secondOrganizationId)==setOf(aggressorId,defenderId)}.forEach{alliances.remove(it.id)}
        return SocialConflict(id,aggressorId,defenderId).also{conflicts[id]=it}
    }
    fun contributeConflict(conflictId:String,organizationId:String,effort:Float):SocialConflict {
        require(effort.isFinite()&&effort>0f)
        val old=conflicts[conflictId]?:error("Conflict does not exist.")
        check(old.status==SocialConflictStatus.ACTIVE)
        val next=when(organizationId){
            old.aggressorOrganizationId->old.copy(aggressorScore=old.aggressorScore+effort)
            old.defenderOrganizationId->old.copy(defenderScore=old.defenderScore+effort)
            else->error("Organization is not a party to this conflict.")
        }
        conflicts[conflictId]=next
        return next
    }
    fun declareCeasefire(conflictId:String):SocialConflict {
        val old=conflicts[conflictId]?:error("Conflict does not exist.")
        check(old.status==SocialConflictStatus.ACTIVE)
        return old.copy(status=SocialConflictStatus.CEASEFIRE).also{conflicts[conflictId]=it}
    }
    fun resumeConflict(conflictId:String):SocialConflict {
        val old=conflicts[conflictId]?:error("Conflict does not exist.")
        check(old.status==SocialConflictStatus.CEASEFIRE)
        return old.copy(status=SocialConflictStatus.ACTIVE).also{conflicts[conflictId]=it}
    }
    fun settleConflict(conflictId:String):SocialConflict {
        val old=conflicts[conflictId]?:error("Conflict does not exist.")
        check(old.status==SocialConflictStatus.ACTIVE||old.status==SocialConflictStatus.CEASEFIRE)
        val next=old.copy(status=SocialConflictStatus.RESOLVED,winnerOrganizationId=null)
        conflicts[conflictId]=next
        return next
    }
    fun resolveConflict(conflictId:String):SocialConflict {
        val old=conflicts[conflictId]?:error("Conflict does not exist.")
        check(old.status==SocialConflictStatus.ACTIVE)
        val winner=when{old.aggressorScore>old.defenderScore->old.aggressorOrganizationId;old.defenderScore>old.aggressorScore->old.defenderOrganizationId;else->null}
        val next=old.copy(status=SocialConflictStatus.RESOLVED,winnerOrganizationId=winner)
        conflicts[conflictId]=next
        if(winner!=null)organizations[winner]?.let{organizations[winner]=it.copy(influence=it.influence+5f)}
        return next
    }
    fun proposeAgreement(id:String,title:String,parties:Set<String>,terms:String,durationDays:Float=30f):SocialAgreement {
        require(id !in agreements&&parties.size>=2&&parties.all{it in organizations})
        require(parties.map{organizations[it]!!.communityId}.distinct().size==1)
        return SocialAgreement(id,title,parties,terms,durationDays=durationDays).also{agreements[id]=it}
    }
    fun signAgreement(id:String,organizationId:String):SocialAgreement {
        val old=agreements[id]?:error("Agreement does not exist.")
        check(old.status==SocialAgreementStatus.PROPOSED||old.status==SocialAgreementStatus.ACTIVE)
        require(organizationId in old.partyOrganizationIds)
        val signed=old.signedBy+organizationId
        val next=old.copy(signedBy=signed,status=if(signed.containsAll(old.partyOrganizationIds))SocialAgreementStatus.ACTIVE else SocialAgreementStatus.PROPOSED)
        agreements[id]=next
        return next
    }
    fun breachAgreement(id:String,organizationId:String,reason:String):SocialAgreement {
        val old=agreements[id]?:error("Agreement does not exist.")
        require(old.status==SocialAgreementStatus.ACTIVE&&organizationId in old.partyOrganizationIds&&reason.isNotBlank())
        val next=old.copy(status=SocialAgreementStatus.BREACHED)
        agreements[id]=next
        organizations[organizationId]?.let{changeReputation(it.leaderId,-12,"AGREEMENT_BREACH:"+reason,it.communityId)}
        return next
    }
    fun canTrade(characterId:String,marketInstitutionId:String):Boolean = reputation(characterId)>-60 && reputation(marketInstitutionId)>-60

    fun reputationPriceMultiplier(characterId:String,marketInstitutionId:String):Double {
        val customer=reputation(characterId)
        val institution=reputation(marketInstitutionId)
        val membershipBonus=memberships.values.filter{it.characterId==characterId}.maxOfOrNull{it.rankLevel}?:0
        return (1.0-(customer+institution).toDouble()/1000.0-membershipBonus/5000.0).coerceIn(0.75,1.25)
    }
    fun buy(scene:GameObjectScene,characterId:String,marketId:String,goodId:String,quantity:Int,marketInstitutionId:String,interactionRadius:Float=4f):SocialTradeResult {
        val engine=economy?:error("Economy integration was not supplied.")
        check(canTrade(characterId,marketInstitutionId)) { "Trade refused: the character or institution is under an active community boycott." }
        val market=engine.market(marketId)?:error("Market does not exist.")
        val multiplier=reputationPriceMultiplier(characterId,marketInstitutionId)
        val trade=engine.buy(scene,characterId,marketId,goodId,quantity,interactionRadius,multiplier)
        return SocialTradeResult(trade,multiplier,reputation(characterId)+reputation(marketInstitutionId))
    }
    fun sell(scene:GameObjectScene,characterId:String,marketId:String,goodId:String,quantity:Int,marketInstitutionId:String,interactionRadius:Float=4f):SocialTradeResult {
        val engine=economy?:error("Economy integration was not supplied.")
        val multiplier=reputationPriceMultiplier(characterId,marketInstitutionId)
        val trade=engine.sell(scene,characterId,marketId,goodId,quantity,interactionRadius,multiplier)
        return SocialTradeResult(trade,multiplier,reputation(characterId)+reputation(marketInstitutionId))
    }
    fun advance(deltaSeconds:Float) {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
        currentDay+=0L
        agreements.values.toList().forEach{old->
            if(old.status!=SocialAgreementStatus.ACTIVE)return@forEach
            val elapsed=old.elapsedDays+deltaSeconds/86400f
            agreements[old.id]=old.copy(elapsedDays=elapsed,status=if(elapsed>=old.durationDays)SocialAgreementStatus.COMPLETED else old.status)
        }
        conflicts.values.toList().filter{it.status==SocialConflictStatus.ACTIVE}.forEach{old->
            val elapsed=old.elapsedDays+deltaSeconds/86400f
            conflicts[old.id]=old.copy(elapsedDays=elapsed)
        }
    }
    internal fun applyVerifiedReputation(subjectId:String,value:Int,reason:String,communityId:String?=null):SocialStanding {
        require(subjectId.isNotBlank()&&value in -100..100&&reason.isNotBlank())
        val old=standings[subjectId]?:ensureStanding(subjectId,if(scene.find(subjectId)?.character!=null)SocialSubjectKind.CHARACTER else SocialSubjectKind.INSTITUTION)
        val next=old.copy(reputation=value,lastChangeReason=reason)
        standings[subjectId]=next
        val community=communityId?:society.memberOf(subjectId)?.id
        if(community!=null)publishReaction(community,subjectId,reason)
        return next
    }
    fun setWorldDay(day:Long) { require(day>=currentDay);currentDay=day }
    private fun ensureStanding(id:String,kind:SocialSubjectKind)=standings.getOrPut(id){SocialStanding(id,kind)}
    private fun isAtWar(a:String,b:String)=conflicts.values.any{it.status==SocialConflictStatus.ACTIVE&&setOf(it.aggressorOrganizationId,it.defenderOrganizationId)==setOf(a,b)}
    private fun publishReaction(communityId:String,subjectId:String,reason:String) {
        val score=reputation(subjectId)
        val kind=when{score>=70->SocialReactionKind.RESPECT;score>=30->SocialReactionKind.TRUST;score>=5->SocialReactionKind.WELCOME;score<=-70->SocialReactionKind.HOSTILITY;score<=-30->SocialReactionKind.BOYCOTT;score<0->SocialReactionKind.CAUTION;else->SocialReactionKind.WELCOME}
        val id="social-reaction:"+communityId+":"+subjectId+":"+reactions.size
        reactions[id]=SocialReaction(id,communityId,subjectId,kind,kotlin.math.abs(score).toFloat(),reason,currentDay)
    }
}
