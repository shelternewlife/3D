package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

@Serializable enum class CompetitiveMatchStatus { CREATED, RUNNING, VERIFIED, REJECTED }
@Serializable enum class IntegritySeverity { INFO, WARNING, CRITICAL }
@Serializable enum class IntegrityReason { CLIENT_CLOCK_DRIFT, IMPOSSIBLE_MOVEMENT, EVENT_RATE_EXCEEDED, SCORE_MISMATCH, UNKNOWN_PARTICIPANT, DUPLICATE_EVENT }
@Serializable enum class ReplayEventType { MATCH_START, PLAYER_JOIN, PLAYER_MOVE, PLAYER_ACTION, SCORE_CHANGE, OBJECTIVE, ELIMINATION, STATE_CHECKPOINT, MATCH_END }
@Serializable enum class SpectatorCameraMode { FREE, FOLLOW_PLAYER, ORBIT_PLAYER, TOP_DOWN }
@Serializable enum class LiveBroadcastStatus { OFFLINE, STARTING, LIVE, ENDED, FAILED }

@Serializable data class CompetitiveSeason(
 val seasonId:String,val title:String,val startsAtMillis:Long,val endsAtMillis:Long,val active:Boolean
) { init { require(seasonId.isNotBlank()&&title.isNotBlank()&&startsAtMillis>=0L&&endsAtMillis>startsAtMillis) } }

@Serializable data class CompetitiveStanding(
 val playerId:String,val category:String,val seasonId:String,val rating:Int=1000,val points:Long=0L,
 val wins:Int=0,val losses:Int=0,val draws:Int=0,val matches:Int=0
) { init { require(playerId.isNotBlank()&&category.isNotBlank()&&seasonId.isNotBlank()&&rating in 0..5000&&points>=0L&&wins>=0&&losses>=0&&draws>=0&&matches>=wins+losses+draws) } }

@Serializable data class CompetitiveCategoryDefinition(val categoryId:String,val displayName:String,val initialRating:Int=1000,val ratingK:Int=32) {
 init { require(categoryId.isNotBlank()&&displayName.isNotBlank()&&initialRating in 0..5000&&ratingK in 1..128) }
}

@Serializable data class IntegrityFinding(
 val findingId:String,val matchId:String,val playerId:String,val reason:IntegrityReason,val severity:IntegritySeverity,
 val observedValue:Double,val expectedValue:Double,val serverTimeMillis:Long,val detail:String
) { init { require(findingId.isNotBlank()&&matchId.isNotBlank()&&playerId.isNotBlank()&&serverTimeMillis>=0L&&detail.isNotBlank()) } }

@Serializable data class RecordedGameplayEvent(
 val matchId:String,val sequence:Long,val serverTimeMillis:Long,val clientTimeMillis:Long,
 val playerId:String,val type:ReplayEventType,val x:Double=0.0,val y:Double=0.0,val z:Double=0.0,
 val value:Long=0L,val targetPlayerId:String?=null,val payload:String=""
) {
 init { require(matchId.isNotBlank()&&sequence>0L&&serverTimeMillis>=0L&&clientTimeMillis>=0L&&playerId.isNotBlank()&&x.isFinite()&&y.isFinite()&&z.isFinite()&&payload.length<=8192) }
}

@Serializable data class CompetitiveMatchRecord(
 val matchId:String,val category:String,val seasonId:String,val participantIds:Set<String>,
 val startedAtMillis:Long,val status:CompetitiveMatchStatus,val events:List<RecordedGameplayEvent> = emptyList(),
 val result:VerifiedCompetitiveResult?=null
) { init { require(matchId.isNotBlank()&&category.isNotBlank()&&seasonId.isNotBlank()&&participantIds.size>=2&&startedAtMillis>=0L) } }

@Serializable data class VerifiedCompetitiveResult(
 val matchId:String,val category:String,val seasonId:String,val scores:Map<String,Long>,
 val winnerPlayerId:String?,val eventCount:Int,val eventDigest:String,val serverSignature:String,
 val verifiedAtMillis:Long
) { init { require(matchId.isNotBlank()&&category.isNotBlank()&&seasonId.isNotBlank()&&scores.isNotEmpty()&&scores.values.all{it>=0L}&&eventCount>=0&&eventDigest.isNotBlank()&&serverSignature.isNotBlank()&&verifiedAtMillis>=0L) } }

