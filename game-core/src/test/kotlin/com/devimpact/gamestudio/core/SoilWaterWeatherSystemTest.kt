package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SoilWaterWeatherSystemTest {
    private fun patch() = SoilClimatePatch(
        id = "field", areaSquareMetres = 100f,
        soilWaterLitres = 2000f, soilWaterCapacityLitres = 10000f,
        soilNutrientsKg = 80f, soilNutrientCapacityKg = 100f,
        profile = SoilClimateProfile(texture = SoilTexture.LOAM, fieldCapacityFraction = 0.7f)
    )

    @Test fun rainfallInfiltratesAndRaisesSoilWater() {
        val system = SoilWaterWeatherSystem().apply { addPatch(patch()); setWeather(SoilWeatherForcing(rainfallMmPerHour = 2f, airTemperatureC = 18f)) }
        val before = system.patch("field").soilWaterLitres
        val report = system.advance(1f)
        assertTrue(system.patch("field").soilWaterLitres > before)
        assertTrue(report.rainfallLitres > 0f)
        assertTrue(report.infiltrationLitres > 0f)
        assertTrue(report.patches.single().infiltrationLitres > 0f)
    }

    @Test fun compactedClayProducesMoreRunoffThanLooseSand() {
        fun run(texture: SoilTexture, compaction: Float): Float {
            val s = SoilWaterWeatherSystem()
            s.addPatch(patch().copy(profile = SoilClimateProfile(texture = texture, infiltrationMmPerHour = 3f), compaction = compaction))
            s.setWeather(SoilWeatherForcing(rainfallMmPerHour = 15f))
            return s.advance(0.5f).runoffLitres
        }
        assertTrue(run(SoilTexture.CLAY, 0.8f) > run(SoilTexture.SAND, 0f))
    }

    @Test fun heatWindAndSunlightIncreaseEvapotranspiration() {
        fun loss(forcing: SoilWeatherForcing): Float {
            val s = SoilWaterWeatherSystem()
            s.addPatch(patch())
            s.setWeather(forcing)
            val before = s.patch("field").soilWaterLitres
            s.advance(1f)
            return before - s.patch("field").soilWaterLitres
        }
        val mild = loss(SoilWeatherForcing(airTemperatureC = 15f, relativeHumidity = 0.9f, windSpeedMetresPerSecond = 0f, sunlightHoursPerDay = 3f))
        val hot = loss(SoilWeatherForcing(airTemperatureC = 38f, relativeHumidity = 0.2f, windSpeedMetresPerSecond = 12f, sunlightHoursPerDay = 13f))
        assertTrue(hot > mild)
    }

    @Test fun drainageLeachesNutrientsAndRunoffErodesBareSlopes() {
        val s = SoilWaterWeatherSystem()
        s.addPatch(patch().copy(soilWaterLitres = 9900f, slopeFraction = 0.7f, vegetationCover = 0.05f))
        s.setWeather(SoilWeatherForcing(rainfallMmPerHour = 30f))
        val beforeNutrients = s.patch("field").soilNutrientsKg
        s.advance(2f)
        assertTrue(s.patch("field").soilNutrientsKg < beforeNutrients)
        assertTrue(s.patch("field").erosionIndex > 0f)
    }

    @Test fun weatherCanBeAdaptedAndExportedToPlantAndWiltingModels() {
        val growth = PlantGrowthSnapshot(patches = listOf(PlantGrowthPatch(
            "field", EnvironmentBiome.GRASSLAND, 100f, 3000f, 10000f, 40f, 100f
        )))
        val s = SoilWaterWeatherSystem()
        s.importPlantGrowthSnapshot(growth)
        s.setWeather(SoilWeatherForcing(airTemperatureC = 31f, relativeHumidity = 0.3f, sunlightHoursPerDay = 11f, windSpeedMetresPerSecond = 6f))
        val exported = s.exportToPlantGrowthSnapshot(growth).patches.single()
        assertEquals(31f, exported.temperatureC, 0f)
        assertEquals(11f, exported.sunlightHoursPerDay, 0f)

        val wilt = PlantWiltingSnapshot(patches = listOf(PlantWiltPatch("field", 0.4f, 1000f)))
        val wiltExport = s.exportToWiltingSnapshot(wilt).patches.single()
        assertEquals(0.3f, wiltExport.relativeHumidity, 0f)
        assertEquals(6f, wiltExport.windSpeedMetresPerSecond, 0f)
    }

    @Test fun snapshotRestoresCompleteStateAndRejectsInvalidInputs() {
        val s = SoilWaterWeatherSystem().apply { addPatch(patch()); setWeather(SoilWeatherForcing(rainfallMmPerHour = 1f)) }
        s.advance(0.5f)
        assertEquals(s.snapshot(), SoilWaterWeatherSystem(s.snapshot()).snapshot())
        assertThrows(IllegalArgumentException::class.java) { SoilWeatherForcing(rainfallMmPerHour = -1f) }
    }
}
