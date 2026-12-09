package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import java.math.BigInteger
import kotlin.math.floor

@Serializable
enum class MunicipalBudgetCategory { PAYROLL, INFRASTRUCTURE, WATER, POWER, HEALTH, EDUCATION, SECURITY, FIRE, FOOD, TRANSPORT, MAINTENANCE, ADMINISTRATION, EMERGENCY }

@Serializable
enum class MunicipalLedgerKind { RESIDENT_TAX, BUSINESS_TAX, PUBLIC_PAYROLL, PUBLIC_EXPENDITURE }

@Serializable
data class MunicipalTaxEntry(
    val id: Long,
    val settlementId: String,
    val payerId: String,
    val kind: MunicipalLedgerKind,
    val taxableBaseMinor: Long,
    val rateBasisPoints: Int,
    val amountMinor: Long,
    val timeIndex: Long
) {
    init {
        require(id > 0L && settlementId.isNotBlank() && payerId.isNotBlank())
        require(kind == MunicipalLedgerKind.RESIDENT_TAX || kind == MunicipalLedgerKind.BUSINESS_TAX)
        require(taxableBaseMinor > 0L && rateBasisPoints in 0..10000 && amountMinor in 0L..taxableBaseMinor && timeIndex >= 0L)
    }
}

@Serializable
data class MunicipalExpenseEntry(
    val id: Long,
    val settlementId: String,
    val recipientId: String,
    val category: MunicipalBudgetCategory,
    val amountMinor: Long,
    val kind: MunicipalLedgerKind,
    val timeIndex: Long
) {
    init {
        require(id > 0L && settlementId.isNotBlank() && recipientId.isNotBlank())
        require(amountMinor > 0L && timeIndex >= 0L)
        require(kind == MunicipalLedgerKind.PUBLIC_PAYROLL || kind == MunicipalLedgerKind.PUBLIC_EXPENDITURE)
    }
}

@Serializable
data class MunicipalStaffContract(
    val settlementId: String,
    val characterId: String,
    val role: String,
    val hourlyWageMinor: Long,
    val accruedWagesMinor: Double = 0.0,
    val workedSeconds: Double = 0.0,
    val active: Boolean = true
) {
    init {
        require(settlementId.isNotBlank() && characterId.isNotBlank() && role.isNotBlank() && hourlyWageMinor > 0L)
        require(accruedWagesMinor.isFinite() && accruedWagesMinor >= 0.0)
        require(workedSeconds.isFinite() && workedSeconds >= 0.0)
    }
}

@Serializable
data class MunicipalBudget(
    val settlementId: String,
    val allocationsMinor: Map<MunicipalBudgetCategory, Long> = emptyMap(),
    val spentMinor: Map<MunicipalBudgetCategory, Long> = emptyMap()
) {
    init {
        require(settlementId.isNotBlank())
        require(allocationsMinor.values.all { it >= 0L } && spentMinor.values.all { it >= 0L })
        require(spentMinor.all { (category, amount) -> amount <= (allocationsMinor[category] ?: 0L) })
    }
}

@Serializable
data class MunicipalFinanceSnapshot(
    val budgets: List<MunicipalBudget> = emptyList(),
    val staff: List<Pair<String, MunicipalStaffContract>> = emptyList(),
    val taxEntries: List<MunicipalTaxEntry> = emptyList(),
    val expenses: List<MunicipalExpenseEntry> = emptyList(),
    val timeIndex: Long = 0L,
    val nextEntryId: Long = 1L
) {
    init {
        require(budgets.map { it.settlementId }.distinct().size == budgets.size)
        require(staff.map { it.first }.distinct().size == staff.size)
        require(timeIndex >= 0L && nextEntryId > 0L)
    }
}

data class MunicipalFinanceReport(
    val settlementId: String,
    val treasuryBalanceMinor: Long,
    val taxRevenueMinor: Long,
    val expenditureMinor: Long,
    val budget: MunicipalBudget,
    val staffCount: Int,
    val accruedPayrollMinor: Long,
    val taxEntries: List<MunicipalTaxEntry>,
    val expenses: List<MunicipalExpenseEntry>
)

/**
 * Municipal treasury, assessed resident/business taxes, balanced spending plans and
 * cash-backed public payroll. All money movement is posted to EconomyMarketSystem wallets.
 */