@Serializable data class ReplayFrame(
 val timeMillis:Long,val positions:Map<String,ReplayPosition>,val scores:Map<String,Long>,
 val cameraTargetId:String?=null,val eventSequence:Long
) { init { require(timeMillis>=0L&&eventSequence>=0L) } }
@Serializable data class ReplayPosition(val x:Double,val y:Double,val z:Double) {
 init { require(x.isFinite()&&y.isFinite()&&z.isFinite()) }
}
@Serializable data class ReplayArchive(
 val matchId:String,val category:String,val startedAtMillis:Long,val durationMillis:Long,
 val frames:List<ReplayFrame>,val events:List<RecordedGameplayEvent>,val digest:String
) { init { require(matchId.isNotBlank()&&category.isNotBlank()&&startedAtMillis>=0L&&durationMillis>=0L&&frames.zipWithNext().all{it.first.timeMillis<=it.second.timeMillis}) } }

@Serializable data class ReplayPlayerAnalysis(
 val playerId:String,val movementDistance:Double,val movementSamples:Int,val scoreEarned:Long,
 val actions:Int,val eliminations:Int,val averageMovementSpeed:Double
) { init { require(playerId.isNotBlank()&&movementDistance>=0.0&&movementDistance.isFinite()&&movementSamples>=0&&scoreEarned>=0L&&actions>=0&&eliminations>=0&&averageMovementSpeed>=0.0&&averageMovementSpeed.isFinite()) } }

@Serializable data class SpectatorCamera(
 val cameraId:String,val mode:SpectatorCameraMode,val targetPlayerId:String?=null,
 val x:Double=0.0,val y:Double=0.0,val z:Double=0.0,val yaw:Double=0.0,val pitch:Double=0.0,val distance:Double=8.0
) { init { require(cameraId.isNotBlank()&&listOf(x,y,z,yaw,pitch,distance).all{it.isFinite()}&&distance>0.0) } }

@Serializable data class SpectatorSession(
 val spectatorId:String,val matchId:String,val followedPlayerId:String?=null,
 val camera:SpectatorCamera=SpectatorCamera("default",SpectatorCameraMode.FREE),val joinedAtMillis:Long
) { init { require(spectatorId.isNotBlank()&&matchId.isNotBlank()&&joinedAtMillis>=0L) } }

@Serializable data class SpectatorCameraPose(val position:ReplayPosition,val lookAt:ReplayPosition,val yaw:Double,val pitch:Double) {
 init { require(yaw.isFinite()&&pitch.isFinite()) }
}

@Serializable data class LiveBroadcastSession(
 val streamId:String,val matchId:String,val status:LiveBroadcastStatus,val startedAtMillis:Long,
 val viewerIds:Set<String> = emptySet(),val publishedEventCount:Long=0L,val failureReason:String?=null
) { init { require(streamId.isNotBlank()&&matchId.isNotBlank()&&startedAtMillis>=0L&&publishedEventCount>=0L) } }

@Serializable data class CompetitiveIntegritySnapshot(
 val seasons:List<CompetitiveSeason> = emptyList(),
 val categories:List<CompetitiveCategoryDefinition> = emptyList(),
 val standings:List<CompetitiveStanding> = emptyList(),
 val matches:List<CompetitiveMatchRecord> = emptyList(),
 val findings:List<IntegrityFinding> = emptyList(),
 val replays:List<ReplayArchive> = emptyList(),
 val spectators:List<SpectatorSession> = emptyList(),
 val broadcasts:List<LiveBroadcastSession> = emptyList(),
 val nextSequence:Long=1L
) { init { require(nextSequence>0L) } }

