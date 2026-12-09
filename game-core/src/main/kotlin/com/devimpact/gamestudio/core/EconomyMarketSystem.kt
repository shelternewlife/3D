package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

@Serializable
data class EconomyGood(
    val id: String,
    val name: String,
    val basePriceMinor: Long,
    val minimumPriceMinor: Long = 1L,
    val maximumPriceMinor: Long = 1_000_000_000L,
    val priceVolatility: Double = 0.18,
    val category: String = "GENERAL"
) {
    init {
        require(id.isNotBlank() && id.length <= 80 && name.isNotBlank())
        require(basePriceMinor > 0 && minimumPriceMinor > 0 && maximumPriceMinor >= basePriceMinor)
        require(minimumPriceMinor <= basePriceMinor && priceVolatility.isFinite() && priceVolatility in 0.0..1.0)
        require(category.isNotBlank())
    }
}

@Serializable
data class EconomyWallet(
    val ownerId: String,
    val balanceMinor: Long = 0L,
    val lifetimeEarnedMinor: Long = 0L,
    val lifetimeSpentMinor: Long = 0L
) {
    init {
        require(ownerId.isNotBlank() && balanceMinor >= 0L && lifetimeEarnedMinor >= 0L && lifetimeSpentMinor >= 0L)
    }
}

@Serializable
data class EconomyInventory(val ownerId: String, val quantities: Map<String, Int> = emptyMap()) {
    init { require(ownerId.isNotBlank() && quantities.all { it.key.isNotBlank() && it.value > 0 }) }
}

@Serializable
data class EconomyMarketStock(
    val goodId: String, val quantity: Int, val targetQuantity: Int,
    val demandUnits: Long = 0L, val suppliedUnits: Long = 0L
) {
    init {
        require(goodId.isNotBlank() && quantity >= 0 && targetQuantity > 0)
        require(demandUnits >= 0L && suppliedUnits >= 0L)
    }
}

@Serializable
data class EconomyMarket(
    val id: String,
    val name: String,
    val sceneObjectId: String,
    val stock: List<EconomyMarketStock>,
    val treasuryMinor: Long,
    val buybackMultiplier: Double = 0.65,
    val taxRate: Double = 0.0,
    val unsettledRevenueMinor: Long = 0L
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && sceneObjectId.isNotBlank())
        require(stock.map { it.goodId }.distinct().size == stock.size)
        require(treasuryMinor >= 0L && unsettledRevenueMinor in 0L..treasuryMinor && buybackMultiplier.isFinite() && buybackMultiplier in 0.05..1.5)
        require(taxRate.isFinite() && taxRate in 0.0..0.3)
    }
}

@Serializable
data class EconomyTrade(
    val id: Long,
    val ownerId: String,
    val marketId: String,
    val goodId: String,
    val quantity: Int,
    val unitPriceMinor: Long,
    val taxMinor: Long,
    val totalMinor: Long,
    val side: String,
    val timeIndex: Long
) {
    init {
        require(id > 0L && ownerId.isNotBlank() && marketId.isNotBlank() && goodId.isNotBlank())
        require(quantity > 0 && unitPriceMinor > 0L && taxMinor >= 0L && totalMinor >= 0L)
        require(side == "BUY" || side == "SELL")
    }
}

@Serializable
data class EconomyMarketSnapshot(
    val goods: List<EconomyGood> = emptyList(),
    val wallets: List<EconomyWallet> = emptyList(),
    val inventories: List<EconomyInventory> = emptyList(),
    val markets: List<EconomyMarket> = emptyList(),
    val trades: List<EconomyTrade> = emptyList(),
    val nextTradeId: Long = 1L,
    val timeIndex: Long = 0L
) {
    init {
        require(goods.map { it.id }.distinct().size == goods.size)
        require(wallets.map { it.ownerId }.distinct().size == wallets.size)
        require(inventories.map { it.ownerId }.distinct().size == inventories.size)
        require(markets.map { it.id }.distinct().size == markets.size)
        require(nextTradeId > 0L && timeIndex >= 0L)
    }
}

data class EconomyTradeResult(
    val wallet: EconomyWallet,
    val inventory: EconomyInventory,
    val market: EconomyMarket,
    val trade: EconomyTrade
)

/**
 * General settlement economy: integer minor currency units, resident/business accounts,
 * physical inventories, market treasuries, taxed trades, buyback and supply/demand pricing.
 */
