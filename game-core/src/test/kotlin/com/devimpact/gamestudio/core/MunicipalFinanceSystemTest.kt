package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MunicipalFinanceSystemTest {
    private fun city(economy: EconomyMarketSystem, residents: List<SettlementResident> = emptyList()): CitySettlement {
        economy.openWallet("municipality", 10_000L)
        return CitySettlement(
            id = "town", name = "Test Town", kind = SettlementKind.TOWN,
            rootObjectId = "town-root", treasuryOwnerId = "municipality",
            residents = residents, taxBasisPoints = 1_000
        )
    }

    @Test fun residentAndBusinessTaxesMoveRealFundsAndCreateAuditableEntries() {
        val economy = EconomyMarketSystem()
        economy.openWallet("resident", 2_000L)
        economy.openWallet("company", 5_000L)
        val settlement = city(economy, listOf(SettlementResident("resident", "home", 0.0)))
        val finance = MunicipalFinanceSystem()

        assertEquals(200L, finance.collectResidentTaxes(economy, settlement, 2_000L))
        assertEquals(1_000L, finance.collectBusinessTax(economy, settlement, "company", 5_000L, 2_000))
        assertEquals(11_200L, economy.wallet("municipality").balanceMinor)
        assertEquals(1_800L, economy.wallet("resident").balanceMinor)
        assertEquals(4_000L, economy.wallet("company").balanceMinor)
        assertEquals(2, finance.taxHistory("town").size)
        assertEquals(1_200L, finance.report(economy, settlement).taxRevenueMinor)
    }

    @Test fun budgetsPreventOverspendingAndTransferFundsToActualRecipients() {
        val economy = EconomyMarketSystem()
        val settlement = city(economy)
        economy.openWallet("water-utility", 0L)
        val finance = MunicipalFinanceSystem()

        finance.allocateBudget(economy, settlement, MunicipalBudgetCategory.WATER, 2_000L)
        finance.allocateBudget(economy, settlement, MunicipalBudgetCategory.HEALTH, 3_000L)
        finance.spend(economy, settlement, MunicipalBudgetCategory.WATER, "water-utility", 750L)
        assertEquals(750L, economy.wallet("water-utility").balanceMinor)
        assertEquals(9_250L, economy.wallet("municipality").balanceMinor)
        assertEquals(1_250L, finance.budget("town").allocationsMinor[MunicipalBudgetCategory.WATER]!! -
            finance.budget("town").spentMinor[MunicipalBudgetCategory.WATER]!!)
        assertNotNull(runCatching {
            finance.spend(economy, settlement, MunicipalBudgetCategory.WATER, "water-utility", 1_251L)
        }.exceptionOrNull())
    }

    @Test fun publicPayrollIsAccruedAndPaidFromApprovedMunicipalPayrollBudget() {
        val economy = EconomyMarketSystem()
        val settlement = city(economy)
        val scene = GameObjectScene()
        val worker = scene.create(GameObjectType.CHARACTER, "Municipal Engineer").also { it.character = CharacterComponent() }
        val finance = MunicipalFinanceSystem()

        finance.allocateBudget(economy, settlement, MunicipalBudgetCategory.PAYROLL, 2_000L)
        finance.hirePublicStaff(scene, settlement, worker.id, "Water Engineer", 125L)
        finance.accruePublicWork(settlement.id, worker.id, 3_600.0)
        val payment = finance.payPublicPayroll(economy, settlement, worker.id)

        assertEquals(125L, payment.amountMinor)
        assertEquals(125L, economy.wallet(worker.id).balanceMinor)
        assertEquals(9_875L, economy.wallet("municipality").balanceMinor)
        assertEquals(125L, finance.budget(settlement.id).spentMinor[MunicipalBudgetCategory.PAYROLL])
        assertEquals(0L, finance.report(economy, settlement).accruedPayrollMinor)
    }

    @Test fun fractionalWageRemainderIsPreservedAcrossPayrollRuns() {
        val economy = EconomyMarketSystem()
        val settlement = city(economy)
        val scene = GameObjectScene()
        val worker = scene.create(GameObjectType.CHARACTER, "Clerk").also { it.character = CharacterComponent() }
        val finance = MunicipalFinanceSystem()
        finance.allocateBudget(economy, settlement, MunicipalBudgetCategory.PAYROLL, 100L)
        finance.hirePublicStaff(scene, settlement, worker.id, "Clerk", 1L)
        finance.accruePublicWork(settlement.id, worker.id, 1_800.0)
        assertNotNull(runCatching { finance.payPublicPayroll(economy, settlement, worker.id) }.exceptionOrNull())
        finance.accruePublicWork(settlement.id, worker.id, 1_800.0)
        finance.payPublicPayroll(economy, settlement, worker.id)
        assertEquals(1L, economy.wallet(worker.id).balanceMinor)
    }
}
