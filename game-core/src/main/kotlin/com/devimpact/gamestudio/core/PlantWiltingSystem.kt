package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

@Serializable
data class PlantWiltingProfile(
    val speciesId: String,
    val droughtTolerance: Float,
    val criticalSoilMoisture: Float = 0.35f,
    val criticalTemperatureC: Float = 35f,
    val heatToleranceC: Float = 42f,
    val dailyWaterDemandLitresPerPlant: Float = 0.5f,
    val recoveryRatePerDay: Float = 0.18f,
    val irreversibleDamageThreshold: Float = 0.85f,
    val dailyLeafLossAtMaximumStress: Float = 0.04f
) {
    init {
        require(speciesId.isNotBlank())
        require(listOf(droughtTolerance, criticalSoilMoisture, criticalTemperatureC, heatToleranceC,
            dailyWaterDemandLitresPerPlant, recoveryRatePerDay, irreversibleDamageThreshold,
            dailyLeafLossAtMaximumStress).all { it.isFinite() })
        require(droughtTolerance in 0f..1f && criticalSoilMoisture in 0f..1f)
        require(heatToleranceC > criticalTemperatureC)
        require(dailyWaterDemandLitresPerPlant >= 0f && recoveryRatePerDay >= 0f)
        require(irreversibleDamageThreshold in 0f..1f && dailyLeafLossAtMaximumStress in 0f..1f)
    }
}

@Serializable
data class WiltPlantCohort(
    val id: String,
    val speciesId: String,
    val count: Float,
    val health: Float = 1f,
    val leafTurgor: Float = 1f,
    val leafAreaIndex: Float = 1f,
    val wiltSeverity: Float = 0f,
    val accumulatedDamage: Float = 0f,
    val leafLossFraction: Float = 0f,
    val deadFraction: Float = 0f
) {
    init {
        require(id.isNotBlank() && speciesId.isNotBlank())
        require(listOf(count, health, leafTurgor, leafAreaIndex, wiltSeverity,
            accumulatedDamage, leafLossFraction, deadFraction).all { it.isFinite() })
        require(count >= 0f)
        require(listOf(health, leafTurgor, wiltSeverity, accumulatedDamage,
            leafLossFraction, deadFraction).all { it in 0f..1f })
        require(leafAreaIndex >= 0f)
    }
}

@Serializable
data class PlantWiltPatch(
    val id: String,
    val soilMoisture: Float,
    val soilWaterAvailableLitres: Float,
    val relativeHumidity: Float = 0.5f,
    val temperatureC: Float = 25f,
    val sunlightHoursPerDay: Float = 8f,
    val windSpeedMetresPerSecond: Float = 1f,
    val soilSalinity: Float = 0f,
    val irrigationLitresPerDay: Float = 0f,
    val plants: List<WiltPlantCohort> = emptyList()
) {
    init {
        require(id.isNotBlank())
        require(listOf(soilMoisture, relativeHumidity, soilSalinity).all { it.isFinite() && it in 0f..1f })
        require(listOf(soilWaterAvailableLitres, sunlightHoursPerDay, windSpeedMetresPerSecond, irrigationLitresPerDay, temperatureC).all { it.isFinite() })
        require(soilWaterAvailableLitres >= 0f && sunlightHoursPerDay in 0f..24f)
        require(windSpeedMetresPerSecond >= 0f && irrigationLitresPerDay >= 0f)
        require(plants.map { it.id }.distinct().size == plants.size)
    }
}

@Serializable
data class PlantWiltingSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val profiles: List<PlantWiltingProfile> = emptyList(),
    val patches: List<PlantWiltPatch> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(profiles.map { it.speciesId }.distinct().size == profiles.size)
        require(patches.map { it.id }.distinct().size == patches.size)
    }
}

data class PlantWiltPatchReport(
    val patchId: String,
    val averageWiltSeverity: Float,
    val averageLeafTurgor: Float,
    val averageHealth: Float,
    val leafLossFraction: Float,
    val livingPlantCount: Float,
    val deadPlantCount: Float,
    val waterConsumedLitres: Float,
    val plants: List<WiltPlantCohort>
)

