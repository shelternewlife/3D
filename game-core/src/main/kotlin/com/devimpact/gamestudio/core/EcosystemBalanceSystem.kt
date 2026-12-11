package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
enum class EcosystemTrophicRole { PRODUCER, HERBIVORE, CARNIVORE, OMNIVORE, DECOMPOSER }

@Serializable
data class EcosystemSpecies(
    val id: String,
    val role: EcosystemTrophicRole,
    val maxDensityPerHectare: Float,
    val reproductionRatePerYear: Float,
    val mortalityRatePerYear: Float,
    val foodDemandKgPerIndividualYear: Float = 0f,
    val waterDemandLitresPerIndividualDay: Float = 0f,
    val temperatureMinC: Float = -20f,
    val temperatureMaxC: Float = 45f,
    val habitatPreference: Map<EnvironmentBiome, Float> = EnvironmentBiome.values().associateWith { 1f }
) {
    init {
        require(id.isNotBlank())
        require(maxDensityPerHectare.isFinite() && maxDensityPerHectare > 0f)
        require(reproductionRatePerYear.isFinite() && reproductionRatePerYear in 0f..20f)
        require(mortalityRatePerYear.isFinite() && mortalityRatePerYear in 0f..20f)
        require(foodDemandKgPerIndividualYear.isFinite() && foodDemandKgPerIndividualYear >= 0f)
        require(waterDemandLitresPerIndividualDay.isFinite() && waterDemandLitresPerIndividualDay >= 0f)
        require(temperatureMinC.isFinite() && temperatureMaxC.isFinite() && temperatureMinC < temperatureMaxC)
        require(habitatPreference.values.all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class EcosystemPredationLink(
    val predatorSpeciesId: String,
    val preySpeciesId: String,
    val killsPerPredatorYearAtFullPrey: Float,
    val preyBiomassKg: Float,
    val conversionEfficiency: Float = 0.12f
) {
    init {
        require(predatorSpeciesId.isNotBlank() && preySpeciesId.isNotBlank() && predatorSpeciesId != preySpeciesId)
        require(killsPerPredatorYearAtFullPrey.isFinite() && killsPerPredatorYearAtFullPrey >= 0f)
        require(preyBiomassKg.isFinite() && preyBiomassKg > 0f)
        require(conversionEfficiency.isFinite() && conversionEfficiency in 0f..1f)
    }
}

@Serializable
data class EcosystemHabitat(
    val id: String,
    val biome: EnvironmentBiome,
    val areaHectares: Float,
    val vegetationBiomassKg: Float,
    val freshwaterLitres: Float,
    val shelterIndex: Float = 0.7f,
    val pollutionIndex: Float = 0f,
    val disturbanceIndex: Float = 0f,
    val temperatureC: Float = 20f,
    val connectedHabitatIds: List<String> = emptyList(),
    val populations: Map<String, Float> = emptyMap()
) {
    init {
        require(id.isNotBlank() && areaHectares.isFinite() && areaHectares > 0f)
        require(vegetationBiomassKg.isFinite() && vegetationBiomassKg >= 0f)
        require(freshwaterLitres.isFinite() && freshwaterLitres >= 0f)
        require(listOf(shelterIndex, pollutionIndex, disturbanceIndex).all { it.isFinite() && it in 0f..1f })
        require(temperatureC.isFinite())
        require(connectedHabitatIds.none { it == id } && connectedHabitatIds.distinct().size == connectedHabitatIds.size)
        require(populations.values.all { it.isFinite() && it >= 0f })
    }
}

@Serializable
data class EcosystemSnapshot(
    val version: Int = 1,
    val simulationDays: Double = 0.0,
    val species: List<EcosystemSpecies> = emptyList(),
    val predationLinks: List<EcosystemPredationLink> = emptyList(),
    val habitats: List<EcosystemHabitat> = emptyList()
) {
    init {
        require(version == 1 && simulationDays.isFinite() && simulationDays >= 0.0)
        require(species.map { it.id }.distinct().size == species.size)
        require(habitats.map { it.id }.distinct().size == habitats.size)
    }
}

data class EcosystemHabitatReport(
    val habitatId: String,
    val habitatQuality: Float,
    val biodiversityIndex: Float,
    val totalIndividuals: Float,
    val vegetationBiomassKg: Float,
    val freshwaterLitres: Float,
    val pollutionIndex: Float,
    val populations: Map<String, Float>
)

data class EcosystemAdvanceReport(
    val daysAdvanced: Float,
    val births: Float,
    val naturalDeaths: Float,
    val predationDeaths: Float,
    val migratedIndividuals: Float,
    val habitats: List<EcosystemHabitatReport>
)

/**
 * Deterministic ecosystem simulation. Population growth is constrained by habitat carrying
 * capacity, food, water, shelter, temperature and disturbance. Predator/prey links, grazing,
 * seasonal plant regeneration and habitat-to-habitat dispersal update the actual state.
 * Quantities are continuous population estimates (not individual scene entities).
 */
class EcosystemBalanceSystem(initial: EcosystemSnapshot = EcosystemSnapshot()) {
    private val species = linkedMapOf<String, EcosystemSpecies>().apply { initial.species.forEach { put(it.id, it) } }
    private val predationLinks = initial.predationLinks.toMutableList()
    private val habitats = linkedMapOf<String, EcosystemHabitat>().apply { initial.habitats.forEach { put(it.id, it) } }
    var simulationDays: Double = initial.simulationDays
        private set

    init {
        validateReferences()
    }

    fun registerSpecies(value: EcosystemSpecies) {
        require(value.id !in species) { "Species already registered: ${value.id}" }
        species[value.id] = value
    }

    fun addPredationLink(value: EcosystemPredationLink) {
        require(value !in predationLinks)
        require(species[value.predatorSpeciesId]?.role in setOf(EcosystemTrophicRole.CARNIVORE, EcosystemTrophicRole.OMNIVORE))
        require(species.containsKey(value.preySpeciesId))
        predationLinks += value
    }

    fun addHabitat(value: EcosystemHabitat) {
        require(value.id !in habitats) { "Habitat already exists: ${value.id}" }
        require(value.populations.keys.all { it in species }) { "Habitat contains an unknown species." }
        habitats[value.id] = value
        validateHabitatConnections()
    }

    fun setPopulation(habitatId: String, speciesId: String, individuals: Float) {
        require(individuals.isFinite() && individuals >= 0f)
        require(speciesId in species) { "Unknown species: $speciesId" }
        val habitat = habitats[habitatId] ?: error("Unknown habitat: $habitatId")
        habitats[habitatId] = habitat.copy(populations = habitat.populations + (speciesId to individuals))
    }

    /** External world systems can feed measured water, pollution, disturbance and temperature. */
    fun updateHabitatConditions(
        habitatId: String,
        freshwaterLitres: Float? = null,
        pollutionIndex: Float? = null,
        disturbanceIndex: Float? = null,
        temperatureC: Float? = null,
        shelterIndex: Float? = null
    ) {
        val habitat = habitats[habitatId] ?: error("Unknown habitat: $habitatId")
        habitats[habitatId] = habitat.copy(
            freshwaterLitres = freshwaterLitres ?: habitat.freshwaterLitres,
            pollutionIndex = pollutionIndex ?: habitat.pollutionIndex,
            disturbanceIndex = disturbanceIndex ?: habitat.disturbanceIndex,
            temperatureC = temperatureC ?: habitat.temperatureC,
            shelterIndex = shelterIndex ?: habitat.shelterIndex
        )
    }

    fun snapshot(): EcosystemSnapshot = EcosystemSnapshot(
        simulationDays = simulationDays,
        species = species.values.toList(),
        predationLinks = predationLinks.toList(),
        habitats = habitats.values.toList()
    )

    fun habitatReports(): List<EcosystemHabitatReport> = habitats.values.map(::reportFor)

    /** Advances in bounded substeps for stable results at different frame rates. */
    fun advance(deltaDays: Float): EcosystemAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..30f)
        if (deltaDays == 0f) return makeReport(0f, 0f, 0f, 0f, 0f)
        var remaining = deltaDays
        var births = 0f
        var deaths = 0f
        var predationDeaths = 0f
        var migrated = 0f
        while (remaining > 0.00001f) {
            val dt = min(remaining, 0.25f)
            val updates = habitats.mapValues { (_, habitat) -> habitat.copy(populations = habitat.populations.toMutableMap()) }.toMutableMap()
            for ((id, habitat) in updates.toMap()) {
                val quality = habitatQuality(habitat)
                val populations = habitat.populations.toMutableMap()
                val oldPopulations = habitat.populations
                for ((speciesId, definition) in species) {
                    val current = oldPopulations[speciesId] ?: 0f
                    if (current <= 0f) continue
                    val capacity = carryingCapacity(definition, habitat, quality, oldPopulations)
                    val crowding = if (capacity <= 0f) 1f else (1f - current / capacity).coerceIn(-1f, 1f)
                    val foodFactor = foodAvailability(definition, habitat, oldPopulations)
                    val waterFactor = waterAvailability(definition, habitat)
                    val temperatureFactor = temperatureSuitability(definition, habitat.temperatureC)
                    val stress = (1f - quality) * 0.35f
                    val netRate = definition.reproductionRatePerYear * crowding.coerceAtLeast(0f) *
                        foodFactor * waterFactor * temperatureFactor -
                        definition.mortalityRatePerYear * (1f + stress + (1f - foodFactor) + (1f - waterFactor))
                    val change = current * netRate * (dt / 365f)
                    val next = (current + change).coerceAtLeast(0f)
                    if (change > 0f) births += change else deaths += -change
                    populations[speciesId] = next
                }
                // Predation removes prey and converts a fraction of consumed prey biomass to predator growth.
                for (link in predationLinks) {
                    val predator = populations[link.predatorSpeciesId] ?: 0f
                    val prey = populations[link.preySpeciesId] ?: 0f
                    if (predator <= 0f || prey <= 0f) continue
                    val preyCapacity = carryingCapacity(species.getValue(link.preySpeciesId), habitat, quality, oldPopulations)
                    val preyAvailability = if (preyCapacity <= 0f) 0f else (prey / preyCapacity).coerceIn(0f, 1f)
                    val kills = min(prey, predator * link.killsPerPredatorYearAtFullPrey *
                        preyAvailability * (dt / 365f))
                    populations[link.preySpeciesId] = (populations.getValue(link.preySpeciesId) - kills).coerceAtLeast(0f)
                    val gain = kills * link.preyBiomassKg * link.conversionEfficiency /
                        max(0.1f, species.getValue(link.predatorSpeciesId).foodDemandKgPerIndividualYear)
                    populations[link.predatorSpeciesId] = populations.getValue(link.predatorSpeciesId) + gain
                    predationDeaths += kills
                    births += gain
                }
                // Herbivores and omnivores consume plant biomass; vegetation regrows with seasonal limits.
                val grazers = species.values.filter { it.role == EcosystemTrophicRole.HERBIVORE || it.role == EcosystemTrophicRole.OMNIVORE }
                val consumption = grazers.sumOf { def ->
                    (populations[def.id] ?: 0f).toDouble() * def.foodDemandKgPerIndividualYear.toDouble() * dt.toDouble() / 365.0
                }.toFloat()
                val seasonal = 0.55f + 0.45f * sin(2.0 * PI * ((simulationDays + dt * 0.5f) % 365.0) / 365.0).toFloat()
                val regen = habitat.areaHectares * 18f * quality * seasonal * (dt / 365f)
                val vegetation = (habitat.vegetationBiomassKg + regen - consumption).coerceAtLeast(0f)
                val waterUse = species.values.sumOf { def ->
                    (populations[def.id] ?: 0f).toDouble() * def.waterDemandLitresPerIndividualDay.toDouble() * dt.toDouble()
                }.toFloat()
                updates[id] = habitat.copy(
                    vegetationBiomassKg = vegetation,
                    freshwaterLitres = (habitat.freshwaterLitres - waterUse).coerceAtLeast(0f),
                    populations = populations
                )
            }
            val movement = disperse(updates, dt)
            migrated += movement
            habitats.clear()
            habitats.putAll(updates)
            simulationDays += dt.toDouble()
            remaining -= dt
        }
        return makeReport(deltaDays, births, deaths, predationDeaths, migrated)
    }

    fun habitatQuality(habitat: EcosystemHabitat): Float {
        val vegetationFactor = (habitat.vegetationBiomassKg / max(1f, habitat.areaHectares * 1200f)).coerceIn(0f, 1f)
        val waterFactor = (habitat.freshwaterLitres / max(1f, habitat.areaHectares * 50000f)).coerceIn(0f, 1f)
        val thermal = species.values.map { temperatureSuitability(it, habitat.temperatureC) }.average().toFloat().let { if (it.isNaN()) 1f else it }
        return (0.25f + 0.25f * vegetationFactor + 0.2f * waterFactor + 0.15f * habitat.shelterIndex +
            0.15f * thermal - 0.25f * habitat.pollutionIndex - 0.2f * habitat.disturbanceIndex).coerceIn(0f, 1f)
    }

    private fun carryingCapacity(def: EcosystemSpecies, habitat: EcosystemHabitat, quality: Float, populations: Map<String, Float>): Float {
        val preference = def.habitatPreference[habitat.biome] ?: 0.5f
        val resource = when (def.role) {
            EcosystemTrophicRole.PRODUCER -> 1f
            EcosystemTrophicRole.HERBIVORE, EcosystemTrophicRole.OMNIVORE ->
                (habitat.vegetationBiomassKg / max(1f, habitat.areaHectares * 300f)).coerceIn(0.05f, 1f)
            EcosystemTrophicRole.CARNIVORE -> {
                val prey = predationLinks.filter { it.predatorSpeciesId == def.id }.sumOf { (populations[it.preySpeciesId] ?: 0f).toDouble() }.toFloat()
                (prey / max(1f, habitat.areaHectares * 2f)).coerceIn(0.02f, 1f)
            }
            EcosystemTrophicRole.DECOMPOSER -> (habitat.vegetationBiomassKg / max(1f, habitat.areaHectares * 100f)).coerceIn(0.1f, 1f)
        }
        return habitat.areaHectares * def.maxDensityPerHectare * quality * preference * resource
    }

    private fun foodAvailability(def: EcosystemSpecies, habitat: EcosystemHabitat, populations: Map<String, Float>): Float {
        if (def.foodDemandKgPerIndividualYear <= 0f) return 1f
        val available = when (def.role) {
            EcosystemTrophicRole.HERBIVORE, EcosystemTrophicRole.OMNIVORE -> habitat.vegetationBiomassKg
            EcosystemTrophicRole.CARNIVORE -> predationLinks.filter { it.predatorSpeciesId == def.id }
                .sumOf { (populations[it.preySpeciesId] ?: 0f).toDouble() * it.preyBiomassKg }.toFloat()
            else -> habitat.vegetationBiomassKg * 0.2f
        }
        val annualNeed = (populations[def.id] ?: 0f) * def.foodDemandKgPerIndividualYear
        return if (annualNeed <= 0f) 1f else (available / annualNeed).coerceIn(0.05f, 1f)
    }

    private fun waterAvailability(def: EcosystemSpecies, habitat: EcosystemHabitat): Float {
        val need = def.waterDemandLitresPerIndividualDay
        if (need <= 0f) return 1f
        val totalNeed = (habitat.populations[def.id] ?: 0f) * need * 30f
        return if (totalNeed <= 0f) 1f else (habitat.freshwaterLitres / totalNeed).coerceIn(0.05f, 1f)
    }

    private fun temperatureSuitability(def: EcosystemSpecies, temperature: Float): Float = when {
        temperature < def.temperatureMinC || temperature > def.temperatureMaxC -> 0f
        else -> {
            val midpoint = (def.temperatureMinC + def.temperatureMaxC) * 0.5f
            val halfRange = (def.temperatureMaxC - def.temperatureMinC) * 0.5f
            (1f - abs(temperature - midpoint) / halfRange * 0.35f).coerceIn(0.4f, 1f)
        }
    }

    private fun disperse(state: MutableMap<String, EcosystemHabitat>, dt: Float): Float {
        var total = 0f
        val transfers = mutableListOf<Triple<String, String, Map<String, Float>>>()
        for ((sourceId, source) in state) {
            for (targetId in source.connectedHabitatIds) {
                val target = state[targetId] ?: continue
                if (sourceId >= targetId) continue
                val sourceQ = habitatQuality(source)
                val targetQ = habitatQuality(target)
                for (def in species.values) {
                    val from = source.populations[def.id] ?: 0f
                    if (from <= 0f) continue
                    val fraction = (def.reproductionRatePerYear * 0.02f + 0.01f) * (dt / 365f)
                    val gradient = ((targetQ - sourceQ) * 0.5f + 0.5f).coerceIn(0f, 1f)
                    val amount = min(from * 0.02f, from * fraction * gradient)
                    if (amount > 0f) {
                        transfers += Triple(sourceId, targetId, mapOf(def.id to amount))
                        total += amount
                    }
                }
            }
        }
        for ((fromId, toId, values) in transfers) {
            val from = state.getValue(fromId)
            val to = state.getValue(toId)
            var fromPop = from.populations
            var toPop = to.populations
            values.forEach { (id, amount) ->
                fromPop = fromPop + (id to ((fromPop[id] ?: 0f) - amount).coerceAtLeast(0f))
                toPop = toPop + (id to ((toPop[id] ?: 0f) + amount))
            }
            state[fromId] = from.copy(populations = fromPop)
            state[toId] = to.copy(populations = toPop)
        }
        return total
    }

    private fun reportFor(habitat: EcosystemHabitat): EcosystemHabitatReport {
        val total = habitat.populations.values.sum()
        val present = habitat.populations.values.count { it > 0.01f }
        val richness = if (species.isEmpty()) 0f else present.toFloat() / species.size
        val shares = habitat.populations.values.filter { it > 0f }.map { it / total.coerceAtLeast(0.0001f) }
        val evenness = if (shares.size <= 1) 0f else (-shares.sumOf { (it * ln(it)).toDouble() } / ln(shares.size.toDouble())).toFloat()
        return EcosystemHabitatReport(habitat.id, habitatQuality(habitat), (richness * 0.5f + evenness * 0.5f).coerceIn(0f, 1f),
            total, habitat.vegetationBiomassKg, habitat.freshwaterLitres, habitat.pollutionIndex, habitat.populations)
    }

    private fun makeReport(days: Float, births: Float, deaths: Float, predation: Float, migrated: Float) =
        EcosystemAdvanceReport(days, births, deaths, predation, migrated, habitatReports())

    private fun validateReferences() {
        require(predationLinks.all { it.predatorSpeciesId in species && it.preySpeciesId in species })
        require(habitats.values.all { habitat -> habitat.populations.keys.all { it in species } })
        validateHabitatConnections()
    }

    private fun validateHabitatConnections() {
        require(habitats.values.all { habitat -> habitat.connectedHabitatIds.all { it in habitats } }) {
            "Every habitat corridor must reference an existing habitat."
        }
    }
}
