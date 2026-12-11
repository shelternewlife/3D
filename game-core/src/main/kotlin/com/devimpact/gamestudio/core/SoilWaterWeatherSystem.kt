package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class SoilTexture { SAND, LOAMY_SAND, LOAM, SILT_LOAM, CLAY_LOAM, CLAY }

@Serializable
data class SoilClimateProfile(
    val texture: SoilTexture = SoilTexture.LOAM,
    val fieldCapacityFraction: Float = 0.72f,
    val wiltingPointFraction: Float = 0.12f,
    val infiltrationMmPerHour: Float = 18f,
    val drainageFractionPerDay: Float = 0.08f,
    val nutrientLeachingPerDrainage: Float = 0.12f,
    val erosionResistance: Float = 0.65f
) {
    init {
        require(fieldCapacityFraction.isFinite() && fieldCapacityFraction in 0.05f..1f)
        require(wiltingPointFraction.isFinite() && wiltingPointFraction >= 0f && wiltingPointFraction < fieldCapacityFraction)
        require(infiltrationMmPerHour.isFinite() && infiltrationMmPerHour in 0.1f..500f)
        require(drainageFractionPerDay.isFinite() && drainageFractionPerDay in 0f..1f)
        require(nutrientLeachingPerDrainage.isFinite() && nutrientLeachingPerDrainage in 0f..1f)
        require(erosionResistance.isFinite() && erosionResistance in 0f..1f)
    }
}

@Serializable
data class SoilWeatherForcing(
    val rainfallMmPerHour: Float = 0f,
    val airTemperatureC: Float = 20f,
    val relativeHumidity: Float = 0.5f,
    val windSpeedMetresPerSecond: Float = 2f,
    val sunlightHoursPerDay: Float = 8f,
    val cloudCoverage: Float = 0.25f
) {
    init {
        require(rainfallMmPerHour.isFinite() && rainfallMmPerHour in 0f..500f)
        require(airTemperatureC.isFinite() && airTemperatureC in -80f..65f)
        require(relativeHumidity.isFinite() && relativeHumidity in 0f..1f)
        require(windSpeedMetresPerSecond.isFinite() && windSpeedMetresPerSecond in 0f..150f)
        require(sunlightHoursPerDay.isFinite() && sunlightHoursPerDay in 0f..24f)
        require(cloudCoverage.isFinite() && cloudCoverage in 0f..1f)
    }

    companion object {
        /** Converts the existing weather profile into measurable precipitation/humidity/wind inputs. */
        fun fromWeather(profile: WeatherProfile, intensity: Float, airTemperatureC: Float,
            sunlightHoursPerDay: Float = 8f, cloudCoverage: Float = 0.5f) : SoilWeatherForcing {
            require(intensity.isFinite() && intensity in 0f..1f)
            return SoilWeatherForcing(
                rainfallMmPerHour = profile.precipitationPerHour * intensity,
                airTemperatureC = airTemperatureC + profile.ambientTemperatureOffsetC * intensity,
                relativeHumidity = profile.humidity,
                windSpeedMetresPerSecond = profile.windSpeed * intensity,
                sunlightHoursPerDay = sunlightHoursPerDay,
                cloudCoverage = cloudCoverage
            )
        }
    }
}