data class PlantWiltingAdvanceReport(
    val daysAdvanced: Float,
    val plantsAffected: Float,
    val plantsRecovered: Float,
    val newLeafLossFraction: Float,
    val newDeaths: Float,
    val waterConsumedLitres: Float,
    val patches: List<PlantWiltPatchReport>
)

/**
 * Models reversible wilting and cumulative drought/heat damage at plant-cohort level.
 * Inputs are explicit environmental measurements; no external weather or soil system is assumed.
 */
class PlantWiltingSystem(initial: PlantWiltingSnapshot = PlantWiltingSnapshot()) {
    private val profiles = linkedMapOf<String, PlantWiltingProfile>().apply { initial.profiles.forEach { put(it.speciesId, it) } }
    private val patches = linkedMapOf<String, PlantWiltPatch>().apply { initial.patches.forEach { put(it.id, it) } }
    var elapsedDays: Double = initial.elapsedDays
        private set

    init {
        require(patches.values.all { p -> p.plants.all { it.speciesId in profiles } }) {
            "Plant wilt patch contains an unknown species."
        }
    }

    fun registerProfile(profile: PlantWiltingProfile) {
        require(profile.speciesId !in profiles) { "Wilting profile already registered: ${profile.speciesId}" }
        profiles[profile.speciesId] = profile
    }

    fun addPatch(patch: PlantWiltPatch) {
        require(patch.id !in patches) { "Wilt patch already exists: ${patch.id}" }
        require(patch.plants.all { it.speciesId in profiles }) { "Patch contains an unknown plant species." }
        patches[patch.id] = patch
    }

    fun addPlants(patchId: String, cohort: WiltPlantCohort) {
        val patch = patches[patchId] ?: error("Unknown wilt patch: $patchId")
        require(cohort.speciesId in profiles)
        require(patch.plants.none { it.id == cohort.id }) { "Plant cohort already exists: ${cohort.id}" }
        patches[patchId] = patch.copy(plants = patch.plants + cohort)
    }

    fun updateConditions(
        patchId: String,
        soilMoisture: Float? = null,
        soilWaterAvailableLitres: Float? = null,
        relativeHumidity: Float? = null,
        temperatureC: Float? = null,
        sunlightHoursPerDay: Float? = null,
        windSpeedMetresPerSecond: Float? = null,
        soilSalinity: Float? = null,
        irrigationLitresPerDay: Float? = null
    ) {
        val p = patches[patchId] ?: error("Unknown wilt patch: $patchId")
        val updated = p.copy(
            soilMoisture = soilMoisture ?: p.soilMoisture,
            soilWaterAvailableLitres = soilWaterAvailableLitres ?: p.soilWaterAvailableLitres,
            relativeHumidity = relativeHumidity ?: p.relativeHumidity,
            temperatureC = temperatureC ?: p.temperatureC,
            sunlightHoursPerDay = sunlightHoursPerDay ?: p.sunlightHoursPerDay,
            windSpeedMetresPerSecond = windSpeedMetresPerSecond ?: p.windSpeedMetresPerSecond,
            soilSalinity = soilSalinity ?: p.soilSalinity,
            irrigationLitresPerDay = irrigationLitresPerDay ?: p.irrigationLitresPerDay
        )
        require(listOf(updated.soilMoisture, updated.relativeHumidity, updated.soilSalinity).all { it.isFinite() && it in 0f..1f })
        require(listOf(updated.soilWaterAvailableLitres, updated.temperatureC, updated.sunlightHoursPerDay,
            updated.windSpeedMetresPerSecond, updated.irrigationLitresPerDay).all { it.isFinite() })
        require(updated.soilWaterAvailableLitres >= 0f && updated.sunlightHoursPerDay in 0f..24f)
        require(updated.windSpeedMetresPerSecond >= 0f && updated.irrigationLitresPerDay >= 0f)
        patches[patchId] = updated
    }

    fun snapshot() = PlantWiltingSnapshot(
        elapsedDays = elapsedDays,
        profiles = profiles.values.toList(),
        patches = patches.values.toList()
    )

