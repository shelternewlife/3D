package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SeasonalProgressionRuntimeTest {
 private fun season()=SeasonDefinition("winter","Winter Season",100L,1000L,100L,
  listOf(SeasonTier(1,0L,SeasonalReward(items=mapOf("coin" to 10)),SeasonalReward(items=mapOf("gem" to 2))),
   SeasonTier(2,100L,SeasonalReward(unlockIds=setOf("zone:ice")),SeasonalReward(unlockIds=setOf("character:snow")))),
  listOf(SeasonalMission("play","Play matches","match_won",2L,25L,SeasonalReward(items=mapOf("token" to 1)),SeasonalReward(items=mapOf("premium_token" to 1)))),
  listOf(SeasonalScheduleEntry("event","Frost Festival",SeasonalScheduleKind.LIMITED_EVENT,"frost",200L,400L)),
  listOf(SeasonalContentPack("expansion","Frozen Lands",SeasonalContentKind.EXPANSION,"expansion.product",setOf("expansion:frozen","zone:glacier"))))
 @Test fun scheduleIsTimeBound() {
  val r=SeasonalProgressionRuntime();r.registerSeason(season())
  assertTrue(r.activeSchedule("winter",199L).isEmpty())
  assertEquals("event",r.activeSchedule("winter",300L).single().scheduleId)
  assertTrue(r.activeSchedule("winter",401L).isEmpty())
 }
 @Test fun missionsAwardPointsOnlyOnCompletion() {
  val r=SeasonalProgressionRuntime();r.registerSeason(season())
  assertFalse(r.recordGameplayEvent("p","winter","match_won",1,200).single().newlyCompleted)
  val update=r.recordGameplayEvent("p","winter","match_won",1,201).single()
  assertTrue(update.newlyCompleted);assertEquals(25L,update.pointsAwarded)
  assertEquals(25L,r.progress("p","winter").points)
 }
 @Test fun freeAndPremiumTracksAreClaimedOnce() {
  val r=SeasonalProgressionRuntime();r.registerSeason(season())
  r.awardPoints("p","winter",100,200)
  assertEquals(10,r.claimTier("p","winter",1).player.inventory["coin"])
  try { r.claimTier("p","winter",1);fail("duplicate claim accepted") } catch(_:IllegalArgumentException) {}
  val commerce=PlayerCommerceRuntime();commerce.registerProduct(StoreProduct("pass","Pass",StoreProductKind.NON_CONSUMABLE,0))
  val verifier=object:StoreReceiptVerifier { override fun verify(playerId:String,product:StoreProduct,receipt:String)=VerifiedStoreReceipt(true,playerId,product.productId,"order",200,0,"USD") }
  commerce.verifyAndGrantStorePurchase("p","pass","signed",verifier)
  r.unlockPremiumPass("p","winter",commerce,"pass")
  assertEquals(2,r.claimTier("p","winter",1,true).player.inventory["gem"])
  assertTrue("character:snow" in r.claimTier("p","winter",2,true).player.unlockedContent)
 }
 @Test fun contentPacksRequireCommerceEntitlement() {
  val r=SeasonalProgressionRuntime();r.registerSeason(season())
  val commerce=PlayerCommerceRuntime();commerce.registerProduct(StoreProduct("expansion.product","Frozen Lands",StoreProductKind.NON_CONSUMABLE,500))
  try { r.unlockContentPack("p","winter","expansion",commerce);fail("unowned pack unlocked") } catch(_:IllegalArgumentException) {}
  val verifier=object:StoreReceiptVerifier { override fun verify(playerId:String,product:StoreProduct,receipt:String)=VerifiedStoreReceipt(true,playerId,product.productId,"order-exp",200,500,"USD") }
  commerce.verifyAndGrantStorePurchase("p","expansion.product","signed",verifier)
  val unlocked=r.unlockContentPack("p","winter","expansion",commerce)
  assertTrue("zone:glacier" in unlocked.unlockedContent)
  assertTrue("expansion:frozen" in unlocked.unlockedContent)
 }
 @Test fun repeatableMissionCanBeCompletedAndClaimedMoreThanOnce() {
  val r=SeasonalProgressionRuntime();val s=season().copy(missions=listOf(SeasonalMission("repeat","Repeat","win",2,5,repeatable=true)))
  r.registerSeason(s)
  r.recordGameplayEvent("p","winter","win",2,200)
  assertEquals(5L,r.progress("p","winter").points)
  r.claimMissionReward("p","winter","repeat")
  r.recordGameplayEvent("p","winter","win",2,201)
  assertEquals(10L,r.progress("p","winter").points)
  r.claimMissionReward("p","winter","repeat")
  assertEquals(2L,r.progress("p","winter").missions.getValue("repeat").claimedCount)
 }
 @Test fun snapshotRoundTrip() {
  val r=SeasonalProgressionRuntime();r.registerSeason(season());r.awardPoints("p","winter",50,200)
  val restored=SeasonalProgressionRuntime.decode(SeasonalProgressionRuntime.encode(r.snapshot()))
  assertEquals(50L,restored.progress("p","winter").points)
 }
}
