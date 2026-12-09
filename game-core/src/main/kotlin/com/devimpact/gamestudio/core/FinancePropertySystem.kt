package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class BankAccount(val id:String,val ownerId:String,val balanceMinor:Long=0L,val active:Boolean=true) {
 init { require(id.isNotBlank() && ownerId.isNotBlank() && balanceMinor>=0L) }
}
@Serializable
data class BankTransaction(val id:Long,val fromAccountId:String?,val toAccountId:String?,val amountMinor:Long,val kind:String,val timeSeconds:Double) {
 init { require(id>0L && amountMinor>0L && kind.isNotBlank() && timeSeconds.isFinite() && timeSeconds>=0.0) }
}
@Serializable
data class BankLoan(val id:String,val borrowerId:String,val accountId:String,val principalMinor:Long,val outstandingMinor:Long,val annualRate:Double,val accruedInterestMinor:Long=0L,val fractionalInterestMinor:Double=0.0,val active:Boolean=true) {
 init { require(id.isNotBlank() && borrowerId.isNotBlank() && accountId.isNotBlank() && principalMinor>0L && outstandingMinor>=0L && annualRate.isFinite() && annualRate in 0.0..1.0 && accruedInterestMinor>=0L && fractionalInterestMinor.isFinite() && fractionalInterestMinor>=0.0 && fractionalInterestMinor<1.0) }
}
@Serializable
data class FinancialInvestment(val id:String,val ownerId:String,val accountId:String,val marketId:String,val goodId:String,val units:Int,val costBasisMinor:Long) {
 init { require(id.isNotBlank() && ownerId.isNotBlank() && accountId.isNotBlank() && marketId.isNotBlank() && goodId.isNotBlank() && units>0 && costBasisMinor>0L) }
}
@Serializable
data class OwnedProperty(val id:String,val sceneObjectId:String,val ownerId:String,val name:String,val purchasePriceMinor:Long,val active:Boolean=true) {
 init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && ownerId.isNotBlank() && name.isNotBlank() && purchasePriceMinor>0L) }
}
@Serializable
data class PropertyLease(val id:String,val propertyId:String,val tenantId:String,val rentPerPeriodMinor:Long,val periodSeconds:Double,val elapsedSeconds:Double=0.0,val active:Boolean=true) {
 init { require(id.isNotBlank() && propertyId.isNotBlank() && tenantId.isNotBlank() && rentPerPeriodMinor>0L && periodSeconds.isFinite() && periodSeconds>0.0 && elapsedSeconds.isFinite() && elapsedSeconds>=0.0) }
}
@Serializable
data class CompanyLedgerEntry(val id:Long,val companyId:String,val kind:String,val amountMinor:Long,val description:String,val timeSeconds:Double) {
 init { require(id>0L && companyId.isNotBlank() && kind in setOf("REVENUE","EXPENSE") && amountMinor>0L && description.isNotBlank() && timeSeconds.isFinite() && timeSeconds>=0.0) }
}
@Serializable
data class FinancePropertySnapshot(
 val accounts:List<BankAccount> = emptyList(),val transactions:List<BankTransaction> = emptyList(),
 val loans:List<BankLoan> = emptyList(),val investments:List<FinancialInvestment> = emptyList(),
 val properties:List<OwnedProperty> = emptyList(),val leases:List<PropertyLease> = emptyList(),
 val companyLedger:List<CompanyLedgerEntry> = emptyList(),val nextTransactionId:Long=1L,
 val nextLedgerId:Long=1L,val elapsedWorldSeconds:Double=0.0,
 val infrastructure:EconomicInfrastructureSnapshot=EconomicInfrastructureSnapshot()
) {
 init {
  require(accounts.map{it.id}.distinct().size==accounts.size && loans.map{it.id}.distinct().size==loans.size)
  require(investments.map{it.id}.distinct().size==investments.size && properties.map{it.id}.distinct().size==properties.size)
  require(leases.map{it.id}.distinct().size==leases.size && nextTransactionId>0L && nextLedgerId>0L && elapsedWorldSeconds.isFinite() && elapsedWorldSeconds>=0.0)
 }
}
data class FinanceResult(val account:BankAccount?=null,val transaction:BankTransaction?=null,val loan:BankLoan?=null,val property:OwnedProperty?=null,val lease:PropertyLease?=null,val investment:FinancialInvestment?=null,val message:String)

