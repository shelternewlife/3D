package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PlantWiltingSystemTest {
    private fun system() = PlantWiltingSystem().apply {
        registerProfile(PlantWiltingProfile(
            speciesId = "tomato", droughtTolerance = 0.2f,
            criticalSoilMoisture = 0.4f, criticalTemperatureC = 32f,
            heatToleranceC = 42f, dailyWaterDemandLitresPerPlant = 1f,
            recoveryRatePerDay = 0.3f, irreversibleDamageThreshold = 0.8f,
            dailyLeafLossAtMaximumStress = 0.05f
        ))
        addPatch(PlantWiltPatch(
            id = "field", soilMoisture = 0.05f, soilWaterAvailableLitres = 0f,
            relativeHumidity = 0.2f, temperatureC = 40f,
            sunlightHoursPerDay = 12f, windSpeedMetresPerSecond = 6f,
            plants = listOf(WiltPlantCohort("crop", "tomato", 100f))
        ))
    }

    @Test fun waterStressCausesWiltingAndLeafLoss() {
        val s = system()
        val result = s.advance(5f)
        val plant = s.reports().single().plants.single()
        assertTrue(plant.wiltSeverity > 0f)
        assertTrue(plant.leafTurgor < 1f)
        assertTrue(plant.leafLossFraction > 0f)
        assertTrue(result.plantsAffected > 0f)
    }

    @Test fun irrigationAllowsTurgorRecovery() {
        val s = system()
        s.advance(4f)
        val before = s.reports().single().plants.single().wiltSeverity
        s.updateConditions("field", soilMoisture = 0.9f, soilWaterAvailableLitres = 10000f,
            relativeHumidity = 0.8f, temperatureC = 24f, windSpeedMetresPerSecond = 0f)
        s.advance(2f)
        val after = s.reports().single().plants.single().wiltSeverity
        assertTrue(after < before)
    }

    @Test fun persistentSevereStressAccumulatesDamage() {
        val s = system()
        s.advance(20f)
        assertTrue(s.reports().single().plants.single().accumulatedDamage > 0f)
    }

    @Test fun snapshotRestoresExactWiltingState() {
        val s = system()
        s.advance(3f)
        assertEquals(s.snapshot(), PlantWiltingSystem(s.snapshot()).snapshot())
    }

    @Test fun importsAndExportsPlantGrowthSnapshots() {
        val growth = PlantGrowthSnapshot(
            species = listOf(PlantSpeciesProfile(
                id = "tomato", matureBiomassKg = 1f, germinationDays = 2f,
                seedlingDays = 5f, juvenileDays = 10f, growthRatePerDay = 0.1f,
                photosynthesisKgPerDayAtFullLight = 0.1f, waterLitresPerKgPerDay = 0.1f,
                nutrientKgPerKgPerDay = 0.01f, temperatureMinC = 0f,
                temperatureOptimalC = 25f, temperatureMaxC = 45f
            )),
            patches = listOf(PlantGrowthPatch(
                id = "field", biome = EnvironmentBiome.FOREST, areaSquareMetres = 100f,
                soilWaterLitres = 0f, soilWaterCapacityLitres = 100f,
                soilNutrientsKg = 10f, soilNutrientCapacityKg = 20f,
                cohorts = listOf(PlantCohort("crop", "tomato", 10f, 5f, 0.2f))
            ))
        )
        val s = PlantWiltingSystem()
        s.registerProfile(PlantWiltingProfile("tomato", droughtTolerance = 0.2f))
        s.importGrowthSnapshot(growth)
        s.advance(10f)
        val updated = s.exportGrowthSnapshot(growth)
        assertTrue(updated.patches.single().cohorts.single().health < 1f)
    }

    @Test fun rejectsUnknownSpeciesAndInvalidEnvironment() {
        val s = system()
        assertThrows(IllegalArgumentException::class.java) {
            s.addPlants("field", WiltPlantCohort("other", "unknown", 1f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            s.updateConditions("field", soilMoisture = 2f)
        }
    }
}
