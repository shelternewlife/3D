package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
enum class PlantSpreadMode { GRAVITY, WIND, WATER, ANIMAL, EXPLOSIVE, MANUAL }

@Serializable
data class PlantSpreadSpeciesProfile(
    val speciesId: String,
    val seedsPerParentPerYear: Float,
    val dispersalDistanceMetres: Float,
    val seedViability: Float = 0.7f,
    val germinationProbability: Float = 0.5f,
    val establishmentProbability: Float = 0.6f,
    val maturityDays: Float = 180f,
    val maxDensityPerHectare: Float = 10000f,
    val preferredBiomes: Map<EnvironmentBiome, Float> = EnvironmentBiome.values().associateWith { 1f },
    val vegetativeOffshootsPerParentPerYear: Float = 0f
) {
    init {
        require(speciesId.isNotBlank())
        require(listOf(seedsPerParentPerYear, dispersalDistanceMetres, seedViability, germinationProbability,
            establishmentProbability, maturityDays, maxDensityPerHectare, vegetativeOffshootsPerParentPerYear).all { it.isFinite() })
        require(seedsPerParentPerYear >= 0f && dispersalDistanceMetres >= 0f)
        require(seedViability in 0f..1f && germinationProbability in 0f..1f && establishmentProbability in 0f..1f)
        require(maturityDays >= 0f && maxDensityPerHectare > 0f && vegetativeOffshootsPerParentPerYear >= 0f)
        require(preferredBiomes.values.all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class PlantSpreadPopulation(
    val cohortId: String,
    val speciesId: String,
    val count: Float,
    val ageDays: Float,
    val health: Float = 1f
) {
    init {
        require(cohortId.isNotBlank() && speciesId.isNotBlank())
        require(listOf(count, ageDays, health).all { it.isFinite() })
        require(count >= 0f && ageDays >= 0f && health in 0f..1f)
    }
}

@Serializable
data class PlantSpreadPatch(
    val id: String,
    val biome: EnvironmentBiome,
    val centerXMetres: Float,
    val centerZMetres: Float,
    val areaSquareMetres: Float,
    val soilMoisture: Float = 0.5f,
    val disturbance: Float = 0f,
    val barrierResistance: Float = 0f,
    val waterConnected: Boolean = false,
    val populations: List<PlantSpreadPopulation> = emptyList()
) {
    init {
        require(id.isNotBlank())
        require(listOf(centerXMetres, centerZMetres, areaSquareMetres, soilMoisture, disturbance, barrierResistance).all { it.isFinite() })
        require(areaSquareMetres > 0f && soilMoisture in 0f..1f && disturbance in 0f..1f && barrierResistance in 0f..1f)
        require(populations.map { it.cohortId }.distinct().size == populations.size)
    }
}

@Serializable
data class PlantSeedRain(
    val id: String,
    val speciesId: String,
    val sourcePatchId: String,
    val targetPatchId: String,
    val seedCount: Float,
    val ageDays: Float = 0f,
    val viability: Float,
    val mode: PlantSpreadMode
) {
    init {
        require(id.isNotBlank() && speciesId.isNotBlank() && sourcePatchId.isNotBlank() && targetPatchId.isNotBlank())
        require(listOf(seedCount, ageDays, viability).all { it.isFinite() })
        require(seedCount >= 0f && ageDays >= 0f && viability in 0f..1f)
    }
}

@Serializable
data class PlantSpreadSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val profiles: List<PlantSpreadSpeciesProfile> = emptyList(),
    val patches: List<PlantSpreadPatch> = emptyList(),
    val seedRain: List<PlantSeedRain> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(profiles.map { it.speciesId }.distinct().size == profiles.size)
        require(patches.map { it.id }.distinct().size == patches.size)
        require(seedRain.map { it.id }.distinct().size == seedRain.size)
    }
}

data class PlantSpreadAdvanceReport(
    val daysAdvanced: Float,
    val seedsProduced: Float,
    val seedsDispersed: Float,
    val seedsGerminated: Float,
    val seedlingsEstablished: Float,
    val vegetativeOffshoots: Float,
    val failedSeeds: Float,
    val colonizedPatches: List<String>,
    val patches: List<PlantSpreadPatch>
)

/**
 * Spatial plant range expansion: seed production, vector-aware dispersal, seed-bank ageing,
 * germination, establishment, density limits and vegetative spread between habitat patches.
 */
class PlantDispersalSystem(initial: PlantSpreadSnapshot = PlantSpreadSnapshot()) {
    private val profiles = linkedMapOf<String, PlantSpreadSpeciesProfile>().apply { initial.profiles.forEach { put(it.speciesId, it) } }
    private val patches = linkedMapOf<String, PlantSpreadPatch>().apply { initial.patches.forEach { put(it.id, it) } }
    private val seedRain = linkedMapOf<String, PlantSeedRain>().apply { initial.seedRain.forEach { put(it.id, it) } }
    var elapsedDays: Double = initial.elapsedDays
        private set

    init { validateReferences() }

    fun registerProfile(profile: PlantSpreadSpeciesProfile) {
        require(profile.speciesId !in profiles) { "Spread profile already registered: ${profile.speciesId}" }
        profiles[profile.speciesId] = profile
    }

    fun addPatch(patch: PlantSpreadPatch) {
        require(patch.id !in patches) { "Spread patch already exists: ${patch.id}" }
        require(patch.populations.all { it.speciesId in profiles }) { "Patch contains an unknown species." }
        patches[patch.id] = patch
    }

    fun addPopulation(patchId: String, population: PlantSpreadPopulation) {
        val patch = patches[patchId] ?: error("Unknown spread patch: $patchId")
        require(population.speciesId in profiles)
        require(patch.populations.none { it.cohortId == population.cohortId })
        patches[patchId] = patch.copy(populations = patch.populations + population)
    }

    fun updatePatch(
        patchId: String,
        soilMoisture: Float? = null,
        disturbance: Float? = null,
        barrierResistance: Float? = null,
        waterConnected: Boolean? = null
    ) {
        val p = patches[patchId] ?: error("Unknown spread patch: $patchId")
        val next = p.copy(
            soilMoisture = soilMoisture ?: p.soilMoisture,
            disturbance = disturbance ?: p.disturbance,
            barrierResistance = barrierResistance ?: p.barrierResistance,
            waterConnected = waterConnected ?: p.waterConnected
        )
        require(listOf(next.soilMoisture, next.disturbance, next.barrierResistance).all { it.isFinite() && it in 0f..1f })
        patches[patchId] = next
    }

    fun addSeeds(
        speciesId: String,
        sourcePatchId: String,
        targetPatchId: String,
        count: Float,
        mode: PlantSpreadMode = PlantSpreadMode.MANUAL,
        viability: Float? = null
    ) {
        require(speciesId in profiles && sourcePatchId in patches && targetPatchId in patches)
        require(count.isFinite() && count >= 0f)
        val profile = profiles.getValue(speciesId)
        val id = "manual-seed-${seedRain.size}-${elapsedDays.toLong()}"
        seedRain[id] = PlantSeedRain(id, speciesId, sourcePatchId, targetPatchId, count, viability = viability ?: profile.seedViability, mode = mode)
    }

    fun snapshot() = PlantSpreadSnapshot(
        elapsedDays = elapsedDays,
        profiles = profiles.values.toList(),
        patches = patches.values.toList(),
        seedRain = seedRain.values.toList()
    )

    fun advance(
        deltaDays: Float,
        mode: PlantSpreadMode = PlantSpreadMode.WIND,
        windDirectionDegrees: Float = 0f,
        windSpeedMetresPerSecond: Float = 2f,
        waterFlowDirectionDegrees: Float = 0f,
        animalTransportRangeMetres: Float = 100f
    ): PlantSpreadAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..365f)
        require(listOf(windDirectionDegrees, windSpeedMetresPerSecond, waterFlowDirectionDegrees, animalTransportRangeMetres).all { it.isFinite() })
        require(windSpeedMetresPerSecond >= 0f && animalTransportRangeMetres >= 0f)
        var produced = 0f
        var dispersed = 0f
        var germinated = 0f
        var established = 0f
        var offshoots = 0f
        var failed = 0f
        val newlyColonized = linkedSetOf<String>()

        // Seed production is based on mature, healthy populations and elapsed fraction of a year.
        if (deltaDays > 0f) {
            val generated = mutableListOf<PlantSeedRain>()
            for (patch in patches.values) for (population in patch.populations) {
                val profile = profiles.getValue(population.speciesId)
                if (population.ageDays < profile.maturityDays || population.count <= EPS) continue
                val amount = population.count * profile.seedsPerParentPerYear * (deltaDays / 365f) *
                    population.health * profile.seedViability
                if (amount > EPS) {
                    produced += amount
                    val target = chooseTarget(patch, profile, mode, windDirectionDegrees, windSpeedMetresPerSecond,
                        waterFlowDirectionDegrees, animalTransportRangeMetres)
                    if (target != null) {
                        generated += PlantSeedRain(
                            id = "seed-rain-${(elapsedDays * 1000).toLong()}-${generated.size}-${patch.id}",
                            speciesId = population.speciesId,
                            sourcePatchId = patch.id,
                            targetPatchId = target.id,
                            seedCount = amount,
                            viability = profile.seedViability,
                            mode = mode
                        )
                    } else failed += amount
                }
                val vegetative = population.count * profile.vegetativeOffshootsPerParentPerYear * deltaDays / 365f *
                    population.health
                if (vegetative > EPS) {
                    val capacity = profile.maxDensityPerHectare * patch.areaSquareMetres / 10000f
                    val current = patch.populations.filter { it.speciesId == population.speciesId }.sumOf { it.count.toDouble() }.toFloat()
                    val accepted = min(vegetative, (capacity - current).coerceAtLeast(0f))
                    if (accepted > EPS) {
                        val id = "offshoot-${(elapsedDays * 1000).toLong()}-${patch.id}-${population.cohortId}"
                        patches[patch.id] = patches.getValue(patch.id).copy(
                            populations = patches.getValue(patch.id).populations + PlantSpreadPopulation(
                                id, population.speciesId, accepted, 0f, population.health
                            )
                        )
                        offshoots += accepted
                    }
                }
            }
            generated.forEach { seedRain[it.id] = it }
        }

        val retained = mutableListOf<PlantSeedRain>()
        for (seed in seedRain.values.toList()) {
            val profile = profiles.getValue(seed.speciesId)
            val target = patches[seed.targetPatchId]
            if (target == null) { failed += seed.seedCount; continue }
            val viability = seed.viability * exp(-seed.ageDays / max(1f, profile.maturityDays * 4f))
            val suitability = (profile.preferredBiomes[target.biome] ?: 0f) *
                (0.25f + 0.75f * target.soilMoisture) * (1f - target.disturbance) *
                (1f - target.barrierResistance)
            val viableSeeds = seed.seedCount * viability
            val germinationFraction = (profile.germinationProbability * suitability *
                (1f - exp(-deltaDays / max(0.25f, profile.maturityDays.coerceAtMost(30f))))).coerceIn(0f, 1f)
            val germinating = viableSeeds * germinationFraction
            val capacity = profile.maxDensityPerHectare * target.areaSquareMetres / 10000f
            val existing = target.populations.filter { it.speciesId == seed.speciesId }.sumOf { it.count.toDouble() }.toFloat()
            val room = (capacity - existing).coerceAtLeast(0f)
            val potentialRecruits = germinating * profile.establishmentProbability
            val recruits = min(room, potentialRecruits)
            failed += (potentialRecruits - recruits).coerceAtLeast(0f)
            failed += (seed.seedCount - viableSeeds).coerceAtLeast(0f)
            val remainingSeeds = (seed.seedCount - germinating - (seed.seedCount - viableSeeds)).coerceAtLeast(0f)
            if (recruits > EPS) {
                val cohortId = "recruit-${seed.id}"
                val current = patches.getValue(target.id)
                val existingCohort = current.populations.indexOfFirst { it.cohortId == cohortId }
                val nextPopulations = if (existingCohort < 0) current.populations + PlantSpreadPopulation(
                    cohortId, seed.speciesId, recruits, 0f, profile.establishmentProbability
                ) else current.populations.toMutableList().also {
                    val old = it[existingCohort]; it[existingCohort] = old.copy(count = old.count + recruits)
                }
                patches[target.id] = current.copy(populations = nextPopulations)
                germinated += germinating
                established += recruits
                if (existing <= EPS) newlyColonized += target.id
                dispersed += seed.seedCount
            }
            if (remainingSeeds > EPS && seed.ageDays + deltaDays < profile.maturityDays * 4f) {
                retained += seed.copy(seedCount = remainingSeeds, ageDays = seed.ageDays + deltaDays,
                    viability = viability.coerceIn(0f, 1f))
            } else if (remainingSeeds > EPS) failed += remainingSeeds
        }
        seedRain.clear()
        retained.forEach { seedRain[it.id] = it }
        elapsedDays += deltaDays.toDouble()
        return PlantSpreadAdvanceReport(deltaDays, produced, dispersed, germinated, established,
            offshoots, failed, newlyColonized.toList(), patches.values.toList())
    }

    private fun chooseTarget(
        source: PlantSpreadPatch,
        profile: PlantSpreadSpeciesProfile,
        mode: PlantSpreadMode,
        windDirection: Float,
        windSpeed: Float,
        waterDirection: Float,
        animalRange: Float
    ): PlantSpreadPatch? {
        val candidates = patches.values.filter { it.id != source.id &&
            (profile.preferredBiomes[it.biome] ?: 0f) > 0f &&
            it.barrierResistance < 0.98f
        }
        if (candidates.isEmpty()) return source
        val radians = Math.toRadians((if (mode == PlantSpreadMode.WATER) waterDirection else windDirection).toDouble())
        val dx = sin(radians).toFloat()
        val dz = cos(radians).toFloat()
        val maxRange = when (mode) {
            PlantSpreadMode.GRAVITY -> profile.dispersalDistanceMetres * 0.25f
            PlantSpreadMode.WIND -> profile.dispersalDistanceMetres * (1f + windSpeed / 5f)
            PlantSpreadMode.WATER -> profile.dispersalDistanceMetres * 2f
            PlantSpreadMode.ANIMAL -> min(profile.dispersalDistanceMetres * 4f, animalRange)
            PlantSpreadMode.EXPLOSIVE -> profile.dispersalDistanceMetres * 0.5f
            PlantSpreadMode.MANUAL -> profile.dispersalDistanceMetres
        }
        return candidates.mapNotNull { candidate ->
            val x = candidate.centerXMetres - source.centerXMetres
            val z = candidate.centerZMetres - source.centerZMetres
            val distance = hypot(x, z)
            val directional = when (mode) {
                PlantSpreadMode.WIND, PlantSpreadMode.WATER -> ((x * dx + z * dz) / max(EPS, distance)).coerceIn(-1f, 1f)
                else -> 1f
            }
            val connected = mode != PlantSpreadMode.WATER || candidate.waterConnected
            val rangeFactor = (1f - distance / max(EPS, maxRange)).coerceIn(0f, 1f)
            val score = rangeFactor * ((directional + 1f) * 0.5f) *
                (profile.preferredBiomes[candidate.biome] ?: 0f) *
                (1f - candidate.barrierResistance) * if (connected) 1f else 0f
            if (distance <= maxRange && score > EPS) candidate to score else null
        }.maxByOrNull { it.second }?.first ?: source
    }

    private fun validateReferences() {
        require(patches.values.all { p -> p.populations.all { it.speciesId in profiles } })
        require(seedRain.values.all { it.speciesId in profiles && it.sourcePatchId in patches && it.targetPatchId in patches })
    }

    private companion object { const val EPS = 0.000001f }
}
