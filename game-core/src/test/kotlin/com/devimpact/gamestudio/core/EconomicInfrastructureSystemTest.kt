package com.devimpact.gamestudio.core
import org.junit.Assert.*
import org.junit.Test
class EconomicInfrastructureSystemTest {
 @Test fun atmRequiresNearbyCharacterAndMovesFunds() {
  val scene=GameObjectScene(); val branch=scene.create(GameObjectType.CUBE,"Bank"); val atm=scene.create(GameObjectType.CUBE,"ATM"); val actor=scene.create(GameObjectType.CHARACTER,"Resident"); actor.transform=ObjectTransform(position=Float3(1f,0f,0f))
  val economy=EconomyMarketSystem(); economy.openWallet(actor.id,1000L); val finance=FinancePropertySystem(); finance.openAccount("checking",actor.id,500L); val infra=finance.infrastructureSystem(); infra.registerBranch(scene,"b","Bank",branch.id); infra.registerTerminal(scene,"t","b",atm.id,"ATM"); infra.terminalWithdraw(scene,finance,economy,"t",actor.id,"checking",200L)
  assertEquals(700L,economy.wallet(actor.id).balanceMinor); assertEquals(300L,finance.account("checking")!!.balanceMinor)
 }
 @Test fun districtGeneratesLotsAndSupportsPurchaseAndConstruction() {
  val scene=GameObjectScene(); val finance=FinancePropertySystem(); finance.openAccount("a","builder",100000L); val infra=finance.infrastructureSystem(); val district=infra.createDistrict(scene,"north","North Quarter",Float3(),2,2,20f,20f,10L); assertEquals(4,infra.parcels(district.id).size); val p=infra.parcels(district.id).first(); infra.purchaseParcel(scene,finance,p.id,"builder","a","title"); val result=infra.construct(scene,finance,p.id,"builder","a","house","HOUSE",2,500L); assertNotNull(scene.find(result.structure!!.sceneObjectId)); assertEquals(1,infra.structures(p.id).size)
 }
 @Test fun securitiesTrackPositionsRepriceAndPayDividends() {
  val scene=GameObjectScene(); val obj=scene.create(GameObjectType.CUBE,"Exchange"); val finance=FinancePropertySystem(); finance.openAccount("a","trader",100000L); val infra=finance.infrastructureSystem(); infra.registerExchange(scene,"x","Exchange",obj.id,100,10000L); infra.listAsset("asset","x","AAA","Asset A",10000L,100L,1000); val buy=infra.buySecurity(finance,"trader","a","asset",10L); assertEquals(10L,buy.holding!!.units); assertTrue(infra.quote("asset")>100L); assertEquals(20L,infra.distributeDividend(finance,"x","asset",2L)); infra.sellSecurity(finance,"trader","a","asset",5L); assertEquals(5L,infra.holding("trader","asset")!!.units)
 }
 @Test fun snapshotRestoresBankPropertyAndExchangeInfrastructure() {
  val scene=GameObjectScene(); val finance=FinancePropertySystem(); val obj=scene.create(GameObjectType.CUBE,"Exchange"); finance.infrastructureSystem().registerExchange(scene,"x","Exchange",obj.id); finance.infrastructureSystem().listAsset("asset","x","AAA","Asset A",100L,50L); val restored=FinancePropertySystem(finance.snapshot()).infrastructureSystem(); assertEquals(50L,restored.quote("asset")); assertEquals(1,restored.exchanges().size)
 }
}