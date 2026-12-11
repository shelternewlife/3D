package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
data class FoodChainSpeciesProfile(
    val speciesId: String,
    val role: EcosystemTrophicRole,
    val biomassPerIndividualKg: Float,
    val maximumBiomassKg: Float,
    val dailyGrowthRate: Float = 0f,
    val dailyMaintenanceRate: Float = 0f,
    val dailyMortalityRate: Float = 0f,
    val energyKjPerKg: Float = 1000f,
    val nutrientDemandKgPerKgGrowth: Float = 0f,
    val decompositionRatePerDay: Float = 0f
) {
    init {
        require(speciesId.isNotBlank())
        require(biomassPerIndividualKg.isFinite() && biomassPerIndividualKg > 0f)
        require(maximumBiomassKg.isFinite() && maximumBiomassKg > 0f)
        require(listOf(dailyGrowthRate, dailyMaintenanceRate, dailyMortalityRate, decompositionRatePerDay)
            .all { it.isFinite() && it in 0f..1f })
        require(energyKjPerKg.isFinite() && energyKjPerKg > 0f)
        require(nutrientDemandKgPerKgGrowth.isFinite() && nutrientDemandKgPerKgGrowth >= 0f)
        if (role == EcosystemTrophicRole.PRODUCER) require(dailyGrowthRate > 0f)
        if (role == EcosystemTrophicRole.DECOMPOSER) require(decompositionRatePerDay > 0f)
    }
}

@Serializable
data class FoodChainFeedingLink(
    val consumerSpeciesId: String,
    val foodSpeciesId: String,
    val maximumDailyIntakeKgPerConsumerKg: Float,
    val assimilationEfficiency: Float = 0.1f
) {
    init {
        require(consumerSpeciesId.isNotBlank() && foodSpeciesId.isNotBlank())
        require(consumerSpeciesId != foodSpeciesId)
        require(maximumDailyIntakeKgPerConsumerKg.isFinite() && maximumDailyIntakeKgPerConsumerKg >= 0f)
        require(assimilationEfficiency.isFinite() && assimilationEfficiency in 0f..1f)
    }
}

@Serializable
data class FoodChainHabitatState(
    val habitatId: String,
    val speciesBiomassKg: Map<String, Float> = emptyMap(),
    val detritusBiomassKg: Float = 0f,
    val availableNutrientsKg: Float = 0f
) {
    init {
        require(habitatId.isNotBlank())
        require(speciesBiomassKg.values.all { it.isFinite() && it >= 0f })
        require(detritusBiomassKg.isFinite() && detritusBiomassKg >= 0f)
        require(availableNutrientsKg.isFinite() && availableNutrientsKg >= 0f)
    }
}

@Serializable
data class FoodChainSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val profiles: List<FoodChainSpeciesProfile> = emptyList(),
    val feedingLinks: List<FoodChainFeedingLink> = emptyList(),
    val habitats: List<FoodChainHabitatState> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(profiles.map { it.speciesId }.distinct().size == profiles.size)
        require(habitats.map { it.habitatId }.distinct().size == habitats.size)
    }
}

data class FoodChainFlowReport(
    val consumerSpeciesId: String,
    val foodSpeciesId: String,
    val consumedBiomassKg: Float,
    val assimilatedBiomassKg: Float,
    val energyTransferredKj: Float
)

data class FoodChainHabitatReport(
    val habitatId: String,
    val speciesBiomassKg: Map<String, Float>,
    val totalLivingBiomassKg: Float,
    val detritusBiomassKg: Float,
    val availableNutrientsKg: Float,
    val activeSpeciesCount: Int,
    val extinctSpeciesIds: List<String>,
    val trophicLevels: Map<String, Int>
)

data class FoodChainAdvanceReport(
    val daysAdvanced: Float,
    val feedingFlows: List<FoodChainFlowReport>,
    val totalConsumedBiomassKg: Float,
    val totalEnergyTransferredKj: Float,
    val biomassConvertedToDetritusKg: Float,
    val nutrientsRecycledKg: Float,
    val habitats: List<FoodChainHabitatReport>
)

