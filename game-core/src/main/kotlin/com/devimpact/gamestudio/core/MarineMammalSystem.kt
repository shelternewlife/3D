package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class MarineMammalGroup { CETACEAN, PINNIPED, SIRENIAN, SEA_OTTER }

@Serializable
enum class MarineMammalFeedingGuild { FISH_EATER, SQUID_EATER, CRUSTACEAN_EATER, HERBIVORE, OMNIVORE }

@Serializable
data class MarineMammalSpeciesProfile(
    val speciesId: String,
    val group: MarineMammalGroup,
    val feedingGuild: MarineMammalFeedingGuild,
    val adultBodyMassKg: Float,
    val dailyFoodRequirementKgPerIndividual: Float,
    val maximumPopulation: Float,
    val annualCalvingRatePerFemale: Float = 0.2f,
    val femaleFraction: Float = 0.5f,
    val juvenileMaturationDays: Float = 1095f,
    val calfDependencyDays: Float = 365f,
    val dailyAdultMortalityRate: Float = 0.0002f,
    val dailyJuvenileMortalityRate: Float = 0.0005f,
    val dailyCalfMortalityRate: Float = 0.001f,
    val foodAssimilationEfficiency: Float = 0.75f,
    val temperatureMinC: Float = -2f,
    val temperatureOptimalC: Float = 12f,
    val temperatureMaxC: Float = 30f,
    val salinityMinPsu: Float = 0f,
    val salinityOptimalPsu: Float = 35f,
    val salinityMaxPsu: Float = 42f,
    val oxygenMinimumMgL: Float = 2f,
    val maximumForagingDepthMetres: Float = 500f,
    val maximumDiveDurationMinutes: Float = 30f,
    val maturityConditionThreshold: Float = 0.35f,
    val maximumAgeYears: Float = 60f,
    val migrationRatePerDay: Float = 0.002f
) {
    init {
        require(speciesId.isNotBlank() && adultBodyMassKg.isFinite() && adultBodyMassKg > 0f)
        require(dailyFoodRequirementKgPerIndividual.isFinite() && dailyFoodRequirementKgPerIndividual >= 0f)
        require(maximumPopulation.isFinite() && maximumPopulation > 0f)
        require(listOf(annualCalvingRatePerFemale, femaleFraction, juvenileMaturationDays,
            calfDependencyDays, dailyAdultMortalityRate, dailyJuvenileMortalityRate,
            dailyCalfMortalityRate, foodAssimilationEfficiency, maturityConditionThreshold,
            migrationRatePerDay).all { it.isFinite() })
        require(annualCalvingRatePerFemale in 0f..1f && femaleFraction in 0f..1f)
        require(juvenileMaturationDays > 0f && calfDependencyDays >= 0f)
        require(dailyAdultMortalityRate in 0f..1f && dailyJuvenileMortalityRate in 0f..1f &&
            dailyCalfMortalityRate in 0f..1f && foodAssimilationEfficiency in 0f..1f)
        require(temperatureMinC.isFinite() && temperatureOptimalC.isFinite() && temperatureMaxC.isFinite() &&
            temperatureMinC < temperatureOptimalC && temperatureOptimalC < temperatureMaxC)
        require(salinityMinPsu.isFinite() && salinityOptimalPsu.isFinite() && salinityMaxPsu.isFinite() &&
            salinityMinPsu < salinityOptimalPsu && salinityOptimalPsu < salinityMaxPsu)
        require(oxygenMinimumMgL.isFinite() && oxygenMinimumMgL >= 0f)
        require(maximumForagingDepthMetres.isFinite() && maximumForagingDepthMetres > 0f)
        require(maximumDiveDurationMinutes.isFinite() && maximumDiveDurationMinutes > 0f)
        require(maturityConditionThreshold in 0f..1f && maximumAgeYears.isFinite() && maximumAgeYears > 0f)
        require(migrationRatePerDay in 0f..1f)
    }
}

