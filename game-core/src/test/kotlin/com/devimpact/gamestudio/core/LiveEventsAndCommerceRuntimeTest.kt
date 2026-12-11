package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class LiveEventsAndCommerceRuntimeTest {
 @Test fun timeLocationBehaviorAndGlobalEventsFireOnlyWhenConditionsMatch() {
  val runtime=WorldEventRuntime(random=Random(7))
  runtime.register(WorldEventDefinition("time","Timed",WorldEventTrigger.TIME_WINDOW,"time",startMillis=100L,endMillis=200L,oncePerPlayer=true))
  runtime.register(WorldEventDefinition("place","Place",WorldEventTrigger.LOCATION,"place",centerX=0.0,centerY=0.0,centerZ=0.0,radius=5.0))
  runtime.register(WorldEventDefinition("habit","Habit",WorldEventTrigger.PLAYER_BEHAVIOR,"habit",requiredBehavior="jump",minimumBehaviorCount=3L))
  runtime.register(WorldEventDefinition("world","World",WorldEventTrigger.GLOBAL,"world",globalKey="world-boss"))
  assertTrue(runtime.evaluate(WorldEventContext("p1",99L)).isEmpty())
  assertEquals("time",runtime.evaluate(WorldEventContext("p1",100L)).single().eventId)
  assertTrue(runtime.evaluate(WorldEventContext("p1",101L)).none{it.eventId=="time"})
  assertEquals("place",runtime.evaluate(WorldEventContext("p1",120L,3.0,0.0,0.0)).first{it.eventId=="place"}.eventId)
  runtime.recordBehavior("p1","jump",3L)
  assertTrue(runtime.evaluate(WorldEventContext("p1",130L)).any{it.eventId=="habit"})
  assertEquals(1,runtime.fireGlobal("world-boss",140L).size)
  assertTrue(runtime.fireGlobal("world-boss",141L).isEmpty())
  val restored=WorldEventRuntime(runtime.snapshot())
  assertTrue(restored.fireGlobal("world-boss",142L).isEmpty())
 }
 @Test fun randomEventsUseWeightedProbabilityAndSnapshotPersists() {
  val runtime=WorldEventRuntime(random=Random(1))
  runtime.register(WorldEventDefinition("random","Random",WorldEventTrigger.RANDOM,"spawn",weight=10000,oncePerPlayer=true))
  assertEquals("random",runtime.evaluate(WorldEventContext("p",1L)).single().eventId)
  assertTrue(runtime.evaluate(WorldEventContext("p",2L)).isEmpty())
  assertEquals(1,WorldEventRuntime(runtime.snapshot()).history("p").size)
 }
 private class FakeVerifier:StoreReceiptVerifier {
  var valid=true
  override fun verify(playerId:String,product:StoreProduct,receipt:String)=VerifiedStoreReceipt(valid,playerId,if(receipt=="wrong-product")"other" else "gems",receipt,100L,499L,"USD")
 }
 @Test fun paidCurrencyRequiresVerifiedReceiptAndIsIdempotent() {
  val commerce=PlayerCommerceRuntime()
  commerce.registerProduct(StoreProduct("gems","Gem pack",StoreProductKind.CURRENCY,499L,StoreCurrency.PREMIUM,100L,platformProductId="gems.monthly"))
  val verifier=FakeVerifier()
  try { commerce.verifyAndGrantStorePurchase("p","gems","order-1",object:StoreReceiptVerifier {
   override fun verify(playerId:String,product:StoreProduct,receipt:String)=VerifiedStoreReceipt(false,playerId,product.productId,receipt,100L,499L,"USD")
  });fail("Unverified receipts must not grant currency.") } catch (_:IllegalArgumentException) { }
  val first=commerce.verifyAndGrantStorePurchase("p","gems","order-1",verifier)
  assertEquals(100L,first.balance.premium)
  val second=commerce.verifyAndGrantStorePurchase("p","gems","order-1",verifier)
  assertEquals(100L,second.balance.premium)
  assertEquals(1,commerce.transactionHistory("p").size)
 }
 @Test fun freeCurrencyCooldownVirtualPurchasesAndSpendHistoryWork() {
  val commerce=PlayerCommerceRuntime()
  commerce.registerProduct(StoreProduct("skin","Blue skin",StoreProductKind.NON_CONSUMABLE,50L,grantsItemId="skin-blue",grantsQuantity=1))
  commerce.grantFreeCurrency("p",StoreCurrency.SOFT,100L,10L,1000L,"daily")
  try { commerce.grantFreeCurrency("p",StoreCurrency.SOFT,100L,20L,1000L,"daily");fail("Cooldown must apply.") } catch (_:IllegalArgumentException) { }
  val purchase=commerce.purchaseWithCurrency("p","skin",1,30L)
  assertEquals(50L,purchase.balance.soft)
  assertTrue(commerce.hasEntitlement("p","skin"))
  assertEquals(1,commerce.itemCount("p","skin-blue"))
  assertEquals(50L,commerce.totalSpent("p","SOFT"))
  try { commerce.purchaseWithCurrency("p","skin",1,31L);fail("Non-consumable must not be bought twice.") } catch (_:IllegalArgumentException) { }
 }
 @Test fun restoreEntitlementAndRevokeRefundAreHandled() {
  val commerce=PlayerCommerceRuntime()
  commerce.registerProduct(StoreProduct("premium-skin","Premium skin",StoreProductKind.NON_CONSUMABLE,299L,grantsItemId="skin",grantsQuantity=1))
  val verifier=object:StoreReceiptVerifier {
   override fun verify(playerId:String,product:StoreProduct,receipt:String)=VerifiedStoreReceipt(true,playerId,product.productId,"order-restore",100L,299L,"USD")
  }
  assertEquals(1,commerce.restorePurchases("p",listOf("premium-skin" to "receipt"),verifier).size)
  assertTrue(commerce.hasEntitlement("p","premium-skin"))
  assertTrue(commerce.refundOrRevoke("order-restore"))
  assertFalse(commerce.hasEntitlement("p","premium-skin"))
  assertEquals(0,commerce.itemCount("p","skin"))
 }
 @Test fun commerceSnapshotRoundTripPreservesBalancesAndLedger() {
  val commerce=PlayerCommerceRuntime()
  commerce.grantFreeCurrency("p",StoreCurrency.PREMIUM,10L,1L,0L,"welcome")
  val restored=PlayerCommerceRuntime.decode(PlayerCommerceRuntime.encode(commerce.snapshot()))
  assertEquals(10L,PlayerCommerceRuntime(restored).balance("p").premium)
 }
}
