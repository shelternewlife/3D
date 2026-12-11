package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.math.pow

@Serializable enum class SocialPresence { OFFLINE, ONLINE, IN_MATCH, AWAY }
@Serializable enum class FriendRequestStatus { PENDING, ACCEPTED }
@Serializable enum class SocialMatchStatus { WAITING, RUNNING, FINISHED, CANCELLED }
@Serializable enum class SocialMatchMode { TEAM_VERSUS, FREE_FOR_ALL }
@Serializable enum class SocialNotificationKind { FRIEND_REQUEST, FRIEND_ACCEPTED, SESSION_INVITE, GROUP_INVITE, CHAT_MESSAGE, MATCH_FOUND, MATCH_RESULT }
@Serializable enum class VoiceSignalKind { OFFER, ANSWER, ICE_CANDIDATE, MUTE_STATE }

@Serializable data class SocialPlayerProfile(
 val playerId:String,val displayName:String,val skillRating:Int=1000,val wins:Int=0,val losses:Int=0,
 val draws:Int=0,val presence:SocialPresence=SocialPresence.OFFLINE,val lastActiveMillis:Long=0L
) {
 init { require(playerId.isNotBlank()&&displayName.isNotBlank()&&skillRating in 100..4000&&wins>=0&&losses>=0&&draws>=0&&lastActiveMillis>=0L) }
}
@Serializable data class SocialFriendship(val firstPlayerId:String,val secondPlayerId:String,val status:FriendRequestStatus,val requestedBy:String,val createdAtMillis:Long) {
 init { require(firstPlayerId.isNotBlank()&&secondPlayerId.isNotBlank()&&firstPlayerId!=secondPlayerId&&requestedBy in setOf(firstPlayerId,secondPlayerId)&&createdAtMillis>=0L) }
}
@Serializable data class SocialGroup(val groupId:String,val name:String,val ownerPlayerId:String,val memberIds:Set<String>,val createdAtMillis:Long) {
 init { require(groupId.isNotBlank()&&name.isNotBlank()&&ownerPlayerId in memberIds&&memberIds.isNotEmpty()&&createdAtMillis>=0L) }
}
@Serializable data class SocialGroupInvite(val inviteId:String,val groupId:String,val fromPlayerId:String,val toPlayerId:String,val createdAtMillis:Long,val accepted:Boolean?=null) { init { require(inviteId.isNotBlank()&&groupId.isNotBlank()&&fromPlayerId.isNotBlank()&&toPlayerId.isNotBlank()&&fromPlayerId!=toPlayerId&&createdAtMillis>=0L) } }
@Serializable data class SocialNotification(val notificationId:String,val playerId:String,val kind:SocialNotificationKind,val title:String,val body:String,val createdAtMillis:Long,val read:Boolean=false,val referenceId:String?=null) {
 init { require(notificationId.isNotBlank()&&playerId.isNotBlank()&&title.isNotBlank()&&body.isNotBlank()&&createdAtMillis>=0L) }
}
@Serializable data class SocialChatMessage(val messageId:String,val conversationId:String,val senderPlayerId:String,val body:String,val createdAtMillis:Long,val groupId:String?=null) {
 init { require(messageId.isNotBlank()&&conversationId.isNotBlank()&&senderPlayerId.isNotBlank()&&body.isNotBlank()&&body.length<=4000&&createdAtMillis>=0L) }
}
@Serializable data class SocialMatchInvite(val inviteId:String,val sessionId:String,val fromPlayerId:String,val toPlayerId:String,val createdAtMillis:Long,val accepted:Boolean?=null) {
 init { require(inviteId.isNotBlank()&&sessionId.isNotBlank()&&fromPlayerId.isNotBlank()&&toPlayerId.isNotBlank()&&fromPlayerId!=toPlayerId&&createdAtMillis>=0L) }
}
@Serializable data class SocialMatchPlayer(val playerId:String,val teamId:String,val skillAtMatch:Int)
@Serializable data class SocialMatch(
 val matchId:String,val mode:SocialMatchMode,val status:SocialMatchStatus,val players:List<SocialMatchPlayer>,
 val createdAtMillis:Long,val winningTeamId:String?=null
) {
 init { require(matchId.isNotBlank()&&players.isNotEmpty()&&players.map{it.playerId}.distinct().size==players.size&&createdAtMillis>=0L) }
}
@Serializable data class MatchmakingTicket(val playerId:String,val mode:SocialMatchMode,val playersPerTeam:Int,val enqueuedAtMillis:Long,val maxRatingGap:Int)
@Serializable data class VoiceSignal(val signalId:String,val roomId:String,val fromPlayerId:String,val toPlayerId:String,val kind:VoiceSignalKind,val payload:String,val createdAtMillis:Long) {
 init { require(signalId.isNotBlank()&&roomId.isNotBlank()&&fromPlayerId.isNotBlank()&&toPlayerId.isNotBlank()&&fromPlayerId!=toPlayerId&&payload.length<=4096&&createdAtMillis>=0L) }
}
@Serializable data class SocialVoiceRoom(val roomId:String,val participantIds:Set<String>,val createdAtMillis:Long) {
 init { require(roomId.isNotBlank()&&participantIds.isNotEmpty()&&createdAtMillis>=0L) }
}
@Serializable data class MultiplayerSocialSnapshot(
 val profiles:List<SocialPlayerProfile> = emptyList(),
 val friendships:List<SocialFriendship> = emptyList(),
 val groups:List<SocialGroup> = emptyList(),
 val notifications:List<SocialNotification> = emptyList(),
 val messages:List<SocialChatMessage> = emptyList(),
 val invites:List<SocialMatchInvite> = emptyList(),
 val groupInvites:List<SocialGroupInvite> = emptyList(),
 val matches:List<SocialMatch> = emptyList(),
 val queue:List<MatchmakingTicket> = emptyList(),
 val voiceRooms:List<SocialVoiceRoom> = emptyList(),
 val voiceSignals:List<VoiceSignal> = emptyList(),
 val nextId:Long = 1L
) {
 init {
  require(profiles.map{it.playerId}.distinct().size==profiles.size)
  require(nextId>0L)
 }
}

