package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable enum class MultiplayerPacketKind { HEARTBEAT, ACK, READY, WORLD_DELTA, MISSION_CONTRIBUTION, RESOURCE_TRANSFER, SERVER_SNAPSHOT, DISCONNECT }
@Serializable enum class MultiplayerConnectionStatus { CONNECTED, RECONNECTING, DISCONNECTED }
@Serializable enum class MultiplayerMatchStatus { WAITING, RUNNING, FINISHED }

@Serializable data class MultiplayerWorldEntityState(
 val entityId:String,val ownerPlayerId:String,val position:Float3,val rotationDegrees:Float3=Float3(),val revision:Long=0L
) { init { require(entityId.isNotBlank()&&ownerPlayerId.isNotBlank()&&revision>=0L) } }

@Serializable data class MultiplayerNetworkPlayer(
 val player:MultiplayerPlayer,val connection:MultiplayerConnectionStatus=MultiplayerConnectionStatus.DISCONNECTED,
 val role:String="member",val lastHeartbeatMillis:Long=0L,val lastReceivedSequence:Long=0L,val lastAcknowledgedSequence:Long=0L
) { init { require(role.isNotBlank()&&lastHeartbeatMillis>=0L&&lastReceivedSequence>=0L&&lastAcknowledgedSequence>=0L) } }

@Serializable data class MultiplayerObjectiveProgress(val objectiveId:String,val required:Int,val current:Int=0,val contributors:Map<String,Int> = emptyMap()) {
 init { require(objectiveId.isNotBlank()&&required>0&&current>=0&&current<=required&&contributors.values.all{it>=0}) }
}

@Serializable data class MultiplayerMatchState(val status:MultiplayerMatchStatus=MultiplayerMatchStatus.WAITING,val teamScores:Map<String,Int> = emptyMap(),val targetScore:Int=10,val winningTeamId:String?=null) {
 init { require(targetScore>0&&teamScores.values.all{it>=0}&&winningTeamId?.isNotBlank()!=false) }
}

@Serializable data class MultiplayerWirePacket(
 val sessionId:String,val playerId:String,val sequence:Long,val acknowledgement:Long=0L,
 val kind:MultiplayerPacketKind,val entity:MultiplayerWorldEntityState?=null,
 val objectiveId:String?=null,val amount:Int=0,val resource:String?=null,val targetPlayerId:String?=null,
 val ready:Boolean?=null,val snapshot:MultiplayerNetworkSnapshot?=null
) {
 init { require(sessionId.isNotBlank()&&playerId.isNotBlank()&&sequence>=0L&&acknowledgement>=0L&&amount>=0) }
}

@Serializable data class MultiplayerNetworkSnapshot(
 val sessionId:String,val players:List<MultiplayerNetworkPlayer> = emptyList(),
 val worldEntities:List<MultiplayerWorldEntityState> = emptyList(),
 val objectives:List<MultiplayerObjectiveProgress> = emptyList(),
 val inventories:Map<String,Map<String,Int>> = emptyMap(),
 val match:MultiplayerMatchState=MultiplayerMatchState(),
 val serverSequence:Long=0L
) {
 init {
  require(sessionId.isNotBlank()&&players.map{it.player.id}.distinct().size==players.size)
  require(worldEntities.map{it.entityId}.distinct().size==worldEntities.size)
  require(objectives.map{it.objectiveId}.distinct().size==objectives.size)
  require(serverSequence>=0L&&inventories.values.all{bag->bag.values.all{it>=0}})
 }
}

/** Transport boundary. A WebSocket/TCP adapter can implement this without changing game rules. */
interface MultiplayerTransport {
 fun send(frame:String)
 fun receive():List<String>
 fun close()
}

class InMemoryMultiplayerTransport private constructor(
 private val inbound:MutableList<String>,private val outbound:MutableList<String>,private val lock:Any
):MultiplayerTransport {
 private var closed=false
 override fun send(frame:String){synchronized(lock){check(!closed){"Transport is closed."};outbound.add(frame)}}
 override fun receive():List<String> = synchronized(lock){val result=inbound.toList();inbound.clear();result}
 override fun close(){synchronized(lock){closed=true}}
 companion object {
  fun pair():Pair<InMemoryMultiplayerTransport,InMemoryMultiplayerTransport>{
   val lock=Any();val a=mutableListOf<String>();val b=mutableListOf<String>()
   return InMemoryMultiplayerTransport(a,b,lock) to InMemoryMultiplayerTransport(b,a,lock)
  }
 }
}