@Serializable
data class MarineMammalFeedingLink(
    val consumerSpeciesId: String,
    val preyId: String,
    val maximumDailyIntakeKgPerIndividual: Float,
    val preferenceWeight: Float = 1f
) {
    init {
        require(consumerSpeciesId.isNotBlank() && preyId.isNotBlank())
        require(maximumDailyIntakeKgPerIndividual.isFinite() && maximumDailyIntakeKgPerIndividual >= 0f)
        require(preferenceWeight.isFinite() && preferenceWeight > 0f)
    }
}

@Serializable
data class MarineMammalPopulation(
    val adults: Float,
    val juveniles: Float = 0f,
    val calves: Float = 0f,
    val averageBodyCondition: Float = 0.75f,
    val meanAgeYears: Float = 8f
) {
    init {
        require(listOf(adults, juveniles, calves, averageBodyCondition, meanAgeYears).all { it.isFinite() })
        require(adults >= 0f && juveniles >= 0f && calves >= 0f)
        require(averageBodyCondition in 0f..1f && meanAgeYears >= 0f)
    }
    val totalIndividuals: Float get() = adults + juveniles + calves
}

@Serializable
data class MarineMammalHabitat(
    val habitatId: String,
    val waterTemperatureC: Float,
    val salinityPsu: Float,
    val dissolvedOxygenMgL: Float,
    val depthMetres: Float,
    val preyBiomassKg: Map<String, Float>,
    val carryingCapacityIndividuals: Float,
    val underwaterNoiseIndex: Float = 0f,
    val pollutionIndex: Float = 0f,
    val fishingGearRisk: Float = 0f,
    val vesselStrikeRisk: Float = 0f,
    val connectedHabitatIds: List<String> = emptyList(),
    val populations: Map<String, MarineMammalPopulation> = emptyMap(),
    val typicalDiveDurationMinutes: Float = 0f
) {
    init {
        require(habitatId.isNotBlank())
        require(listOf(waterTemperatureC, salinityPsu, dissolvedOxygenMgL, depthMetres,
            typicalDiveDurationMinutes, carryingCapacityIndividuals, underwaterNoiseIndex, pollutionIndex, fishingGearRisk,
            vesselStrikeRisk).all { it.isFinite() })
        require(salinityPsu >= 0f && dissolvedOxygenMgL >= 0f && depthMetres >= 0f && typicalDiveDurationMinutes >= 0f)
        require(carryingCapacityIndividuals > 0f)
        require(underwaterNoiseIndex in 0f..1f && pollutionIndex in 0f..1f &&
            fishingGearRisk in 0f..1f && vesselStrikeRisk in 0f..1f)
        require(preyBiomassKg.values.all { it.isFinite() && it >= 0f })
        require(populations.values.sumOf { it.totalIndividuals.toDouble() } <= carryingCapacityIndividuals + EPS)
        require(connectedHabitatIds.none { it == habitatId } &&
            connectedHabitatIds.distinct().size == connectedHabitatIds.size)
    }
    private companion object { const val EPS = 0.000001f }
}

@Serializable
data class MarineMammalSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val species: List<MarineMammalSpeciesProfile> = emptyList(),
    val feedingLinks: List<MarineMammalFeedingLink> = emptyList(),
    val habitats: List<MarineMammalHabitat> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(species.map { it.speciesId }.distinct().size == species.size)
        require(habitats.map { it.habitatId }.distinct().size == habitats.size)
    }
}

data class MarineMammalHabitatReport(
    val habitatId: String,
    val totalIndividuals: Float,
    val populations: Map<String, MarineMammalPopulation>,
    val habitatSuitability: Map<String, Float>,
    val preyBiomassKg: Map<String, Float>,
    val disturbancePressure: Float,
    val carryingCapacityIndividuals: Float
)

data class MarineMammalAdvanceReport(
    val daysAdvanced: Float,
    val preyConsumedKg: Float,
    val births: Float,
    val adultDeaths: Float,
    val juvenileDeaths: Float,
    val calfDeaths: Float,
    val migratedIndividuals: Float,
    val habitats: List<MarineMammalHabitatReport>
)

