package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable enum class SeasonalScheduleKind { LIMITED_EVENT, CHALLENGE, CONTENT_RELEASE }
@Serializable enum class SeasonalContentKind { CONTENT_BUNDLE, NEW_ZONE, NEW_MISSION, NEW_CHARACTER, EXPANSION }
@Serializable data class SeasonalReward(
    val softCurrency:Long=0L,
    val premiumCurrency:Long=0L,
    val items:Map<String,Int> = emptyMap(),
    val unlockIds:Set<String> = emptySet()
) {
    init { require(softCurrency>=0L&&premiumCurrency>=0L&&items.all{it.key.isNotBlank()&&it.value>0}&&unlockIds.none{it.isBlank()}) }
}
@Serializable data class SeasonTier(
    val tier:Int,
    val pointsRequired:Long,
    val freeReward:SeasonalReward?=null,
    val premiumReward:SeasonalReward?=null
) { init { require(tier>0&&pointsRequired>=0L) } }
@Serializable data class SeasonalMission(
    val missionId:String,
    val title:String,
    val eventName:String,
    val targetCount:Long,
    val pointsReward:Long,
    val freeReward:SeasonalReward?=null,
    val premiumReward:SeasonalReward?=null,
    val repeatable:Boolean=false
) { init { require(missionId.isNotBlank()&&title.isNotBlank()&&eventName.isNotBlank()&&targetCount>0L&&pointsReward>=0L) } }
@Serializable data class SeasonalScheduleEntry(
    val scheduleId:String,
    val title:String,
    val kind:SeasonalScheduleKind,
    val contentId:String,
    val startsAtMillis:Long,
    val endsAtMillis:Long
) { init { require(scheduleId.isNotBlank()&&title.isNotBlank()&&contentId.isNotBlank()&&startsAtMillis>=0L&&endsAtMillis>=startsAtMillis) } }
@Serializable data class SeasonalContentPack(
    val contentId:String,
    val title:String,
    val kind:SeasonalContentKind,
    val productId:String,
    val unlockIds:Set<String>
) { init { require(contentId.isNotBlank()&&title.isNotBlank()&&productId.isNotBlank()&&unlockIds.isNotEmpty()&&unlockIds.none{it.isBlank()}) } }
@Serializable data class SeasonDefinition(
    val seasonId:String,
    val title:String,
    val startsAtMillis:Long,
    val endsAtMillis:Long,
    val pointsPerTier:Long,
    val tiers:List<SeasonTier>,
    val missions:List<SeasonalMission>,
    val schedule:List<SeasonalScheduleEntry>,
    val contentPacks:List<SeasonalContentPack> = emptyList()
) {
    init {
        require(seasonId.isNotBlank()&&title.isNotBlank()&&startsAtMillis>=0L&&endsAtMillis>startsAtMillis&&pointsPerTier>0L)
        require(tiers.map{it.tier}.distinct().size==tiers.size&&tiers.sortedBy{it.tier}==tiers)
        require(tiers.zipWithNext().all{(a,b)->b.pointsRequired>a.pointsRequired})
        require(missions.map{it.missionId}.distinct().size==missions.size)
        require(schedule.map{it.scheduleId}.distinct().size==schedule.size)
        require(contentPacks.map{it.contentId}.distinct().size==contentPacks.size)
        require(schedule.all{it.startsAtMillis>=startsAtMillis&&it.endsAtMillis<=endsAtMillis})
    }
}
@Serializable data class SeasonalMissionProgress(val completedCount:Long=0L,val claimedCount:Long=0L) {
    init { require(completedCount>=0L&&claimedCount>=0L&&claimedCount<=completedCount) }
}
@Serializable data class SeasonPlayerProgress(
    val playerId:String,
    val seasonId:String,
    val points:Long=0L,
    val softCurrency:Long=0L,
    val premiumCurrency:Long=0L,
    val premiumPass:Boolean=false,
    val missions:Map<String,SeasonalMissionProgress> = emptyMap(),
    val claimedFreeTiers:Set<Int> = emptySet(),
    val claimedPremiumTiers:Set<Int> = emptySet(),
    val claimedMissionRewards:Set<String> = emptySet(),
    val inventory:Map<String,Int> = emptyMap(),
    val unlockedContent:Set<String> = emptySet()
) {
    init { require(playerId.isNotBlank()&&seasonId.isNotBlank()&&points>=0L&&softCurrency>=0L&&premiumCurrency>=0L&&inventory.all{it.key.isNotBlank()&&it.value>=0}) }
}
@Serializable data class SeasonalProgressSnapshot(val seasons:List<SeasonDefinition> = emptyList(),val players:List<SeasonPlayerProgress> = emptyList()) {
    init { require(seasons.map{it.seasonId}.distinct().size==seasons.size&&players.map{it.playerId to it.seasonId}.distinct().size==players.size) }
}
data class SeasonalMissionUpdate(val missionId:String,val progress:SeasonalMissionProgress,val newlyCompleted:Boolean,val pointsAwarded:Long)
data class SeasonalClaimResult(val player:SeasonPlayerProgress,val reward:SeasonalReward)

