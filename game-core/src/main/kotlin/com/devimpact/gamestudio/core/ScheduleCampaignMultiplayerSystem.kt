package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class DailyActionKind { SLEEP, WAKE, WORK, EAT, DRINK, REST, SOCIALIZE, PATROL, TRAIN, CUSTOM }

@Serializable
data class CampaignDailyScheduleEntry(val id:String,val minuteOfDay:Int,val action:DailyActionKind,val targetId:String?=null,val durationMinutes:Int=30,val priority:Int=0) {
    init { require(id.isNotBlank() && minuteOfDay in 0..1439 && targetId?.isNotBlank()!=false && durationMinutes in 1..1440) }
}
@Serializable
data class CampaignCharacterDailySchedule(val characterId:String,val entries:List<CampaignDailyScheduleEntry>,val enabled:Boolean=true) {
    init { require(characterId.isNotBlank() && entries.map{it.id}.distinct().size==entries.size) }
}
@Serializable
data class ScheduledCharacterAction(val characterId:String,val entry:CampaignDailyScheduleEntry,val absoluteMinute:Long)
@Serializable
data class DailyScheduleSnapshot(val schedules:List<CampaignCharacterDailySchedule> = emptyList(),val lastProcessedMinute:Map<String,Long> = emptyMap(),val firedOccurrenceKeys:Set<String> = emptySet()) {
    init { require(schedules.map{it.characterId}.distinct().size==schedules.size && lastProcessedMinute.keys.all{it.isNotBlank()}) }
}

/** Independent recurring 24-hour schedules; advance emits every action crossed by the time interval. */
class CharacterDailyScheduleSystem(initial:DailyScheduleSnapshot=DailyScheduleSnapshot()) {
    private val schedules=linkedMapOf<String,CampaignCharacterDailySchedule>().apply{initial.schedules.forEach{put(it.characterId,it)}}
    private val last=initial.lastProcessedMinute.toMutableMap()
    private val fired=initial.firedOccurrenceKeys.toMutableSet()
    fun schedule(characterId:String)=schedules[characterId]
    fun allSchedules()=schedules.values.toList()
    fun setSchedule(schedule:CampaignCharacterDailySchedule){schedules[schedule.characterId]=schedule}
    fun removeSchedule(characterId:String):Boolean { last.remove(characterId); fired.removeAll{it.startsWith("$characterId|")}; return schedules.remove(characterId)!=null }

    fun advance(absoluteMinute:Long):List<ScheduledCharacterAction> {
        require(absoluteMinute>=0L)
        val due=mutableListOf<ScheduledCharacterAction>()
        schedules.values.filter{it.enabled}.forEach{schedule->
            val previous=last[schedule.characterId]
            val fromExclusive=previous ?: ((absoluteMinute/1440L)*1440L-1L)
            require(absoluteMinute>=fromExclusive){"Schedule clock cannot move backwards."}
            if(absoluteMinute>fromExclusive){
                val firstDay=(fromExclusive+1L)/1440L
                val lastDay=absoluteMinute/1440L
                for(day in firstDay..lastDay) schedule.entries.forEach{entry->
                    val occurrence=day*1440L+entry.minuteOfDay
                    val key="${schedule.characterId}|${entry.id}|$day"
                    if(occurrence>fromExclusive && occurrence<=absoluteMinute && fired.add(key))
                        due+=ScheduledCharacterAction(schedule.characterId,entry,occurrence)
                }
            }
            last[schedule.characterId]=absoluteMinute
        }
        return due.sortedWith(compareBy<ScheduledCharacterAction>{it.absoluteMinute}.thenByDescending{it.entry.priority}.thenBy{it.characterId})
    }
    fun snapshot()=DailyScheduleSnapshot(schedules.values.toList(),last.toMap(),fired.toSet())
}