data class MarineMammalRescueReport(
    val habitatId: String,
    val speciesId: String,
    val individualsRescued: Float,
    val individualsRemaining: Float
)

/** Population-level marine mammal ecology: feeding, diving constraints, reproduction, mortality, migration and human pressures. */
class MarineMammalSystem(initial: MarineMammalSnapshot = MarineMammalSnapshot()) {
    private val species = linkedMapOf<String, MarineMammalSpeciesProfile>().apply {
        initial.species.forEach { put(it.speciesId, it) }
    }
    private val links = initial.feedingLinks.toMutableList()
    private val habitats = linkedMapOf<String, MarineMammalHabitat>().apply {
        initial.habitats.forEach { put(it.habitatId, it) }
    }
    var elapsedDays: Double = initial.elapsedDays
        private set

    init { validateReferences() }

    fun registerSpecies(profile: MarineMammalSpeciesProfile) {
        require(profile.speciesId !in species) { "Marine mammal species already registered." }
        species[profile.speciesId] = profile
    }

    fun addFeedingLink(link: MarineMammalFeedingLink) {
        require(link.consumerSpeciesId in species) { "Register the marine mammal species before adding its diet." }
        require(links.none { it.consumerSpeciesId == link.consumerSpeciesId && it.preyId == link.preyId }) {
            "Diet link already exists."
        }
        links += link
    }

    fun addHabitat(habitat: MarineMammalHabitat) {
        require(habitat.habitatId !in habitats) { "Marine habitat already exists." }
        require(habitat.populations.keys.all { it in species }) { "Habitat contains an unknown marine mammal species." }
        require(habitat.populations.all { (id, pop) -> pop.totalIndividuals <= species.getValue(id).maximumPopulation + EPS })
        habitats[habitat.habitatId] = habitat
    }

    fun connectHabitats(fromHabitatId: String, toHabitatId: String) {
        require(fromHabitatId != toHabitatId) { "A habitat cannot connect to itself." }
        val from = habitats[fromHabitatId] ?: error("Unknown source marine habitat.")
        require(toHabitatId in habitats) { "Unknown destination marine habitat." }
        require(toHabitatId !in from.connectedHabitatIds) { "Habitat corridor already exists." }
        habitats[fromHabitatId] = from.copy(connectedHabitatIds = from.connectedHabitatIds + toHabitatId)
    }

    fun updateHabitatConditions(
        habitatId: String,
        waterTemperatureC: Float? = null,
        salinityPsu: Float? = null,
        dissolvedOxygenMgL: Float? = null,
        depthMetres: Float? = null,
        typicalDiveDurationMinutes: Float? = null,
        underwaterNoiseIndex: Float? = null,
        pollutionIndex: Float? = null,
        fishingGearRisk: Float? = null,
        vesselStrikeRisk: Float? = null
    ) {
        val old = habitats[habitatId] ?: error("Unknown marine habitat.")
        val updated = old.copy(
            waterTemperatureC = waterTemperatureC ?: old.waterTemperatureC,
            salinityPsu = salinityPsu ?: old.salinityPsu,
            dissolvedOxygenMgL = dissolvedOxygenMgL ?: old.dissolvedOxygenMgL,
            depthMetres = depthMetres ?: old.depthMetres,
            typicalDiveDurationMinutes = typicalDiveDurationMinutes ?: old.typicalDiveDurationMinutes,
            underwaterNoiseIndex = underwaterNoiseIndex ?: old.underwaterNoiseIndex,
            pollutionIndex = pollutionIndex ?: old.pollutionIndex,
            fishingGearRisk = fishingGearRisk ?: old.fishingGearRisk,
            vesselStrikeRisk = vesselStrikeRisk ?: old.vesselStrikeRisk
        )
        require(listOf(updated.waterTemperatureC, updated.salinityPsu, updated.dissolvedOxygenMgL,
            updated.depthMetres, updated.typicalDiveDurationMinutes, updated.underwaterNoiseIndex, updated.pollutionIndex,
            updated.fishingGearRisk, updated.vesselStrikeRisk).all { it.isFinite() })
        require(updated.salinityPsu >= 0f && updated.dissolvedOxygenMgL >= 0f && updated.depthMetres >= 0f && updated.typicalDiveDurationMinutes >= 0f)
        require(listOf(updated.underwaterNoiseIndex, updated.pollutionIndex,
            updated.fishingGearRisk, updated.vesselStrikeRisk).all { it in 0f..1f })
        habitats[habitatId] = updated
    }