    fun reports() = patches.values.map(::report)

    fun advance(deltaDays: Float): PlantWiltingAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..365f)
        var remaining = deltaDays
        var affected = 0f
        var recovered = 0f
        var leafLoss = 0f
        var deaths = 0f
        var waterConsumed = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 0.25f)
            for ((patchId, patch) in patches.toMap()) {
                var water = patch.soilWaterAvailableLitres + patch.irrigationLitresPerDay * dt
                val next = patch.plants.map { plant ->
                    if (plant.deadFraction >= 1f || plant.count <= EPS) return@map plant
                    val profile = profiles.getValue(plant.speciesId)
                    val demand = plant.count * profile.dailyWaterDemandLitresPerPlant * dt
                    val availableRatio = if (demand <= EPS) 1f else (water / demand).coerceIn(0f, 1f)
                    val consumed = min(water, demand * availableRatio)
                    water -= consumed
                    waterConsumed += consumed

                    val soilStress = ((profile.criticalSoilMoisture - patch.soilMoisture) /
                        max(EPS, profile.criticalSoilMoisture)).coerceIn(0f, 1f)
                    val atmosphericDemand = (
                        (patch.temperatureC - profile.criticalTemperatureC) /
                            max(EPS, profile.heatToleranceC - profile.criticalTemperatureC)
                        ).coerceIn(0f, 1f)
                    val vapourStress = ((0.65f - patch.relativeHumidity) / 0.65f).coerceIn(0f, 1f)
                    val windStress = (patch.windSpeedMetresPerSecond / 15f).coerceIn(0f, 1f)
                    val radiationStress = (patch.sunlightHoursPerDay / 14f).coerceIn(0f, 1f)
                    val salinityStress = patch.soilSalinity
                    val droughtResistance = 0.25f + 0.75f * profile.droughtTolerance
                    val environmentalStress = (
                        soilStress * 0.45f + (1f - availableRatio) * 0.30f +
                            atmosphericDemand * 0.12f + vapourStress * 0.07f +
                            windStress * 0.03f + radiationStress * 0.03f +
                            salinityStress * 0.15f
                        ).coerceIn(0f, 1f)
                    val stress = (environmentalStress / droughtResistance).coerceIn(0f, 1f)
                    val oldSeverity = plant.wiltSeverity
                    val severity = if (stress > 0.08f) {
                        (oldSeverity + stress * (1f - profile.recoveryRatePerDay.coerceAtMost(0.9f)) * dt).coerceIn(0f, 1f)
                    } else {
                        (oldSeverity - profile.recoveryRatePerDay * (1f - stress) * dt).coerceAtLeast(0f)
                    }
                    if (severity > 0.05f) affected += plant.count * (1f - plant.deadFraction)
                    if (severity < oldSeverity) recovered += plant.count * (1f - plant.deadFraction)
                    val turgor = (1f - severity * 0.92f).coerceIn(0f, 1f)
                    val damageIncrement = max(0f, stress - 0.35f) * dt * 0.018f
                    val damage = (plant.accumulatedDamage + damageIncrement).coerceIn(0f, 1f)
                    val leafDropIncrement = if (stress > 0.55f)
                        profile.dailyLeafLossAtMaximumStress * stress * dt else 0f
                    val leafLossNow = (plant.leafLossFraction + leafDropIncrement).coerceIn(0f, 1f)
                    leafLoss += (leafLossNow - plant.leafLossFraction) * plant.count
                    val healthPenalty = (max(0f, stress - 0.2f) * 0.035f +
                        damageIncrement * 0.5f) * dt
                    val health = (plant.health - healthPenalty + if (stress < 0.08f) 0.01f * dt else 0f).coerceIn(0f, 1f)
                    val mortalityPressure = max(0f, damage - profile.irreversibleDamageThreshold) * 0.025f +
                        max(0f, severity - 0.92f) * 0.018f
                    val survival = exp(-mortalityPressure * dt)
                    val deadFraction = (1f - (1f - plant.deadFraction) * survival).coerceIn(0f, 1f)
                    deaths += (deadFraction - plant.deadFraction) * plant.count
                    plant.copy(
                        health = health,
                        leafTurgor = turgor,
                        leafAreaIndex = plant.leafAreaIndex * (1f - leafDropIncrement).coerceAtLeast(0f),
                        wiltSeverity = severity,
                        accumulatedDamage = damage,
                        leafLossFraction = leafLossNow,
                        deadFraction = deadFraction
                    )
                }
                patches[patchId] = patch.copy(soilWaterAvailableLitres = water.coerceAtLeast(0f), plants = next)
            }
            elapsedDays += dt.toDouble()
            remaining -= dt
        }
        return PlantWiltingAdvanceReport(deltaDays, affected, recovered, leafLoss, deaths, waterConsumed, reports())
    }

    /** Creates a wilting simulation from existing PlantGrowthSystem state. */
    fun importGrowthSnapshot(snapshot: PlantGrowthSnapshot) {
        require(snapshot.species.all { it.id in profiles }) { "Register a wilting profile for every imported plant species first." }
        require(snapshot.patches.all { patch -> patch.cohorts.all { it.speciesId in profiles } })
        for (patch in snapshot.patches) {
            val existing = patches[patch.id]
            val plants = patch.cohorts.map { cohort ->
                WiltPlantCohort(cohort.id, cohort.speciesId, cohort.count, cohort.health)
            }
            val wiltPatch = PlantWiltPatch(
                id = patch.id,
                soilMoisture = if (patch.soilWaterCapacityLitres <= EPS) 0f else
                    (patch.soilWaterLitres / patch.soilWaterCapacityLitres).coerceIn(0f, 1f),
                soilWaterAvailableLitres = patch.soilWaterLitres,
                temperatureC = patch.temperatureC,
                sunlightHoursPerDay = patch.sunlightHoursPerDay,
                soilSalinity = 0f,
                plants = plants
            )
            patches[patch.id] = if (existing == null) wiltPatch else existing.copy(
                soilMoisture = wiltPatch.soilMoisture,
                soilWaterAvailableLitres = wiltPatch.soilWaterAvailableLitres,
                temperatureC = wiltPatch.temperatureC,
                sunlightHoursPerDay = wiltPatch.sunlightHoursPerDay,
                plants = plants
            )
        }
    }

    /** Applies the simulated health and remaining living fraction back to a plant growth snapshot. */
    fun exportGrowthSnapshot(source: PlantGrowthSnapshot): PlantGrowthSnapshot {
        val wiltByPatch = patches
        val updatedPatches = source.patches.map { sourcePatch ->
            val wiltPatch = wiltByPatch[sourcePatch.id] ?: return@map sourcePatch
            val wiltById = wiltPatch.plants.associateBy { it.id }
            sourcePatch.copy(cohorts = sourcePatch.cohorts.map { cohort ->
                val wilt = wiltById[cohort.id] ?: return@map cohort
                val livingCount = cohort.count * (1f - wilt.deadFraction)
                cohort.copy(
                    count = livingCount,
                    health = min(cohort.health, wilt.health),
                    stage = if (livingCount <= EPS) PlantLifeStage.DEAD else cohort.stage
                )
            })
        }
        return source.copy(patches = updatedPatches)
    }

    private fun report(patch: PlantWiltPatch): PlantWiltPatchReport {
        val total = patch.plants.sumOf { it.count.toDouble() }.toFloat()
        fun weighted(selector: (WiltPlantCohort) -> Float): Float =
            if (total <= EPS) 0f else patch.plants.sumOf { (selector(it) * it.count).toDouble() }.toFloat() / total
        return PlantWiltPatchReport(
            patch.id,
            weighted { it.wiltSeverity },
            weighted { it.leafTurgor },
            weighted { it.health },
            weighted { it.leafLossFraction },
            patch.plants.sumOf { (it.count * (1f - it.deadFraction)).toDouble() }.toFloat(),
            patch.plants.sumOf { (it.count * it.deadFraction).toDouble() }.toFloat(),
            0f,
            patch.plants
        )
    }

    private companion object { const val EPS = 0.000001f }
}
