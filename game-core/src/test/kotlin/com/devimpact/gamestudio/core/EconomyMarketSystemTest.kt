package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class EconomyMarketSystemTest {
    private fun fixture(): Triple<GameObjectScene,EconomyMarketSystem,String> {
        val scene=GameObjectScene()
        val person=scene.create(GameObjectType.CHARACTER,"Resident")
        person.character=CharacterComponent()
        val marketObject=scene.create(GameObjectType.CUBE,"Town market")
        val economy=EconomyMarketSystem()
        economy.defineGood(EconomyGood("grain","Grain",100L,priceVolatility=0.4))
        economy.defineGood(EconomyGood("wood","Wood",250L))
        economy.openWallet(person.id,20_000L)
        economy.registerMarket(scene,"town","Town Market",marketObject.id,mapOf("grain" to 20,"wood" to 5),mapOf("grain" to 20,"wood" to 10),50_000L,0.5,0.05)
        return Triple(scene,economy,person.id)
    }

    @Test fun buyingDebitsWalletAddsGoodsAndReducesPhysicalStock() {
        val (scene,economy,person)=fixture()
        val result=economy.buy(scene,person,"town","grain",3)
        assertEquals(17,economy.inventory(person).quantities["grain"])
        assertTrue(result.wallet.balanceMinor<20_000L)
        assertEquals(17,result.market.stock.first { it.goodId=="grain" }.quantity)
        assertEquals("BUY",result.trade.side)
    }

    @Test fun sellingConsumesInventoryPaysResidentAndFundsAreLimitedByTreasury() {
        val (scene,economy,person)=fixture()
        economy.buy(scene,person,"town","wood",2)
        val before=economy.wallet(person).balanceMinor
        val sold=economy.sell(scene,person,"town","wood",1)
        assertTrue(sold.wallet.balanceMinor>before)
        assertEquals(1,sold.inventory.quantities["wood"])
        assertEquals("SELL",sold.trade.side)
    }

    @Test fun scarcityChangesMarketPriceAndTradesAreRecorded() {
        val (scene,economy,person)=fixture()
        val normal=economy.quote("town","wood")
        economy.buy(scene,person,"town","wood",4)
        val scarce=economy.quote("town","wood")
        assertTrue(scarce>normal)
        assertEquals(1,economy.tradeHistory(person).size)
    }

    @Test fun demandAndSupplyFlowsIndependentlyMovePricesAndAreSaved() {
        val (scene,economy,person)=fixture()
        val initial=economy.quote("town","grain")
        economy.buy(scene,person,"town","grain",2)
        val demandPrice=economy.quote("town","grain")
        assertTrue("Buying increases demand pressure",demandPrice>initial)
        assertEquals(2L,economy.market("town")!!.stock.first { it.goodId=="grain" }.demandUnits)
        val saved=economy.snapshot()
        assertEquals(saved,EconomyMarketSystem(saved).snapshot())
        economy.deliverStock("town","grain",10)
        assertTrue("Deliveries reduce scarcity and supply pressure",economy.quote("town","grain")<demandPrice)
        assertEquals(10L,economy.market("town")!!.stock.first { it.goodId=="grain" }.suppliedUnits)
        economy.advance()
        val closed=economy.market("town")!!.stock.first { it.goodId=="grain" }
        assertEquals(0L,closed.demandUnits)
        assertEquals(0L,closed.suppliedUnits)
    }

    @Test fun sellingAddsSupplyFlowAndReducesPricePressure() {
        val (scene,economy,person)=fixture()
        economy.buy(scene,person,"town","wood",3)
        val elevated=economy.quote("town","wood")
        economy.sell(scene,person,"town","wood",2)
        assertEquals(2L,economy.market("town")!!.stock.first { it.goodId=="wood" }.suppliedUnits)
        assertTrue(economy.quote("town","wood")<elevated)
    }

    @Test fun storeRevenueCanBeCollectedOnlyOnceByItsCompanyWallet() {
        val (scene,economy,person)=fixture()
        val bought=economy.buy(scene,person,"town","grain",2)
        val revenue=bought.trade.totalMinor-bought.trade.taxMinor
        val (market,companyWallet)=economy.collectMarketRevenue("town","company-town",revenue)
        assertEquals(revenue,companyWallet.balanceMinor)
        assertEquals(0L,market.unsettledRevenueMinor)
        assertThrows(IllegalArgumentException::class.java) { economy.collectMarketRevenue("town","company-town",revenue) }
    }

    @Test fun marketPurchasesAndSalesUseTheRealGatheringInventory() {
        val (scene,economy,person)=fixture()
        val gathering=ResourceGatheringSystem()
        val bought=economy.buyGathered(scene,gathering,person,"town","wood",2)
        assertEquals(2,gathering.inventory(person).items["wood"])
        assertEquals(2,bought.inventory.quantities["wood"])
        assertEquals(3,bought.market.stock.first { it.goodId=="wood" }.quantity)

        val before=economy.wallet(person).balanceMinor
        val sold=economy.sellGathered(scene,gathering,person,"town","wood",1)
        assertEquals(1,gathering.inventory(person).items["wood"])
        assertEquals(1,sold.inventory.quantities["wood"])
        assertTrue(sold.wallet.balanceMinor>before)
        assertEquals("SELL",sold.trade.side)
        assertEquals(2,economy.tradeHistory(person).size)
    }

    @Test fun failedGatheredSaleDoesNotChangeInventoryOrWallet() {
        val (scene,economy,person)=fixture()
        val gathering=ResourceGatheringSystem()
        gathering.addItems(person,mapOf("wood" to 1))
        val beforeWallet=economy.wallet(person)
        assertThrows(IllegalArgumentException::class.java) {
            economy.sellGathered(scene,gathering,person,"town","wood",2)
        }
        assertEquals(1,gathering.inventory(person).items["wood"])
        assertEquals(beforeWallet,economy.wallet(person))
        assertTrue(economy.tradeHistory(person).isEmpty())
    }

    @Test fun fundedTransfersCanPayWagesAndRejectOverdraft() {
        val (_,economy,person)=fixture()
        economy.openWallet("employer",5000L)
        val (payer,worker)=economy.transfer("employer",person,1200L)
        assertEquals(3800L,payer.balanceMinor)
        assertEquals(21_200L,worker.balanceMinor)
        assertThrows(IllegalArgumentException::class.java) { economy.transfer("employer",person,999_999L) }
    }

    @Test fun marketRequiresPhysicalProximityAndSnapshotRestoresLedger() {
        val (scene,economy,person)=fixture()
        economy.buy(scene,person,"town","grain",1)
        val saved=economy.snapshot()
        val restored=EconomyMarketSystem(saved)
        assertEquals(saved,restored.snapshot())
        val p=scene.find(person)!!
        p.transform=p.transform.copy(position=Float3(100f,0f,100f))
        assertThrows(IllegalArgumentException::class.java) { restored.buy(scene,person,"town","grain",1) }
    }
}
