package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class PlantDeathCause {
    DROUGHT, HEAT, COLD, DISEASE, PESTS, POLLUTION, DISTURBANCE, OLD_AGE, STARVATION, MANUAL
}

@Serializable
data class PlantMortalityProfile(
    val speciesId: String,
    val expectedLifespanDays: Float,
    val droughtTolerance: Float = 0.3f,
    val heatLimitC: Float = 42f,
    val coldLimitC: Float = -5f,
    val baselineMortalityPerDay: Float = 0.0001f,
    val droughtMortalityPerDayAtMaximumStress: Float = 0.025f,
    val heatMortalityPerDayAtMaximumStress: Float = 0.03f,
    val coldMortalityPerDayAtMaximumStress: Float = 0.02f,
    val diseaseMortalityPerDayAtMaximumPressure: Float = 0.04f,
    val pestMortalityPerDayAtMaximumPressure: Float = 0.025f,
    val pollutionMortalityPerDayAtMaximumStress: Float = 0.02f,
    val disturbanceMortalityPerDayAtMaximumStress: Float = 0.03f,
    val starvationMortalityPerDayAtMaximumStress: Float = 0.02f,
    val decompositionHalfLifeDays: Float = 180f,
    val nutrientReturnFraction: Float = 0.65f
) {
    init {
        require(speciesId.isNotBlank())
        require(listOf(expectedLifespanDays, droughtTolerance, heatLimitC, coldLimitC,
            baselineMortalityPerDay, droughtMortalityPerDayAtMaximumStress,
            heatMortalityPerDayAtMaximumStress, coldMortalityPerDayAtMaximumStress,
            diseaseMortalityPerDayAtMaximumPressure, pestMortalityPerDayAtMaximumPressure,
            pollutionMortalityPerDayAtMaximumStress, disturbanceMortalityPerDayAtMaximumStress,
            starvationMortalityPerDayAtMaximumStress, decompositionHalfLifeDays,
            nutrientReturnFraction).all { it.isFinite() })
        require(expectedLifespanDays > 0f && droughtTolerance in 0f..1f)
        require(coldLimitC < heatLimitC && baselineMortalityPerDay in 0f..1f)
        require(listOf(droughtMortalityPerDayAtMaximumStress, heatMortalityPerDayAtMaximumStress,
            coldMortalityPerDayAtMaximumStress, diseaseMortalityPerDayAtMaximumPressure,
            pestMortalityPerDayAtMaximumPressure, pollutionMortalityPerDayAtMaximumStress,
            disturbanceMortalityPerDayAtMaximumStress, starvationMortalityPerDayAtMaximumStress)
            .all { it in 0f..1f })
        require(decompositionHalfLifeDays > 0f && nutrientReturnFraction in 0f..1f)
    }
}

@Serializable
data class PlantMortalityCohort(
    val id: String,
    val speciesId: String,
    val livingCount: Float,
    val deadCount: Float = 0f,
    val ageDays: Float = 0f,
    val health: Float = 1f,
    val biomassKgPerPlant: Float = 0.01f,
    val accumulatedDamage: Float = 0f,
    val causeCounts: Map<PlantDeathCause, Float> = emptyMap(),
    val deadBiomassKg: Float = 0f
) {
    init {
        require(id.isNotBlank() && speciesId.isNotBlank())
        require(listOf(livingCount, deadCount, ageDays, health, biomassKgPerPlant,
            accumulatedDamage, deadBiomassKg).all { it.isFinite() })
        require(livingCount >= 0f && deadCount >= 0f && ageDays >= 0f)
        require(health in 0f..1f && biomassKgPerPlant >= 0f && accumulatedDamage in 0f..1f && deadBiomassKg >= 0f)
        require(causeCounts.values.all { it.isFinite() && it >= 0f })
    }
}

@Serializable
data class PlantMortalityPatch(
    val id: String,
    val soilMoisture: Float = 0.5f,
    val temperatureC: Float = 20f,
    val diseasePressure: Float = 0f,
    val pestPressure: Float = 0f,
    val pollution: Float = 0f,
    val disturbance: Float = 0f,
    val availableNutrients: Float = 1f,
    val plants: List<PlantMortalityCohort> = emptyList(),
    val returnedNutrientsKg: Float = 0f
) {
    init {
        require(id.isNotBlank())
        require(listOf(soilMoisture, diseasePressure, pestPressure, pollution, disturbance, availableNutrients)
            .all { it.isFinite() && it in 0f..1f })
        require(temperatureC.isFinite() && returnedNutrientsKg.isFinite() && returnedNutrientsKg >= 0f)
        require(plants.map { it.id }.distinct().size == plants.size)
    }
}

