package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PlayerAccountRuntimeTest {
 private class FakeCloud:PlayerAccountCloudStore {
  var value:PlayerIdentityProfile?=null
  override fun download(playerId:String)=value
  override fun upload(profile:PlayerIdentityProfile,expectedRemoteRevision:Long?):PlayerIdentityProfile {
   if(value!=null) require(value!!.revision==expectedRemoteRevision){"Cloud revision conflict."}
   value=profile;return profile
  }
 }
 @Test fun accountCreationLoginAndPasswordHashing() {
  val runtime=PlayerAccountRuntime()
  val profile=runtime.createAccount("player@example.com","correct horse battery".toCharArray(),"Runner",100L)
  assertEquals(profile.playerId,runtime.currentProfile()!!.playerId)
  val stored=runtime.snapshot().credentials.single()
  assertFalse(stored.passwordHashHex.contains("correct"))
  runtime.signOut()
  assertNull(runtime.currentProfile())
  assertEquals(profile.playerId,runtime.signIn("PLAYER@example.com","correct horse battery".toCharArray()).playerId)
  try { runtime.signIn("player@example.com","wrong password".toCharArray());fail("Invalid password must be rejected.") }
  catch (_:IllegalStateException) { }
 }
 @Test fun recordsStatsAchievementsAndHistory() {
  val runtime=PlayerAccountRuntime()
  runtime.createAccount("runner@example.com","long-enough-password".toCharArray(),"Runner",1L)
  runtime.recordSession(PlayerGameSession("s1",1000L,61000L,250L,"win"))
  runtime.unlockAchievement("first-win","First win","Win a match",62000L)
  val p=runtime.currentProfile()!!
  assertEquals(1L,p.statistics.gamesPlayed)
  assertEquals(1L,p.statistics.wins)
  assertEquals(250L,p.statistics.bestScore)
  assertEquals(60L,p.statistics.playTimeSeconds)
  assertEquals("first-win",p.achievements.single().achievementId)
  assertEquals("s1",p.history.single().sessionId)
 }
 @Test fun cloudSyncUploadsThenMergesAndResolvesConflicts() {
  val runtime=PlayerAccountRuntime()
  val local=runtime.createAccount("cloud@example.com","long-enough-password".toCharArray(),"Local",10L)
  val cloud=FakeCloud()
  assertEquals(PlayerSyncStatus.UPLOADED,runtime.sync(cloud).status)
  runtime.updateIdentity(playerName="Local New",nowMillis=20L)
  val remote=cloud.value!!.copy(playerName="Cloud New",revision=cloud.value!!.revision+1,updatedAtMillis=30L)
  cloud.value=remote
  val result=runtime.sync(cloud,CloudConflictPolicy.PREFER_NEWER)
  assertEquals("Cloud New",result.profile.playerName)
  assertTrue(result.profile.history.isEmpty())
  assertTrue(result.profile.revision>remote.revision)
 }
 @Test fun notificationSchedulingAndSettingsAreEnforced() {
  val runtime=PlayerAccountRuntime()
  runtime.createAccount("notice@example.com","long-enough-password".toCharArray(),"Notify",1L)
  val n=runtime.notify(PlayerNotificationCategory.REWARD,"Reward","Daily reward",10L,scheduledAtMillis=100L)
  assertTrue(runtime.pendingNotifications(99L).isEmpty())
  assertEquals(n.notificationId,runtime.pendingNotifications(100L).single().notificationId)
  assertTrue(runtime.markNotificationRead(n.notificationId))
  assertTrue(runtime.pendingNotifications(100L).isEmpty())
  runtime.updateSettings(PlayerAccountSettings(rewardNotifications=false),101L)
  try { runtime.notify(PlayerNotificationCategory.REWARD,"Reward","Disabled",102L);fail("Disabled category must reject notifications.") }
  catch (_:IllegalArgumentException) { }
 }
 @Test fun snapshotRoundTripKeepsAccountAndProgress() {
  val first=PlayerAccountRuntime()
  first.createAccount("save@example.com","long-enough-password".toCharArray(),"Save",5L)
  first.addCoins(12L,6L)
  val restored=PlayerAccountRuntime.decode(PlayerAccountRuntime.encode(first.snapshot()))
  assertEquals(12L,PlayerAccountRuntime(restored).currentProfile()!!.statistics.coinsEarned)
 }
}