@Serializable
data class SoilClimatePatch(
    val id: String,
    val areaSquareMetres: Float,
    val soilWaterLitres: Float,
    val soilWaterCapacityLitres: Float,
    val soilNutrientsKg: Float,
    val soilNutrientCapacityKg: Float,
    val profile: SoilClimateProfile = SoilClimateProfile(),
    val compaction: Float = 0f,
    val slopeFraction: Float = 0.02f,
    val vegetationCover: Float = 0.5f,
    val organicMatterFraction: Float = 0.04f,
    val salinity: Float = 0f,
    val erosionIndex: Float = 0f,
    val cumulativeRunoffLitres: Float = 0f,
    val cumulativeInfiltrationLitres: Float = 0f,
    val cumulativeEvapotranspirationLitres: Float = 0f,
    val cumulativeDrainageLitres: Float = 0f,
    val cumulativeNutrientsLeachedKg: Float = 0f
) {
    init {
        require(id.isNotBlank())
        require(listOf(areaSquareMetres, soilWaterLitres, soilWaterCapacityLitres,
            soilNutrientsKg, soilNutrientCapacityKg).all { it.isFinite() && it >= 0f })
        require(areaSquareMetres > 0f && soilWaterLitres <= soilWaterCapacityLitres)
        require(soilNutrientsKg <= soilNutrientCapacityKg)
        require(listOf(compaction, slopeFraction, vegetationCover, organicMatterFraction,
            salinity, erosionIndex, cumulativeRunoffLitres, cumulativeInfiltrationLitres,
            cumulativeEvapotranspirationLitres, cumulativeDrainageLitres, cumulativeNutrientsLeachedKg).all { it.isFinite() && it >= 0f })
        require(compaction in 0f..1f && slopeFraction in 0f..1f && vegetationCover in 0f..1f)
        require(organicMatterFraction in 0f..1f && salinity in 0f..1f && erosionIndex in 0f..1f)
    }
}

@Serializable
data class SoilWeatherSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val forcing: SoilWeatherForcing = SoilWeatherForcing(),
    val patches: List<SoilClimatePatch> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(patches.map { it.id }.distinct().size == patches.size)
    }
}

data class SoilClimatePatchReport(
    val patchId: String,
    val soilMoistureFraction: Float,
    val plantAvailableWaterLitres: Float,
    val fertilityFraction: Float,
    val runoffLitres: Float,
    val infiltrationLitres: Float,
    val evapotranspirationLitres: Float,
    val drainageLitres: Float,
    val nutrientsLeachedKg: Float,
    val erosionIndex: Float,
    val salinity: Float
)

data class SoilWeatherAdvanceReport(
    val daysAdvanced: Float,
    val rainfallLitres: Float,
    val runoffLitres: Float,
    val infiltrationLitres: Float,
    val evapotranspirationLitres: Float,
    val drainageLitres: Float,
    val nutrientsLeachedKg: Float,
    val patches: List<SoilClimatePatchReport>
)

/**
 * Soil-water-atmosphere balance model. Rainfall infiltration/runoff, soil storage,
 * drainage, evapotranspiration, nutrient leaching, salinity concentration and erosion
 * are simulated per terrain patch. Export methods feed the resulting conditions into
 * the existing plant-growth and wilting simulations; no renderer is required.
 */
class SoilWaterWeatherSystem(initial: SoilWeatherSnapshot = SoilWeatherSnapshot()) {
    private val patches = linkedMapOf<String, SoilClimatePatch>().apply { initial.patches.forEach { put(it.id, it) } }
    private var forcing = initial.forcing
    var elapsedDays: Double = initial.elapsedDays
        private set

    fun setWeather(next: SoilWeatherForcing) { forcing = next }
    fun weather() = forcing
    fun patch(id: String) = patches[id] ?: error("Unknown soil patch: $id")

    fun addPatch(patch: SoilClimatePatch) {
        require(patch.id !in patches) { "Soil patch already exists: ${patch.id}" }
        patches[patch.id] = patch
    }

    fun updatePatch(id: String, update: SoilClimatePatch.() -> SoilClimatePatch) {
        val old = patch(id)
        val next = old.update()
        require(next.id == id) { "Patch identity cannot change." }
        patches[id] = next
    }

    fun snapshot() = SoilWeatherSnapshot(elapsedDays = elapsedDays, forcing = forcing, patches = patches.values.toList())
    fun reports() = patches.values.map(::report)