@Serializable
data class CampaignObjectiveDefinition(val id:String,val eventType:String,val requiredCount:Int=1,val targetId:String?=null) {
    init { require(id.isNotBlank() && eventType.isNotBlank() && requiredCount>0 && targetId?.isNotBlank()!=false) }
}
@Serializable
data class CampaignStageDefinition(val id:String,val title:String,val prerequisites:Set<String> = emptySet(),val objectives:List<CampaignObjectiveDefinition>,val unlocks:Set<String> = emptySet()) {
    init { require(id.isNotBlank() && title.isNotBlank() && objectives.isNotEmpty() && objectives.map{it.id}.distinct().size==objectives.size && id !in prerequisites && id !in unlocks) }
}
@Serializable
data class CampaignDefinition(val id:String,val title:String,val stages:List<CampaignStageDefinition>) {
    init {
        require(id.isNotBlank() && title.isNotBlank() && stages.isNotEmpty() && stages.map{it.id}.distinct().size==stages.size)
        val ids=stages.map{it.id}.toSet()
        require(stages.all{stage->stage.prerequisites.all{it in ids} && stage.unlocks.all{it in ids}})
    }
}
@Serializable
enum class CampaignStageStatus { LOCKED, AVAILABLE, ACTIVE, COMPLETED }
@Serializable
data class CampaignStageProgress(val stageId:String,val status:CampaignStageStatus,val objectiveCounts:Map<String,Int> = emptyMap())
@Serializable
data class CampaignSnapshot(val campaignId:String,val stages:List<CampaignStageProgress>) {
    init { require(campaignId.isNotBlank() && stages.map{it.stageId}.distinct().size==stages.size) }
}
data class CampaignUpdate(val snapshot:CampaignSnapshot,val newlyCompletedStages:List<String>)

/** Event-driven campaign stages; a stage unlocks only after all prerequisite stages complete. */
class CampaignSystem(private val definition:CampaignDefinition,initial:CampaignSnapshot?=null) {
    private val definitions=definition.stages.associateBy{it.id}
    private val progress=linkedMapOf<String,CampaignStageProgress>()
    init {
        val restored=initial?:CampaignSnapshot(definition.id,definition.stages.map{CampaignStageProgress(it.id,if(it.prerequisites.isEmpty()) CampaignStageStatus.AVAILABLE else CampaignStageStatus.LOCKED)})
        require(restored.campaignId==definition.id && restored.stages.map{it.stageId}.toSet()==definitions.keys)
        restored.stages.forEach{record->
            val stage=definitions.getValue(record.stageId)
            require(record.objectiveCounts.keys.all{id->stage.objectives.any{it.id==id}})
            require(record.objectiveCounts.all{(id,count)->count in 0..stage.objectives.first{it.id==id}.requiredCount})
            progress[record.stageId]=record
        }
        refreshUnlocks()
    }
    fun snapshot()=CampaignSnapshot(definition.id,progress.values.toList())
    fun stage(id:String)=progress[id]
    fun availableStages()=progress.values.filter{it.status==CampaignStageStatus.AVAILABLE}
    fun startStage(stageId:String):CampaignStageProgress {
        val old=progress[stageId]?:error("Unknown campaign stage.")
        require(old.status==CampaignStageStatus.AVAILABLE){"Stage is not unlocked."}
        return old.copy(status=CampaignStageStatus.ACTIVE).also{progress[stageId]=it}
    }
    fun recordEvent(eventType:String,targetId:String?=null,amount:Int=1):CampaignUpdate {
        require(eventType.isNotBlank() && targetId?.isNotBlank()!=false && amount>0)
        val completed=mutableListOf<String>()
        progress.values.filter{it.status==CampaignStageStatus.ACTIVE}.toList().forEach{old->
            val stage=definitions.getValue(old.stageId)
            val counts=old.objectiveCounts.toMutableMap()
            stage.objectives.filter{it.eventType==eventType && (it.targetId==null || it.targetId==targetId)}.forEach{objective->
                counts[objective.id]=((counts[objective.id]?:0)+amount).coerceAtMost(objective.requiredCount)
            }
            if(counts!=old.objectiveCounts){
                val done=stage.objectives.all{(counts[it.id]?:0)>=it.requiredCount}
                progress[old.stageId]=old.copy(status=if(done) CampaignStageStatus.COMPLETED else CampaignStageStatus.ACTIVE,objectiveCounts=counts)
                if(done) completed+=old.stageId
            }
        }
        refreshUnlocks()
        return CampaignUpdate(snapshot(),completed)
    }
    private fun refreshUnlocks(){progress.values.toList().forEach{old->
        if(old.status==CampaignStageStatus.LOCKED && definitions.getValue(old.stageId).prerequisites.all{progress[it]?.status==CampaignStageStatus.COMPLETED})
            progress[old.stageId]=old.copy(status=CampaignStageStatus.AVAILABLE)
    }}
}