/**
 * Stateful social/matchmaking domain service. The host app persists snapshot() and restores it on startup.
 * Voice methods implement room membership and WebRTC-style signaling only; media transport is supplied by the host.
 */
class MultiplayerSocialRuntime(initial:MultiplayerSocialSnapshot=MultiplayerSocialSnapshot()) {
 private val profiles=linkedMapOf<String,SocialPlayerProfile>().apply{initial.profiles.forEach{put(it.playerId,it)}}
 private val friendships=linkedMapOf<String,SocialFriendship>().apply{initial.friendships.forEach{put(friendKey(it.firstPlayerId,it.secondPlayerId),it)}}
 private val groups=linkedMapOf<String,SocialGroup>().apply{initial.groups.forEach{put(it.groupId,it)}}
 private val notifications=initial.notifications.toMutableList()
 private val messages=initial.messages.toMutableList()
 private val invites=linkedMapOf<String,SocialMatchInvite>().apply{initial.invites.forEach{put(it.inviteId,it)}}
 private val groupInvites=linkedMapOf<String,SocialGroupInvite>().apply{initial.groupInvites.forEach{put(it.inviteId,it)}}
 private val matches=linkedMapOf<String,SocialMatch>().apply{initial.matches.forEach{put(it.matchId,it)}}
 private val queue=linkedMapOf<String,MatchmakingTicket>().apply{initial.queue.forEach{put(it.playerId,it)}}
 private val voiceRooms=linkedMapOf<String,SocialVoiceRoom>().apply{initial.voiceRooms.forEach{put(it.roomId,it)}}
 private val voiceSignals=initial.voiceSignals.toMutableList()
 private var nextId=initial.nextId
 private fun id(prefix:String)=prefix+"-"+(nextId++)
 private fun friendKey(a:String,b:String)=listOf(a,b).sorted().joinToString("|")
 private fun requirePlayer(playerId:String)=profiles[playerId]?:error("Unknown player: "+playerId)
 private fun notify(playerId:String,kind:SocialNotificationKind,title:String,body:String,now:Long,ref:String?=null) {
  notifications+=SocialNotification(id("notice"),playerId,kind,title,body,now,false,ref)
 }
 @Synchronized fun snapshot()=MultiplayerSocialSnapshot(profiles.values.toList(),friendships.values.toList(),groups.values.toList(),notifications.toList(),messages.toList(),invites.values.toList(),groupInvites.values.toList(),matches.values.toList(),queue.values.toList(),voiceRooms.values.toList(),voiceSignals.toList(),nextId)
 @Synchronized fun register(profile:SocialPlayerProfile) {
  require(profile.playerId !in profiles){"Player already registered."}
  profiles[profile.playerId]=profile
 }
 @Synchronized fun profile(playerId:String)=profiles[playerId]
 @Synchronized fun setPresence(playerId:String,presence:SocialPresence,nowMillis:Long) {
  require(nowMillis>=0L);val p=requirePlayer(playerId)
  profiles[playerId]=p.copy(presence=presence,lastActiveMillis=nowMillis)
 }
 @Synchronized fun searchPlayers(query:String,onlineOnly:Boolean=false,limit:Int=20):List<SocialPlayerProfile> {
  require(limit in 1..100)
  val needle=query.trim()
  if(needle.isEmpty()) return emptyList()
  return profiles.values.filter{(it.displayName.contains(needle,true)||it.playerId.contains(needle,true))&&(!onlineOnly||it.presence!=SocialPresence.OFFLINE)}
   .sortedWith(compareByDescending<SocialPlayerProfile>{it.presence!=SocialPresence.OFFLINE}.thenBy{it.displayName.lowercase()}.thenBy{it.playerId}).take(limit)
 }
 @Synchronized fun requestFriend(fromPlayerId:String,toPlayerId:String,nowMillis:Long):SocialFriendship {
  require(nowMillis>=0L&&fromPlayerId!=toPlayerId);requirePlayer(fromPlayerId);requirePlayer(toPlayerId)
  val key=friendKey(fromPlayerId,toPlayerId);require(key !in friendships){"Friend request already exists."}
  val edge=SocialFriendship(listOf(fromPlayerId,toPlayerId).sorted()[0],listOf(fromPlayerId,toPlayerId).sorted()[1],FriendRequestStatus.PENDING,fromPlayerId,nowMillis)
  friendships[key]=edge;notify(toPlayerId,SocialNotificationKind.FRIEND_REQUEST,"Friend request",profiles.getValue(fromPlayerId).displayName+" wants to be your friend.",nowMillis,fromPlayerId)
  return edge
 }
 @Synchronized fun acceptFriend(playerId:String,otherPlayerId:String,nowMillis:Long):SocialFriendship {
  require(nowMillis>=0L);requirePlayer(playerId);requirePlayer(otherPlayerId)
  val key=friendKey(playerId,otherPlayerId);val edge=friendships[key]?:error("No friend request exists.")
  require(edge.status==FriendRequestStatus.PENDING&&edge.requestedBy!=playerId){"Only the recipient can accept this request."}
  val accepted=edge.copy(status=FriendRequestStatus.ACCEPTED);friendships[key]=accepted
  notify(otherPlayerId,SocialNotificationKind.FRIEND_ACCEPTED,"Friend request accepted",profiles.getValue(playerId).displayName+" accepted your request.",nowMillis,playerId)
  return accepted
 }
 @Synchronized fun removeFriend(playerId:String,otherPlayerId:String):Boolean {
  requirePlayer(playerId);requirePlayer(otherPlayerId);return friendships.remove(friendKey(playerId,otherPlayerId))!=null
 }
 @Synchronized fun friendsOf(playerId:String):List<SocialPlayerProfile> {
  requirePlayer(playerId)
  return friendships.values.filter{it.status==FriendRequestStatus.ACCEPTED&&(it.firstPlayerId==playerId||it.secondPlayerId==playerId)}
   .mapNotNull{profiles[if(it.firstPlayerId==playerId)it.secondPlayerId else it.firstPlayerId]}.sortedBy{it.displayName.lowercase()}
 }
 @Synchronized fun createGroup(ownerPlayerId:String,name:String,nowMillis:Long):SocialGroup {
  require(nowMillis>=0L&&name.isNotBlank()&&name.length<=60);requirePlayer(ownerPlayerId)
  val group=SocialGroup(id("group"),name.trim(),ownerPlayerId,setOf(ownerPlayerId),nowMillis);groups[group.groupId]=group;return group
 }
 @Synchronized fun inviteToGroup(groupId:String,fromPlayerId:String,toPlayerId:String,nowMillis:Long):SocialGroupInvite {
  require(nowMillis>=0L);requirePlayer(toPlayerId);val group=groups[groupId]?:error("Unknown group.")
  require(fromPlayerId in group.memberIds){"Only group members can invite players."}
  require(toPlayerId !in group.memberIds)
  require(groupInvites.values.none{it.groupId==groupId&&it.toPlayerId==toPlayerId&&it.accepted==null}){"An invitation is already pending."}
  val invite=SocialGroupInvite(id("group-invite"),groupId,fromPlayerId,toPlayerId,nowMillis)
  groupInvites[invite.inviteId]=invite
  notify(toPlayerId,SocialNotificationKind.GROUP_INVITE,"Group invitation","You were invited to "+group.name,nowMillis,invite.inviteId)
  return invite
 }
 @Synchronized fun respondToGroupInvite(inviteId:String,playerId:String,accept:Boolean):SocialGroupInvite {
  val invite=groupInvites[inviteId]?:error("Unknown group invitation.")
  require(invite.toPlayerId==playerId&&invite.accepted==null)
  val updated=invite.copy(accepted=accept);groupInvites[inviteId]=updated
  if(accept) { val group=groups[invite.groupId]?:error("Group no longer exists.");groups[invite.groupId]=group.copy(memberIds=group.memberIds+playerId) }
  return updated
 }
 @Synchronized fun joinGroup(groupId:String,playerId:String):SocialGroup {
  requirePlayer(playerId);val group=groups[groupId]?:error("Unknown group.")
  require(playerId in group.memberIds){"A group invitation must be accepted before joining."}
  return group
 }
 @Synchronized fun leaveGroup(groupId:String,playerId:String):Boolean {
  val group=groups[groupId]?:return false
  require(playerId in group.memberIds)
  if(group.memberIds.size==1){groups.remove(groupId);return true}
  require(playerId!=group.ownerPlayerId){"Transfer group ownership before the owner leaves."}
  groups[groupId]=group.copy(memberIds=group.memberIds-playerId);return true
 }
 @Synchronized fun createMatch(creatorPlayerId:String,playerIds:List<String>,mode:SocialMatchMode,playersPerTeam:Int,nowMillis:Long):SocialMatch {
  require(nowMillis>=0L&&playersPerTeam in 1..16&&playerIds.distinct().size==playerIds.size&&creatorPlayerId in playerIds)
  playerIds.forEach{requirePlayer(it)}
  val expected=if(mode==SocialMatchMode.TEAM_VERSUS)playersPerTeam*2 else playersPerTeam
  require(playerIds.size==expected){"Incorrect player count for selected match mode."}
  val ordered=playerIds.map{profiles.getValue(it)}.sortedWith(compareByDescending<SocialPlayerProfile>{it.skillRating}.thenBy{it.playerId})
  val assignments=if(mode==SocialMatchMode.TEAM_VERSUS) ordered.mapIndexed{index,p->SocialMatchPlayer(p.playerId,if(index%2==0)"team-a" else "team-b",p.skillRating)}
   else ordered.map{SocialMatchPlayer(it.playerId,"solo-"+it.playerId,it.skillRating)}
  val match=SocialMatch(id("match"),mode,SocialMatchStatus.WAITING,assignments,nowMillis)
  matches[match.matchId]=match
  playerIds.filter{it!=creatorPlayerId}.forEach{notify(it,SocialNotificationKind.MATCH_FOUND,"Match created","You were added to a match.",nowMillis,match.matchId)}
  return match
 }
 @Synchronized fun enqueue(playerId:String,mode:SocialMatchMode,playersPerTeam:Int,nowMillis:Long,maxRatingGap:Int=250):MatchmakingTicket {
  require(nowMillis>=0L&&playersPerTeam in 1..16&&maxRatingGap in 0..2000);requirePlayer(playerId)
  require(playerId !in queue){"Player is already queued."}
  val ticket=MatchmakingTicket(playerId,mode,playersPerTeam,nowMillis,maxRatingGap);queue[playerId]=ticket;return ticket
 }
 @Synchronized fun cancelQueue(playerId:String)=queue.remove(playerId)!=null
 @Synchronized fun queuedPlayers()=queue.values.toList()
 @Synchronized fun tryMatchmake(nowMillis:Long):SocialMatch? {
  require(nowMillis>=0L)
  val anchor=queue.values.minByOrNull{it.enqueuedAtMillis}?:return null
  val needed=if(anchor.mode==SocialMatchMode.TEAM_VERSUS)anchor.playersPerTeam*2 else anchor.playersPerTeam
  val anchorRating=requirePlayer(anchor.playerId).skillRating
  val candidates=queue.values.filter{it.mode==anchor.mode&&it.playersPerTeam==anchor.playersPerTeam&&kotlin.math.abs(requirePlayer(it.playerId).skillRating-anchorRating)<=maxOf(anchor.maxRatingGap,it.maxRatingGap)}
   .sortedWith(compareBy<MatchmakingTicket>{it.enqueuedAtMillis}.thenBy{profiles.getValue(it.playerId).skillRating})
  if(candidates.size<needed)return null
  val selected=candidates.take(needed).map{it.playerId}
  selected.forEach{queue.remove(it)}
  val match=createMatch(selected.first(),selected,anchor.mode,anchor.playersPerTeam,nowMillis)
  selected.forEach{notify(it,SocialNotificationKind.MATCH_FOUND,"Match found","A skill-matched game is ready.",nowMillis,match.matchId)}
  return match
 }
 @Synchronized fun startMatch(matchId:String):SocialMatch {
  val match=matches[matchId]?:error("Unknown match.")
  require(match.status==SocialMatchStatus.WAITING)
  val updated=match.copy(status=SocialMatchStatus.RUNNING);matches[matchId]=updated
  updated.players.forEach{profiles[it.playerId]?.let{p->profiles[it.playerId]=p.copy(presence=SocialPresence.IN_MATCH)}}
  return updated
 }
 @Synchronized fun joinSession(matchId:String,playerId:String):SocialMatch {
  val match=matches[matchId]?:error("Unknown session.")
  require(match.players.any{it.playerId==playerId}){"Player is not invited to this session."}
  require(match.status!=SocialMatchStatus.CANCELLED)
  requirePlayer(playerId)
  return match
 }
 @Synchronized fun completeMatch(matchId:String,winningTeamId:String?,nowMillis:Long):SocialMatch {
  require(nowMillis>=0L);val match=matches[matchId]?:error("Unknown match.")
  require(match.status==SocialMatchStatus.RUNNING&&(winningTeamId==null||match.players.any{it.teamId==winningTeamId}))
  val updated=match.copy(status=SocialMatchStatus.FINISHED,winningTeamId=winningTeamId);matches[matchId]=updated
  val teams=match.players.groupBy{it.teamId}
  val average=teams.mapValues{(_,members)->members.map{it.skillAtMatch}.average()}
  match.players.forEach{participant->
   val p=profiles.getValue(participant.playerId);val own=average.getValue(participant.teamId)
   val opponents=average.filterKeys{it!=participant.teamId}.values
   val expected=if(opponents.isEmpty())0.5 else 1.0/(1.0+10.0.pow((opponents.average()-own)/400.0))
   val actual=when { winningTeamId==null->0.5;participant.teamId==winningTeamId->1.0;else->0.0 }
   val rating=(p.skillRating+32.0*(actual-expected)).toInt().coerceIn(100,4000)
   profiles[p.playerId]=p.copy(skillRating=rating,wins=p.wins+if(actual==1.0)1 else 0,losses=p.losses+if(actual==0.0)1 else 0,draws=p.draws+if(actual==0.5)1 else 0,presence=SocialPresence.ONLINE)
   notify(p.playerId,SocialNotificationKind.MATCH_RESULT,"Match completed",if(actual==1.0)"Your team won." else if(actual==0.0)"Your team lost." else "The match was a draw.",nowMillis,matchId)
  }
  return updated
 }
 @Synchronized fun leaderboard(limit:Int=50):List<SocialPlayerProfile> {
  require(limit in 1..500)
  return profiles.values.sortedWith(compareByDescending<SocialPlayerProfile>{it.skillRating}.thenByDescending{it.wins}.thenBy{it.losses}.thenBy{it.playerId}).take(limit)
 }
 @Synchronized fun sendPrivateMessage(fromPlayerId:String,toPlayerId:String,body:String,nowMillis:Long):SocialChatMessage {
  require(nowMillis>=0L&&fromPlayerId!=toPlayerId&&body.isNotBlank()&&body.length<=4000);requirePlayer(fromPlayerId);requirePlayer(toPlayerId)
  val conversation="dm:"+friendKey(fromPlayerId,toPlayerId)
  val message=SocialChatMessage(id("message"),conversation,fromPlayerId,body.trim(),nowMillis)
  messages+=message;notify(toPlayerId,SocialNotificationKind.CHAT_MESSAGE,"Private message",profiles.getValue(fromPlayerId).displayName+": "+body.take(120),nowMillis,message.messageId)
  return message
 }
 @Synchronized fun sendGroupMessage(groupId:String,fromPlayerId:String,body:String,nowMillis:Long):SocialChatMessage {
  require(nowMillis>=0L&&body.isNotBlank()&&body.length<=4000);requirePlayer(fromPlayerId)
  val group=groups[groupId]?:error("Unknown group.");require(fromPlayerId in group.memberIds)
  val message=SocialChatMessage(id("message"),"group:"+groupId,fromPlayerId,body.trim(),nowMillis,groupId);messages+=message
  group.memberIds.filter{it!=fromPlayerId}.forEach{notify(it,SocialNotificationKind.CHAT_MESSAGE,"Group message",profiles.getValue(fromPlayerId).displayName+": "+body.take(120),nowMillis,message.messageId)}
  return message
 }
 @Synchronized fun conversation(conversationId:String,requesterPlayerId:String,limit:Int=100):List<SocialChatMessage> {
  requirePlayer(requesterPlayerId);require(limit in 1..500)
  if(conversationId.startsWith("group:"))require(groups[conversationId.removePrefix("group:")]?.memberIds?.contains(requesterPlayerId)==true)
  else if(conversationId.startsWith("dm:"))require(conversationId.contains(requesterPlayerId))
  else error("Unknown conversation type.")
  return messages.filter{it.conversationId==conversationId}.takeLast(limit)
 }
 @Synchronized fun inviteToSession(fromPlayerId:String,toPlayerId:String,sessionId:String,nowMillis:Long):SocialMatchInvite {
  require(nowMillis>=0L&&fromPlayerId!=toPlayerId&&sessionId.isNotBlank());requirePlayer(fromPlayerId);requirePlayer(toPlayerId)
  val match=matches[sessionId]?:error("Unknown session.")
  require(match.players.any{it.playerId==fromPlayerId})
  require(match.status==SocialMatchStatus.WAITING)
  val invite=SocialMatchInvite(id("invite"),sessionId,fromPlayerId,toPlayerId,nowMillis)
  invites[invite.inviteId]=invite;notify(toPlayerId,SocialNotificationKind.SESSION_INVITE,"Session invitation","You were invited to join a game session.",nowMillis,invite.inviteId);return invite
 }
 @Synchronized fun respondToInvite(inviteId:String,playerId:String,accept:Boolean):SocialMatchInvite {
  val invite=invites[inviteId]?:error("Unknown invitation.");require(invite.toPlayerId==playerId)
  require(invite.accepted==null)
  val updated=invite.copy(accepted=accept);invites[inviteId]=updated
  if(accept) {
   val match=matches[invite.sessionId]?:error("Session no longer exists.")
   require(match.status==SocialMatchStatus.WAITING)
   val profile=requirePlayer(playerId)
   val teamId=if(match.mode==SocialMatchMode.FREE_FOR_ALL)"solo-"+playerId else {
    val counts=match.players.groupingBy{it.teamId}.eachCount()
    val existingTeams=match.players.map{it.teamId}.distinct()
    if(existingTeams.isEmpty())"team-a" else existingTeams.minBy{counts[it]?:0}
   }
   matches[match.matchId]=match.copy(players=match.players+SocialMatchPlayer(playerId,teamId,profile.skillRating))
  }
  return updated
 }
 @Synchronized fun joinVoiceRoom(roomId:String,playerId:String,nowMillis:Long):SocialVoiceRoom {
  require(nowMillis>=0L);requirePlayer(playerId)
  val existing=voiceRooms[roomId]
  val room=if(existing==null)SocialVoiceRoom(roomId,setOf(playerId),nowMillis) else existing.copy(participantIds=existing.participantIds+playerId)
  voiceRooms[roomId]=room;return room
 }
 @Synchronized fun leaveVoiceRoom(roomId:String,playerId:String):Boolean {
  val room=voiceRooms[roomId]?:return false;require(playerId in room.participantIds)
  val remaining=room.participantIds-playerId
  if(remaining.isEmpty())voiceRooms.remove(roomId) else voiceRooms[roomId]=room.copy(participantIds=remaining)
  voiceSignals.removeAll{it.roomId==roomId&&(it.fromPlayerId==playerId||it.toPlayerId==playerId)}
  return true
 }
 @Synchronized fun sendVoiceSignal(roomId:String,fromPlayerId:String,toPlayerId:String,kind:VoiceSignalKind,payload:String,nowMillis:Long):VoiceSignal {
  require(nowMillis>=0L&&payload.isNotBlank()&&payload.length<=4096)
  val room=voiceRooms[roomId]?:error("Voice room does not exist.")
  require(fromPlayerId in room.participantIds&&toPlayerId in room.participantIds&&fromPlayerId!=toPlayerId)
  val signal=VoiceSignal(id("voice"),roomId,fromPlayerId,toPlayerId,kind,payload,nowMillis);voiceSignals+=signal;return signal
 }
 @Synchronized fun consumeVoiceSignals(playerId:String):List<VoiceSignal> {
  requirePlayer(playerId);val ready=voiceSignals.filter{it.toPlayerId==playerId}
  voiceSignals.removeAll(ready.toSet());return ready
 }
 @Synchronized fun notificationsFor(playerId:String,unreadOnly:Boolean=false,limit:Int=100):List<SocialNotification> {
  requirePlayer(playerId);require(limit in 1..500)
  return notifications.filter{it.playerId==playerId&&(!unreadOnly||!it.read)}.takeLast(limit)
 }
 @Synchronized fun markNotificationRead(playerId:String,notificationId:String):Boolean {
  requirePlayer(playerId);val index=notifications.indexOfFirst{it.notificationId==notificationId&&it.playerId==playerId}
  if(index<0)return false
  notifications[index]=notifications[index].copy(read=true);return true
 }
 @Synchronized fun markAllNotificationsRead(playerId:String):Int {
  requirePlayer(playerId);var changed=0
  notifications.indices.forEach{index->if(notifications[index].playerId==playerId&&!notifications[index].read){notifications[index]=notifications[index].copy(read=true);changed++}}
  return changed
 }
 companion object {
  fun encode(snapshot:MultiplayerSocialSnapshot):String=Json.encodeToString(snapshot)
  fun decode(value:String):MultiplayerSocialSnapshot=Json.decodeFromString(value)
 }
}