/**
 * Functional food-web simulation using biomass and energy accounting.
 * Feeding requests are resolved simultaneously per prey pool, so competing consumers cannot
 * eat more biomass than exists. Assimilation grows consumers; unassimilated food, maintenance
 * loss and mortality become detritus. Decomposers recycle detritus into nutrients used by plants.
 * Biomass is a continuous simulation quantity; it is not a count of rendered scene entities.
 */
class FoodChainSystem(initial: FoodChainSnapshot = FoodChainSnapshot()) {
    private val profiles = linkedMapOf<String, FoodChainSpeciesProfile>().apply {
        initial.profiles.forEach { put(it.speciesId, it) }
    }
    private val links = initial.feedingLinks.toMutableList()
    private val habitats = linkedMapOf<String, FoodChainHabitatState>().apply {
        initial.habitats.forEach { put(it.habitatId, it) }
    }
    var elapsedDays: Double = initial.elapsedDays
        private set

    init { validateReferences() }

    fun registerSpecies(profile: FoodChainSpeciesProfile) {
        require(profile.speciesId !in profiles) { "Species already registered: ${profile.speciesId}" }
        profiles[profile.speciesId] = profile
    }

    fun addFeedingLink(link: FoodChainFeedingLink) {
        require(link !in links) { "Feeding link already exists." }
        val consumer = profiles[link.consumerSpeciesId] ?: error("Unknown consumer species.")
        require(consumer.role in setOf(EcosystemTrophicRole.HERBIVORE, EcosystemTrophicRole.CARNIVORE, EcosystemTrophicRole.OMNIVORE)) {
            "Only consumers can have feeding links."
        }
        require(profiles.containsKey(link.foodSpeciesId)) { "Unknown food species." }
        require(profiles.getValue(link.foodSpeciesId).role != EcosystemTrophicRole.DECOMPOSER) {
            "Decomposers recycle detritus and are not prey in this food-web model."
        }
        links += link
    }

    fun addHabitat(state: FoodChainHabitatState) {
        require(state.habitatId !in habitats) { "Habitat already exists: ${state.habitatId}" }
        require(state.speciesBiomassKg.keys.all { it in profiles }) { "Habitat contains an unknown species." }
        habitats[state.habitatId] = state
    }

    fun setBiomass(habitatId: String, speciesId: String, biomassKg: Float) {
        require(biomassKg.isFinite() && biomassKg >= 0f)
        require(speciesId in profiles) { "Unknown species: $speciesId" }
        val habitat = habitats[habitatId] ?: error("Unknown habitat: $habitatId")
        require(biomassKg <= profiles.getValue(speciesId).maximumBiomassKg)
        habitats[habitatId] = habitat.copy(speciesBiomassKg = habitat.speciesBiomassKg + (speciesId to biomassKg))
    }

    fun snapshot() = FoodChainSnapshot(
        elapsedDays = elapsedDays,
        profiles = profiles.values.toList(),
        feedingLinks = links.toList(),
        habitats = habitats.values.toList()
    )

    fun reports(): List<FoodChainHabitatReport> = habitats.values.map(::reportFor)

