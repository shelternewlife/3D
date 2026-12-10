package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.math.sqrt
import kotlin.random.Random

@Serializable enum class WorldEventTrigger { RANDOM, TIME_WINDOW, LOCATION, PLAYER_BEHAVIOR, GLOBAL }
@Serializable data class WorldEventDefinition(
 val eventId:String,val title:String,val trigger:WorldEventTrigger,val payload:String,
 val weight:Int=1,val cooldownMillis:Long=0L,val oncePerPlayer:Boolean=false,
 val startMillis:Long?=null,val endMillis:Long?=null,
 val centerX:Double?=null,val centerY:Double?=null,val centerZ:Double?=null,val radius:Double?=null,
 val requiredBehavior:String?=null,val minimumBehaviorCount:Long=1L,val globalKey:String?=null
) {
 init {
  require(eventId.isNotBlank()&&title.isNotBlank()&&payload.isNotBlank()&&weight in 1..10000&&cooldownMillis>=0L&&minimumBehaviorCount>0L)
  require((startMillis==null)==(endMillis==null))
  require(startMillis==null||(startMillis>=0L&&endMillis!!>=startMillis))
  require(listOf(centerX,centerY,centerZ,radius).all{it==null}||(listOf(centerX,centerY,centerZ,radius).all{it!=null}&&radius!!>0.0))
  require(requiredBehavior==null||requiredBehavior.isNotBlank())
  require(globalKey==null||globalKey.isNotBlank())
  when(trigger) {
   WorldEventTrigger.TIME_WINDOW->require(startMillis!=null)
   WorldEventTrigger.LOCATION->require(centerX!=null)
   WorldEventTrigger.PLAYER_BEHAVIOR->require(requiredBehavior!=null)
   WorldEventTrigger.GLOBAL->require(globalKey!=null)
   else->Unit
  }
 }
}
@Serializable data class WorldEventOccurrence(val occurrenceId:Long,val eventId:String,val playerId:String?,val firedAtMillis:Long,val payload:String,val globalKey:String?=null) {
 init { require(occurrenceId>0L&&eventId.isNotBlank()&&firedAtMillis>=0L&&payload.isNotBlank()) }
}
@Serializable data class WorldEventPlayerState(val playerId:String,val behaviorCounts:Map<String,Long> = emptyMap(),val lastFiredMillis:Map<String,Long> = emptyMap(),val firedOnce:Set<String> = emptySet())
@Serializable data class WorldEventSnapshot(val definitions:List<WorldEventDefinition> = emptyList(),val occurrences:List<WorldEventOccurrence> = emptyList(),val players:List<WorldEventPlayerState> = emptyList(),val globalKeys:Set<String> = emptySet(),val nextOccurrenceId:Long=1L) {
 init { require(definitions.map{it.eventId}.distinct().size==definitions.size&&nextOccurrenceId>0L) }
}
data class WorldEventContext(val playerId:String?,val nowMillis:Long,val x:Double?=null,val y:Double?=null,val z:Double?=null,val globalKey:String?=null)
class WorldEventRuntime(initial:WorldEventSnapshot=WorldEventSnapshot(),private val random:Random=Random.Default) {
 private val definitions=initial.definitions.associateBy{it.eventId}.toMutableMap()
 private val occurrences=initial.occurrences.toMutableList()
 private val players=initial.players.associateBy{it.playerId}.toMutableMap()
 private val globalKeys=initial.globalKeys.toMutableSet()
 private var nextId=initial.nextOccurrenceId
 @Synchronized fun snapshot()=WorldEventSnapshot(definitions.values.toList(),occurrences.toList(),players.values.toList(),globalKeys.toSet(),nextId)
 @Synchronized fun register(definition:WorldEventDefinition){require(definition.eventId !in definitions);definitions[definition.eventId]=definition}
 @Synchronized fun remove(eventId:String)=definitions.remove(eventId)!=null
 @Synchronized fun recordBehavior(playerId:String,behavior:String,count:Long=1L) {
  require(playerId.isNotBlank()&&behavior.isNotBlank()&&count>0L)
  val state=players[playerId]?:WorldEventPlayerState(playerId)
  players[playerId]=state.copy(behaviorCounts=state.behaviorCounts+(behavior to Math.addExact(state.behaviorCounts[behavior]?:0L,count)))
 }
 @Synchronized fun evaluate(context:WorldEventContext):List<WorldEventOccurrence> {
  require(context.nowMillis>=0L&&(context.playerId==null||context.playerId.isNotBlank()))
  return definitions.values.filter{it.trigger!=WorldEventTrigger.RANDOM||random.nextInt(10000)<it.weight}
   .filter{matches(it,context)}.filter{eligible(it,context)}.map{fire(it,context)}
 }
 @Synchronized fun fireGlobal(globalKey:String,nowMillis:Long):List<WorldEventOccurrence> {
  require(globalKey.isNotBlank()&&nowMillis>=0L)
  return evaluate(WorldEventContext(null,nowMillis,globalKey=globalKey))
 }
 @Synchronized fun history(playerId:String?=null,limit:Int=500):List<WorldEventOccurrence> {
  require(limit in 1..5000);return occurrences.filter{playerId==null||it.playerId==playerId}.takeLast(limit)
 }
 private fun matches(d:WorldEventDefinition,c:WorldEventContext):Boolean=when(d.trigger) {
  WorldEventTrigger.RANDOM->true
  WorldEventTrigger.TIME_WINDOW->c.nowMillis in d.startMillis!!..d.endMillis!!
  WorldEventTrigger.LOCATION->{val x=c.x;val y=c.y;val z=c.z;x!=null&&y!=null&&z!=null&&sqrt((x-d.centerX!!)*(x-d.centerX)+(y-d.centerY!!)*(y-d.centerY)+(z-d.centerZ!!)*(z-d.centerZ))<=d.radius!!}
  WorldEventTrigger.PLAYER_BEHAVIOR->((c.playerId?.let{players[it]?.behaviorCounts?.get(d.requiredBehavior)}?:0L)>=d.minimumBehaviorCount)
  WorldEventTrigger.GLOBAL->c.globalKey==d.globalKey
 }
 private fun eligible(d:WorldEventDefinition,c:WorldEventContext):Boolean {
  if(d.trigger==WorldEventTrigger.GLOBAL&&d.globalKey in globalKeys)return false
  val state=c.playerId?.let{players[it]}
  if(d.oncePerPlayer&&state?.firedOnce?.contains(d.eventId)==true)return false
  val last=state?.lastFiredMillis?.get(d.eventId)
  return last==null||c.nowMillis-last>=d.cooldownMillis
 }
 private fun fire(d:WorldEventDefinition,c:WorldEventContext):WorldEventOccurrence {
  val occurrence=WorldEventOccurrence(nextId++,d.eventId,c.playerId,c.nowMillis,d.payload,d.globalKey);occurrences+=occurrence
  if(d.trigger==WorldEventTrigger.GLOBAL)globalKeys+=d.globalKey!!
  c.playerId?.let{playerId->val state=players[playerId]?:WorldEventPlayerState(playerId);players[playerId]=state.copy(lastFiredMillis=state.lastFiredMillis+(d.eventId to c.nowMillis),firedOnce=if(d.oncePerPlayer)state.firedOnce+d.eventId else state.firedOnce)}
  return occurrence
 }
}