class MunicipalFinanceSystem(initial: MunicipalFinanceSnapshot = MunicipalFinanceSnapshot()) {
    private val budgets = linkedMapOf<String, MunicipalBudget>().apply { initial.budgets.forEach { put(it.settlementId, it) } }
    private val staff = linkedMapOf<String, MunicipalStaffContract>().apply { initial.staff.forEach { put(it.first, it.second) } }
    private val taxes = initial.taxEntries.toMutableList()
    private val expenses = initial.expenses.toMutableList()
    private var timeIndex = initial.timeIndex
    private var nextEntryId = initial.nextEntryId

    fun snapshot() = MunicipalFinanceSnapshot(budgets.values.toList(), staff.entries.map { it.key to it.value }, taxes.toList(), expenses.toList(), timeIndex, nextEntryId)
    fun budget(settlementId: String): MunicipalBudget = budgets[settlementId] ?: MunicipalBudget(settlementId)
    fun staff(characterId: String): MunicipalStaffContract? = staff[characterId]
    fun taxHistory(settlementId: String? = null): List<MunicipalTaxEntry> = if (settlementId == null) taxes.toList() else taxes.filter { it.settlementId == settlementId }
    fun expenseHistory(settlementId: String? = null): List<MunicipalExpenseEntry> = if (settlementId == null) expenses.toList() else expenses.filter { it.settlementId == settlementId }

    /** Collect a resident assessment using the settlement's configured tax rate. */
    fun collectResidentTaxes(economy: EconomyMarketSystem, settlement: CitySettlement, assessmentBaseMinorPerResident: Long): Long {
        require(assessmentBaseMinorPerResident > 0L)
        val rate = settlement.taxBasisPoints
        var total = 0L
        settlement.residents.forEach { resident ->
            val base = minOf(assessmentBaseMinorPerResident, economy.wallet(resident.characterId).balanceMinor)
            val due = taxAmount(base, rate)
            if (due > 0L) {
                economy.transfer(resident.characterId, settlement.treasuryOwnerId, due)
                taxes += MunicipalTaxEntry(nextEntryId++, settlement.id, resident.characterId, MunicipalLedgerKind.RESIDENT_TAX, base, rate, due, timeIndex)
                total = Math.addExact(total, due)
            }
        }
        return total
    }

    /** Collect business income tax from a company's real wallet, capped by its cash balance. */
    fun collectBusinessTax(
        economy: EconomyMarketSystem,
        settlement: CitySettlement,
        businessWalletId: String,
        taxableIncomeMinor: Long,
        rateBasisPoints: Int
    ): Long {
        require(businessWalletId.isNotBlank() && taxableIncomeMinor > 0L && rateBasisPoints in 0..10000)
        val base = minOf(taxableIncomeMinor, economy.wallet(businessWalletId).balanceMinor)
        val due = taxAmount(base, rateBasisPoints)
        if (due == 0L) return 0L
        economy.transfer(businessWalletId, settlement.treasuryOwnerId, due)
        taxes += MunicipalTaxEntry(nextEntryId++, settlement.id, businessWalletId, MunicipalLedgerKind.BUSINESS_TAX, base, rateBasisPoints, due, timeIndex)
        return due
    }

    /** Allocate a cash-backed municipal budget; total planned allocations cannot exceed treasury cash. */
    fun allocateBudget(economy: EconomyMarketSystem, settlement: CitySettlement, category: MunicipalBudgetCategory, amountMinor: Long): MunicipalBudget {
        require(amountMinor >= 0L)
        val old = budget(settlement.id)
        val nextAllocations = old.allocationsMinor + (category to amountMinor)
        val remainingAllocated = nextAllocations.entries.fold(0L) { total, entry ->
            Math.addExact(total, entry.value - (old.spentMinor[entry.key] ?: 0L))
        }
        require(remainingAllocated <= economy.wallet(settlement.treasuryOwnerId).balanceMinor) {
            "Municipal budget allocations exceed the current treasury balance."
        }
        val alreadySpent = old.spentMinor[category] ?: 0L
        require(amountMinor >= alreadySpent) { "Allocation cannot be reduced below money already spent." }
        return old.copy(allocationsMinor = nextAllocations).also { budgets[settlement.id] = it }
    }

