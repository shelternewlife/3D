package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PlantMortalitySystemTest {
    private fun system() = PlantMortalitySystem().apply {
        registerProfile(PlantMortalityProfile(
            speciesId = "oak", expectedLifespanDays = 100f, droughtTolerance = 0.1f,
            heatLimitC = 35f, coldLimitC = -5f, baselineMortalityPerDay = 0.001f,
            droughtMortalityPerDayAtMaximumStress = 0.1f,
            diseaseMortalityPerDayAtMaximumPressure = 0.1f,
            decompositionHalfLifeDays = 10f, nutrientReturnFraction = 0.7f
        ))
        addPatch(PlantMortalityPatch(
            id = "forest", soilMoisture = 0.05f, temperatureC = 45f,
            diseasePressure = 0.8f, plants = listOf(
                PlantMortalityCohort("oak-group", "oak", 100f, ageDays = 20f, biomassKgPerPlant = 2f)
            )
        ))
    }

    @Test fun environmentalStressCausesDeathsAndAttributesCauses() {
        val s = system()
        val result = s.advance(10f)
        assertTrue(result.newlyDeadPlants > 0f)
        val report = result.patches.single()
        assertTrue(report.deadPlants > 0f)
        assertTrue(report.deathsByCause[PlantDeathCause.DROUGHT]!! > 0f)
        assertTrue(report.deathsByCause[PlantDeathCause.HEAT]!! > 0f)
        assertTrue(report.deathsByCause[PlantDeathCause.DISEASE]!! > 0f)
    }

    @Test fun manualDeathMovesBiomassIntoDeadPool() {
        val s = system()
        val killed = s.kill("forest", "oak-group", 0.25f)
        assertEquals(25f, killed, 0.0001f)
        val plant = s.reports().single().cohorts.single()
        assertEquals(75f, plant.livingCount, 0.0001f)
        assertEquals(25f, plant.deadCount, 0.0001f)
        assertEquals(50f, plant.deadBiomassKg, 0.0001f)
        assertEquals(25f, plant.causeCounts[PlantDeathCause.MANUAL]!!, 0.0001f)
    }

    @Test fun deadBiomassDecomposesAndReturnsNutrients() {
        val s = system()
        s.kill("forest", "oak-group")
        val result = s.advance(10f)
        assertTrue(result.decomposedBiomassKg > 0f)
        assertTrue(result.nutrientsReleasedKg > 0f)
        assertTrue(result.patches.single().nutrientsReturnedKg > 0f)
    }

    @Test fun mortalityCanBeReducedByImprovingConditions() {
        val s = system()
        val stressed = s.advance(5f).newlyDeadPlants
        s.updateConditions("forest", soilMoisture = 1f, temperatureC = 22f, diseasePressure = 0f)
        val improved = s.advance(5f).newlyDeadPlants
        assertTrue(stressed > improved)
    }

    @Test fun snapshotRestoresExactState() {
        val s = system()
        s.kill("forest", "oak-group", 0.1f)
        s.advance(3f)
        assertEquals(s.snapshot(), PlantMortalitySystem(s.snapshot()).snapshot())
    }

    @Test fun growthSnapshotImportAndExportPreserveDeath() {
        val growth = PlantGrowthSnapshot(
            species = listOf(PlantSpeciesProfile(
                id = "oak", matureBiomassKg = 10f, germinationDays = 2f,
                seedlingDays = 5f, juvenileDays = 10f, growthRatePerDay = 0.1f,
                photosynthesisKgPerDayAtFullLight = 0.1f, waterLitresPerKgPerDay = 0f,
                nutrientKgPerKgPerDay = 0f, temperatureMinC = 0f,
                temperatureOptimalC = 20f, temperatureMaxC = 45f
            )),
            patches = listOf(PlantGrowthPatch(
                id = "forest", biome = EnvironmentBiome.FOREST, areaSquareMetres = 100f,
                soilWaterLitres = 50f, soilWaterCapacityLitres = 100f,
                soilNutrientsKg = 10f, soilNutrientCapacityKg = 20f,
                cohorts = listOf(PlantCohort("oak-group", "oak", 20f, 20f, 2f))
            ))
        )
        val s = PlantMortalitySystem()
        s.registerProfile(PlantMortalityProfile("oak", expectedLifespanDays = 100f))
        s.importGrowthSnapshot(growth)
        s.kill("forest", "oak-group")
        val exported = s.exportGrowthSnapshot(growth)
        assertEquals(0f, exported.patches.single().cohorts.single().count, 0.0001f)
        assertEquals(PlantLifeStage.DEAD, exported.patches.single().cohorts.single().stage)
    }

    @Test fun rejectsInvalidInputsAndUnknownSpecies() {
        val s = system()
        assertThrows(IllegalArgumentException::class.java) {
            s.addPlants("forest", PlantMortalityCohort("unknown", "missing", 1f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            s.updateConditions("forest", diseasePressure = 2f)
        }
    }
}