class EconomyMarketSystem(initial: EconomyMarketSnapshot = EconomyMarketSnapshot()) {
    private val goods = linkedMapOf<String, EconomyGood>().apply { initial.goods.forEach { put(it.id,it) } }
    private val wallets = linkedMapOf<String, EconomyWallet>().apply { initial.wallets.forEach { put(it.ownerId,it) } }
    private val inventories = linkedMapOf<String, EconomyInventory>().apply { initial.inventories.forEach { put(it.ownerId,it) } }
    private val markets = linkedMapOf<String, EconomyMarket>().apply { initial.markets.forEach { put(it.id,it) } }
    private val trades = initial.trades.toMutableList()
    private var nextTradeId = initial.nextTradeId
    private var timeIndex = initial.timeIndex

    fun defineGood(good: EconomyGood) {
        require(good.id !in goods)
        goods[good.id] = good
    }

    fun openWallet(ownerId: String, initialBalanceMinor: Long = 0L): EconomyWallet {
        require(ownerId.isNotBlank() && initialBalanceMinor >= 0L)
        require(ownerId !in wallets)
        return EconomyWallet(ownerId,initialBalanceMinor).also { wallets[ownerId]=it }
    }

    fun wallet(ownerId: String): EconomyWallet = wallets[ownerId] ?: EconomyWallet(ownerId)
    fun inventory(ownerId: String): EconomyInventory = inventories[ownerId] ?: EconomyInventory(ownerId)
    fun good(id: String): EconomyGood? = goods[id]
    fun market(id: String): EconomyMarket? = markets[id]
    fun markets(): List<EconomyMarket> = markets.values.toList()
    fun tradeHistory(ownerId: String? = null): List<EconomyTrade> =
        if(ownerId==null) trades.toList() else trades.filter { it.ownerId==ownerId }

    fun registerMarket(
        scene: GameObjectScene, id: String, name: String, sceneObjectId: String,
        initialStock: Map<String,Int>, targetStock: Map<String,Int> = initialStock,
        treasuryMinor: Long = 100_000L, buybackMultiplier: Double = 0.65, taxRate: Double = 0.0
    ): EconomyMarket {
        val obj=scene.find(sceneObjectId) ?: error("Market scene object not found.")
        require(obj.active && id !in markets && initialStock.isNotEmpty())
        require(initialStock.all { goods.containsKey(it.key) && it.value>=0 })
        require(targetStock.keys.containsAll(initialStock.keys) && targetStock.values.all { it>0 })
        val market=EconomyMarket(id,name,sceneObjectId,initialStock.map { EconomyMarketStock(it.key,it.value,targetStock.getValue(it.key)) },treasuryMinor,buybackMultiplier,taxRate)
        markets[id]=market
        return market
    }

    /** Current unit price in minor currency units; scarce stock raises prices and surplus lowers them. */
    fun quote(marketId: String, goodId: String): Long {
        val market=markets[marketId] ?: error("Market does not exist.")
        val good=goods[goodId] ?: error("Good does not exist.")
        val stock=market.stock.firstOrNull { it.goodId==goodId } ?: error("Market does not trade this good.")
        val scarcity=(stock.targetQuantity.toDouble()/max(1,stock.quantity)).coerceIn(0.25,4.0)
        val flowImbalance=(stock.demandUnits-stock.suppliedUnits).toDouble()/stock.targetQuantity
        val pressure=(1.0+good.priceVolatility*(scarcity-1.0)+
            good.priceVolatility*0.10*flowImbalance).coerceIn(0.25,4.0)
        return (good.basePriceMinor*pressure).toLong().coerceIn(good.minimumPriceMinor,good.maximumPriceMinor)
    }