/** Implement this on a trusted server process. Never construct it with a client-controlled signing key. */
class CompetitiveIntegrityReplayRuntime(
 private val serverSecret:ByteArray,
 initial:CompetitiveIntegritySnapshot=CompetitiveIntegritySnapshot(),
 private val maxMovementUnitsPerSecond:Double=18.0,
 private val maxEventsPerSecond:Int=40,
 private val maxClientClockDriftMillis:Long=5000L
) {
 private val signingKey=serverSecret.copyOf()
 private val seasons=linkedMapOf<String,CompetitiveSeason>().apply{initial.seasons.forEach{put(it.seasonId,it)}}
 private val categories=linkedMapOf<String,CompetitiveCategoryDefinition>().apply{initial.categories.forEach{put(it.categoryId,it)}}
 private val standings=linkedMapOf<String,CompetitiveStanding>().apply{initial.standings.forEach{put(standingKey(it.playerId,it.category,it.seasonId),it)}}
 private val matches=linkedMapOf<String,CompetitiveMatchRecord>().apply{initial.matches.forEach{put(it.matchId,it)}}
 private val findings=initial.findings.toMutableList()
 private val replays=linkedMapOf<String,ReplayArchive>().apply{initial.replays.forEach{put(it.matchId,it)}}
 private val spectators=linkedMapOf<String,SpectatorSession>().apply{initial.spectators.forEach{put(it.spectatorId,it)}}
 private val broadcasts=linkedMapOf<String,LiveBroadcastSession>().apply{initial.broadcasts.forEach{put(it.streamId,it)}}
 private var nextSequence=initial.nextSequence
 private val lastMovement=mutableMapOf<Pair<String,String>,Pair<Long,ReplayPosition>>()
 private val rateWindow=mutableMapOf<Pair<String,String>,MutableList<Long>>()
 init { require(serverSecret.size>=32&&maxMovementUnitsPerSecond>0.0&&maxEventsPerSecond>0&&maxClientClockDriftMillis>=0L) }

 private fun standingKey(playerId:String,category:String,seasonId:String)=playerId+"|"+category+"|"+seasonId
 private fun requireSeason(seasonId:String)=seasons[seasonId]?:error("Unknown season.")
 private fun requireCategory(category:String)=categories[category]?:error("Unknown competitive category.")
 private fun requireMatch(matchId:String)=matches[matchId]?:error("Unknown match.")
 private fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it)}
 private fun digest(value:String)=hex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8)))
 private fun sign(value:String):String {
  val mac=Mac.getInstance("HmacSHA256");mac.init(SecretKeySpec(signingKey,"HmacSHA256"))
  return hex(mac.doFinal(value.toByteArray(StandardCharsets.UTF_8)))
 }
 private fun resultCanonical(matchId:String,category:String,seasonId:String,scores:Map<String,Long>,winner:String?,count:Int,eventDigest:String,time:Long)=
  listOf(matchId,category,seasonId,scores.toSortedMap().entries.joinToString(","){it.key+":"+it.value},winner?: "-",count,eventDigest,time).joinToString("|")

 @Synchronized fun snapshot()=CompetitiveIntegritySnapshot(seasons.values.toList(),categories.values.toList(),standings.values.toList(),matches.values.toList(),findings.toList(),replays.values.toList(),spectators.values.toList(),broadcasts.values.toList(),nextSequence)
 @Synchronized fun encryptedSnapshot(dataKey:ByteArray):String=encryptPrivateData(Json.encodeToString(snapshot()),dataKey)
 @Synchronized fun addCategory(category:CompetitiveCategoryDefinition) {
  require(category.categoryId !in categories);categories[category.categoryId]=category
 }
 @Synchronized fun createSeason(season:CompetitiveSeason) {
  require(season.seasonId !in seasons);require(seasons.values.none{it.active&&season.active})
  seasons[season.seasonId]=season
 }
 @Synchronized fun activateSeason(seasonId:String) {
  val season=requireSeason(seasonId);seasons.values.filter{it.active}.forEach{seasons[it.seasonId]=it.copy(active=false)}
  seasons[seasonId]=season.copy(active=true)
 }
 @Synchronized fun startMatch(matchId:String,category:String,seasonId:String,participants:Set<String>,serverTimeMillis:Long):CompetitiveMatchRecord {
  require(matchId.isNotBlank()&&participants.size>=2&&serverTimeMillis>=0L&&matchId !in matches)
  requireCategory(category);val season=requireSeason(seasonId)
  require(season.active&&serverTimeMillis in season.startsAtMillis..season.endsAtMillis){"The competitive season is not active."}
  val record=CompetitiveMatchRecord(matchId,category,seasonId,participants,serverTimeMillis,CompetitiveMatchStatus.RUNNING)
  matches[matchId]=record
  participants.forEach{player->val key=standingKey(player,category,seasonId);if(key !in standings)standings[key]=CompetitiveStanding(player,category,seasonId)}
  appendEvent(matchId,participants.first(),ReplayEventType.MATCH_START,serverTimeMillis,serverTimeMillis)
  return matches.getValue(matchId)
 }

 /** Server receives validated authoritative observations; client timestamps are evidence, never the time source. */
 @Synchronized fun appendEvent(
  matchId:String,playerId:String,type:ReplayEventType,serverTimeMillis:Long,clientTimeMillis:Long,
  x:Double=0.0,y:Double=0.0,z:Double=0.0,value:Long=0L,targetPlayerId:String?=null,payload:String=""
 ):RecordedGameplayEvent {
  require(serverTimeMillis>=0L&&clientTimeMillis>=0L)
  val match=requireMatch(matchId);require(match.status==CompetitiveMatchStatus.RUNNING)
  if(playerId !in match.participantIds) {
   finding(matchId,playerId,IntegrityReason.UNKNOWN_PARTICIPANT,IntegritySeverity.CRITICAL,1.0,0.0,serverTimeMillis,"Event submitted by a non-participant.")
   error("Unknown match participant.")
  }
  val previousEventTime=match.events.lastOrNull()?.serverTimeMillis?:match.startedAtMillis
  require(serverTimeMillis>=previousEventTime){"Server event timestamps must be monotonic."}
  if(targetPlayerId!=null&&targetPlayerId !in match.participantIds) {
   finding(matchId,playerId,IntegrityReason.UNKNOWN_PARTICIPANT,IntegritySeverity.WARNING,1.0,0.0,serverTimeMillis,"Event references a non-participant target.")
  }
  if(type==ReplayEventType.SCORE_CHANGE&&value<0L)finding(matchId,playerId,IntegrityReason.SCORE_MISMATCH,IntegritySeverity.CRITICAL,value.toDouble(),0.0,serverTimeMillis,"Negative score delta is not permitted.")
  val drift=abs(serverTimeMillis-clientTimeMillis)
  if(drift>maxClientClockDriftMillis)finding(matchId,playerId,IntegrityReason.CLIENT_CLOCK_DRIFT,IntegritySeverity.WARNING,drift.toDouble(),maxClientClockDriftMillis.toDouble(),serverTimeMillis,"Client clock differs from trusted server time.")
  val rateKey=matchId to playerId
  val recent=rateWindow.getOrPut(rateKey){mutableListOf()}
  recent.removeAll{serverTimeMillis-it>1000L}
  recent+=serverTimeMillis
  if(recent.size>maxEventsPerSecond)finding(matchId,playerId,IntegrityReason.EVENT_RATE_EXCEEDED,IntegritySeverity.CRITICAL,recent.size.toDouble(),maxEventsPerSecond.toDouble(),serverTimeMillis,"Per-player event rate exceeded the configured threshold.")
  if(type==ReplayEventType.PLAYER_MOVE) {
   val previous=lastMovement[rateKey]
   if(previous!=null) {
    val dt=max(1L,serverTimeMillis-previous.first).toDouble()/1000.0
    val distance=kotlin.math.sqrt((x-previous.second.x)*(x-previous.second.x)+(y-previous.second.y)*(y-previous.second.y)+(z-previous.second.z)*(z-previous.second.z))
    val speed=distance/dt
    if(speed>maxMovementUnitsPerSecond)finding(matchId,playerId,IntegrityReason.IMPOSSIBLE_MOVEMENT,IntegritySeverity.CRITICAL,speed,maxMovementUnitsPerSecond,serverTimeMillis,"Observed movement exceeds configured maximum speed.")
   }
   lastMovement[rateKey]=serverTimeMillis to ReplayPosition(x,y,z)
  }
  val event=RecordedGameplayEvent(matchId,nextSequence++,serverTimeMillis,clientTimeMillis,playerId,type,x,y,z,value,targetPlayerId,payload)
  matches[matchId]=match.copy(events=match.events+event)
  return event
 }

 @Synchronized fun verifyAndFinalize(
  matchId:String,submittedScores:Map<String,Long>,submittedWinnerPlayerId:String?,serverTimeMillis:Long
 ):VerifiedCompetitiveResult {
  require(serverTimeMillis>=0L&&submittedScores.isNotEmpty()&&submittedScores.values.all{it>=0L})
  val match=requireMatch(matchId);require(match.status==CompetitiveMatchStatus.RUNNING)
  require(submittedScores.keys==match.participantIds){"Scores must include every participant exactly once."}
  val derived=match.participantIds.associateWith{player->
   match.events.filter{it.playerId==player&&it.type==ReplayEventType.SCORE_CHANGE}.sumOf{it.value.coerceAtLeast(0L)}
  }
  if(derived!=submittedScores) {
   match.participantIds.forEach{player->
    if(derived[player]!=submittedScores[player])finding(matchId,player,IntegrityReason.SCORE_MISMATCH,IntegritySeverity.CRITICAL,(submittedScores[player]?:0L).toDouble(),(derived[player]?:0L).toDouble(),serverTimeMillis,"Submitted score differs from server-recorded score events.")
   }
   matches[matchId]=match.copy(status=CompetitiveMatchStatus.REJECTED)
   error("Competitive result rejected: submitted scores do not match authoritative events.")
  }
  val maximum=derived.values.maxOrNull()?:0L
  val winners=derived.filterValues{it==maximum}.keys
  val expectedWinner=if(winners.size==1)winners.first() else null
  require(submittedWinnerPlayerId==expectedWinner){"Submitted winner does not match authoritative scores."}
  require(findings.none{it.matchId==matchId&&it.severity==IntegritySeverity.CRITICAL}){"Match has unresolved critical integrity findings."}
  val eventDigest=digest(match.events.joinToString("\n"){listOf(it.sequence,it.serverTimeMillis,it.playerId,it.type,it.x,it.y,it.z,it.value,it.targetPlayerId?: "-",it.payload).joinToString("|")})
  val canonical=resultCanonical(matchId,match.category,match.seasonId,derived,expectedWinner,match.events.size,eventDigest,serverTimeMillis)
  val result=VerifiedCompetitiveResult(matchId,match.category,match.seasonId,derived,expectedWinner,match.events.size,eventDigest,sign(canonical),serverTimeMillis)
  matches[matchId]=match.copy(status=CompetitiveMatchStatus.VERIFIED,result=result)
  updateStandings(match,result)
  return result
 }

 private fun updateStandings(match:CompetitiveMatchRecord,result:VerifiedCompetitiveResult) {
  val category=requireCategory(match.category)
  val current=match.participantIds.associateWith{standings.getValue(standingKey(it,match.category,match.seasonId))}
  val maximum=result.scores.values.maxOrNull()?:0L
  val winners=result.scores.filterValues{it==maximum}.keys
  current.forEach{(player,standing)->
   val opponentRatings=current.filterKeys{it!=player}.values.map{it.rating}
   val averageOpponent=if(opponentRatings.isEmpty())standing.rating.toDouble() else opponentRatings.average()
   val expected=1.0/(1.0+10.0.pow((averageOpponent-standing.rating)/400.0))
   val actual=when{winners.size>1->0.5;player in winners->1.0;else->0.0}
   val rating=(standing.rating+category.ratingK*(actual-expected)).toInt().coerceIn(0,5000)
   val opponentBest=result.scores.filterKeys{it!=player}.values.maxOrNull()?:0L
   val points=max(0L,(result.scores[player]?:0L)-opponentBest)
   standings[standingKey(player,match.category,match.seasonId)]=standing.copy(rating=rating,points=standing.points+points,
    wins=standing.wins+if(actual==1.0)1 else 0,losses=standing.losses+if(actual==0.0)1 else 0,
    draws=standing.draws+if(actual==0.5)1 else 0,matches=standing.matches+1)
  }
 }

 @Synchronized fun verifySignature(result:VerifiedCompetitiveResult):Boolean {
  val canonical=resultCanonical(result.matchId,result.category,result.seasonId,result.scores,result.winnerPlayerId,result.eventCount,result.eventDigest,result.verifiedAtMillis)
  val expected=sign(canonical).toByteArray(StandardCharsets.UTF_8)
  val actual=result.serverSignature.toByteArray(StandardCharsets.UTF_8)
  return MessageDigest.isEqual(expected,actual)
 }
 @Synchronized fun globalLeaderboard(category:String,seasonId:String,limit:Int=100):List<CompetitiveStanding> {
  requireCategory(category);requireSeason(seasonId);require(limit in 1..1000)
  return standings.values.filter{it.category==category&&it.seasonId==seasonId}
   .sortedWith(compareByDescending<CompetitiveStanding>{it.rating}.thenByDescending{it.points}.thenByDescending{it.wins}.thenBy{it.playerId}).take(limit)
 }
 @Synchronized fun globalRecords(category:String,seasonId:String):Map<String,CompetitiveStanding> =
  globalLeaderboard(category,seasonId,1000).associateBy{it.playerId}

 private fun finding(matchId:String,playerId:String,reason:IntegrityReason,severity:IntegritySeverity,observed:Double,expected:Double,now:Long,detail:String) {
  findings+=IntegrityFinding("integrity-"+(nextSequence++),matchId,playerId,reason,severity,observed,expected,now,detail)
 }
 @Synchronized fun findingsFor(matchId:String)=findings.filter{it.matchId==matchId}
 @Synchronized fun integritySummary(matchId:String)=findingsFor(matchId).groupingBy{it.reason}.eachCount()

 @Synchronized fun buildReplay(matchId:String):ReplayArchive {
  val match=requireMatch(matchId);require(match.status==CompetitiveMatchStatus.VERIFIED){"Only verified matches can be published as replays."}
  val frames=mutableListOf<ReplayFrame>();val positions=linkedMapOf<String,ReplayPosition>();val scores=linkedMapOf<String,Long>()
  match.events.forEach{event->
   when(event.type) {
    ReplayEventType.PLAYER_MOVE -> positions[event.playerId]=ReplayPosition(event.x,event.y,event.z)
    ReplayEventType.SCORE_CHANGE -> scores[event.playerId]=(scores[event.playerId]?:0L)+event.value.coerceAtLeast(0L)
    else -> Unit
   }
   frames+=ReplayFrame(event.serverTimeMillis-match.startedAtMillis,positions.toMap(),scores.toMap(),event.targetPlayerId,event.sequence)
  }
  val duration=(match.events.maxOfOrNull{it.serverTimeMillis}?:match.startedAtMillis)-match.startedAtMillis
  val content=match.events.joinToString("\n"){it.toString()}
  val archive=ReplayArchive(matchId,match.category,match.startedAtMillis,duration,frames,match.events,digest(content))
  replays[matchId]=archive
  return archive
 }
 @Synchronized fun replay(matchId:String)=replays[matchId]
 @Synchronized fun analyzeReplay(matchId:String):List<ReplayPlayerAnalysis> {
  val archive=replays[matchId]?:error("Replay has not been archived.")
  val match=requireMatch(matchId)
  return match.participantIds.sorted().map{player->
   val events=archive.events.filter{it.playerId==player}
   var distance=0.0;var samples=0;var previous:ReplayPosition?=null;var previousMoveTime:Long?=null;var elapsedMillis=0L
   events.filter{it.type==ReplayEventType.PLAYER_MOVE}.forEach{event->
    val current=ReplayPosition(event.x,event.y,event.z)
    previous?.let{p->distance+=kotlin.math.sqrt((current.x-p.x)*(current.x-p.x)+(current.y-p.y)*(current.y-p.y)+(current.z-p.z)*(current.z-p.z));elapsedMillis+=max(0L,event.serverTimeMillis-(previousMoveTime?:event.serverTimeMillis))}
    previous=current;previousMoveTime=event.serverTimeMillis;samples++
   }
   val score=events.filter{it.type==ReplayEventType.SCORE_CHANGE}.sumOf{it.value.coerceAtLeast(0L)}
   ReplayPlayerAnalysis(player,distance,samples,score,events.count{it.type==ReplayEventType.PLAYER_ACTION},events.count{it.type==ReplayEventType.ELIMINATION},if(elapsedMillis>0L)distance/(elapsedMillis/1000.0) else 0.0)
  }
 }

 @Synchronized fun joinSpectator(spectatorId:String,matchId:String,nowMillis:Long):SpectatorSession {
  require(spectatorId.isNotBlank()&&nowMillis>=0L)
  val match=requireMatch(matchId);require(match.status==CompetitiveMatchStatus.RUNNING||match.status==CompetitiveMatchStatus.VERIFIED)
  require(spectators.values.none{it.spectatorId==spectatorId})
  val session=SpectatorSession(spectatorId,matchId,joinedAtMillis=nowMillis);spectators[spectatorId]=session;return session
 }
 @Synchronized fun leaveSpectator(spectatorId:String)=spectators.remove(spectatorId)!=null
 @Synchronized fun followPlayer(spectatorId:String,playerId:String):SpectatorSession {
  val session=spectators[spectatorId]?:error("Spectator session not found.")
  val match=requireMatch(session.matchId);require(playerId in match.participantIds)
  val updated=session.copy(followedPlayerId=playerId,camera=session.camera.copy(mode=SpectatorCameraMode.FOLLOW_PLAYER,targetPlayerId=playerId))
  spectators[spectatorId]=updated;return updated
 }
 @Synchronized fun setSpectatorCamera(spectatorId:String,camera:SpectatorCamera):SpectatorSession {
  val session=spectators[spectatorId]?:error("Spectator session not found.")
  if(camera.targetPlayerId!=null)require(camera.targetPlayerId in requireMatch(session.matchId).participantIds)
  val updated=session.copy(camera=camera,followedPlayerId=if(camera.mode==SpectatorCameraMode.FOLLOW_PLAYER||camera.mode==SpectatorCameraMode.ORBIT_PLAYER)camera.targetPlayerId else null)
  spectators[spectatorId]=updated;return updated
 }
 @Synchronized fun spectatorsOf(matchId:String)=spectators.values.filter{it.matchId==matchId}
 @Synchronized fun resolveSpectatorCameraPose(spectatorId:String,playerPositions:Map<String,ReplayPosition>):SpectatorCameraPose {
  val session=spectators[spectatorId]?:error("Spectator session not found.")
  val camera=session.camera
  val targetId=camera.targetPlayerId?:session.followedPlayerId
  val target=targetId?.let{playerPositions[it]}
  if(camera.mode!=SpectatorCameraMode.FREE&&target==null)error("The selected camera target has no current world position.")
  val lookAt=target?:ReplayPosition(camera.x+ kotlin.math.sin(camera.yaw)*camera.distance,camera.y+ kotlin.math.sin(camera.pitch)*camera.distance,camera.z+ kotlin.math.cos(camera.yaw)*camera.distance)
  val position=when(camera.mode) {
   SpectatorCameraMode.FREE -> ReplayPosition(camera.x,camera.y,camera.z)
   SpectatorCameraMode.FOLLOW_PLAYER -> ReplayPosition(lookAt.x-kotlin.math.sin(camera.yaw)*camera.distance,lookAt.y+max(1.5,camera.distance*0.25),lookAt.z-kotlin.math.cos(camera.yaw)*camera.distance)
   SpectatorCameraMode.ORBIT_PLAYER -> ReplayPosition(lookAt.x+camera.distance*kotlin.math.cos(camera.pitch)*kotlin.math.sin(camera.yaw),lookAt.y+camera.distance*kotlin.math.sin(camera.pitch),lookAt.z+camera.distance*kotlin.math.cos(camera.pitch)*kotlin.math.cos(camera.yaw))
   SpectatorCameraMode.TOP_DOWN -> ReplayPosition(lookAt.x,lookAt.y+camera.distance,lookAt.z)
  }
  return SpectatorCameraPose(position,lookAt,camera.yaw,camera.pitch)
 }

 @Synchronized fun startBroadcast(streamId:String,matchId:String,nowMillis:Long):LiveBroadcastSession {
  require(streamId.isNotBlank()&&nowMillis>=0L&&streamId !in broadcasts)
  val match=requireMatch(matchId);require(match.status==CompetitiveMatchStatus.RUNNING)
  val stream=LiveBroadcastSession(streamId,matchId,LiveBroadcastStatus.STARTING,nowMillis)
  broadcasts[streamId]=stream;return stream
 }
 @Synchronized fun markBroadcastLive(streamId:String):LiveBroadcastSession {
  val stream=broadcasts[streamId]?:error("Unknown stream.")
  require(stream.status==LiveBroadcastStatus.STARTING)
  val updated=stream.copy(status=LiveBroadcastStatus.LIVE);broadcasts[streamId]=updated;return updated
 }
 @Synchronized fun addViewer(streamId:String,viewerId:String):LiveBroadcastSession {
  require(viewerId.isNotBlank());val stream=broadcasts[streamId]?:error("Unknown stream.")
  require(stream.status==LiveBroadcastStatus.LIVE)
  val updated=stream.copy(viewerIds=stream.viewerIds+viewerId);broadcasts[streamId]=updated;return updated
 }
 @Synchronized fun removeViewer(streamId:String,viewerId:String):LiveBroadcastSession {
  val stream=broadcasts[streamId]?:error("Unknown stream.")
  val updated=stream.copy(viewerIds=stream.viewerIds-viewerId);broadcasts[streamId]=updated;return updated
 }
 @Synchronized fun recordPublishedEvent(streamId:String):LiveBroadcastSession {
  val stream=broadcasts[streamId]?:error("Unknown stream.");require(stream.status==LiveBroadcastStatus.LIVE)
  val updated=stream.copy(publishedEventCount=stream.publishedEventCount+1);broadcasts[streamId]=updated;return updated
 }
 @Synchronized fun endBroadcast(streamId:String,failedReason:String?=null):LiveBroadcastSession {
  val stream=broadcasts[streamId]?:error("Unknown stream.")
  val updated=stream.copy(status=if(failedReason==null)LiveBroadcastStatus.ENDED else LiveBroadcastStatus.FAILED,viewerIds=emptySet(),failureReason=failedReason)
  broadcasts[streamId]=updated;return updated
 }

 companion object {
  fun decodeEncryptedSnapshot(encoded:String,key:ByteArray):CompetitiveIntegritySnapshot = Json.decodeFromString(decryptPrivateData(encoded,key))
  /** AES-GCM authenticated encryption for private records; use a server-held 256-bit key and unique nonce per call. */
  fun encryptPrivateData(plainText:String,key:ByteArray):String {
   require(key.size==32)
   val nonce=ByteArray(12);SecureRandom().nextBytes(nonce)
   val cipher=Cipher.getInstance("AES/GCM/NoPadding")
   cipher.init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,nonce))
   val encrypted=cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
   return java.util.Base64.getEncoder().encodeToString(nonce+encrypted)
  }
  fun decryptPrivateData(encoded:String,key:ByteArray):String {
   require(key.size==32)
   val bytes=java.util.Base64.getDecoder().decode(encoded);require(bytes.size>=28)
   val nonce=bytes.copyOfRange(0,12);val encrypted=bytes.copyOfRange(12,bytes.size)
   val cipher=Cipher.getInstance("AES/GCM/NoPadding")
   cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,nonce))
   return String(cipher.doFinal(encrypted),StandardCharsets.UTF_8)
  }
 }
}

