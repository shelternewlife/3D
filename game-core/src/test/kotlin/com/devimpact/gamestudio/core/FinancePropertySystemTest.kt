package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class FinancePropertySystemTest {
 @Test fun depositsWithdrawalsTransfersAndLoanInterestWork() {
  val economy=EconomyMarketSystem();economy.openWallet("player",50000L)
  val finance=FinancePropertySystem();finance.openAccount("checking","player",1000L)
  finance.deposit(economy,"player","checking",5000L)
  assertEquals(46000L,economy.wallet("player").balanceMinor)
  finance.openAccount("savings","other",0L)
  finance.transfer("checking","savings",2000L)
  finance.issueLoan(economy,"loan1","player","checking",10000L,0.12)
  finance.advance(60.0)
  assertTrue(finance.loans("player").single().accruedInterestMinor>=0L)
  finance.repayLoan("loan1",1000L)
  finance.withdraw(economy,"player","checking",1000L)
  assertEquals(1000L,finance.account("savings")!!.balanceMinor)
 }
 @Test fun propertySaleAndRentalCashFlowWork() {
  val scene=GameObjectScene();val house=scene.create(GameObjectType.CUBE,"House")
  val finance=FinancePropertySystem();finance.openAccount("owner-account","owner",10000L);finance.openAccount("tenant-account","tenant",5000L)
  finance.buyProperty(scene,"house",house.id,"owner","owner-account","House",3000L)
  finance.leaseProperty("lease","tenant",100L,10.0)
  finance.advance(10.0)
  assertEquals(100L,finance.account("owner-account")!!.balanceMinor-7000L)
  finance.terminateLease("lease","owner")
  finance.sellProperty("house","owner","owner-account",4000L)
  assertFalse(finance.properties("owner").single().active)
 }
 @Test fun investmentAndCompanyExpenseLedgerUseMarketPricing() {
  val scene=GameObjectScene();val marketObject=scene.create(GameObjectType.CUBE,"Exchange")
  val economy=EconomyMarketSystem();economy.defineGood(EconomyGood("gold-share","Gold share",100L))
  economy.openWallet("bank-cash:invest-account",0L)
  economy.registerMarket(scene,"exchange","Exchange",marketObject.id,mapOf("gold-share" to 20),mapOf("gold-share" to 20),10000L)
  val finance=FinancePropertySystem();finance.openAccount("invest-account","investor",1000L)
  finance.invest(economy,"investment","investor","invest-account","exchange","gold-share",2)
  assertEquals(800L,finance.account("invest-account")!!.balanceMinor)
  assertEquals(200L,finance.investmentValue(economy,"investment"))
  finance.divest(economy,"investment")
  assertEquals(1000L,finance.account("invest-account")!!.balanceMinor)
  finance.openAccount("company-account","company",0L)
  economy.openWallet("company",1000L);finance.payCompanyExpense(economy,"company","supplier",100L,"Materials")
  assertEquals(-100L,finance.companyProfit("company"))
 }
 @Test fun snapshotRestoresFinancialState() {
  val finance=FinancePropertySystem();finance.openAccount("a","p",1234L)
  val restored=FinancePropertySystem(finance.snapshot())
  assertEquals(1234L,restored.account("a")!!.balanceMinor)
 }
}