@Serializable
data class PlantMortalitySnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val profiles: List<PlantMortalityProfile> = emptyList(),
    val patches: List<PlantMortalityPatch> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(profiles.map { it.speciesId }.distinct().size == profiles.size)
        require(patches.map { it.id }.distinct().size == patches.size)
    }
}

data class PlantMortalityPatchReport(
    val patchId: String,
    val livingPlants: Float,
    val deadPlants: Float,
    val deathsByCause: Map<PlantDeathCause, Float>,
    val deadBiomassKg: Float,
    val nutrientsReturnedKg: Float,
    val cohorts: List<PlantMortalityCohort>
)

data class PlantMortalityAdvanceReport(
    val daysAdvanced: Float,
    val newlyDeadPlants: Float,
    val decomposedBiomassKg: Float,
    val nutrientsReleasedKg: Float,
    val patches: List<PlantMortalityPatchReport>
)

/**
 * Cohort-based plant mortality, cause attribution, dead biomass decomposition and nutrient return.
 * Mortality is probabilistic in rate but deterministic in simulation output (continuous cohort fractions).
 */
class PlantMortalitySystem(initial: PlantMortalitySnapshot = PlantMortalitySnapshot()) {
    private val profiles = linkedMapOf<String, PlantMortalityProfile>().apply { initial.profiles.forEach { put(it.speciesId, it) } }
    private val patches = linkedMapOf<String, PlantMortalityPatch>().apply { initial.patches.forEach { put(it.id, it) } }
    var elapsedDays: Double = initial.elapsedDays
        private set

    init {
        require(patches.values.all { p -> p.plants.all { it.speciesId in profiles } }) {
            "Mortality patch contains an unknown plant species."
        }
    }

    fun registerProfile(profile: PlantMortalityProfile) {
        require(profile.speciesId !in profiles) { "Mortality profile already registered: ${profile.speciesId}" }
        profiles[profile.speciesId] = profile
    }

    fun addPatch(patch: PlantMortalityPatch) {
        require(patch.id !in patches) { "Mortality patch already exists: ${patch.id}" }
        require(patch.plants.all { it.speciesId in profiles }) { "Patch contains an unknown plant species." }
        patches[patch.id] = patch
    }

    fun addPlants(patchId: String, cohort: PlantMortalityCohort) {
        val patch = patches[patchId] ?: error("Unknown mortality patch: $patchId")
        require(cohort.speciesId in profiles)
        require(patch.plants.none { it.id == cohort.id })
        patches[patchId] = patch.copy(plants = patch.plants + cohort)
    }

    fun updateConditions(
        patchId: String,
        soilMoisture: Float? = null,
        temperatureC: Float? = null,
        diseasePressure: Float? = null,
        pestPressure: Float? = null,
        pollution: Float? = null,
        disturbance: Float? = null,
        availableNutrients: Float? = null
    ) {
        val p = patches[patchId] ?: error("Unknown mortality patch: $patchId")
        val updated = p.copy(
            soilMoisture = soilMoisture ?: p.soilMoisture,
            temperatureC = temperatureC ?: p.temperatureC,
            diseasePressure = diseasePressure ?: p.diseasePressure,
            pestPressure = pestPressure ?: p.pestPressure,
            pollution = pollution ?: p.pollution,
            disturbance = disturbance ?: p.disturbance,
            availableNutrients = availableNutrients ?: p.availableNutrients
        )
        require(listOf(updated.soilMoisture, updated.diseasePressure, updated.pestPressure,
            updated.pollution, updated.disturbance, updated.availableNutrients).all { it.isFinite() && it in 0f..1f })
        require(updated.temperatureC.isFinite())
        patches[patchId] = updated
    }