@Serializable enum class StoreCurrency { SOFT, PREMIUM }
@Serializable enum class StoreProductKind { CONSUMABLE, NON_CONSUMABLE, CURRENCY }
@Serializable data class StoreProduct(val productId:String,val title:String,val kind:StoreProductKind,val priceMinor:Long,val currency:StoreCurrency?=null,val currencyAmount:Long=0L,val grantsItemId:String?=null,val grantsQuantity:Int=0,val platformProductId:String?=null) {
 init { require(productId.isNotBlank()&&title.isNotBlank()&&priceMinor>=0L&&currencyAmount>=0L&&grantsQuantity>=0);if(kind==StoreProductKind.CURRENCY)require(currency!=null&&currencyAmount>0L);if(grantsItemId!=null)require(grantsItemId.isNotBlank()&&grantsQuantity>0);require(platformProductId==null||platformProductId.isNotBlank()) }
}
@Serializable data class PlayerCurrencyBalance(val playerId:String,val soft:Long=0L,val premium:Long=0L) { init { require(playerId.isNotBlank()&&soft>=0L&&premium>=0L) } }
@Serializable enum class CommerceTransactionStatus { GRANTED, REJECTED }
@Serializable data class CommerceTransaction(val transactionId:String,val playerId:String,val productId:String,val status:CommerceTransactionStatus,val createdAtMillis:Long,val paidAmountMinor:Long=0L,val storeOrderId:String?=null,val receiptDigest:String?=null,val currencyGranted:Long=0L,val itemGrantedId:String?=null,val itemGrantedQuantity:Int=0) {
 init { require(transactionId.isNotBlank()&&playerId.isNotBlank()&&productId.isNotBlank()&&createdAtMillis>=0L&&paidAmountMinor>=0L&&currencyGranted>=0L&&itemGrantedQuantity>=0) }
}
@Serializable data class PlayerSpendRecord(val transactionId:String,val playerId:String,val productId:String,val amountMinor:Long,val currencyCode:String,val spentAtMillis:Long) {
 init { require(transactionId.isNotBlank()&&playerId.isNotBlank()&&productId.isNotBlank()&&amountMinor>=0L&&currencyCode.isNotBlank()&&spentAtMillis>=0L) }
}
@Serializable data class CommerceSnapshot(val products:List<StoreProduct> = emptyList(),val balances:List<PlayerCurrencyBalance> = emptyList(),val transactions:List<CommerceTransaction> = emptyList(),val spendRecords:List<PlayerSpendRecord> = emptyList(),val ownedNonConsumables:Map<String,Set<String>> = emptyMap(),val inventory:Map<String,Map<String,Int>> = emptyMap(),val freeGrantTimes:Map<String,Long> = emptyMap()) {
 init { require(products.map{it.productId}.distinct().size==products.size&&balances.map{it.playerId}.distinct().size==balances.size&&transactions.map{it.transactionId}.distinct().size==transactions.size) }
}
data class VerifiedStoreReceipt(val valid:Boolean,val playerId:String,val productId:String,val orderId:String,val purchasedAtMillis:Long,val paidAmountMinor:Long,val currencyCode:String)
interface StoreReceiptVerifier {
 /** Verify signature, product, account ownership, order state and refunds against the platform store using a trusted backend. */
 fun verify(playerId:String,product:StoreProduct,receipt:String):VerifiedStoreReceipt
}
data class CommercePurchaseResult(val transaction:CommerceTransaction,val balance:PlayerCurrencyBalance)
class PlayerCommerceRuntime(initial:CommerceSnapshot=CommerceSnapshot()) {
 private val products=initial.products.associateBy{it.productId}.toMutableMap()
 private val balances=initial.balances.associateBy{it.playerId}.toMutableMap()
 private val transactions=initial.transactions.associateBy{it.transactionId}.toMutableMap()
 private val spend=initial.spendRecords.toMutableList()
 private val owned=initial.ownedNonConsumables.mapValues{it.value.toMutableSet()}.toMutableMap()
 private val inventory=initial.inventory.mapValues{it.value.toMutableMap()}.toMutableMap()
 private val freeGrantTimes=initial.freeGrantTimes.toMutableMap()
 @Synchronized fun snapshot()=CommerceSnapshot(products.values.toList(),balances.values.toList(),transactions.values.toList(),spend.toList(),owned.mapValues{it.value.toSet()},inventory.mapValues{it.value.toMap()},freeGrantTimes.toMap())
 @Synchronized fun registerProduct(product:StoreProduct){require(product.productId !in products);products[product.productId]=product}
 @Synchronized fun products()=products.values.toList()
 @Synchronized fun balance(playerId:String)=balances[playerId]?:PlayerCurrencyBalance(playerId)
 @Synchronized fun grantFreeCurrency(playerId:String,currency:StoreCurrency,amount:Long,nowMillis:Long,cooldownMillis:Long,grantKey:String):PlayerCurrencyBalance {
  require(playerId.isNotBlank()&&amount>0L&&nowMillis>=0L&&cooldownMillis>=0L&&grantKey.isNotBlank())
  val key="\$playerId:\$grantKey";val last=freeGrantTimes[key]
  require(last==null||nowMillis-last>=cooldownMillis){"Free currency grant is on cooldown."}
  val old=balance(playerId);val next=when(currency){StoreCurrency.SOFT->old.copy(soft=Math.addExact(old.soft,amount));StoreCurrency.PREMIUM->old.copy(premium=Math.addExact(old.premium,amount))}
  balances[playerId]=next;freeGrantTimes[key]=nowMillis;return next
 }
 @Synchronized fun purchaseWithCurrency(playerId:String,productId:String,quantity:Int,nowMillis:Long):CommercePurchaseResult {
  require(playerId.isNotBlank()&&quantity in 1..1000&&nowMillis>=0L)
  val product=products[productId]?:error("Unknown store product.");require(product.kind!=StoreProductKind.CURRENCY){"Currency packs must be purchased and verified by the platform store."}
  if(product.kind==StoreProductKind.NON_CONSUMABLE)require(productId !in (owned[playerId]?:emptySet<String>())){"This product is already owned."}
  val total=Math.multiplyExact(product.priceMinor,quantity.toLong());val old=balance(playerId);require(old.soft>=total){"Insufficient free currency."}
  val txId="virtual:\$playerId:\$productId:\$nowMillis:\${transactions.size}";require(txId !in transactions)
  val next=old.copy(soft=old.soft-total)
  if(product.kind==StoreProductKind.NON_CONSUMABLE)owned.getOrPut(playerId){mutableSetOf()}.add(productId)
  if(product.grantsItemId!=null)inventory.getOrPut(playerId){mutableMapOf()}[product.grantsItemId]=Math.addExact(inventory[playerId]?.get(product.grantsItemId)?:0,Math.multiplyExact(product.grantsQuantity,quantity))
  val tx=CommerceTransaction(txId,playerId,productId,CommerceTransactionStatus.GRANTED,nowMillis,itemGrantedId=product.grantsItemId,itemGrantedQuantity=product.grantsQuantity*quantity)
  balances[playerId]=next;transactions[txId]=tx;spend+=PlayerSpendRecord(txId,playerId,productId,total,"SOFT",nowMillis)
  return CommercePurchaseResult(tx,next)
 }
 @Synchronized fun verifyAndGrantStorePurchase(playerId:String,productId:String,receipt:String,verifier:StoreReceiptVerifier):CommercePurchaseResult {
  require(playerId.isNotBlank()&&receipt.isNotBlank());val product=products[productId]?:error("Unknown store product.")
  val verified=verifier.verify(playerId,product,receipt)
  require(verified.valid&&verified.playerId==playerId&&verified.productId==productId&&verified.orderId.isNotBlank()&&verified.purchasedAtMillis>=0L&&verified.paidAmountMinor>=0L&&verified.currencyCode.isNotBlank()){"Store receipt verification failed."}
  val transactionId="store:\${verified.orderId}";val existing=transactions[transactionId]
  if(existing!=null){require(existing.playerId==playerId&&existing.productId==productId){"Store order already belongs to another account or product."};return CommercePurchaseResult(existing,balance(playerId))}
  require(product.kind!=StoreProductKind.NON_CONSUMABLE||productId !in (owned[playerId]?:emptySet<String>())){"Non-consumable product is already owned."}
  val old=balance(playerId);val next=if(product.kind==StoreProductKind.CURRENCY)when(product.currency!!){StoreCurrency.SOFT->old.copy(soft=Math.addExact(old.soft,product.currencyAmount));StoreCurrency.PREMIUM->old.copy(premium=Math.addExact(old.premium,product.currencyAmount))}else old
  if(product.kind==StoreProductKind.NON_CONSUMABLE)owned.getOrPut(playerId){mutableSetOf()}.add(productId)
  if(product.grantsItemId!=null)inventory.getOrPut(playerId){mutableMapOf()}[product.grantsItemId]=Math.addExact(inventory[playerId]?.get(product.grantsItemId)?:0,product.grantsQuantity)
  val tx=CommerceTransaction(transactionId,playerId,productId,CommerceTransactionStatus.GRANTED,verified.purchasedAtMillis,verified.paidAmountMinor,verified.orderId,receipt.hashCode().toUInt().toString(16),if(product.kind==StoreProductKind.CURRENCY)product.currencyAmount else 0L,product.grantsItemId,product.grantsQuantity)
  balances[playerId]=next;transactions[transactionId]=tx;spend+=PlayerSpendRecord(transactionId,playerId,productId,verified.paidAmountMinor,verified.currencyCode,verified.purchasedAtMillis)
  return CommercePurchaseResult(tx,next)
 }
 @Synchronized fun restorePurchases(playerId:String,receipts:List<Pair<String,String>>,verifier:StoreReceiptVerifier):List<CommercePurchaseResult> {
  require(playerId.isNotBlank())
  return receipts.mapNotNull{(productId,receipt)->val product=products[productId]?:return@mapNotNull null;if(product.kind==StoreProductKind.CONSUMABLE)return@mapNotNull null
   val verified=verifier.verify(playerId,product,receipt)
   if(!verified.valid||verified.playerId!=playerId||verified.productId!=productId||verified.orderId.isBlank())return@mapNotNull null
   val txId="store:\${verified.orderId}"
   if(txId in transactions){val old=transactions.getValue(txId);require(old.playerId==playerId&&old.productId==productId);return@mapNotNull CommercePurchaseResult(old,balance(playerId))}
   verifyAndGrantStorePurchase(playerId,productId,receipt,verifier)
  }
 }
 @Synchronized fun hasEntitlement(playerId:String,productId:String)=productId in (owned[playerId]?:emptySet<String>())
 @Synchronized fun itemCount(playerId:String,itemId:String)=inventory[playerId]?.get(itemId)?:0
 @Synchronized fun transactionHistory(playerId:String)=transactions.values.filter{it.playerId==playerId}.sortedBy{it.createdAtMillis}
 @Synchronized fun spendingHistory(playerId:String)=spend.filter{it.playerId==playerId}.sortedBy{it.spentAtMillis}
 @Synchronized fun totalSpent(playerId:String,currencyCode:String):Long=spendingHistory(playerId).filter{it.currencyCode==currencyCode}.fold(0L){sum,r->Math.addExact(sum,r.amountMinor)}
 @Synchronized fun refundOrRevoke(orderId:String):Boolean {
  val id="store:\$orderId";val tx=transactions[id]?:return false;if(tx.status==CommerceTransactionStatus.REJECTED)return false
  transactions[id]=tx.copy(status=CommerceTransactionStatus.REJECTED)
  if(tx.itemGrantedId!=null){val items=inventory[tx.playerId]?:mutableMapOf();val remaining=(items[tx.itemGrantedId]?:0)-tx.itemGrantedQuantity;if(remaining<=0)items.remove(tx.itemGrantedId)else items[tx.itemGrantedId]=remaining}
  if(tx.currencyGranted>0L){val b=balance(tx.playerId);val product=products[tx.productId]!!;balances[tx.playerId]=when(product.currency!!){StoreCurrency.SOFT->b.copy(soft=(b.soft-tx.currencyGranted).coerceAtLeast(0L));StoreCurrency.PREMIUM->b.copy(premium=(b.premium-tx.currencyGranted).coerceAtLeast(0L))}}
  owned[tx.playerId]?.remove(tx.productId);return true
 }
 companion object {
  fun encode(snapshot:CommerceSnapshot)=Json.encodeToString(snapshot)
  fun decode(value:String)=Json.decodeFromString<CommerceSnapshot>(value)
 }
}