object MultiplayerWireCodec {
 private val json=Json { ignoreUnknownKeys=true }
 fun encode(packet:MultiplayerWirePacket):String=json.encodeToString(packet)
 fun decode(frame:String):MultiplayerWirePacket=json.decodeFromString(frame)
}

/** Client-side ordered replica. It rejects stale server packets and applies full snapshots or entity deltas. */
class MultiplayerClientReplica(private val sessionId:String,private val playerId:String) {
 private var state:MultiplayerNetworkSnapshot?=null
 private var lastServerSequence=0L
 private var outgoingSequence=0L
 init { require(sessionId.isNotBlank()&&playerId.isNotBlank()) }
 fun snapshot()=state
 fun lastReceivedSequence()=lastServerSequence
 fun send(transport:MultiplayerTransport,kind:MultiplayerPacketKind,entity:MultiplayerWorldEntityState?=null,objectiveId:String?=null,amount:Int=0,resource:String?=null,targetPlayerId:String?=null,ready:Boolean?=null) {
  outgoingSequence++
  transport.send(MultiplayerWireCodec.encode(MultiplayerWirePacket(sessionId,playerId,outgoingSequence,lastServerSequence,kind,entity,objectiveId,amount,resource,targetPlayerId,ready)))
 }
 fun receive(transport:MultiplayerTransport):Int {
  var applied=0
  transport.receive().forEach{frame->
   val packet=runCatching{MultiplayerWireCodec.decode(frame)}.getOrNull()?:return@forEach
   if(packet.sessionId!=sessionId||packet.playerId!="server"||packet.sequence<=lastServerSequence)return@forEach
   when(packet.kind) {
    MultiplayerPacketKind.SERVER_SNAPSHOT -> {
     val incoming=packet.snapshot?:return@forEach
     if(incoming.sessionId!=sessionId)return@forEach
     state=incoming;lastServerSequence=packet.sequence;applied++
    }
    MultiplayerPacketKind.WORLD_DELTA -> {
     val entity=packet.entity?:return@forEach
     val old=state?:return@forEach
     val current=old.worldEntities.firstOrNull{it.entityId==entity.entityId}
     if(current==null||entity.revision>current.revision)state=old.copy(worldEntities=(old.worldEntities.filterNot{it.entityId==entity.entityId}+entity))
     lastServerSequence=packet.sequence;applied++
    }
    else -> {lastServerSequence=packet.sequence;applied++}
   }
  }
  return applied
 }
}

