package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class BusinessOperationsSystemTest {
 @Test fun companyHiresPaysWagesAndSettlesRealStoreSales() {
  val scene=GameObjectScene()
  val worker=scene.create(GameObjectType.CHARACTER,"Worker").also { it.character=CharacterComponent() }
  val customer=scene.create(GameObjectType.CHARACTER,"Customer").also { it.character=CharacterComponent() }
  val hq=scene.create(GameObjectType.CUBE,"HQ");val shop=scene.create(GameObjectType.CUBE,"Shop")
  val economy=EconomyMarketSystem();economy.defineGood(EconomyGood("bread","Bread",100L))
  val biz=BusinessOperationsSystem();biz.registerCompany(scene,economy,"bakery","Bakery",hq.id,10000L)
  biz.hire(scene,"bakery",worker.id,"Baker",500L)
  biz.registerStore(scene,economy,"shop1","bakery","Bakery Shop",shop.id,"bakery-market",mapOf("bread" to 10),mapOf("bread" to 10))
  economy.openWallet(customer.id,1000L)
  val sale=economy.buy(scene,customer.id,"bakery-market","bread",2)
  biz.settleStoreRevenue(economy,"shop1",sale.trade.totalMinor-sale.trade.taxMinor)
  assertTrue(economy.wallet("bakery").balanceMinor>10000L)
  biz.accrueWork(worker.id,3600.0);biz.payAccruedWages(economy,"bakery",worker.id)
  assertEquals(500L,economy.wallet(worker.id).balanceMinor)
 }
 @Test fun factoryConsumesInputsProducesGoodsAndSuppliesStore() {
  val scene=GameObjectScene()
  val worker=scene.create(GameObjectType.CHARACTER,"Worker").also { it.character=CharacterComponent() }
  val hq=scene.create(GameObjectType.CUBE,"HQ");val factoryObj=scene.create(GameObjectType.CUBE,"Factory");val shop=scene.create(GameObjectType.CUBE,"Shop")
  val economy=EconomyMarketSystem();economy.defineGood(EconomyGood("bread","Bread",100L))
  val biz=BusinessOperationsSystem();biz.registerCompany(scene,economy,"company","Company",hq.id,10000L)
  biz.hire(scene,"company",worker.id,"Baker",100L)
  biz.registerFactory(scene,"factory","company","Factory",factoryObj.id)
  biz.registerStore(scene,economy,"store","company","Store",shop.id,"market",mapOf("bread" to 0),mapOf("bread" to 10))
  biz.defineRecipe(FactoryRecipe("bake","Bake",mapOf("flour" to 2),mapOf("bread" to 3),5f))
  biz.addCompanyStock("company","flour",4)
  val order=biz.startProduction(scene,"company","factory",worker.id,"bake",2).order!!
  assertEquals(0,biz.inventory("company").items["flour"]?:0)
  biz.advance(scene,5f)
  assertTrue(biz.orders("company").first { it.id==order.id }.completed)
  assertEquals(6,biz.inventory("company").items["bread"])
  biz.supplyStore(economy,"factory","store","bread",4)
  assertEquals(4,economy.market("market")!!.stock.first { it.goodId=="bread" }.quantity)
  assertEquals(2,biz.inventory("company").items["bread"])
 }
}