    fun buy(scene: GameObjectScene, ownerId: String, marketId: String, goodId: String, quantity: Int, interactionRadius: Float = 4f, reputationMultiplier: Double = 1.0): EconomyTradeResult {
        require(quantity in 1..10000 && reputationMultiplier.isFinite() && reputationMultiplier in 0.75..1.25)
        val market=nearbyMarket(scene,marketId,ownerId,interactionRadius)
        val stock=market.stock.firstOrNull { it.goodId==goodId } ?: error("Market does not sell this good.")
        require(stock.quantity>=quantity) { "Market stock is insufficient." }
        val unit=(quote(marketId,goodId)*reputationMultiplier).toLong().coerceAtLeast(goods.getValue(goodId).minimumPriceMinor)
        val subtotal=Math.multiplyExact(unit,quantity.toLong())
        val tax=(subtotal*market.taxRate).toLong()
        val total=Math.addExact(subtotal,tax)
        val oldWallet=wallet(ownerId)
        require(oldWallet.balanceMinor>=total) { "Insufficient funds." }
        val oldInventory=inventory(ownerId)
        val oldCount=oldInventory.quantities[goodId] ?: 0
        val nextInventory=oldInventory.copy(quantities=oldInventory.quantities+(goodId to Math.addExact(oldCount,quantity)))
        val nextWallet=oldWallet.copy(balanceMinor=oldWallet.balanceMinor-total,lifetimeSpentMinor=Math.addExact(oldWallet.lifetimeSpentMinor,total))
        val nextMarket=market.copy(stock=market.stock.map {
            if(it.goodId==goodId) it.copy(quantity=it.quantity-quantity,
                demandUnits=Math.addExact(it.demandUnits,quantity.toLong())) else it
        }, treasuryMinor=Math.addExact(market.treasuryMinor,subtotal),
            unsettledRevenueMinor=Math.addExact(market.unsettledRevenueMinor,subtotal))
        val trade=EconomyTrade(nextTradeId++,ownerId,marketId,goodId,quantity,unit,tax,total,"BUY",timeIndex)
        inventories[ownerId]=nextInventory;wallets[ownerId]=nextWallet;markets[marketId]=nextMarket;trades+=trade
        return EconomyTradeResult(nextWallet,nextInventory,nextMarket,trade)
    }

    fun sell(scene: GameObjectScene, ownerId: String, marketId: String, goodId: String, quantity: Int, interactionRadius: Float = 4f, reputationMultiplier: Double = 1.0): EconomyTradeResult {
        require(quantity in 1..10000 && reputationMultiplier.isFinite() && reputationMultiplier in 0.75..1.25)
        val market=nearbyMarket(scene,marketId,ownerId,interactionRadius)
        val stock=market.stock.firstOrNull { it.goodId==goodId } ?: error("Market does not buy this good.")
        val oldInventory=inventory(ownerId)
        require((oldInventory.quantities[goodId] ?: 0)>=quantity) { "Insufficient goods in inventory." }
        val unit=(quote(marketId,goodId)*market.buybackMultiplier*reputationMultiplier).toLong().coerceAtLeast(goods.getValue(goodId).minimumPriceMinor)
        val subtotal=Math.multiplyExact(unit,quantity.toLong())
        val tax=(subtotal*market.taxRate).toLong()
        val payout=subtotal-tax
        require(market.treasuryMinor-market.unsettledRevenueMinor>=payout) { "Market available cash cannot cover this purchase after reserving unsettled store revenue." }
        val remaining=oldInventory.quantities.getValue(goodId)-quantity
        val nextItems=if(remaining==0)oldInventory.quantities-goodId else oldInventory.quantities+(goodId to remaining)
        val nextInventory=oldInventory.copy(quantities=nextItems)
        val oldWallet=wallet(ownerId)
        val nextWallet=oldWallet.copy(balanceMinor=Math.addExact(oldWallet.balanceMinor,payout),lifetimeEarnedMinor=Math.addExact(oldWallet.lifetimeEarnedMinor,payout))
        val nextMarket=market.copy(stock=market.stock.map {
            if(it.goodId==goodId) it.copy(quantity=Math.addExact(it.quantity,quantity),
                suppliedUnits=Math.addExact(it.suppliedUnits,quantity.toLong())) else it
        }, treasuryMinor=market.treasuryMinor-payout)
        val trade=EconomyTrade(nextTradeId++,ownerId,marketId,goodId,quantity,unit,tax,payout,"SELL",timeIndex)
        inventories[ownerId]=nextInventory;wallets[ownerId]=nextWallet;markets[marketId]=nextMarket;trades+=trade
        return EconomyTradeResult(nextWallet,nextInventory,nextMarket,trade)
    }