/** Persistent bank, credit, investment, real-estate and company cash-flow simulation. Amounts use integer minor currency units. */
class FinancePropertySystem(initial:FinancePropertySnapshot=FinancePropertySnapshot()) {
 private val accounts=linkedMapOf<String,BankAccount>().apply{initial.accounts.forEach{put(it.id,it)}}
 private val transactions=initial.transactions.toMutableList()
 private val loans=linkedMapOf<String,BankLoan>().apply{initial.loans.forEach{put(it.id,it)}}
 private val investments=linkedMapOf<String,FinancialInvestment>().apply{initial.investments.forEach{put(it.id,it)}}
 private val properties=linkedMapOf<String,OwnedProperty>().apply{initial.properties.forEach{put(it.id,it)}}
 private val leases=linkedMapOf<String,PropertyLease>().apply{initial.leases.forEach{put(it.id,it)}}
 private val companyLedger=initial.companyLedger.toMutableList()
 private var nextTransactionId=initial.nextTransactionId
 private var nextLedgerId=initial.nextLedgerId
 private var elapsed=initial.elapsedWorldSeconds
 private val infrastructure=EconomicInfrastructureSystem(initial.infrastructure)
 fun infrastructureSystem():EconomicInfrastructureSystem=infrastructure
 fun debitAccount(accountId:String,ownerId:String,amountMinor:Long,kind:String="ACCOUNT_DEBIT"):FinanceResult {
  val a=accounts[accountId]?:error("Bank account missing.")
  require(a.active&&a.ownerId==ownerId&&amountMinor>0L&&kind.isNotBlank()&&a.balanceMinor>=amountMinor)
  val next=a.copy(balanceMinor=a.balanceMinor-amountMinor);accounts[accountId]=next
  return FinanceResult(account=next,transaction=record(accountId,null,amountMinor,kind),message="Account debit settled.")
 }
 fun creditAccount(accountId:String,ownerId:String,amountMinor:Long,kind:String="ACCOUNT_CREDIT"):FinanceResult {
  val a=accounts[accountId]?:error("Bank account missing.")
  require(a.active&&a.ownerId==ownerId&&amountMinor>0L&&kind.isNotBlank())
  val next=a.copy(balanceMinor=Math.addExact(a.balanceMinor,amountMinor));accounts[accountId]=next
  return FinanceResult(account=next,transaction=record(null,accountId,amountMinor,kind),message="Account credit settled.")
 }