    /** Spend from one approved budget line and transfer actual funds to the supplier/department. */
    fun spend(
        economy: EconomyMarketSystem,
        settlement: CitySettlement,
        category: MunicipalBudgetCategory,
        recipientWalletId: String,
        amountMinor: Long
    ): MunicipalExpenseEntry {
        require(recipientWalletId.isNotBlank() && recipientWalletId != settlement.treasuryOwnerId && amountMinor > 0L)
        val old = budget(settlement.id)
        val allocated = old.allocationsMinor[category] ?: 0L
        val spent = old.spentMinor[category] ?: 0L
        require(amountMinor <= allocated - spent) { "Expense exceeds the remaining approved budget line." }
        economy.transfer(settlement.treasuryOwnerId, recipientWalletId, amountMinor)
        budgets[settlement.id] = old.copy(spentMinor = old.spentMinor + (category to Math.addExact(spent, amountMinor)))
        return MunicipalExpenseEntry(nextEntryId++, settlement.id, recipientWalletId, category, amountMinor, MunicipalLedgerKind.PUBLIC_EXPENDITURE, timeIndex)
            .also { expenses += it }
    }

    fun hirePublicStaff(
        scene: GameObjectScene,
        settlement: CitySettlement,
        characterId: String,
        role: String,
        hourlyWageMinor: Long
    ): MunicipalStaffContract {
        require(characterId !in staff && role.isNotBlank() && hourlyWageMinor > 0L)
        val person = scene.find(characterId) ?: error("Public employee character does not exist.")
        require(person.active && person.type == GameObjectType.CHARACTER && person.character != null)
        val contract = MunicipalStaffContract(settlement.id, characterId, role, hourlyWageMinor)
        staff[characterId] = contract
        return contract
    }

    /** Record paid working time; fractional minor units are retained until a later payroll run. */
    fun accruePublicWork(settlementId: String, characterId: String, seconds: Double): MunicipalStaffContract {
        require(seconds.isFinite() && seconds > 0.0)
        val old = staff[characterId]?.takeIf { it.active && it.settlementId == settlementId } ?: error("Active municipal employment contract does not exist in this settlement.")
        val cityStaff = old.copy(
            workedSeconds = old.workedSeconds + seconds,
            accruedWagesMinor = old.accruedWagesMinor + old.hourlyWageMinor.toDouble() * seconds / 3600.0
        )
        staff[characterId] = cityStaff
        return cityStaff
    }

    /** Pay one public employee from the PAYROLL allocation and the municipal treasury. */
    fun payPublicPayroll(economy: EconomyMarketSystem, settlement: CitySettlement, characterId: String): MunicipalExpenseEntry {
        val employee = staff[characterId]?.takeIf { it.settlementId == settlement.id && it.accruedWagesMinor >= 1.0 } ?: error("Municipal employee has no payable wages in this settlement.")
        val amount = floor(employee.accruedWagesMinor).toLong()
        require(amount > 0L) { "No whole minor currency unit is payable yet." }
        val entry = spend(economy, settlement, MunicipalBudgetCategory.PAYROLL, characterId, amount)
        staff[characterId] = employee.copy(accruedWagesMinor = employee.accruedWagesMinor - amount, workedSeconds = 0.0)
        val payrollEntry = entry.copy(kind = MunicipalLedgerKind.PUBLIC_PAYROLL)
        expenses[expenses.lastIndex] = payrollEntry
        return payrollEntry
    }

    fun terminatePublicStaff(characterId: String): MunicipalStaffContract? {
        val old = staff[characterId] ?: return null
        return old.copy(active = false).also { staff[characterId] = it }
    }

    fun advance(seconds: Double) {
        require(seconds.isFinite() && seconds >= 0.0)
        timeIndex = Math.addExact(timeIndex, seconds.toLong())
    }

    fun report(economy: EconomyMarketSystem, settlement: CitySettlement): MunicipalFinanceReport {
        val budget = budget(settlement.id)
        val taxRows = taxHistory(settlement.id)
        val expenseRows = expenseHistory(settlement.id)
        return MunicipalFinanceReport(
            settlement.id,
            economy.wallet(settlement.treasuryOwnerId).balanceMinor,
            taxRows.sumOf { it.amountMinor },
            expenseRows.sumOf { it.amountMinor },
            budget,
            staff.values.count { it.active },
            staff.values.sumOf { floor(it.accruedWagesMinor).toLong() },
            taxRows,
            expenseRows
        )
    }

    private fun taxAmount(base: Long, rateBasisPoints: Int): Long {
        if (base <= 0L || rateBasisPoints == 0) return 0L
        return BigInteger.valueOf(base).multiply(BigInteger.valueOf(rateBasisPoints.toLong()))
            .divide(BigInteger.valueOf(10_000L)).longValueExact()
    }
}