    /**
     * Purchase goods directly into the resident's real gathering inventory.
     * EconomyGood.id must match the gathered item id (for example, "wood" or "stone").
     */
    fun buyGathered(
        scene: GameObjectScene, gathering: ResourceGatheringSystem, ownerId: String,
        marketId: String, goodId: String, quantity: Int, interactionRadius: Float = 4f
    ): EconomyTradeResult {
        require(quantity in 1..10000)
        val market = nearbyMarket(scene, marketId, ownerId, interactionRadius)
        val stock = market.stock.firstOrNull { it.goodId == goodId } ?: error("Market does not sell this good.")
        require(stock.quantity >= quantity) { "Market stock is insufficient." }
        val unit = quote(marketId, goodId)
        val subtotal = Math.multiplyExact(unit, quantity.toLong())
        val tax = (subtotal * market.taxRate).toLong()
        val total = Math.addExact(subtotal, tax)
        val oldWallet = wallet(ownerId)
        require(oldWallet.balanceMinor >= total) { "Insufficient funds." }
        val gathered = gathering.addItems(ownerId, mapOf(goodId to quantity))
        val nextInventory = EconomyInventory(ownerId, gathered.items)
        val nextWallet = oldWallet.copy(
            balanceMinor = oldWallet.balanceMinor - total,
            lifetimeSpentMinor = Math.addExact(oldWallet.lifetimeSpentMinor, total)
        )
        val nextMarket = market.copy(
            stock = market.stock.map { if (it.goodId == goodId) it.copy(
                quantity = it.quantity - quantity, demandUnits = Math.addExact(it.demandUnits, quantity.toLong())
            ) else it },
            treasuryMinor = Math.addExact(market.treasuryMinor, subtotal),
            unsettledRevenueMinor = Math.addExact(market.unsettledRevenueMinor, subtotal)
        )
        val trade = EconomyTrade(nextTradeId++, ownerId, marketId, goodId, quantity, unit, tax, total, "BUY", timeIndex)
        wallets[ownerId] = nextWallet
        markets[marketId] = nextMarket
        inventories[ownerId] = nextInventory
        trades += trade
        return EconomyTradeResult(nextWallet, nextInventory, nextMarket, trade)
    }

    /** Sell gathered resources from the actual harvesting inventory into a funded market. */
    fun sellGathered(
        scene: GameObjectScene, gathering: ResourceGatheringSystem, ownerId: String,
        marketId: String, goodId: String, quantity: Int, interactionRadius: Float = 4f
    ): EconomyTradeResult {
        require(quantity in 1..10000)
        val market = nearbyMarket(scene, marketId, ownerId, interactionRadius)
        require(market.stock.any { it.goodId == goodId }) { "Market does not buy this good." }
        val oldGathered = gathering.inventory(ownerId)
        require((oldGathered.items[goodId] ?: 0) >= quantity) { "Insufficient gathered goods." }
        val unit = (quote(marketId, goodId) * market.buybackMultiplier)
            .toLong().coerceAtLeast(goods.getValue(goodId).minimumPriceMinor)
        val subtotal = Math.multiplyExact(unit, quantity.toLong())
        val tax = (subtotal * market.taxRate).toLong()
        val payout = subtotal - tax
        require(market.treasuryMinor - market.unsettledRevenueMinor >= payout) { "Market available cash cannot cover this purchase after reserving unsettled store revenue." }
        val oldWallet = wallet(ownerId)
        val nextWallet = oldWallet.copy(
            balanceMinor = Math.addExact(oldWallet.balanceMinor, payout),
            lifetimeEarnedMinor = Math.addExact(oldWallet.lifetimeEarnedMinor, payout)
        )
        val gathered = gathering.removeItems(ownerId, mapOf(goodId to quantity))
        val nextInventory = EconomyInventory(ownerId, gathered.items)
        val nextMarket = market.copy(
            stock = market.stock.map { if (it.goodId == goodId) it.copy(
                quantity = Math.addExact(it.quantity, quantity),
                suppliedUnits = Math.addExact(it.suppliedUnits, quantity.toLong())
            ) else it },
            treasuryMinor = market.treasuryMinor - payout
        )
        val trade = EconomyTrade(nextTradeId++, ownerId, marketId, goodId, quantity, unit, tax, payout, "SELL", timeIndex)
        wallets[ownerId] = nextWallet
        markets[marketId] = nextMarket
        inventories[ownerId] = nextInventory
        trades += trade
        return EconomyTradeResult(nextWallet, nextInventory, nextMarket, trade)
    }

    /** Settle customer sales from a market till into the owning company's wallet. */
    fun collectMarketRevenue(marketId: String, recipientId: String, amountMinor: Long): Pair<EconomyMarket, EconomyWallet> {
        require(recipientId.isNotBlank() && amountMinor > 0L)
        val market = markets[marketId] ?: error("Market does not exist.")
        require(market.unsettledRevenueMinor >= amountMinor) { "Not enough unsettled store revenue." }
        val oldWallet = wallet(recipientId)
        val nextWallet = oldWallet.copy(
            balanceMinor = Math.addExact(oldWallet.balanceMinor, amountMinor),
            lifetimeEarnedMinor = Math.addExact(oldWallet.lifetimeEarnedMinor, amountMinor)
        )
        val nextMarket = market.copy(
            treasuryMinor = market.treasuryMinor - amountMinor,
            unsettledRevenueMinor = market.unsettledRevenueMinor - amountMinor
        )
        wallets[recipientId] = nextWallet
        markets[marketId] = nextMarket
        return nextMarket to nextWallet
    }