@Serializable
enum class MultiplayerMode { COOPERATIVE, COMPETITIVE }
@Serializable
enum class MultiplayerStatus { LOBBY, ACTIVE, FINISHED }
@Serializable
data class MultiplayerPlayer(val id:String,val displayName:String,val teamId:String,val ready:Boolean=false,val connected:Boolean=true) {
    init { require(id.isNotBlank() && displayName.isNotBlank() && teamId.isNotBlank()) }
}
@Serializable
data class MultiplayerContribution(val playerId:String,val objectiveId:String,val points:Int,val sequence:Long) {
    init { require(playerId.isNotBlank() && objectiveId.isNotBlank() && points>0 && sequence>0L) }
}
@Serializable
data class MultiplayerSessionSnapshot(val sessionId:String,val mode:MultiplayerMode,val status:MultiplayerStatus=MultiplayerStatus.LOBBY,val players:List<MultiplayerPlayer> = emptyList(),val teamScores:Map<String,Int> = emptyMap(),val sharedScore:Int=0,val contributions:List<MultiplayerContribution> = emptyList(),val sequence:Long=0L,val winningTeamId:String?=null) {
    init {
        require(sessionId.isNotBlank() && players.map{it.id}.distinct().size==players.size)
        require(teamScores.keys.all{it.isNotBlank()} && teamScores.values.all{it>=0} && sharedScore>=0 && sequence>=0L && winningTeamId?.isNotBlank()!=false)
        require(status==MultiplayerStatus.FINISHED || winningTeamId==null)
    }
}

/** Authoritative in-process multiplayer rules. Online transport/server synchronization is a separate adapter. */
class MultiplayerSessionSystem(private val sessionId:String,private val mode:MultiplayerMode,private val targetScore:Int,initial:MultiplayerSessionSnapshot?=null) {
    private var state=initial?:MultiplayerSessionSnapshot(sessionId,mode)
    init { require(sessionId.isNotBlank() && targetScore>0 && state.sessionId==sessionId && state.mode==mode && state.sequence==state.contributions.size.toLong()) }
    fun snapshot()=state
    fun player(id:String)=state.players.firstOrNull{it.id==id}
    fun join(player:MultiplayerPlayer):MultiplayerSessionSnapshot {
        check(state.status==MultiplayerStatus.LOBBY){"Session has already started."}
        require(player.id !in state.players.map{it.id}){"Player already joined."}
        require(state.players.size<64){"Session is full."}
        state=state.copy(players=state.players+player); return state
    }
    fun setReady(playerId:String,ready:Boolean):MultiplayerSessionSnapshot {
        check(state.status==MultiplayerStatus.LOBBY); require(playerId in state.players.map{it.id})
        state=state.copy(players=state.players.map{if(it.id==playerId)it.copy(ready=ready)else it}); return state
    }
    fun disconnect(playerId:String):MultiplayerSessionSnapshot {
        require(playerId in state.players.map{it.id})
        state=state.copy(players=state.players.map{if(it.id==playerId)it.copy(connected=false,ready=false)else it}); return state
    }
    fun start():MultiplayerSessionSnapshot {
        check(state.status==MultiplayerStatus.LOBBY)
        val connected=state.players.filter{it.connected}
        require(connected.size>=2 && connected.all{it.ready}){"At least two connected, ready players are required."}
        if(mode==MultiplayerMode.COMPETITIVE) require(connected.map{it.teamId}.distinct().size>=2){"Competitive sessions require at least two teams."}
        state=state.copy(status=MultiplayerStatus.ACTIVE,teamScores=connected.map{it.teamId}.distinct().associateWith{0}); return state
    }
    fun contribute(playerId:String,objectiveId:String,points:Int=1):MultiplayerSessionSnapshot {
        check(state.status==MultiplayerStatus.ACTIVE){"Session is not active."}
        require(points in 1..100000 && objectiveId.isNotBlank())
        val player=player(playerId)?:error("Player is not in this session.")
        require(player.connected){"Disconnected players cannot contribute."}
        val seq=state.sequence+1L
        val contribution=MultiplayerContribution(playerId,objectiveId,points,seq)
        state=if(mode==MultiplayerMode.COOPERATIVE) state.copy(sharedScore=state.sharedScore+points,contributions=state.contributions+contribution,sequence=seq)
        else state.copy(teamScores=state.teamScores+(player.teamId to ((state.teamScores[player.teamId]?:0)+points)),contributions=state.contributions+contribution,sequence=seq)
        val winner=if(mode==MultiplayerMode.COOPERATIVE) { if(state.sharedScore>=targetScore) "cooperative" else null }
            else state.teamScores.entries.firstOrNull{it.value>=targetScore}?.key
        if(winner!=null) state=state.copy(status=MultiplayerStatus.FINISHED,winningTeamId=if(winner=="cooperative")null else winner)
        return state
    }
}
