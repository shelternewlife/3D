package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MultiplayerSocialRuntimeTest {
 private fun runtime():MultiplayerSocialRuntime {
  val social=MultiplayerSocialRuntime()
  social.register(SocialPlayerProfile("a","Alpha",1200,presence=SocialPresence.ONLINE))
  social.register(SocialPlayerProfile("b","Bravo",1180,presence=SocialPresence.ONLINE))
  social.register(SocialPlayerProfile("c","Charlie",900,presence=SocialPresence.AWAY))
  social.register(SocialPlayerProfile("d","Delta",1210,presence=SocialPresence.ONLINE))
  return social
 }
 @Test fun searchFriendRequestsAndFriendListAreStateful() {
  val s=runtime()
  assertEquals(listOf("a","b"),s.searchPlayers("a",limit=10).map{it.playerId}.filter{it=="a"||it=="b"})
  s.requestFriend("a","b",10L);assertEquals(1,s.notificationsFor("b",true).size)
  s.acceptFriend("b","a",11L);assertEquals(listOf("b"),s.friendsOf("a").map{it.playerId})
  assertTrue(s.removeFriend("a","b"));assertTrue(s.friendsOf("a").isEmpty())
 }
 @Test fun skillQueueCreatesBalancedTeamsAndUpdatesLeaderboard() {
  val s=runtime()
  s.enqueue("a",SocialMatchMode.TEAM_VERSUS,1,0L,500)
  s.enqueue("b",SocialMatchMode.TEAM_VERSUS,1,1L,500)
  val match=s.tryMatchmake(2L)!!
  assertEquals(2,match.players.size)
  assertTrue(match.players.map{it.teamId}.distinct().size==2)
  s.startMatch(match.matchId);s.completeMatch(match.matchId,match.players.first().teamId,3L)
  assertEquals(1,s.leaderboard().first{it.playerId==match.players.first().playerId}.wins)
  assertEquals(SocialMatchStatus.FINISHED,s.snapshot().matches.first().status)
 }
 @Test fun groupsAndGroupChatRequireMembership() {
  val s=runtime();val group=s.createGroup("a","Raid team",1L)
  val invitation=s.inviteToGroup(group.groupId,"a","b",2L);s.respondToGroupInvite(invitation.inviteId,"b",true);s.joinGroup(group.groupId,"b")
  s.sendGroupMessage(group.groupId,"a","Ready?",3L)
  assertEquals("Ready?",s.conversation("group:"+group.groupId,"b").single().body)
  assertEquals(1,s.notificationsFor("b",true).count{it.kind==SocialNotificationKind.CHAT_MESSAGE})
 }
 @Test fun privateMessagesAndNotificationReadStateWork() {
  val s=runtime();val msg=s.sendPrivateMessage("a","c","Hello",4L)
  assertEquals(msg.messageId,s.conversation(msg.conversationId,"a").single().messageId)
  assertEquals(1,s.notificationsFor("c",true).size)
  assertTrue(s.markNotificationRead("c",s.notificationsFor("c").single().notificationId))
  assertTrue(s.notificationsFor("c",true).isEmpty())
 }
 @Test fun invitationsAndSessionJoinAreValidated() {
  val s=runtime()
  val match=s.createMatch("a",listOf("a","b"),SocialMatchMode.TEAM_VERSUS,1,0L)
  val invite=s.inviteToSession("a","c",match.matchId,1L)
  assertTrue(s.respondToInvite(invite.inviteId,"c",true).accepted!!)
  assertTrue(s.joinSession(match.matchId,"c").players.any{it.playerId=="c"})
 }
 @Test fun voiceRoomSignalingRoutesAndConsumesSignals() {
  val s=runtime();s.joinVoiceRoom("party","a",0L);s.joinVoiceRoom("party","b",1L)
  s.sendVoiceSignal("party","a","b",VoiceSignalKind.OFFER,"sdp-offer",2L)
  assertEquals("sdp-offer",s.consumeVoiceSignals("b").single().payload)
  assertTrue(s.consumeVoiceSignals("b").isEmpty())
  assertTrue(s.leaveVoiceRoom("party","a"))
 }
 @Test fun snapshotSerializationRestoresSocialState() {
  val s=runtime();s.requestFriend("a","b",10L);s.acceptFriend("b","a",11L)
  val restored=MultiplayerSocialRuntime.decode(MultiplayerSocialRuntime.encode(s.snapshot()))
  assertEquals(s.snapshot(),MultiplayerSocialRuntime(restored).snapshot())
 }
 @Test fun queueCanBeCancelledAndIncompleteQueuesDoNotCreateMatches() {
  val s=runtime();s.enqueue("a",SocialMatchMode.TEAM_VERSUS,2,0L)
  assertNull(s.tryMatchmake(1L));assertTrue(s.cancelQueue("a"));assertFalse(s.cancelQueue("a"))
 }
}