/** Deterministic replay timeline controls; rendering the returned frame is the engine's responsibility. */
class ReplayPlaybackController(private val archive:ReplayArchive) {
 private var playheadMillis=0L
 private var speed=1.0
 private var playing=false
 @Synchronized fun play(){playing=true}
 @Synchronized fun pause(){playing=false}
 @Synchronized fun isPlaying()=playing
 @Synchronized fun setSpeed(value:Double){require(value in 0.25..4.0);speed=value}
 @Synchronized fun speed()=speed
 @Synchronized fun seek(timeMillis:Long){playheadMillis=timeMillis.coerceIn(0L,archive.durationMillis)}
 @Synchronized fun advance(realDeltaMillis:Long):ReplayFrame? {
  require(realDeltaMillis>=0L)
  if(playing)playheadMillis=(playheadMillis+ (realDeltaMillis*speed).toLong()).coerceAtMost(archive.durationMillis)
  return interpolatedFrame()
 }
 @Synchronized fun currentFrame():ReplayFrame? {
  if(archive.frames.isEmpty())return null
  val index=archive.frames.indexOfLast{it.timeMillis<=playheadMillis}
  return archive.frames[if(index<0)0 else index]
 }
 /** Smoothly interpolates recorded player transforms between adjacent captured frames. */
 @Synchronized fun interpolatedFrame():ReplayFrame? {
  if(archive.frames.isEmpty())return null
  val nextIndex=archive.frames.indexOfFirst{it.timeMillis>=playheadMillis}
  if(nextIndex<=0)return archive.frames.first()
  if(nextIndex<0)return archive.frames.last()
  val before=archive.frames[nextIndex-1]
  val after=archive.frames[nextIndex]
  val span=(after.timeMillis-before.timeMillis).coerceAtLeast(1L).toDouble()
  val amount=((playheadMillis-before.timeMillis)/span).coerceIn(0.0,1.0)
  val positions=(before.positions.keys intersect after.positions.keys).associateWith{playerId->
   val a=before.positions.getValue(playerId);val b=after.positions.getValue(playerId)
   ReplayPosition(a.x+(b.x-a.x)*amount,a.y+(b.y-a.y)*amount,a.z+(b.z-a.z)*amount)
  } + before.positions.filterKeys{it !in after.positions}
  return ReplayFrame(playheadMillis,positions,if(amount<1.0)before.scores else after.scores,
   if(amount<1.0)before.cameraTargetId else after.cameraTargetId,
   if(amount<1.0)before.eventSequence else after.eventSequence)
 }
 @Synchronized fun currentTimeMillis()=playheadMillis
 @Synchronized fun isFinished()=playheadMillis>=archive.durationMillis
}