    fun advance(deltaDays: Float): FoodChainAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..30f)
        val totalFlows = mutableListOf<FoodChainFlowReport>()
        var detritusAdded = 0f
        var nutrientsRecycled = 0f
        var remaining = deltaDays
        while (remaining > 0.00001f) {
            val dt = min(remaining, 0.25f)
            for ((habitatId, original) in habitats.toMap()) {
                val biomass = original.speciesBiomassKg.toMutableMap()
                var detritus = original.detritusBiomassKg
                var nutrients = original.availableNutrientsKg

                // Producers regenerate from available nutrients, limited by their biomass ceiling.
                for (profile in profiles.values.filter { it.role == EcosystemTrophicRole.PRODUCER }) {
                    val current = biomass[profile.speciesId] ?: 0f
                    if (current <= 0f || current >= profile.maximumBiomassKg) continue
                    val potential = current * profile.dailyGrowthRate * dt *
                        (1f - current / profile.maximumBiomassKg).coerceAtLeast(0f)
                    val nutrientLimited = if (profile.nutrientDemandKgPerKgGrowth <= 0f) potential
                        else min(potential, nutrients / profile.nutrientDemandKgPerKgGrowth)
                    val growth = nutrientLimited.coerceAtLeast(0f)
                    biomass[profile.speciesId] = min(profile.maximumBiomassKg, current + growth)
                    nutrients = (nutrients - growth * profile.nutrientDemandKgPerKgGrowth).coerceAtLeast(0f)
                }

                // Calculate all feeding requests from the same starting biomass, then ration each prey pool.
                data class Request(val link: FoodChainFeedingLink, val requested: Float)
                val requests = links.mapNotNull { link ->
                    val consumerMass = biomass[link.consumerSpeciesId] ?: 0f
                    if (consumerMass <= 0f) null else Request(
                        link, consumerMass * link.maximumDailyIntakeKgPerConsumerKg * dt
                    )
                }
                val totalsByFood = requests.groupBy { it.link.foodSpeciesId }
                    .mapValues { (_, group) -> group.sumOf { it.requested.toDouble() }.toFloat() }
                val consumedByFood = mutableMapOf<String, Float>()
                for (request in requests) {
                    val available = biomass[request.link.foodSpeciesId] ?: 0f
                    val totalRequested = totalsByFood.getValue(request.link.foodSpeciesId)
                    val allocated = if (totalRequested <= 0f) 0f
                        else request.requested * min(1f, available / totalRequested)
                    consumedByFood[request.link.foodSpeciesId] =
                        (consumedByFood[request.link.foodSpeciesId] ?: 0f) + allocated
                    val potentialAssimilation = allocated * request.link.assimilationEfficiency
                    val consumerProfile = profiles.getValue(request.link.consumerSpeciesId)
                    val currentConsumerBiomass = biomass[request.link.consumerSpeciesId] ?: 0f
                    val assimilated = min(
                        potentialAssimilation,
                        (consumerProfile.maximumBiomassKg - currentConsumerBiomass).coerceAtLeast(0f)
                    )
                    biomass[request.link.consumerSpeciesId] = currentConsumerBiomass + assimilated
                    val wasted = allocated - assimilated
                    detritus += wasted
                    detritusAdded += wasted
                    totalFlows += FoodChainFlowReport(
                        request.link.consumerSpeciesId, request.link.foodSpeciesId, allocated, assimilated,
                        allocated * profiles.getValue(request.link.foodSpeciesId).energyKjPerKg *
                            request.link.assimilationEfficiency
                    )
                }
                consumedByFood.forEach { (foodId, amount) ->
                    biomass[foodId] = ((biomass[foodId] ?: 0f) - amount).coerceAtLeast(0f)
                }

                // Maintenance and mortality remove living biomass and feed the detrital pool.
                for (profile in profiles.values.filter { it.role != EcosystemTrophicRole.PRODUCER &&
                    it.role != EcosystemTrophicRole.DECOMPOSER }) {
                    val current = biomass[profile.speciesId] ?: 0f
                    if (current <= 0f) continue
                    val maintenance = min(current, current * profile.dailyMaintenanceRate * dt)
                    val mortality = min(current - maintenance, current * profile.dailyMortalityRate * dt)
                    biomass[profile.speciesId] = (current - maintenance - mortality).coerceAtLeast(0f)
                    detritus += maintenance + mortality
                    detritusAdded += maintenance + mortality
                }

                // Decomposers process dead organic matter and return mineral nutrients to the habitat.
                val decomposers = profiles.values.filter { it.role == EcosystemTrophicRole.DECOMPOSER }
                if (decomposers.isNotEmpty() && detritus > 0f) {
                    val totalCapacity = decomposers.sumOf { profile ->
                        ((biomass[profile.speciesId] ?: 0f) * profile.decompositionRatePerDay * dt).toDouble()
                    }.toFloat()
                    val processed = min(detritus, totalCapacity)
                    if (processed > 0f) {
                        detritus = (detritus - processed).coerceAtLeast(0f)
                        val nutrientYield = processed * 0.7f
                        nutrients += nutrientYield
                        nutrientsRecycled += nutrientYield
                        val totalWeight = decomposers.sumOf { (biomass[it.speciesId] ?: 0f).toDouble() }.toFloat()
                        if (totalWeight > 0f) decomposers.forEach { profile ->
                            val share = (biomass[profile.speciesId] ?: 0f) / totalWeight
                            biomass[profile.speciesId] = min(
                                profile.maximumBiomassKg,
                                (biomass[profile.speciesId] ?: 0f) + processed * 0.1f * share
                            )
                        }
                    }
                }

                habitats[habitatId] = original.copy(
                    speciesBiomassKg = biomass,
                    detritusBiomassKg = detritus,
                    availableNutrientsKg = nutrients
                )
            }
            elapsedDays += dt.toDouble()
            remaining -= dt
        }
        val totalConsumed = totalFlows.sumOf { it.consumedBiomassKg.toDouble() }.toFloat()
        val totalEnergy = totalFlows.sumOf { it.energyTransferredKj.toDouble() }.toFloat()
        return FoodChainAdvanceReport(deltaDays, totalFlows, totalConsumed, totalEnergy, detritusAdded,
            nutrientsRecycled, reports())
    }

    fun trophicLevels(): Map<String, Int> {
        val levels = profiles.values.associate { it.speciesId to
            if (it.role == EcosystemTrophicRole.PRODUCER) 1 else 0
        }.toMutableMap()
        // Propagate the shortest known producer-to-consumer path; cycles cannot inflate levels.
        repeat(profiles.size.coerceAtLeast(1)) {
            var changed = false
            links.forEach { link ->
                val foodLevel = levels[link.foodSpeciesId] ?: 0
                val proposed = if (foodLevel == 0) 0 else foodLevel + 1
                val current = levels[link.consumerSpeciesId] ?: 0
                if (proposed > 0 && (current == 0 || proposed < current)) {
                    levels[link.consumerSpeciesId] = proposed
                    changed = true
                }
            }
            if (!changed) return levels
        }
        return levels
    }

    private fun reportFor(habitat: FoodChainHabitatState): FoodChainHabitatReport {
        val extinct = profiles.keys.filter { (habitat.speciesBiomassKg[it] ?: 0f) <= 0.0001f }
        return FoodChainHabitatReport(
            habitat.habitatId, habitat.speciesBiomassKg,
            habitat.speciesBiomassKg.values.sum(), habitat.detritusBiomassKg,
            habitat.availableNutrientsKg,
            habitat.speciesBiomassKg.values.count { it > 0.0001f }, extinct, trophicLevels()
        )
    }

    private fun validateReferences() {
        require(links.all { link ->
            val consumer = profiles[link.consumerSpeciesId]
            consumer != null && consumer.role in setOf(EcosystemTrophicRole.HERBIVORE,
                EcosystemTrophicRole.CARNIVORE, EcosystemTrophicRole.OMNIVORE) &&
                profiles.containsKey(link.foodSpeciesId) &&
                profiles.getValue(link.foodSpeciesId).role != EcosystemTrophicRole.DECOMPOSER
        }) { "Food web contains an invalid feeding relationship." }
        require(habitats.values.all { state -> state.speciesBiomassKg.keys.all { it in profiles } }) {
            "Habitat contains an unknown species."
        }
        require(habitats.values.all { state -> state.speciesBiomassKg.all { (id, mass) ->
            mass <= profiles.getValue(id).maximumBiomassKg
        } }) { "Initial species biomass exceeds its configured maximum." }
    }
}