/** Deterministic season-pass engine. The host supplies real gameplay events and a trusted commerce entitlement. */
class SeasonalProgressionRuntime(initial:SeasonalProgressSnapshot=SeasonalProgressSnapshot()) {
    private val seasons=initial.seasons.associateBy{it.seasonId}.toMutableMap()
    private val players=initial.players.associateBy{it.playerId to it.seasonId}.toMutableMap()
    @Synchronized fun snapshot()=SeasonalProgressSnapshot(seasons.values.toList(),players.values.toList())
    @Synchronized fun registerSeason(season:SeasonDefinition) { require(season.seasonId !in seasons);seasons[season.seasonId]=season }
    @Synchronized fun season(seasonId:String)=seasons[seasonId]?:error("Unknown season: $seasonId")
    @Synchronized fun progress(playerId:String,seasonId:String):SeasonPlayerProgress {
        require(playerId.isNotBlank());season(seasonId)
        return players[playerId to seasonId]?:SeasonPlayerProgress(playerId,seasonId)
    }
    @Synchronized fun activeSchedule(seasonId:String,nowMillis:Long):List<SeasonalScheduleEntry> {
        require(nowMillis>=0L);val s=season(seasonId)
        if(nowMillis !in s.startsAtMillis until s.endsAtMillis)return emptyList()
        return s.schedule.filter{nowMillis in it.startsAtMillis..it.endsAtMillis}
    }
    @Synchronized fun awardPoints(playerId:String,seasonId:String,points:Long,nowMillis:Long):SeasonPlayerProgress {
        require(points>0L&&nowMillis>=0L);val s=season(seasonId)
        require(nowMillis in s.startsAtMillis until s.endsAtMillis){"Season is not active."}
        val old=progress(playerId,seasonId);val next=old.copy(points=Math.addExact(old.points,points));players[playerId to seasonId]=next;return next
    }
    @Synchronized fun recordGameplayEvent(playerId:String,seasonId:String,eventName:String,amount:Long,nowMillis:Long):List<SeasonalMissionUpdate> {
        require(eventName.isNotBlank()&&amount>0L&&nowMillis>=0L);val s=season(seasonId)
        if(nowMillis !in s.startsAtMillis until s.endsAtMillis)return emptyList()
        var p=progress(playerId,seasonId);val updates=mutableListOf<SeasonalMissionUpdate>()
        s.missions.filter{it.eventName==eventName}.forEach{m->
            val old=p.missions[m.missionId]?:SeasonalMissionProgress()
            if(m.repeatable||old.completedCount==0L) {
                val before=old.completedCount
                val after=if(m.repeatable)Math.addExact(before,amount) else Math.addExact(before,amount).coerceAtMost(m.targetCount)
                val completedCycles=if(m.repeatable)after/m.targetCount-before/m.targetCount else if(after==m.targetCount&&before<m.targetCount)1L else 0L
                val newlyCompleted=completedCycles>0L
                val newProgress=old.copy(completedCount=after)
                p=p.copy(missions=p.missions+(m.missionId to newProgress))
                val points=Math.multiplyExact(m.pointsReward,completedCycles)
                if(points>0L)p=p.copy(points=Math.addExact(p.points,points))
                updates+=SeasonalMissionUpdate(m.missionId,newProgress,newlyCompleted,points)
            }
        }
        players[playerId to seasonId]=p;return updates
    }
    @Synchronized fun unlockPremiumPass(playerId:String,seasonId:String,commerce:PlayerCommerceRuntime,passProductId:String):SeasonPlayerProgress {
        require(commerce.hasEntitlement(playerId,passProductId)){"Premium pass requires a verified store entitlement."}
        val old=progress(playerId,seasonId);if(old.premiumPass)return old
        return old.copy(premiumPass=true).also{players[playerId to seasonId]=it}
    }
    @Synchronized fun claimTier(playerId:String,seasonId:String,tierNumber:Int,premium:Boolean=false):SeasonalClaimResult {
        val s=season(seasonId);val tier=s.tiers.firstOrNull{it.tier==tierNumber}?:error("Unknown season tier.")
        val old=progress(playerId,seasonId);require(old.points>=tier.pointsRequired){"Tier points requirement has not been reached."}
        if(premium)require(old.premiumPass){"Premium pass is not unlocked."}
        val claimed=if(premium)old.claimedPremiumTiers else old.claimedFreeTiers
        require(tierNumber !in claimed){"Tier reward already claimed."}
        val reward=if(premium)tier.premiumReward else tier.freeReward
        require(reward!=null){"No reward configured for this pass track."}
        val next=applyReward(old,reward).let{if(premium)it.copy(claimedPremiumTiers=it.claimedPremiumTiers+tierNumber)else it.copy(claimedFreeTiers=it.claimedFreeTiers+tierNumber)}
        players[playerId to seasonId]=next;return SeasonalClaimResult(next,reward)
    }
    @Synchronized fun claimMissionReward(playerId:String,seasonId:String,missionId:String,premium:Boolean=false):SeasonalClaimResult {
        val s=season(seasonId);val m=s.missions.firstOrNull{it.missionId==missionId}?:error("Unknown seasonal mission.")
        val old=progress(playerId,seasonId);val mp=old.missions[missionId]?:error("Mission has no progress.")
        require(mp.completedCount/m.targetCount>mp.claimedCount){"Mission reward is not ready."}
        if(premium)require(old.premiumPass){"Premium pass is not unlocked."}
        val key="$missionId:${mp.claimedCount}:$premium";require(key !in old.claimedMissionRewards){"Mission reward already claimed."}
        val reward=if(premium)m.premiumReward else m.freeReward
        require(reward!=null){"No reward configured for this track."}
        var next=applyReward(old,reward)
        next=next.copy(missions=next.missions+(missionId to mp.copy(claimedCount=mp.claimedCount+1)),claimedMissionRewards=next.claimedMissionRewards+key)
        players[playerId to seasonId]=next;return SeasonalClaimResult(next,reward)
    }
    @Synchronized fun unlockContentPack(playerId:String,seasonId:String,contentId:String,commerce:PlayerCommerceRuntime):SeasonPlayerProgress {
        val pack=season(seasonId).contentPacks.firstOrNull{it.contentId==contentId}?:error("Unknown content pack.")
        require(commerce.hasEntitlement(playerId,pack.productId)){"Content pack requires a verified store entitlement."}
        val old=progress(playerId,seasonId);if(contentId in old.unlockedContent)return old
        val next=old.copy(unlockedContent=old.unlockedContent+contentId)
        val granted=next.copy(unlockedContent=next.unlockedContent+pack.unlockIds)
        players[playerId to seasonId]=granted;return granted
    }
    private fun applyReward(old:SeasonPlayerProgress,r:SeasonalReward):SeasonPlayerProgress {
        val inventory=old.inventory.toMutableMap()
        r.items.forEach{(id,count)->inventory[id]=Math.addExact(inventory[id]?:0,count)}
        return old.copy(softCurrency=Math.addExact(old.softCurrency,r.softCurrency),premiumCurrency=Math.addExact(old.premiumCurrency,r.premiumCurrency),inventory=inventory,unlockedContent=old.unlockedContent+r.unlockIds)
    }
    companion object {
        fun encode(snapshot:SeasonalProgressSnapshot)=Json.encodeToString(snapshot)
        fun decode(value:String)=Json.decodeFromString<SeasonalProgressSnapshot>(value)
    }
}