    fun setPreyBiomass(habitatId: String, preyId: String, biomassKg: Float) {
        require(preyId.isNotBlank() && biomassKg.isFinite() && biomassKg >= 0f)
        val habitat = habitats[habitatId] ?: error("Unknown marine habitat.")
        habitats[habitatId] = habitat.copy(preyBiomassKg = habitat.preyBiomassKg + (preyId to biomassKg))
    }

    fun setPopulation(habitatId: String, speciesId: String, population: MarineMammalPopulation) {
        val profile = species[speciesId] ?: error("Unknown marine mammal species.")
        require(population.totalIndividuals <= profile.maximumPopulation + EPS) {
            "Population exceeds the species maximum."
        }
        val habitat = habitats[habitatId] ?: error("Unknown marine habitat.")
        val other = habitat.populations.filterKeys { it != speciesId }.values.sumOf { it.totalIndividuals.toDouble() }.toFloat()
        require(other + population.totalIndividuals <= habitat.carryingCapacityIndividuals + EPS) {
            "Population exceeds habitat carrying capacity."
        }
        habitats[habitatId] = habitat.copy(populations = habitat.populations + (speciesId to population))
    }

    /** Records a successful rescue/rehabilitation transfer out of this simulated habitat population. */
    fun rescue(habitatId: String, speciesId: String, requestedIndividuals: Float): MarineMammalRescueReport {
        require(requestedIndividuals.isFinite() && requestedIndividuals >= 0f)
        require(speciesId in species) { "Unknown marine mammal species." }
        val habitat = habitats[habitatId] ?: error("Unknown marine habitat.")
        val current = habitat.populations[speciesId] ?: MarineMammalPopulation(0f)
        val rescued = min(current.totalIndividuals, requestedIndividuals)
        val remainingTotal = current.totalIndividuals - rescued
        val ratio = if (current.totalIndividuals <= EPS) 0f else remainingTotal / current.totalIndividuals
        val remaining = current.copy(
            adults = current.adults * ratio,
            juveniles = current.juveniles * ratio,
            calves = current.calves * ratio
        )
        habitats[habitatId] = habitat.copy(populations = habitat.populations + (speciesId to remaining))
        return MarineMammalRescueReport(habitatId, speciesId, rescued, remainingTotal)
    }

    fun snapshot() = MarineMammalSnapshot(
        elapsedDays = elapsedDays, species = species.values.toList(),
        feedingLinks = links.toList(), habitats = habitats.values.toList()
    )

    fun reports(): List<MarineMammalHabitatReport> = habitats.values.map(::reportFor)