    /** Immediately moves a requested fraction from living plants into the dead biomass pool. */
    fun kill(patchId: String, cohortId: String, fraction: Float = 1f,
             cause: PlantDeathCause = PlantDeathCause.MANUAL): Float {
        require(fraction.isFinite() && fraction in 0f..1f)
        val patch = patches[patchId] ?: error("Unknown mortality patch: $patchId")
        val index = patch.plants.indexOfFirst { it.id == cohortId }
        require(index >= 0) { "Unknown plant cohort: $cohortId" }
        val plants = patch.plants.toMutableList()
        val plant = plants[index]
        val killed = plant.livingCount * fraction
        if (killed <= EPS) return 0f
        val biomass = killed * plant.biomassKgPerPlant
        plants[index] = plant.copy(
            livingCount = plant.livingCount - killed,
            deadCount = plant.deadCount + killed,
            deadBiomassKg = plant.deadBiomassKg + biomass,
            causeCounts = plant.causeCounts + (cause to ((plant.causeCounts[cause] ?: 0f) + killed))
        )
        patches[patchId] = patch.copy(plants = plants)
        return killed
    }

    fun removeDecomposedRemains(patchId: String, cohortId: String): Float {
        val patch = patches[patchId] ?: return 0f
        val index = patch.plants.indexOfFirst { it.id == cohortId }
        if (index < 0) return 0f
        val plants = patch.plants.toMutableList()
        val removed = plants[index].deadBiomassKg
        plants[index] = plants[index].copy(deadBiomassKg = 0f)
        patches[patchId] = patch.copy(plants = plants)
        return removed
    }

    fun snapshot() = PlantMortalitySnapshot(elapsedDays = elapsedDays,
        profiles = profiles.values.toList(), patches = patches.values.toList())

    fun reports() = patches.values.map(::report)