 fun account(id:String)=accounts[id]
 fun accounts(ownerId:String?=null)=accounts.values.filter{ownerId==null||it.ownerId==ownerId}
 fun loans(ownerId:String?=null)=loans.values.filter{ownerId==null||it.borrowerId==ownerId}
 fun properties(ownerId:String?=null)=properties.values.filter{ownerId==null||it.ownerId==ownerId}
 fun leases(propertyId:String?=null)=leases.values.filter{propertyId==null||it.propertyId==propertyId}
 fun transactions(ownerAccountIds:Set<String>?=null)=if(ownerAccountIds==null)transactions.toList() else transactions.filter{it.fromAccountId in ownerAccountIds||it.toAccountId in ownerAccountIds}
 fun openAccount(id:String,ownerId:String,openingBalanceMinor:Long=0L):BankAccount {
  require(id.isNotBlank()&&ownerId.isNotBlank()&&openingBalanceMinor>=0L&&id !in accounts)
  return BankAccount(id,ownerId,openingBalanceMinor).also{accounts[id]=it}
 }
 private fun record(from:String?,to:String?,amount:Long,kind:String) =
  BankTransaction(nextTransactionId++,from,to,amount,kind,elapsed).also{transactions+=it}
 fun deposit(economy:EconomyMarketSystem,ownerId:String,accountId:String,amountMinor:Long):FinanceResult {
  val a=accounts[accountId]?:error("Bank account missing.");require(a.active&&a.ownerId==ownerId&&amountMinor>0L)
  val wallet=economy.wallet(ownerId);require(wallet.balanceMinor>=amountMinor){"Insufficient cash for deposit."}
  economy.debitWallet(ownerId,amountMinor)
  val next=a.copy(balanceMinor=Math.addExact(a.balanceMinor,amountMinor));accounts[accountId]=next
  return FinanceResult(account=next,transaction=record(null,accountId,amountMinor,"DEPOSIT"),message="Cash deposited.")
 }
 fun withdraw(economy:EconomyMarketSystem,ownerId:String,accountId:String,amountMinor:Long):FinanceResult {
  val a=accounts[accountId]?:error("Bank account missing.");require(a.active&&a.ownerId==ownerId&&amountMinor>0L&&a.balanceMinor>=amountMinor)
  economy.creditWallet(ownerId,amountMinor)
  val next=a.copy(balanceMinor=a.balanceMinor-amountMinor);accounts[accountId]=next
  return FinanceResult(account=next,transaction=record(accountId,null,amountMinor,"WITHDRAWAL"),message="Cash withdrawn.")
 }
 fun transfer(fromAccountId:String,toAccountId:String,amountMinor:Long):FinanceResult {
  val from=accounts[fromAccountId]?:error("Source account missing.");val to=accounts[toAccountId]?:error("Destination account missing.")
  require(from.active&&to.active&&from.id!=to.id&&amountMinor>0L&&from.balanceMinor>=amountMinor)
  accounts[from.id]=from.copy(balanceMinor=from.balanceMinor-amountMinor)
  val next=to.copy(balanceMinor=Math.addExact(to.balanceMinor,amountMinor));accounts[to.id]=next
  return FinanceResult(account=next,transaction=record(from.id,to.id,amountMinor,"TRANSFER"),message="Bank transfer completed.")
 }
 fun issueLoan(economy:EconomyMarketSystem,id:String,borrowerId:String,accountId:String,principalMinor:Long,annualRate:Double):FinanceResult {
  val a=accounts[accountId]?:error("Loan account missing.")
  require(id !in loans&&a.ownerId==borrowerId&&a.active&&principalMinor>0L&&annualRate.isFinite()&&annualRate in 0.0..1.0)
  val loan=BankLoan(id,borrowerId,accountId,principalMinor,principalMinor,annualRate)
  val next=a.copy(balanceMinor=Math.addExact(a.balanceMinor,principalMinor));accounts[accountId]=next;loans[id]=loan
  return FinanceResult(account=next,loan=loan,transaction=record(null,accountId,principalMinor,"LOAN_DISBURSEMENT"),message="Loan issued; interest accrues with world time.")
 }
 fun repayLoan(id:String,amountMinor:Long):FinanceResult {
  val loan=loans[id]?:error("Loan missing.");val a=accounts[loan.accountId]?:error("Loan account missing.")
  require(loan.active&&amountMinor>0L&&a.balanceMinor>=amountMinor)
  val due=Math.addExact(loan.outstandingMinor,loan.accruedInterestMinor);require(due>0L)
  val paid=minOf(amountMinor,due);val interestPaid=minOf(paid,loan.accruedInterestMinor);val principalPaid=paid-interestPaid
  val nextLoan=loan.copy(outstandingMinor=loan.outstandingMinor-principalPaid,accruedInterestMinor=loan.accruedInterestMinor-interestPaid,active=loan.outstandingMinor-principalPaid>0L||loan.accruedInterestMinor-interestPaid>0L)
  val nextAccount=a.copy(balanceMinor=a.balanceMinor-paid);accounts[a.id]=nextAccount;loans[id]=nextLoan
  return FinanceResult(account=nextAccount,loan=nextLoan,transaction=record(a.id,null,paid,"LOAN_REPAYMENT"),message="Loan repayment applied to accrued interest then principal.")
 }
 fun invest(economy:EconomyMarketSystem,id:String,ownerId:String,accountId:String,marketId:String,goodId:String,units:Int):FinanceResult {
  val a=accounts[accountId]?:error("Investment account missing.")
  require(a.ownerId==ownerId&&a.active&&id !in investments&&units in 1..100000)
  val unit=economy.quote(marketId,goodId);val cost=Math.multiplyExact(unit,units.toLong());require(a.balanceMinor>=cost)
  val next=a.copy(balanceMinor=a.balanceMinor-cost);accounts[accountId]=next
  val investment=FinancialInvestment(id,ownerId,accountId,marketId,goodId,units,cost);investments[id]=investment
  return FinanceResult(account=next,investment=investment,transaction=record(accountId,null,cost,"INVESTMENT_BUY"),message="Investment units purchased at current market quote.")
 }
 fun divest(economy:EconomyMarketSystem,id:String):FinanceResult {
  val item=investments[id]?:error("Investment missing.");val a=accounts[item.accountId]?:error("Investment account missing.")
  val proceeds=Math.multiplyExact(economy.quote(item.marketId,item.goodId),item.units.toLong())
  val next=a.copy(balanceMinor=Math.addExact(a.balanceMinor,proceeds));accounts[a.id]=next;investments.remove(id)
  return FinanceResult(account=next,transaction=record(null,a.id,proceeds,"INVESTMENT_SELL"),message="Investment sold at current market quote.")
 }
 fun investmentValue(economy:EconomyMarketSystem,id:String):Long {val item=investments[id]?:error("Investment missing.");return Math.multiplyExact(economy.quote(item.marketId,item.goodId),item.units.toLong())}
 fun buyProperty(scene:GameObjectScene,id:String,sceneObjectId:String,ownerId:String,accountId:String,name:String,priceMinor:Long):FinanceResult {
  val a=accounts[accountId]?:error("Property buyer account missing.");val obj=scene.find(sceneObjectId)?:error("Property scene object missing.")
  require(id !in properties&&a.active&&a.ownerId==ownerId&&obj.active&&priceMinor>0L&&a.balanceMinor>=priceMinor)
  require(properties.values.none{it.sceneObjectId==sceneObjectId&&it.active}){"Property already owned."}
  val p=OwnedProperty(id,sceneObjectId,ownerId,name,priceMinor);accounts[accountId]=a.copy(balanceMinor=a.balanceMinor-priceMinor);properties[id]=p
  return FinanceResult(account=accounts.getValue(accountId),property=p,transaction=record(accountId,null,priceMinor,"PROPERTY_PURCHASE"),message="Property purchased and ownership registered.")
 }
 fun sellProperty(id:String,sellerId:String,accountId:String,priceMinor:Long):FinanceResult {
  val p=properties[id]?:error("Property missing.");val a=accounts[accountId]?:error("Seller account missing.")
  require(p.active&&p.ownerId==sellerId&&a.ownerId==sellerId&&priceMinor>0L&&leases.values.none{it.propertyId==id&&it.active})
  val next=p.copy(active=false);properties[id]=next;val updated=a.copy(balanceMinor=Math.addExact(a.balanceMinor,priceMinor));accounts[accountId]=updated
  return FinanceResult(account=updated,property=next,transaction=record(null,accountId,priceMinor,"PROPERTY_SALE"),message="Property sold; ownership released.")
 }
 fun leaseProperty(id:String,tenantId:String,rentPerPeriodMinor:Long,periodSeconds:Double):FinanceResult {
  val p=properties[id]?:error("Property missing.");require(p.active&&p.ownerId!=tenantId&&leases.values.none{it.propertyId==id&&it.active})
  val lease=PropertyLease(id,p.id,tenantId,rentPerPeriodMinor,periodSeconds);leases[id]=lease
  return FinanceResult(property=p,lease=lease,message="Rental contract activated.")
 }
 fun terminateLease(id:String,requesterId:String):FinanceResult {
  val l=leases[id]?:error("Lease missing.");val p=properties[l.propertyId]?:error("Property missing.")
  require(l.active&&(requesterId==l.tenantId||requesterId==p.ownerId))
  val next=l.copy(active=false);leases[id]=next;return FinanceResult(property=p,lease=next,message="Rental contract terminated.")
 }
 fun recordCompanyRevenue(economy:EconomyMarketSystem,companyId:String,amountMinor:Long,description:String) {
  require(amountMinor>0L&&description.isNotBlank());val w=economy.wallet(companyId)
  require(w.balanceMinor>=amountMinor){"Revenue must already be settled into the company wallet."}
  companyLedger+=CompanyLedgerEntry(nextLedgerId++,companyId,"REVENUE",amountMinor,description,elapsed)
 }
 fun payCompanyExpense(economy:EconomyMarketSystem,companyId:String,payeeId:String,amountMinor:Long,description:String) {
  require(amountMinor>0L&&description.isNotBlank());economy.transfer(companyId,payeeId,amountMinor)
  companyLedger+=CompanyLedgerEntry(nextLedgerId++,companyId,"EXPENSE",amountMinor,description,elapsed)
 }
 fun companyProfit(companyId:String):Long {
  val entries=companyLedger.filter{it.companyId==companyId}
  return entries.filter{it.kind=="REVENUE"}.sumOf{it.amountMinor}-entries.filter{it.kind=="EXPENSE"}.sumOf{it.amountMinor}
 }
 fun advance(deltaSeconds:Double) {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0.0..60.0);if(deltaSeconds==0.0)return
  elapsed+=deltaSeconds
  infrastructure.advance(deltaSeconds)
  loans.values.filter{it.active&&it.outstandingMinor>0L}.toList().forEach{loan->
   val exactInterest=loan.outstandingMinor.toDouble()*loan.annualRate*deltaSeconds/(365.0*24.0*3600.0)+loan.fractionalInterestMinor
   val interest=kotlin.math.floor(exactInterest).toLong()
   loans[loan.id]=loan.copy(accruedInterestMinor=Math.addExact(loan.accruedInterestMinor,interest),fractionalInterestMinor=exactInterest-interest.toDouble())
  }
  leases.values.filter{it.active}.toList().forEach{lease->
   val elapsedPeriod=lease.elapsedSeconds+deltaSeconds
   val property=properties[lease.propertyId]?:return@forEach
   val landlord=accounts.values.firstOrNull{it.ownerId==property.ownerId&&it.active}?:return@forEach
   val tenant=accounts.values.firstOrNull{it.ownerId==lease.tenantId&&it.active}?:return@forEach
   val periods=kotlin.math.floor(elapsedPeriod/lease.periodSeconds).toInt()
   if(periods>0) {
    val rent=Math.multiplyExact(lease.rentPerPeriodMinor,periods.toLong())
    if(tenant.balanceMinor>=rent) {
     accounts[tenant.id]=tenant.copy(balanceMinor=tenant.balanceMinor-rent)
     val fresh=accounts.getValue(landlord.id);accounts[landlord.id]=fresh.copy(balanceMinor=Math.addExact(fresh.balanceMinor,rent))
     record(tenant.id,landlord.id,rent,"RENT_PAYMENT")
     leases[lease.id]=lease.copy(elapsedSeconds=elapsedPeriod-periods*lease.periodSeconds)
    } else leases[lease.id]=lease.copy(elapsedSeconds=elapsedPeriod.coerceAtMost(lease.periodSeconds))
   } else leases[lease.id]=lease.copy(elapsedSeconds=elapsedPeriod)
  }
 }
 fun snapshot()=FinancePropertySnapshot(accounts=accounts.values.toList(),transactions=transactions.toList(),loans=loans.values.toList(),investments=investments.values.toList(),properties=properties.values.toList(),leases=leases.values.toList(),companyLedger=companyLedger.toList(),nextTransactionId=nextTransactionId,nextLedgerId=nextLedgerId,elapsedWorldSeconds=elapsed,infrastructure=infrastructure.snapshot())
}
