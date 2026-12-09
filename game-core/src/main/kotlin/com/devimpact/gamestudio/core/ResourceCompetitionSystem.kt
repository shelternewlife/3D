package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class CompetitiveResourcePool(
    val id: String,
    val resourceId: String,
    val stock: Float,
    val capacity: Float,
    val regenerationPerSecond: Float = 0f
) {
    init {
        require(id.isNotBlank() && resourceId.isNotBlank())
        require(stock.isFinite() && capacity.isFinite() && stock >= 0f && capacity > 0f && stock <= capacity)
        require(regenerationPerSecond.isFinite() && regenerationPerSecond >= 0f)
    }
}

@Serializable
data class ResourceDemand(
    val agentId: String,
    val poolId: String,
    val amount: Float,
    val priority: Int = 0,
    val weight: Float = 1f
) {
    init {
        require(agentId.isNotBlank() && poolId.isNotBlank())
        require(amount.isFinite() && amount > 0f)
        require(weight.isFinite() && weight > 0f)
    }
}

@Serializable
data class ResourceCompetitionSnapshot(
    val pools: List<CompetitiveResourcePool> = emptyList(),
    val round: Long = 0L
) {
    init {
        require(pools.map { it.id }.distinct().size == pools.size)
        require(round >= 0L)
    }
}

@Serializable
data class ResourceAllocation(
    val agentId: String,
    val poolId: String,
    val requested: Float,
    val granted: Float,
    val unmet: Float,
    val priority: Int
)

@Serializable
data class ResourceCompetitionReport(
    val round: Long,
    val allocations: List<ResourceAllocation>,
    val remainingStock: Map<String, Float>
) {
    fun allocationFor(agentId: String, poolId: String): ResourceAllocation? =
        allocations.firstOrNull { it.agentId == agentId && it.poolId == poolId }
}

/**
 * Resolves simultaneous demands against shared finite resource pools.
 * Higher priorities are served first; equal-priority demands share scarce stock
 * proportionally to requested amount multiplied by weight. Each round is atomic:
 * all requests are validated before any pool stock is changed.
 */
class ResourceCompetitionSystem(initial: ResourceCompetitionSnapshot = ResourceCompetitionSnapshot()) {
    private val pools = linkedMapOf<String, CompetitiveResourcePool>()
    private var round = initial.round

    init { initial.pools.forEach { pools[it.id] = it } }

    fun registerPool(pool: CompetitiveResourcePool) {
        require(pool.id !in pools) { "Resource pool already exists." }
        pools[pool.id] = pool
    }

    fun pool(poolId: String): CompetitiveResourcePool? = pools[poolId]
    fun allPools(): List<CompetitiveResourcePool> = pools.values.sortedBy { it.id }

    fun compete(demands: List<ResourceDemand>): ResourceCompetitionReport {
        require(demands.map { it.agentId to it.poolId }.distinct().size == demands.size) {
            "An agent may submit only one demand per pool in a competition round."
        }
        demands.forEach { demand ->
            require(demand.poolId in pools) { "Unknown resource pool: ${demand.poolId}." }
        }

        val granted = mutableMapOf<Pair<String, String>, Float>()
        val nextStock = pools.mapValues { it.value.stock }.toMutableMap()
        demands.groupBy { it.poolId }.toSortedMap().forEach { (poolId, poolDemands) ->
            var available = nextStock.getValue(poolId)
            poolDemands.groupBy { it.priority }.toSortedMap(compareByDescending { it }).forEach { (_, tier) ->
                if (available <= 0f) return@forEach
                val tierBudget = minOf(available, tier.sumOf { it.amount.toDouble() }.toFloat())
                var budgetLeft = tierBudget
                val remaining = tier.associate { (it.agentId to poolId) to it.amount }.toMutableMap()
                val active = tier.toMutableList()
                while (budgetLeft > 0.000001f && active.isNotEmpty()) {
                    val totalWeight = active.sumOf { it.weight.toDouble() }
                    var distributed = 0f
                    val saturated = mutableListOf<ResourceDemand>()
                    active.sortedBy { it.agentId }.forEach { demand ->
                        val key = demand.agentId to poolId
                        val need = remaining.getValue(key)
                        val share = (budgetLeft.toDouble() * demand.weight.toDouble() / totalWeight).toFloat()
                        val amount = minOf(need, share)
                        if (amount > 0f) {
                            granted[key] = (granted[key] ?: 0f) + amount
                            remaining[key] = need - amount
                            distributed += amount
                        }
                        if (remaining.getValue(key) <= 0.000001f) saturated += demand
                    }
                    active.removeAll(saturated.toSet())
                    if (distributed <= 0.000001f) break
                    budgetLeft = (budgetLeft - distributed).coerceAtLeast(0f)
                    if (saturated.isEmpty()) break
                }
                val assigned = tier.sumOf { (granted[it.agentId to poolId] ?: 0f).toDouble() }.toFloat()
                available = (available - assigned).coerceAtLeast(0f)
                nextStock[poolId] = available
            }
        }

        round = Math.addExact(round, 1L)
        val allocations = demands.sortedWith(compareBy<ResourceDemand> { it.poolId }
            .thenByDescending { it.priority }.thenBy { it.agentId }).map { demand ->
            val amount = granted[demand.agentId to demand.poolId] ?: 0f
            ResourceAllocation(demand.agentId, demand.poolId, demand.amount, amount,
                (demand.amount - amount).coerceAtLeast(0f), demand.priority)
        }
        nextStock.forEach { (id, stock) -> pools[id] = pools.getValue(id).copy(stock = stock) }
        return ResourceCompetitionReport(round, allocations, nextStock.toSortedMap())
    }

    fun advance(deltaSeconds: Float): List<CompetitiveResourcePool> {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        if (deltaSeconds == 0f) return emptyList()
        val changed = mutableListOf<CompetitiveResourcePool>()
        pools.values.toList().forEach { pool ->
            if (pool.regenerationPerSecond <= 0f || pool.stock >= pool.capacity) return@forEach
            val restored = (pool.stock + pool.regenerationPerSecond * deltaSeconds).coerceAtMost(pool.capacity)
            if (restored > pool.stock) {
                val next = pool.copy(stock = restored)
                pools[pool.id] = next
                changed += next
            }
        }
        return changed
    }

    fun snapshot(): ResourceCompetitionSnapshot =
        ResourceCompetitionSnapshot(allPools(), round)
}