/** Server-authoritative multiplayer session, replication, shared progression and recovery. */
class NetworkedMultiplayerRuntime(
 private val sessionId:String,
 private val heartbeatTimeoutMillis:Long=15000L,
 private val reconnectGraceMillis:Long=45000L,
 initial:MultiplayerNetworkSnapshot?=null
) {
 private val players=linkedMapOf<String,MultiplayerNetworkPlayer>().apply{initial?.players?.forEach{put(it.player.id,it)}}
 private val transports=linkedMapOf<String,MultiplayerTransport>()
 private val world=linkedMapOf<String,MultiplayerWorldEntityState>().apply{initial?.worldEntities?.forEach{put(it.entityId,it)}}
 private val objectives=linkedMapOf<String,MultiplayerObjectiveProgress>().apply{initial?.objectives?.forEach{put(it.objectiveId,it)}}
 private val inventories=linkedMapOf<String,MutableMap<String,Int>>().apply{initial?.inventories?.forEach{(k,v)->put(k,v.toMutableMap())}}
 private var match=initial?.match?:MultiplayerMatchState()
 private var serverSequence=initial?.serverSequence?:0L
 private val outgoingSequence=mutableMapOf<String,Long>()
 init { require(sessionId.isNotBlank()&&heartbeatTimeoutMillis>0L&&reconnectGraceMillis>=heartbeatTimeoutMillis&& (initial==null||initial.sessionId==sessionId)) }

 fun snapshot()=MultiplayerNetworkSnapshot(sessionId,players.values.toList(),world.values.toList(),objectives.values.toList(),inventories.mapValues{it.value.toMap()},match,serverSequence)
 fun player(id:String)=players[id]
 fun entity(id:String)=world[id]
 fun objective(id:String)=objectives[id]
 fun matchState()=match

 fun addPlayer(player:MultiplayerPlayer,nowMillis:Long):MultiplayerNetworkPlayer {
  require(nowMillis>=0L&&player.id !in players)
  val record=MultiplayerNetworkPlayer(player.copy(connected=false,ready=false),MultiplayerConnectionStatus.DISCONNECTED,lastHeartbeatMillis=nowMillis)
  players[player.id]=record;inventories[player.id]=mutableMapOf();return record
 }
 fun attach(playerId:String,transport:MultiplayerTransport,nowMillis:Long):MultiplayerNetworkPlayer {
  require(nowMillis>=0L)
  val old=players[playerId]?:error("Unknown player.")
  require(old.connection!=MultiplayerConnectionStatus.CONNECTED||playerId !in transports){"Player already has an active transport."}
  transports.remove(playerId)?.close()
  val updated=old.copy(player=old.player.copy(connected=true),connection=MultiplayerConnectionStatus.CONNECTED,lastHeartbeatMillis=nowMillis)
  players[playerId]=updated;transports[playerId]=transport
  sendTo(playerId,MultiplayerPacketKind.SERVER_SNAPSHOT)
  broadcastSnapshot(except=playerId)
  return updated
 }
 fun assignRole(playerId:String,role:String) {
  require(role.isNotBlank());val p=players[playerId]?:error("Unknown player.")
  players[playerId]=p.copy(role=role);broadcastSnapshot()
 }
 fun defineObjective(id:String,required:Int) {
  require(id.isNotBlank()&&required>0&&id !in objectives)
  objectives[id]=MultiplayerObjectiveProgress(id,required);broadcastSnapshot()
 }
 fun seedResource(playerId:String,resource:String,amount:Int) {
  require(resource.isNotBlank()&&amount>=0&&playerId in players)
  val bag=inventories.getValue(playerId);bag[resource]=(bag[resource]?:0)+amount;broadcastSnapshot()
 }
 fun startMatch(targetScore:Int=10) {
  require(targetScore>0&&players.values.count{it.connection==MultiplayerConnectionStatus.CONNECTED}>=2)
  require(players.values.filter{it.connection==MultiplayerConnectionStatus.CONNECTED}.map{it.player.teamId}.distinct().size>=2)
  match=MultiplayerMatchState(MultiplayerMatchStatus.RUNNING,players.values.map{it.player.teamId}.distinct().associateWith{0},targetScore)
  broadcastSnapshot()
 }
 fun recordMatchScore(playerId:String,points:Int) {
  require(points in 1..100000&&match.status==MultiplayerMatchStatus.RUNNING)
  val p=players[playerId]?:error("Unknown player.")
  require(p.connection==MultiplayerConnectionStatus.CONNECTED)
  val scores=match.teamScores+(p.player.teamId to ((match.teamScores[p.player.teamId]?:0)+points))
  val winner=scores.entries.firstOrNull{it.value>=match.targetScore}?.key
  match=match.copy(status=if(winner==null)MultiplayerMatchStatus.RUNNING else MultiplayerMatchStatus.FINISHED,teamScores=scores,winningTeamId=winner)
  broadcastSnapshot()
 }

 fun publishWorldEntity(entityId:String,ownerPlayerId:String,position:Float3,rotation:Float3=Float3()) {
  require(ownerPlayerId in players)
  val previous=world[entityId]
  require(previous==null||previous.ownerPlayerId==ownerPlayerId){"Only the owning player or server may update this entity."}
  val state=MultiplayerWorldEntityState(entityId,ownerPlayerId,position,rotation,(previous?.revision?:0L)+1L)
  world[entityId]=state;broadcast(MultiplayerPacketKind.WORLD_DELTA,entity=state)
 }
 fun transferResource(fromPlayerId:String,toPlayerId:String,resource:String,amount:Int) {
  require(fromPlayerId!=toPlayerId&&resource.isNotBlank()&&amount>0)
  require(toPlayerId in players&&fromPlayerId in players)
  val source=inventories.getValue(fromPlayerId);val available=source[resource]?:0
  require(available>=amount){"Insufficient shared resource balance."}
  source[resource]=available-amount
  val target=inventories.getValue(toPlayerId);target[resource]=(target[resource]?:0)+amount
  broadcastSnapshot()
 }

 fun pump(nowMillis:Long) {
  require(nowMillis>=0L)
  transports.toMap().forEach{(playerId,transport)->
   transport.receive().forEach{frame->
    val packet=runCatching{MultiplayerWireCodec.decode(frame)}.getOrNull()?:return@forEach
    if(packet.sessionId!=sessionId||packet.playerId!=playerId)return@forEach
    val old=players[playerId]?:return@forEach
    if(packet.sequence<=old.lastReceivedSequence)return@forEach
    players[playerId]=old.copy(lastHeartbeatMillis=nowMillis,lastReceivedSequence=packet.sequence,lastAcknowledgedSequence=maxOf(old.lastAcknowledgedSequence,packet.acknowledgement))
    when(packet.kind){
     MultiplayerPacketKind.HEARTBEAT -> sendTo(playerId,MultiplayerPacketKind.ACK)
     MultiplayerPacketKind.READY -> {
      val p=players.getValue(playerId);players[playerId]=p.copy(player=p.player.copy(ready=packet.ready==true))
      broadcastSnapshot()
     }
     MultiplayerPacketKind.WORLD_DELTA -> {
      val entity=packet.entity?:return@forEach
      if(entity.ownerPlayerId!=playerId)return@forEach
      val previous=world[entity.entityId]
      if(previous!=null&&previous.ownerPlayerId!=playerId)return@forEach
      val accepted=entity.copy(revision=(previous?.revision?:0L)+1L)
      world[entity.entityId]=accepted;broadcast(MultiplayerPacketKind.WORLD_DELTA,entity=accepted)
     }
     MultiplayerPacketKind.MISSION_CONTRIBUTION -> {
      val objectiveId=packet.objectiveId?:return@forEach
      val oldObjective=objectives[objectiveId]?:return@forEach
      val delta=packet.amount.coerceIn(0,oldObjective.required-oldObjective.current)
      val contributors=oldObjective.contributors+(playerId to ((oldObjective.contributors[playerId]?:0)+delta))
      objectives[objectiveId]=oldObjective.copy(current=oldObjective.current+delta,contributors=contributors)
      broadcastSnapshot()
     }
     MultiplayerPacketKind.RESOURCE_TRANSFER -> {
      val target=packet.targetPlayerId?:return@forEach;val resource=packet.resource?:return@forEach
      runCatching{transferResource(playerId,target,resource,packet.amount)}
     }
     MultiplayerPacketKind.DISCONNECT -> detach(playerId,nowMillis)
     else -> Unit
    }
   }
  }
  players.values.filter{it.connection==MultiplayerConnectionStatus.CONNECTED&&nowMillis-it.lastHeartbeatMillis>heartbeatTimeoutMillis}.toList().forEach{p->
   transports.remove(p.player.id)?.close()
   players[p.player.id]=p.copy(player=p.player.copy(connected=false,ready=false),connection=MultiplayerConnectionStatus.RECONNECTING)
  }
  players.values.filter{it.connection==MultiplayerConnectionStatus.RECONNECTING&&nowMillis-it.lastHeartbeatMillis>reconnectGraceMillis}.toList().forEach{p->
   players[p.player.id]=p.copy(connection=MultiplayerConnectionStatus.DISCONNECTED)
  }
 }
 fun detach(playerId:String,nowMillis:Long) {
  require(nowMillis>=0L);val p=players[playerId]?:return
  transports.remove(playerId)?.close()
  players[playerId]=p.copy(player=p.player.copy(connected=false,ready=false),connection=MultiplayerConnectionStatus.RECONNECTING,lastHeartbeatMillis=nowMillis)
  broadcastSnapshot()
 }
 fun reconnect(playerId:String,transport:MultiplayerTransport,nowMillis:Long,lastServerSequence:Long):Boolean {
  val p=players[playerId]?:return false
  if(p.connection==MultiplayerConnectionStatus.DISCONNECTED||nowMillis-p.lastHeartbeatMillis>reconnectGraceMillis)return false
  attach(playerId,transport,nowMillis)
  sendTo(playerId,MultiplayerPacketKind.SERVER_SNAPSHOT,ack=lastServerSequence)
  return true
 }

 private fun broadcastSnapshot(except:String?=null) {
  transports.keys.filter{it!=except}.toList().forEach{sendTo(it,MultiplayerPacketKind.SERVER_SNAPSHOT)}
 }
 private fun broadcast(kind:MultiplayerPacketKind,entity:MultiplayerWorldEntityState?=null) {
  transports.keys.toList().forEach{sendTo(it,kind,entity=entity)}
 }
 private fun sendTo(playerId:String,kind:MultiplayerPacketKind,entity:MultiplayerWorldEntityState?=null,ack:Long=0L) {
  val transport=transports[playerId]?:return
  val seq=(outgoingSequence[playerId]?:0L)+1L;outgoingSequence[playerId]=seq
  transport.send(MultiplayerWireCodec.encode(MultiplayerWirePacket(sessionId,"server",seq,ack,kind,entity=entity,snapshot=if(kind==MultiplayerPacketKind.SERVER_SNAPSHOT)snapshot() else null)))
 }
}
