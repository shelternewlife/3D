package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
enum class PlantReproductionMode { SELF_POLLINATING, CROSS_POLLINATING, ASEXUAL, MIXED }

@Serializable
enum class SeedDispersalMode { GRAVITY, WIND, WATER, ANIMAL, EXPLOSIVE, MANUAL }

@Serializable
data class PlantReproductionProfile(
    val speciesId: String,
    val mode: PlantReproductionMode,
    val seedsPerParentPerYear: Float,
    val pollenRangeMetres: Float = 20f,
    val dispersalRangeMetres: Float = 10f,
    val seedViability: Float = 0.7f,
    val germinationProbability: Float = 0.6f,
    val germinationDays: Float = 7f,
    val dormancyDays: Float = 0f,
    val minimumAgeDays: Float = 30f,
    val floweringStartDay: Int = 60,
    val floweringEndDay: Int = 240,
    val pollinationEfficiency: Float = 0.8f,
    val asexualOffshootsPerParentPerYear: Float = 0f,
    val seedlingSurvivalRate: Float = 0.7f,
    val preferredBiomes: Map<EnvironmentBiome, Float> = EnvironmentBiome.values().associateWith { 1f }
) {
    init {
        require(speciesId.isNotBlank())
        require(listOf(seedsPerParentPerYear, pollenRangeMetres, dispersalRangeMetres, seedViability,
            germinationProbability, germinationDays, dormancyDays, minimumAgeDays, pollinationEfficiency,
            asexualOffshootsPerParentPerYear, seedlingSurvivalRate).all { it.isFinite() })
        require(seedsPerParentPerYear >= 0f && pollenRangeMetres >= 0f && dispersalRangeMetres >= 0f)
        require(seedViability in 0f..1f && germinationProbability in 0f..1f && pollinationEfficiency in 0f..1f)
        require(germinationDays >= 0f && dormancyDays >= 0f && minimumAgeDays >= 0f)
        require(floweringStartDay in 1..365 && floweringEndDay in 1..365)
        require(asexualOffshootsPerParentPerYear >= 0f && seedlingSurvivalRate in 0f..1f)
        require(preferredBiomes.values.all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class ReproductivePlantPopulation(
    val cohortId: String,
    val speciesId: String,
    val patchId: String,
    val count: Float,
    val ageDays: Float,
    val health: Float = 1f,
    val flowering: Boolean = false
) {
    init {
        require(cohortId.isNotBlank() && speciesId.isNotBlank() && patchId.isNotBlank())
        require(listOf(count, ageDays, health).all { it.isFinite() })
        require(count >= 0f && ageDays >= 0f && health in 0f..1f)
    }
}

@Serializable
data class PlantReproductionPatch(
    val id: String,
    val biome: EnvironmentBiome,
    val centerXMetres: Float,
    val centerZMetres: Float,
    val soilMoisture: Float = 0.5f,
    val disturbance: Float = 0f,
    val pollinatorAbundance: Float = 1f
) {
    init {
        require(id.isNotBlank() && centerXMetres.isFinite() && centerZMetres.isFinite())
        require(soilMoisture.isFinite() && soilMoisture in 0f..1f)
        require(disturbance.isFinite() && disturbance in 0f..1f)
        require(pollinatorAbundance.isFinite() && pollinatorAbundance in 0f..1f)
    }
}

@Serializable
data class PlantSeedLot(
    val id: String,
    val speciesId: String,
    val originPatchId: String,
    val targetPatchId: String,
    val count: Float,
    val ageDays: Float = 0f,
    val viableFraction: Float,
    val dispersalMode: SeedDispersalMode,
    val parentCohortId: String
) {
    init {
        require(id.isNotBlank() && speciesId.isNotBlank() && originPatchId.isNotBlank() && targetPatchId.isNotBlank())
        require(parentCohortId.isNotBlank())
        require(listOf(count, ageDays, viableFraction).all { it.isFinite() })
        require(count >= 0f && ageDays >= 0f && viableFraction in 0f..1f)
    }
}

@Serializable
data class PlantReproductionSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val currentDayOfYear: Int = 1,
    val profiles: List<PlantReproductionProfile> = emptyList(),
    val populations: List<ReproductivePlantPopulation> = emptyList(),
    val patches: List<PlantReproductionPatch> = emptyList(),
    val seedBank: List<PlantSeedLot> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(currentDayOfYear in 1..365)
        require(profiles.map { it.speciesId }.distinct().size == profiles.size)
        require(populations.map { it.cohortId }.distinct().size == populations.size)
        require(patches.map { it.id }.distinct().size == patches.size)
        require(seedBank.map { it.id }.distinct().size == seedBank.size)
    }
}

data class PlantReproductionReport(
    val daysAdvanced: Float,
    val seedsProduced: Float,
    val seedsDispersed: Float,
    val seedsGerminated: Float,
    val seedlingsEstablished: Float,
    val asexualOffshoots: Float,
    val seedsLost: Float,
    val seedBankCount: Float,
    val populations: List<ReproductivePlantPopulation>,
    val seedBank: List<PlantSeedLot>
)

/**
 * Functional plant reproduction model: pollination, seed production, dispersal, dormancy,
 * germination and clonal propagation. It exports established cohorts for the growth system.
 */
class PlantReproductionSystem(initial: PlantReproductionSnapshot = PlantReproductionSnapshot()) {
    private val profiles = linkedMapOf<String, PlantReproductionProfile>().apply { initial.profiles.forEach { put(it.speciesId, it) } }
    private val populations = linkedMapOf<String, ReproductivePlantPopulation>().apply { initial.populations.forEach { put(it.cohortId, it) } }
    private val patches = linkedMapOf<String, PlantReproductionPatch>().apply { initial.patches.forEach { put(it.id, it) } }
    private val seedBank = linkedMapOf<String, PlantSeedLot>().apply { initial.seedBank.forEach { put(it.id, it) } }
    var elapsedDays: Double = initial.elapsedDays
        private set
    var currentDayOfYear: Int = initial.currentDayOfYear
        private set

    init { validateReferences() }

    fun registerProfile(profile: PlantReproductionProfile) {
        require(profile.speciesId !in profiles) { "Reproduction profile already exists: ${profile.speciesId}" }
        profiles[profile.speciesId] = profile
    }

    fun addPatch(patch: PlantReproductionPatch) {
        require(patch.id !in patches) { "Reproduction patch already exists: ${patch.id}" }
        patches[patch.id] = patch
    }

    fun addPopulation(population: ReproductivePlantPopulation) {
        require(population.cohortId !in populations) { "Plant cohort already exists: ${population.cohortId}" }
        require(population.speciesId in profiles && population.patchId in patches) { "Unknown species or patch." }
        populations[population.cohortId] = population
    }

    fun updatePatch(patchId: String, soilMoisture: Float? = null, disturbance: Float? = null,
        pollinatorAbundance: Float? = null) {
        val patch = patches[patchId] ?: error("Unknown reproduction patch: $patchId")
        patches[patchId] = patch.copy(
            soilMoisture = soilMoisture ?: patch.soilMoisture,
            disturbance = disturbance ?: patch.disturbance,
            pollinatorAbundance = pollinatorAbundance ?: patch.pollinatorAbundance
        ).also {
            require(it.soilMoisture.isFinite() && it.soilMoisture in 0f..1f)
            require(it.disturbance.isFinite() && it.disturbance in 0f..1f)
            require(it.pollinatorAbundance.isFinite() && it.pollinatorAbundance in 0f..1f)
        }
    }

    fun setFlowering(cohortId: String, flowering: Boolean) {
        val plant = populations[cohortId] ?: error("Unknown plant cohort: $cohortId")
        populations[cohortId] = plant.copy(flowering = flowering)
    }

    /** Manually add seeds, useful for seed-bank imports, harvesting and testing. */
    fun addSeeds(lot: PlantSeedLot) {
        require(lot.id !in seedBank && lot.speciesId in profiles && lot.originPatchId in patches && lot.targetPatchId in patches)
        seedBank[lot.id] = lot
    }

    fun snapshot() = PlantReproductionSnapshot(
        elapsedDays = elapsedDays, currentDayOfYear = currentDayOfYear,
        profiles = profiles.values.toList(), populations = populations.values.toList(),
        patches = patches.values.toList(), seedBank = seedBank.values.toList()
    )

    fun advance(deltaDays: Float, dispersalMode: SeedDispersalMode = SeedDispersalMode.WIND): PlantReproductionReport {
        require(deltaDays.isFinite() && deltaDays in 0f..365f)
        var remaining = deltaDays
        var produced = 0f; var dispersed = 0f; var germinated = 0f
        var established = 0f; var offshoots = 0f; var lost = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 1f)
            val stepDay = currentDayOfYear
            val newLots = mutableListOf<PlantSeedLot>()
            for ((id, plant) in populations.toMap()) {
                val profile = profiles.getValue(plant.speciesId)
                val patch = patches.getValue(plant.patchId)
                val inSeason = if (profile.floweringStartDay <= profile.floweringEndDay)
                    stepDay in profile.floweringStartDay..profile.floweringEndDay
                else stepDay >= profile.floweringStartDay || stepDay <= profile.floweringEndDay
                val floweringFactor = if (plant.flowering && inSeason && plant.ageDays >= profile.minimumAgeDays) 1f else 0f
                val pollenFactor = when (profile.mode) {
                    PlantReproductionMode.SELF_POLLINATING -> 1f
                    PlantReproductionMode.CROSS_POLLINATING -> {
                        val donors = populations.values.any { donor ->
                            donor.cohortId != id && donor.speciesId == plant.speciesId && donor.flowering &&
                                donor.ageDays >= profile.minimumAgeDays &&
                                distance(patch, patches.getValue(donor.patchId)) <= profile.pollenRangeMetres
                        }
                        if (donors) patch.pollinatorAbundance else 0f
                    }
                    PlantReproductionMode.ASEXUAL -> 0f
                    PlantReproductionMode.MIXED -> {
                        val donors = populations.values.any { donor ->
                            donor.cohortId != id && donor.speciesId == plant.speciesId && donor.flowering &&
                                distance(patch, patches.getValue(donor.patchId)) <= profile.pollenRangeMetres
                        }
                        if (donors) max(0.35f, patch.pollinatorAbundance) else 0.35f
                    }
                }
                if (floweringFactor > 0f && pollenFactor > 0f) {
                    val seeds = profile.seedsPerParentPerYear * plant.count * dt / 365f *
                        plant.health * profile.pollinationEfficiency * pollenFactor *
                        (1f - patch.disturbance * 0.8f)
                    if (seeds > EPS) {
                        val viable = seeds * profile.seedViability
                        val target = chooseDispersalTarget(patch, profile, dispersalMode)
                        newLots += PlantSeedLot(
                            "seed-${id}-${(elapsedDays + dt).toLong()}-${seedBank.size + newLots.size}",
                            plant.speciesId, plant.patchId, target.id, viable, 0f,
                            profile.seedViability, dispersalMode, id
                        )
                        produced += seeds
                        dispersed += viable
                    }
                }
                if (profile.mode == PlantReproductionMode.ASEXUAL || profile.mode == PlantReproductionMode.MIXED) {
                    val clones = profile.asexualOffshootsPerParentPerYear * plant.count * dt / 365f *
                        plant.health * (1f - patch.disturbance)
                    if (clones > EPS) {
                        val cloneId = "clone-${id}-${(elapsedDays + dt).toLong()}"
                        val existing = populations[cloneId]
                        populations[cloneId] = if (existing == null)
                            ReproductivePlantPopulation(cloneId, plant.speciesId, plant.patchId, clones, 0f, plant.health)
                        else existing.copy(count = existing.count + clones)
                        offshoots += clones
                    }
                }
            }
            newLots.forEach { seedBank[it.id] = it }
            val updatedLots = mutableListOf<PlantSeedLot>()
            for ((seedId, lot) in seedBank.toMap()) {
                val profile = profiles.getValue(lot.speciesId)
                val patch = patches.getValue(lot.targetPatchId)
                val age = lot.ageDays + dt
                val viableCount = lot.count * lot.viableFraction
                val viabilityLoss = (0.0005f + patch.disturbance * 0.003f) * dt
                val surviving = (lot.count - lot.count * viabilityLoss).coerceAtLeast(0f)
                lost += lot.count - surviving
                val canGerminate = age >= profile.dormancyDays && age >= profile.germinationDays &&
                    patch.soilMoisture >= 0.15f && (profile.preferredBiomes[patch.biome] ?: 0f) > 0f
                if (canGerminate && viableCount > EPS) {
                    val probability = profile.germinationProbability * patch.soilMoisture *
                        (1f - patch.disturbance) * (profile.preferredBiomes[patch.biome] ?: 0f)
                    val germinatingSeeds = min(surviving, viableCount) * probability
                    val seedlings = germinatingSeeds * profile.seedlingSurvivalRate
                    if (germinatingSeeds > EPS) {
                        val seedlingId = "seedling-${seedId}"
                        val existing = populations[seedlingId]
                        populations[seedlingId] = if (existing == null)
                            ReproductivePlantPopulation(seedlingId, lot.speciesId, lot.targetPatchId, seedlings, 0f)
                        else existing.copy(count = existing.count + seedlings)
                        germinated += germinatingSeeds
                        established += seedlings
                    }
                    val remainder = (surviving - germinatingSeeds).coerceAtLeast(0f)
                    if (remainder > EPS) updatedLots += lot.copy(count = remainder, ageDays = age)
                } else if (surviving > EPS) updatedLots += lot.copy(count = surviving, ageDays = age)
                seedBank.remove(seedId)
            }
            updatedLots.forEach { seedBank[it.id] = it }
            populations.replaceAll { _, plant -> plant.copy(ageDays = plant.ageDays + dt) }
            elapsedDays += dt.toDouble()
            currentDayOfYear = ((currentDayOfYear - 1 + dt.toInt()) % 365) + 1
            remaining -= dt
        }
        return PlantReproductionReport(deltaDays, produced, dispersed, germinated, established, offshoots,
            lost, seedBank.values.sumOf { it.count.toDouble() }.toFloat(), populations.values.toList(), seedBank.values.toList())
    }

    /** Converts established reproduction cohorts into PlantGrowthSystem-compatible seedlings. */
    fun exportSeedlings(): List<PlantCohort> = populations.values
        .filter { it.cohortId.startsWith("seedling-") || it.cohortId.startsWith("clone-") }
        .map { plant -> PlantCohort(plant.cohortId, plant.speciesId, plant.count, plant.ageDays,
            0.001f, plant.health, PlantLifeStage.SEEDLING) }

    private fun chooseDispersalTarget(origin: PlantReproductionPatch, profile: PlantReproductionProfile,
        mode: SeedDispersalMode): PlantReproductionPatch {
        val candidates = patches.values.filter { candidate ->
            (profile.preferredBiomes[candidate.biome] ?: 0f) > 0f &&
                distance(origin, candidate) <= profile.dispersalRangeMetres
        }
        if (candidates.isEmpty()) return origin
        return when (mode) {
            SeedDispersalMode.GRAVITY -> origin
            SeedDispersalMode.WIND, SeedDispersalMode.EXPLOSIVE -> candidates.maxByOrNull {
                val dx = it.centerXMetres - origin.centerXMetres
                val dz = it.centerZMetres - origin.centerZMetres
                dx + dz
            } ?: origin
            SeedDispersalMode.WATER -> candidates.filter { it.soilMoisture >= origin.soilMoisture }
                .maxByOrNull { it.soilMoisture } ?: origin
            SeedDispersalMode.ANIMAL -> candidates.filter { it.id != origin.id }
                .minByOrNull { distance(origin, it) } ?: origin
            SeedDispersalMode.MANUAL -> origin
        }
    }

    private fun distance(a: PlantReproductionPatch, b: PlantReproductionPatch): Float {
        val dx = a.centerXMetres - b.centerXMetres
        val dz = a.centerZMetres - b.centerZMetres
        return sqrt(dx * dx + dz * dz)
    }

    private fun validateReferences() {
        require(populations.values.all { it.speciesId in profiles && it.patchId in patches })
        require(seedBank.values.all { it.speciesId in profiles && it.originPatchId in patches && it.targetPatchId in patches })
    }

    private companion object { const val EPS = 0.000001f }
}