    fun advance(deltaDays: Float): SoilWeatherAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..30f)
        var remaining = deltaDays
        var rainTotal = 0f
        var runoffTotal = 0f
        var infiltrationTotal = 0f
        var evapTotal = 0f
        var drainageTotal = 0f
        var leachedTotal = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 0.1f)
            for ((id, p) in patches.toMap()) {
                val rainMm = forcing.rainfallMmPerHour * 24f * dt
                val rainLitres = rainMm * p.areaSquareMetres
                val textureFactor = when (p.profile.texture) {
                    SoilTexture.SAND -> 1.8f
                    SoilTexture.LOAMY_SAND -> 1.45f
                    SoilTexture.LOAM -> 1f
                    SoilTexture.SILT_LOAM -> 0.8f
                    SoilTexture.CLAY_LOAM -> 0.55f
                    SoilTexture.CLAY -> 0.3f
                }
                val infiltrationLimit = p.profile.infiltrationMmPerHour * 24f * dt *
                    textureFactor * (1f - p.compaction * 0.85f) * p.areaSquareMetres
                val infiltration = min(rainLitres, infiltrationLimit).coerceAtLeast(0f)
                val runoff = (rainLitres - infiltration).coerceAtLeast(0f)
                val capacity = p.soilWaterCapacityLitres
                val storedBefore = p.soilWaterLitres
                val storedAfterRain = min(capacity, storedBefore + infiltration)
                val overflow = (storedBefore + infiltration - capacity).coerceAtLeast(0f)
                val actualRunoff = runoff + overflow

                val tempFactor = (0.25f + max(0f, forcing.airTemperatureC + 5f) / 30f).coerceIn(0.05f, 2.5f)
                val radiationFactor = (forcing.sunlightHoursPerDay / 12f * (1f - forcing.cloudCoverage * 0.65f)).coerceIn(0f, 1.5f)
                val vapourFactor = (1.2f - forcing.relativeHumidity * 0.85f).coerceIn(0.15f, 1.2f)
                val windFactor = (1f + forcing.windSpeedMetresPerSecond * 0.025f).coerceIn(1f, 3f)
                val vegetationFactor = 0.65f + p.vegetationCover * 0.7f
                val potentialEtMm = 0.11f * tempFactor * radiationFactor * vapourFactor * windFactor * vegetationFactor * 24f * dt
                val wiltingStorage = capacity * p.profile.wiltingPointFraction
                val availableForEt = (storedAfterRain - wiltingStorage).coerceAtLeast(0f)
                val evap = min(availableForEt, potentialEtMm * p.areaSquareMetres)
                val afterEt = (storedAfterRain - evap).coerceAtLeast(0f)

                val fieldCapacity = capacity * p.profile.fieldCapacityFraction
                val excess = (afterEt - fieldCapacity).coerceAtLeast(0f)
                val drainage = min(excess, excess * p.profile.drainageFractionPerDay * dt * 10f)
                val finalWater = (afterEt - drainage).coerceIn(0f, capacity)
                val leached = min(p.soilNutrientsKg,
                    p.soilNutrientsKg * (if (capacity <= EPS) 0f else drainage / capacity) *
                        p.profile.nutrientLeachingPerDrainage)
                val nutrients = (p.soilNutrientsKg - leached).coerceAtLeast(0f)
                val erosionPressure = (actualRunoff / max(EPS, p.areaSquareMetres * 100f)) *
                    p.slopeFraction * (1f - p.vegetationCover) * (1f - p.profile.erosionResistance) *
                    (1f - p.organicMatterFraction * 0.5f)
                val erosion = (p.erosionIndex + erosionPressure * dt).coerceIn(0f, 1f)
                val saltConcentration = if (capacity <= EPS) p.salinity else
                    (p.salinity + (evap / max(EPS, capacity)) * 0.08f - rainLitres / max(EPS, capacity) * 0.015f).coerceIn(0f, 1f)
                patches[id] = p.copy(soilWaterLitres = finalWater, soilNutrientsKg = nutrients,
                    erosionIndex = erosion, salinity = saltConcentration,
                    cumulativeRunoffLitres = p.cumulativeRunoffLitres + actualRunoff,
                    cumulativeInfiltrationLitres = p.cumulativeInfiltrationLitres + infiltration,
                    cumulativeEvapotranspirationLitres = p.cumulativeEvapotranspirationLitres + evap,
                    cumulativeDrainageLitres = p.cumulativeDrainageLitres + drainage,
                    cumulativeNutrientsLeachedKg = p.cumulativeNutrientsLeachedKg + leached)
                rainTotal += rainLitres
                runoffTotal += actualRunoff
                infiltrationTotal += infiltration
                evapTotal += evap
                drainageTotal += drainage
                leachedTotal += leached
            }
            elapsedDays += dt.toDouble()
            remaining -= dt
        }
        return SoilWeatherAdvanceReport(deltaDays, rainTotal, runoffTotal, infiltrationTotal,
            evapTotal, drainageTotal, leachedTotal, reports())
    }

    fun importPlantGrowthSnapshot(snapshot: PlantGrowthSnapshot) {
        for (p in snapshot.patches) {
            if (p.id !in patches) {
                addPatch(SoilClimatePatch(p.id, p.areaSquareMetres, p.soilWaterLitres,
                    p.soilWaterCapacityLitres, p.soilNutrientsKg, p.soilNutrientCapacityKg))
            } else {
                val old = patch(p.id)
                patches[p.id] = old.copy(areaSquareMetres = p.areaSquareMetres,
                    soilWaterLitres = min(old.soilWaterLitres, p.soilWaterCapacityLitres),
                    soilWaterCapacityLitres = p.soilWaterCapacityLitres,
                    soilNutrientsKg = min(old.soilNutrientsKg, p.soilNutrientCapacityKg),
                    soilNutrientCapacityKg = p.soilNutrientCapacityKg)
            }
        }
    }

    /** Apply simulated soil water/nutrients and atmospheric conditions to PlantGrowthSystem inputs. */
    fun exportToPlantGrowthSnapshot(source: PlantGrowthSnapshot): PlantGrowthSnapshot {
        val byId = patches
        return source.copy(patches = source.patches.map { plantPatch ->
            val soil = byId[plantPatch.id] ?: return@map plantPatch
            plantPatch.copy(
                soilWaterLitres = soil.soilWaterLitres.coerceAtMost(plantPatch.soilWaterCapacityLitres),
                soilNutrientsKg = soil.soilNutrientsKg.coerceAtMost(plantPatch.soilNutrientCapacityKg),
                sunlightHoursPerDay = forcing.sunlightHoursPerDay,
                temperatureC = forcing.airTemperatureC
            )
        })
    }

    /** Apply water availability and current weather to the wilting simulation. */
    fun exportToWiltingSnapshot(source: PlantWiltingSnapshot): PlantWiltingSnapshot {
        val byId = patches
        return source.copy(patches = source.patches.map { wiltPatch ->
            val soil = byId[wiltPatch.id] ?: return@map wiltPatch
            wiltPatch.copy(
                soilMoisture = if (soil.soilWaterCapacityLitres <= EPS) 0f else
                    (soil.soilWaterLitres / soil.soilWaterCapacityLitres).coerceIn(0f, 1f),
                soilWaterAvailableLitres = soil.soilWaterLitres,
                relativeHumidity = forcing.relativeHumidity,
                temperatureC = forcing.airTemperatureC,
                sunlightHoursPerDay = forcing.sunlightHoursPerDay,
                windSpeedMetresPerSecond = forcing.windSpeedMetresPerSecond,
                soilSalinity = soil.salinity
            )
        })
    }

    private fun report(p: SoilClimatePatch): SoilClimatePatchReport {
        val moisture = if (p.soilWaterCapacityLitres <= EPS) 0f else
            (p.soilWaterLitres / p.soilWaterCapacityLitres).coerceIn(0f, 1f)
        val wilting = p.soilWaterCapacityLitres * p.profile.wiltingPointFraction
        val available = (p.soilWaterLitres - wilting).coerceAtLeast(0f)
        val fertility = if (p.soilNutrientCapacityKg <= EPS) 0f else
            (p.soilNutrientsKg / p.soilNutrientCapacityKg).coerceIn(0f, 1f)
        return SoilClimatePatchReport(p.id, moisture, available, fertility,
            p.cumulativeRunoffLitres, p.cumulativeInfiltrationLitres,
            p.cumulativeEvapotranspirationLitres, p.cumulativeDrainageLitres,
            p.cumulativeNutrientsLeachedKg, p.erosionIndex, p.salinity)
    }

    private companion object { const val EPS = 0.000001f }
}