    /** Pay wages, pensions or contracts from a funded payer account to a recipient. */
    fun transfer(payerId: String, recipientId: String, amountMinor: Long): Pair<EconomyWallet,EconomyWallet> {
        require(payerId.isNotBlank() && recipientId.isNotBlank() && payerId!=recipientId && amountMinor>0L)
        val payer=wallet(payerId);require(payer.balanceMinor>=amountMinor) { "Payer has insufficient funds." }
        val recipient=wallet(recipientId)
        val nextPayer=payer.copy(balanceMinor=payer.balanceMinor-amountMinor,lifetimeSpentMinor=Math.addExact(payer.lifetimeSpentMinor,amountMinor))
        val nextRecipient=recipient.copy(balanceMinor=Math.addExact(recipient.balanceMinor,amountMinor),lifetimeEarnedMinor=Math.addExact(recipient.lifetimeEarnedMinor,amountMinor))
        wallets[payerId]=nextPayer;wallets[recipientId]=nextRecipient
        return nextPayer to nextRecipient
    }

    /** Advance economic time; market restocking is explicit and bounded by supplied deliveries. */
    fun deliverStock(marketId: String, goodId: String, quantity: Int) {
        require(quantity>0)
        val market=markets[marketId] ?: error("Market does not exist.")
        require(goodId in goods)
        val old=market.stock.firstOrNull { it.goodId==goodId }
        val stock=if(old==null)market.stock+EconomyMarketStock(goodId,quantity,quantity,suppliedUnits=quantity.toLong())
            else market.stock.map { if(it.goodId==goodId)it.copy(
                quantity=Math.addExact(it.quantity,quantity),
                suppliedUnits=Math.addExact(it.suppliedUnits,quantity.toLong())
            )else it }
        markets[marketId]=market.copy(stock=stock)
    }

    fun advance(periods: Int = 1) {
        require(periods in 0..100000)
        if (periods == 0) return
        markets.keys.toList().forEach { marketId ->
            val market = markets.getValue(marketId)
            markets[marketId] = market.copy(
                stock = market.stock.map { it.copy(demandUnits = 0L, suppliedUnits = 0L) }
            )
        }
        timeIndex=Math.addExact(timeIndex,periods.toLong())
    }

    /** Atomic cash movements used by the bank simulation. */
    fun debitWallet(ownerId:String,amountMinor:Long):EconomyWallet {
        require(ownerId.isNotBlank()&&amountMinor>0L)
        val old=wallet(ownerId);require(old.balanceMinor>=amountMinor) { "Insufficient wallet funds." }
        return old.copy(balanceMinor=old.balanceMinor-amountMinor,lifetimeSpentMinor=Math.addExact(old.lifetimeSpentMinor,amountMinor)).also { wallets[ownerId]=it }
    }
    fun creditWallet(ownerId:String,amountMinor:Long):EconomyWallet {
        require(ownerId.isNotBlank()&&amountMinor>0L)
        val old=wallet(ownerId)
        return old.copy(balanceMinor=Math.addExact(old.balanceMinor,amountMinor),lifetimeEarnedMinor=Math.addExact(old.lifetimeEarnedMinor,amountMinor)).also { wallets[ownerId]=it }
    }
    fun snapshot()=EconomyMarketSnapshot(goods.values.toList(),wallets.values.toList(),inventories.values.toList(),
        markets.values.toList(),trades.toList(),nextTradeId,timeIndex)

    private fun nearbyMarket(scene:GameObjectScene,marketId:String,ownerId:String,radius:Float):EconomyMarket {
        require(radius.isFinite() && radius>0f)
        require(ownerId.isNotBlank())
        val market=markets[marketId] ?: error("Market does not exist.")
        val character=scene.find(ownerId) ?: error("Trading character does not exist.")
        require(character.active && character.type==GameObjectType.CHARACTER && character.character!=null)
        val shop=scene.find(market.sceneObjectId) ?: error("Market scene object is missing.")
        require(shop.active)
        val a=character.transform.position;val b=shop.transform.position
        require((a.x-b.x)*(a.x-b.x)+(a.y-b.y)*(a.y-b.y)+(a.z-b.z)*(a.z-b.z)<=radius*radius) {
            "Character must be near the market."
        }
        return market
    }
}
