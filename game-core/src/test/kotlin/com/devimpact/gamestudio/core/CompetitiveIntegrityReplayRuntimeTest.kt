package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class CompetitiveIntegrityReplayRuntimeTest {
 private val secret=ByteArray(32){(it+1).toByte()}
 private fun runtime():CompetitiveIntegrityReplayRuntime {
  val r=CompetitiveIntegrityReplayRuntime(secret,maxMovementUnitsPerSecond=10.0,maxEventsPerSecond=20)
  r.addCategory(CompetitiveCategoryDefinition("arena","Arena",1000,32))
  r.createSeason(CompetitiveSeason("s1","Season One",0L,100000L,true))
  r.startMatch("m1","arena","s1",setOf("p1","p2"),1000L)
  return r
 }
 @Test fun authoritativeScoreEventsProduceSignedVerifiedGlobalStanding() {
  val r=runtime()
  r.appendEvent("m1","p1",ReplayEventType.SCORE_CHANGE,2000L,2000L,value=5)
  r.appendEvent("m1","p2",ReplayEventType.SCORE_CHANGE,2100L,2100L,value=2)
  val result=r.verifyAndFinalize("m1",mapOf("p1" to 5L,"p2" to 2L),"p1",3000L)
  assertTrue(r.verifySignature(result))
  assertEquals("p1",result.winnerPlayerId)
  assertEquals(2,r.globalLeaderboard("arena","s1").size)
  assertEquals(1,r.globalRecords("arena","s1").getValue("p1").wins)
 }
 @Test fun clientCannotForgeScoresOrWinner() {
  val r=runtime()
  r.appendEvent("m1","p1",ReplayEventType.SCORE_CHANGE,2000L,2000L,value=1)
  r.appendEvent("m1","p2",ReplayEventType.SCORE_CHANGE,2100L,2100L,value=3)
  assertFailsWith<IllegalStateException>{r.verifyAndFinalize("m1",mapOf("p1" to 99L,"p2" to 3L),"p1",3000L)}
  assertEquals(CompetitiveMatchStatus.REJECTED,r.snapshot().matches.single().status)
  assertTrue(r.findingsFor("m1").any{it.reason==IntegrityReason.SCORE_MISMATCH})
 }
 @Test fun impossibleMovementAndClockDriftAreFlagged() {
  val r=runtime()
  r.appendEvent("m1","p1",ReplayEventType.PLAYER_MOVE,2000L,1000L,x=0.0)
  r.appendEvent("m1","p1",ReplayEventType.PLAYER_MOVE,2100L,2100L,x=100.0)
  assertTrue(r.findingsFor("m1").any{it.reason==IntegrityReason.CLIENT_CLOCK_DRIFT})
  assertTrue(r.findingsFor("m1").any{it.reason==IntegrityReason.IMPOSSIBLE_MOVEMENT})
  r.appendEvent("m1","p1",ReplayEventType.SCORE_CHANGE,2200L,2200L,value=1)
  r.appendEvent("m1","p2",ReplayEventType.SCORE_CHANGE,2200L,2200L,value=0)
  assertFailsWith<IllegalArgumentException>{r.verifyAndFinalize("m1",mapOf("p1" to 1L,"p2" to 0L),"p1",2300L)}
 }
 @Test fun unknownPlayerEventsAreRejectedAndAudited() {
  val r=runtime()
  assertFailsWith<IllegalStateException>{r.appendEvent("m1","intruder",ReplayEventType.SCORE_CHANGE,2000L,2000L,value=1)}
  assertTrue(r.findingsFor("m1").any{it.reason==IntegrityReason.UNKNOWN_PARTICIPANT})
 }
 @Test fun replayArchiveSupportsSeekAndVariablePlaybackSpeed() {
  val r=runtime()
  r.appendEvent("m1","p1",ReplayEventType.PLAYER_MOVE,2000L,2000L,x=1.0)
  r.appendEvent("m1","p1",ReplayEventType.SCORE_CHANGE,3000L,3000L,value=2)
  r.appendEvent("m1","p2",ReplayEventType.SCORE_CHANGE,3000L,3000L,value=1)
  r.verifyAndFinalize("m1",mapOf("p1" to 2L,"p2" to 1L),"p1",4000L)
  val archive=r.buildReplay("m1")
  val playback=ReplayPlaybackController(archive)
  playback.setSpeed(2.0);playback.play();playback.advance(500L)
  assertEquals(1000L,playback.currentTimeMillis())
  playback.seek(0L);assertEquals(0L,playback.currentTimeMillis())
  assertNotNull(playback.currentFrame())
  assertFailsWith<IllegalArgumentException>{playback.setSpeed(10.0)}
 }
 @Test fun replayInterpolatesPlayerTransformsBetweenCapturedFrames() {
  val archive=ReplayArchive("replay","arena",0L,1000L,listOf(
   ReplayFrame(0L,mapOf("p1" to ReplayPosition(0.0,0.0,0.0)),mapOf("p1" to 0L),eventSequence=1L),
   ReplayFrame(1000L,mapOf("p1" to ReplayPosition(10.0,4.0,-2.0)),mapOf("p1" to 5L),eventSequence=2L)
  ),emptyList(),"digest")
  val playback=ReplayPlaybackController(archive)
  playback.seek(500L)
  val frame=assertNotNull(playback.interpolatedFrame())
  assertEquals(5.0,frame.positions.getValue("p1").x,0.0001)
  assertEquals(2.0,frame.positions.getValue("p1").y,0.0001)
  assertEquals(-1.0,frame.positions.getValue("p1").z,0.0001)
  assertEquals(0L,frame.scores.getValue("p1"))
 }

 @Test fun replayAnalysisSummarizesRecordedMovementAndActions() {
  val r=runtime()
  r.appendEvent("m1","p1",ReplayEventType.PLAYER_MOVE,2000L,2000L,x=0.0)
  r.appendEvent("m1","p1",ReplayEventType.PLAYER_MOVE,3000L,3000L,x=3.0)
  r.appendEvent("m1","p1",ReplayEventType.PLAYER_ACTION,3100L,3100L)
  r.appendEvent("m1","p1",ReplayEventType.SCORE_CHANGE,3200L,3200L,value=2)
  r.appendEvent("m1","p2",ReplayEventType.SCORE_CHANGE,3200L,3200L,value=1)
  r.verifyAndFinalize("m1",mapOf("p1" to 2L,"p2" to 1L),"p1",4000L)
  r.buildReplay("m1")
  val analysis=r.analyzeReplay("m1").first{it.playerId=="p1"}
  assertEquals(3.0,analysis.movementDistance,0.0001)
  assertEquals(1,analysis.actions)
  assertEquals(2L,analysis.scoreEarned)
 }

 @Test fun spectatorCanFollowPlayersAndChangeCamera() {
  val r=runtime()
  val session=r.joinSpectator("viewer","m1",1500L)
  assertEquals("viewer",session.spectatorId)
  assertEquals("p2",r.followPlayer("viewer","p2").followedPlayerId)
  val camera=SpectatorCamera("overhead",SpectatorCameraMode.TOP_DOWN,x=0.0,y=30.0,z=0.0)
  assertEquals(SpectatorCameraMode.TOP_DOWN,r.setSpectatorCamera("viewer",camera).camera.mode)
  assertEquals(1,r.spectatorsOf("m1").size)
  assertTrue(r.leaveSpectator("viewer"))
 }
 @Test fun spectatorCameraComputesFollowAndTopDownWorldPose() {
  val r=runtime()
  r.joinSpectator("viewer","m1",1500L)
  r.followPlayer("viewer","p1")
  val target=ReplayPosition(10.0,2.0,5.0)
  val follow=r.resolveSpectatorCameraPose("viewer",mapOf("p1" to target))
  assertEquals(target,follow.lookAt)
  assertTrue(follow.position.z!=target.z)
  r.setSpectatorCamera("viewer",SpectatorCamera("top",SpectatorCameraMode.TOP_DOWN,targetPlayerId="p1",distance=20.0))
  val top=r.resolveSpectatorCameraPose("viewer",mapOf("p1" to target))
  assertEquals(22.0,top.position.y,0.0001)
 }

 @Test fun broadcastLifecycleTracksViewersAndPublishedEvents() {
  val r=runtime()
  r.startBroadcast("stream","m1",2000L)
  r.markBroadcastLive("stream");r.addViewer("stream","viewer")
  r.recordPublishedEvent("stream")
  assertEquals(1L,r.snapshot().broadcasts.single().publishedEventCount)
  assertEquals(setOf("viewer"),r.snapshot().broadcasts.single().viewerIds)
  assertEquals(LiveBroadcastStatus.ENDED,r.endBroadcast("stream").status)
 }
 @Test fun privateDataUsesAuthenticatedEncryption() {
  val key=ByteArray(32){(it*3+7).toByte()}
  val encrypted=CompetitiveIntegrityReplayRuntime.encryptPrivateData("private-player-data",key)
  assertEquals("private-player-data",CompetitiveIntegrityReplayRuntime.decryptPrivateData(encrypted,key))
  assertFailsWith<Exception>{CompetitiveIntegrityReplayRuntime.decryptPrivateData(encrypted,ByteArray(32){1})}
 }
 @Test fun encryptedSnapshotCanBeRestoredWithoutPlaintextStorage() {
  val r=runtime()
  val key=ByteArray(32){(it+11).toByte()}
  val encrypted=r.encryptedSnapshot(key)
  val restored=CompetitiveIntegrityReplayRuntime.decodeEncryptedSnapshot(encrypted,key)
  assertEquals(r.snapshot(),restored)
 }

 @Test fun seasonAndCategoryRulesAreEnforced() {
  val r=CompetitiveIntegrityReplayRuntime(secret)
  r.addCategory(CompetitiveCategoryDefinition("arena","Arena"))
  r.createSeason(CompetitiveSeason("old","Old",0L,100L,false))
  assertFailsWith<IllegalArgumentException>{r.startMatch("m","arena","old",setOf("a","b"),50L)}
  r.createSeason(CompetitiveSeason("new","New",100L,1000L,true))
  assertFailsWith<IllegalArgumentException>{r.createSeason(CompetitiveSeason("other","Other",100L,200L,true))}
 }
}