    fun advance(deltaDays: Float): MarineMammalAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..365f)
        var remaining = deltaDays
        var consumed = 0f
        var births = 0f
        var adultDeaths = 0f
        var juvenileDeaths = 0f
        var calfDeaths = 0f
        var migrated = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 1f)
            for ((habitatId, original) in habitats.toMap()) {
                val prey = original.preyBiomassKg.toMutableMap()
                val populations = original.populations.toMutableMap()
                for (profile in species.values) {
                    val pop = populations[profile.speciesId] ?: continue
                    if (pop.totalIndividuals <= EPS) continue
                    val fit = suitability(profile, original)
                    val diet = links.filter { it.consumerSpeciesId == profile.speciesId }
                    val dailyDemand = pop.totalIndividuals * profile.dailyFoodRequirementKgPerIndividual * dt
                    val availableLinks = diet.map { link ->
                        val available = prey[link.preyId] ?: 0f
                        Triple(link, available, min(available, pop.totalIndividuals *
                            link.maximumDailyIntakeKgPerIndividual * dt))
                    }
                    val weighted = availableLinks.sumOf { (it.first.preferenceWeight * it.third).toDouble() }.toFloat()
                    var eaten = 0f
                    for ((link, _, possible) in availableLinks) {
                        val allocation = if (weighted <= EPS) 0f else min(possible,
                            dailyDemand * link.preferenceWeight * possible / weighted)
                        val actual = min(prey[link.preyId] ?: 0f, allocation)
                        prey[link.preyId] = ((prey[link.preyId] ?: 0f) - actual).coerceAtLeast(0f)
                        eaten += actual
                    }
                    consumed += eaten
                    val assimilatedFood = eaten * profile.foodAssimilationEfficiency
                    val foodCoverage = if (dailyDemand <= EPS) 1f else
                        (assimilatedFood / dailyDemand).coerceIn(0f, 1f)
                    val diveStress = (if (original.depthMetres > profile.maximumForagingDepthMetres) 0.35f else 0f) +
                        (if (original.typicalDiveDurationMinutes > profile.maximumDiveDurationMinutes) 0.2f else 0f)
                    val oxygenStress = if (original.dissolvedOxygenMgL < profile.oxygenMinimumMgL) 0.25f else 0f
                    val disturbance = (original.underwaterNoiseIndex * 0.18f +
                        original.pollutionIndex * 0.2f + original.fishingGearRisk * 0.25f +
                        original.vesselStrikeRisk * 0.2f + diveStress + oxygenStress).coerceIn(0f, 0.9f)
                    val conditionDelta = (foodCoverage - 0.7f) * 0.012f * dt -
                        disturbance * 0.006f * dt
                    val condition = (pop.averageBodyCondition + conditionDelta).coerceIn(0f, 1f)
                    val adultDeathRate = (profile.dailyAdultMortalityRate +
                        (1f - fit) * 0.0008f + disturbance * 0.0015f +
                        (1f - condition) * 0.001f).coerceIn(0f, 0.25f)
                    val juvenileDeathRate = (profile.dailyJuvenileMortalityRate +
                        (1f - fit) * 0.001f + disturbance * 0.002f +
                        (1f - condition) * 0.0015f).coerceIn(0f, 0.3f)
                    val calfDeathRate = (profile.dailyCalfMortalityRate +
                        (1f - fit) * 0.0015f + disturbance * 0.003f +
                        (1f - condition) * 0.002f).coerceIn(0f, 0.4f)
                    val deadAdults = pop.adults * adultDeathRate * dt
                    val deadJuveniles = pop.juveniles * juvenileDeathRate * dt
                    val deadCalves = pop.calves * calfDeathRate * dt
                    adultDeaths += deadAdults
                    juvenileDeaths += deadJuveniles
                    calfDeaths += deadCalves
                    val adults = (pop.adults - deadAdults).coerceAtLeast(0f)
                    val juvenilesAfterDeath = (pop.juveniles - deadJuveniles).coerceAtLeast(0f)
                    val calvesAfterDeath = (pop.calves - deadCalves).coerceAtLeast(0f)
                    val matured = min(juvenilesAfterDeath,
                        juvenilesAfterDeath * dt / profile.juvenileMaturationDays)
                    val dependentCalvesMatured = min(calvesAfterDeath,
                        calvesAfterDeath * dt / max(1f, profile.calfDependencyDays))
                    val remainingJuveniles = (juvenilesAfterDeath - matured).coerceAtLeast(0f)
                    val remainingCalves = (calvesAfterDeath - dependentCalvesMatured).coerceAtLeast(0f)
                    val eligibleFemales = adults * profile.femaleFraction
                    val conditionFactor = if (condition < profile.maturityConditionThreshold) 0f
                        else ((condition - profile.maturityConditionThreshold) /
                            max(EPS, 1f - profile.maturityConditionThreshold)).coerceIn(0f, 1f)
                    val newBirths = eligibleFemales * profile.annualCalvingRatePerFemale *
                        conditionFactor * fit * dt / 365f
                    births += newBirths
                    val aged = pop.meanAgeYears + dt / 365f
                    val ageDeaths = if (aged > profile.maximumAgeYears) adults * 0.02f * dt else 0f
                    adultDeaths += ageDeaths
                    val finalAdults = (adults - ageDeaths).coerceAtLeast(0f) + matured
                    val finalJuveniles = remainingJuveniles + dependentCalvesMatured
                    val finalCalves = remainingCalves + newBirths
                    val total = finalAdults + finalJuveniles + finalCalves
                    val otherIndividuals = populations.filterKeys { it != profile.speciesId }
                        .values.sumOf { it.totalIndividuals.toDouble() }.toFloat()
                    val cap = min(profile.maximumPopulation,
                        (original.carryingCapacityIndividuals - otherIndividuals).coerceAtLeast(0f))
                    val scale = if (total > cap && total > EPS) cap / total else 1f
                    populations[profile.speciesId] = MarineMammalPopulation(
                        adults = finalAdults * scale,
                        juveniles = finalJuveniles * scale,
                        calves = finalCalves * scale,
                        averageBodyCondition = condition,
                        meanAgeYears = aged
                    )
                }
                habitats[habitatId] = original.copy(preyBiomassKg = prey, populations = populations)
            }
            migrated += migrate(dt)
            elapsedDays += dt.toDouble()
            remaining -= dt
        }
        return MarineMammalAdvanceReport(deltaDays, consumed, births, adultDeaths,
            juvenileDeaths, calfDeaths, migrated, reports())
    }

    private fun migrate(dt: Float): Float {
        var moved = 0f
        // Apply each corridor transfer immediately so later sources see the updated target capacity.
        for (sourceId in habitats.keys.toList()) {
            val source = habitats[sourceId] ?: continue
            val target = source.connectedHabitatIds.mapNotNull { habitats[it] }
                .maxByOrNull { candidate ->
                    source.populations.keys.sumOf { speciesId ->
                        val profile = species.getValue(speciesId)
                        val occupancy = candidate.populations.values.sumOf {
                            it.totalIndividuals.toDouble()
                        }.toFloat() / candidate.carryingCapacityIndividuals
                        (suitability(profile, candidate) * (1f - occupancy).coerceIn(0f, 1f)).toDouble()
                    }
                } ?: continue
            var sourcePops = source.populations
            var targetPops = target.populations
            for ((speciesId, pop) in source.populations) {
                val profile = species.getValue(speciesId)
                if (suitability(profile, target) <= suitability(profile, source) + 0.05f ||
                    pop.totalIndividuals <= EPS) continue
                val targetTotal = targetPops.values.sumOf { it.totalIndividuals.toDouble() }.toFloat()
                val globalFree = (target.carryingCapacityIndividuals - targetTotal).coerceAtLeast(0f)
                val targetSpeciesCount = targetPops[speciesId]?.totalIndividuals ?: 0f
                val speciesFree = (profile.maximumPopulation - targetSpeciesCount).coerceAtLeast(0f)
                val amount = min(
                    pop.totalIndividuals * profile.migrationRatePerDay * dt,
                    min(globalFree, speciesFree)
                )
                if (amount <= EPS) continue
                val ratio = amount / pop.totalIndividuals
                val transfer = MarineMammalPopulation(
                    adults = pop.adults * ratio,
                    juveniles = pop.juveniles * ratio,
                    calves = pop.calves * ratio,
                    averageBodyCondition = pop.averageBodyCondition,
                    meanAgeYears = pop.meanAgeYears
                )
                sourcePops = sourcePops + (speciesId to pop.copy(
                    adults = (pop.adults - transfer.adults).coerceAtLeast(0f),
                    juveniles = (pop.juveniles - transfer.juveniles).coerceAtLeast(0f),
                    calves = (pop.calves - transfer.calves).coerceAtLeast(0f)
                ))
                val existing = targetPops[speciesId] ?: MarineMammalPopulation(
                    adults = 0f, averageBodyCondition = transfer.averageBodyCondition,
                    meanAgeYears = transfer.meanAgeYears
                )
                val combined = existing.totalIndividuals + transfer.totalIndividuals
                val weightedCondition = if (combined <= EPS) existing.averageBodyCondition else
                    (existing.averageBodyCondition * existing.totalIndividuals +
                        transfer.averageBodyCondition * transfer.totalIndividuals) / combined
                val weightedAge = if (combined <= EPS) existing.meanAgeYears else
                    (existing.meanAgeYears * existing.totalIndividuals +
                        transfer.meanAgeYears * transfer.totalIndividuals) / combined
                targetPops = targetPops + (speciesId to existing.copy(
                    adults = existing.adults + transfer.adults,
                    juveniles = existing.juveniles + transfer.juveniles,
                    calves = existing.calves + transfer.calves,
                    averageBodyCondition = weightedCondition,
                    meanAgeYears = weightedAge
                ))
                moved += amount
            }
            habitats[sourceId] = source.copy(populations = sourcePops)
            habitats[target.habitatId] = target.copy(populations = targetPops)
        }
        return moved
    }

    private fun suitability(profile: MarineMammalSpeciesProfile, habitat: MarineMammalHabitat): Float {
        fun range(value: Float, low: Float, optimum: Float, high: Float): Float =
            if (value <= low || value >= high) 0f
            else if (value <= optimum) (value - low) / (optimum - low)
            else (high - value) / (high - optimum)
        val temperature = range(habitat.waterTemperatureC, profile.temperatureMinC,
            profile.temperatureOptimalC, profile.temperatureMaxC)
        val salinity = range(habitat.salinityPsu, profile.salinityMinPsu,
            profile.salinityOptimalPsu, profile.salinityMaxPsu)
        val oxygen = ((habitat.dissolvedOxygenMgL - profile.oxygenMinimumMgL) /
            max(0.1f, profile.oxygenMinimumMgL * 2f)).coerceIn(0f, 1f)
        val depth = if (habitat.depthMetres <= profile.maximumForagingDepthMetres) 1f else 0.25f
        val diveDuration = if (habitat.typicalDiveDurationMinutes <= profile.maximumDiveDurationMinutes) 1f else
            (profile.maximumDiveDurationMinutes / habitat.typicalDiveDurationMinutes).coerceIn(0.1f, 1f)
        val noise = 1f - habitat.underwaterNoiseIndex * 0.55f
        val pollution = 1f - habitat.pollutionIndex * 0.65f
        val gear = 1f - habitat.fishingGearRisk * 0.7f
        val vessels = 1f - habitat.vesselStrikeRisk * 0.65f
        return (temperature * salinity * oxygen * depth * diveDuration * noise * pollution * gear * vessels).coerceIn(0f, 1f)
    }

    private fun reportFor(habitat: MarineMammalHabitat): MarineMammalHabitatReport {
        val suitability = species.mapValues { (_, profile) -> suitability(profile, habitat) }
        return MarineMammalHabitatReport(
            habitat.habitatId,
            habitat.populations.values.sumOf { it.totalIndividuals.toDouble() }.toFloat(),
            habitat.populations, suitability, habitat.preyBiomassKg,
            (habitat.underwaterNoiseIndex + habitat.pollutionIndex +
                habitat.fishingGearRisk + habitat.vesselStrikeRisk) / 4f,
            habitat.carryingCapacityIndividuals
        )
    }

    private fun validateReferences() {
        require(links.all { it.consumerSpeciesId in species }) {
            "Snapshot contains a feeding link for an unknown marine mammal species."
        }
        require(habitats.values.all { habitat ->
            habitat.populations.keys.all { it in species } &&
                habitat.populations.all { (id, pop) -> pop.totalIndividuals <= species.getValue(id).maximumPopulation + EPS } &&
                habitat.populations.values.sumOf { it.totalIndividuals.toDouble() } <= habitat.carryingCapacityIndividuals + EPS &&
                habitat.connectedHabitatIds.all { it in habitats }
        }) { "Snapshot contains invalid marine mammal populations or habitat corridors." }
    }

    private companion object { const val EPS = 0.000001f }
}