    fun advance(deltaDays: Float): PlantMortalityAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..365f)
        var remaining = deltaDays
        var newDeaths = 0f
        var decomposed = 0f
        var nutrientsReleased = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 0.25f)
            for ((patchId, patch) in patches.toMap()) {
                var returned = patch.returnedNutrientsKg
                val next = patch.plants.map { plant ->
                    val profile = profiles.getValue(plant.speciesId)
                    var deadBiomass = plant.deadBiomassKg
                    if (deadBiomass > EPS) {
                        val decayFraction = (1f - exp(-kotlin.math.ln(2f) * dt / profile.decompositionHalfLifeDays)).coerceIn(0f, 1f)
                        val decayed = deadBiomass * decayFraction
                        deadBiomass -= decayed
                        decomposed += decayed
                        val nutrients = decayed * profile.nutrientReturnFraction
                        returned += nutrients
                        nutrientsReleased += nutrients
                    }
                    if (plant.livingCount <= EPS) return@map plant.copy(deadBiomassKg = deadBiomass)
                    val ageStress = ((plant.ageDays - profile.expectedLifespanDays) /
                        profile.expectedLifespanDays).coerceIn(0f, 1f)
                    val droughtStress = ((1f - patch.soilMoisture - profile.droughtTolerance) /
                        max(EPS, 1f - profile.droughtTolerance)).coerceIn(0f, 1f)
                    val heatStress = ((patch.temperatureC - profile.heatLimitC) / 15f).coerceIn(0f, 1f)
                    val coldStress = ((profile.coldLimitC - patch.temperatureC) / 15f).coerceIn(0f, 1f)
                    val starvationStress = (1f - patch.availableNutrients).coerceIn(0f, 1f)
                    val rates = linkedMapOf(
                        PlantDeathCause.DROUGHT to profile.droughtMortalityPerDayAtMaximumStress * droughtStress,
                        PlantDeathCause.HEAT to profile.heatMortalityPerDayAtMaximumStress * heatStress,
                        PlantDeathCause.COLD to profile.coldMortalityPerDayAtMaximumStress * coldStress,
                        PlantDeathCause.DISEASE to profile.diseaseMortalityPerDayAtMaximumPressure * patch.diseasePressure,
                        PlantDeathCause.PESTS to profile.pestMortalityPerDayAtMaximumPressure * patch.pestPressure,
                        PlantDeathCause.POLLUTION to profile.pollutionMortalityPerDayAtMaximumStress * patch.pollution,
                        PlantDeathCause.DISTURBANCE to profile.disturbanceMortalityPerDayAtMaximumStress * patch.disturbance,
                        PlantDeathCause.OLD_AGE to profile.baselineMortalityPerDay + ageStress * 0.01f,
                        PlantDeathCause.STARVATION to profile.starvationMortalityPerDayAtMaximumStress * starvationStress
                    )
                    val totalRate = rates.values.sum().coerceIn(0f, 20f)
                    val deathFraction = (1f - exp(-totalRate * dt)).coerceIn(0f, 1f)
                    val killed = plant.livingCount * deathFraction
                    if (killed > EPS) {
                        newDeaths += killed
                        val biomass = killed * plant.biomassKgPerPlant
                        val attribution = if (totalRate <= EPS) emptyMap() else rates.mapValues { (_, rate) ->
                            killed * rate / totalRate
                        }.filterValues { it > EPS }
                        plant.copy(
                            livingCount = plant.livingCount - killed,
                            deadCount = plant.deadCount + killed,
                            deadBiomassKg = deadBiomass + biomass,
                            causeCounts = (plant.causeCounts.keys + attribution.keys).associateWith { cause ->
                                (plant.causeCounts[cause] ?: 0f) + (attribution[cause] ?: 0f)
                            },
                            ageDays = plant.ageDays + dt
                        )
                    } else plant.copy(ageDays = plant.ageDays + dt, deadBiomassKg = deadBiomass)
                }
                patches[patchId] = patch.copy(plants = next, returnedNutrientsKg = returned)
            }
            elapsedDays += dt.toDouble()
            remaining -= dt
        }
        return PlantMortalityAdvanceReport(deltaDays, newDeaths, decomposed, nutrientsReleased, reports())
    }

    /** Imports cohorts from the existing plant growth simulation. */
    fun importGrowthSnapshot(snapshot: PlantGrowthSnapshot) {
        require(snapshot.species.all { it.id in profiles }) { "Register a mortality profile for every imported species first." }
        for (patch in snapshot.patches) {
            val plants = patch.cohorts.map { c ->
                PlantMortalityCohort(c.id, c.speciesId, c.count, ageDays = c.ageDays,
                    health = c.health, biomassKgPerPlant = c.biomassKgPerPlant)
            }
            val old = patches[patch.id]
            patches[patch.id] = if (old == null) PlantMortalityPatch(
                id = patch.id,
                soilMoisture = if (patch.soilWaterCapacityLitres <= EPS) 0f else
                    (patch.soilWaterLitres / patch.soilWaterCapacityLitres).coerceIn(0f, 1f),
                temperatureC = patch.temperatureC,
                pollution = patch.pollutionIndex,
                disturbance = patch.disturbanceIndex,
                availableNutrients = if (patch.soilNutrientCapacityKg <= EPS) 0f else
                    (patch.soilNutrientsKg / patch.soilNutrientCapacityKg).coerceIn(0f, 1f),
                plants = plants
            ) else old.copy(plants = plants)
        }
    }

    /** Exports surviving counts and health to the growth simulation; dead cohorts remain as DEAD records. */
    fun exportGrowthSnapshot(source: PlantGrowthSnapshot): PlantGrowthSnapshot {
        val byPatch = patches
        return source.copy(patches = source.patches.map { sourcePatch ->
            val mortalityPatch = byPatch[sourcePatch.id] ?: return@map sourcePatch
            val byId = mortalityPatch.plants.associateBy { it.id }
            sourcePatch.copy(cohorts = sourcePatch.cohorts.map { c ->
                val state = byId[c.id] ?: return@map c
                c.copy(
                    count = state.livingCount,
                    health = min(c.health, state.health),
                    stage = if (state.livingCount <= EPS) PlantLifeStage.DEAD else c.stage
                )
            })
        })
    }

    private fun report(patch: PlantMortalityPatch): PlantMortalityPatchReport {
        val causes = PlantDeathCause.values().associateWith { cause ->
            patch.plants.sumOf { (it.causeCounts[cause] ?: 0f).toDouble() }.toFloat()
        }.filterValues { it > EPS }
        return PlantMortalityPatchReport(
            patch.id,
            patch.plants.sumOf { it.livingCount.toDouble() }.toFloat(),
            patch.plants.sumOf { it.deadCount.toDouble() }.toFloat(),
            causes,
            patch.plants.sumOf { it.deadBiomassKg.toDouble() }.toFloat(),
            patch.returnedNutrientsKg,
            patch.plants
        )
    }

    private companion object { const val EPS = 0.000001f }
}
