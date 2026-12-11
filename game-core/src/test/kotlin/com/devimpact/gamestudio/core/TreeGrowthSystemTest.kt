package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class TreeGrowthSystemTest {
    private fun profile() = TreeSpeciesProfile(
        id = "oak", matureAgeYears = 10f, veteranAgeYears = 30f, senescentAgeYears = 70f,
        maximumHeightMetres = 30f, maximumDiameterCm = 100f, maximumCrownRadiusMetres = 8f,
        heightGrowthMetresPerYear = 0.8f, diameterGrowthCmPerYear = 1.2f,
        crownGrowthMetresPerYear = 0.2f, biomassKgAtMaturity = 800f,
        seedProductionPerMatureTreePerYear = 500f, germinationDays = 3f,
        seedlingAgeYears = 1f, saplingAgeYears = 3f, poleAgeYears = 6f
    )

    private fun system() = TreeGrowthSystem().apply {
        registerSpecies(profile())
        addPatch(TreeGrowthPatch("forest", EnvironmentBiome.FOREST, 1000f,
            50000f, 60000f, 500f, 700f, sunlightHoursPerDay = 10f, temperatureC = 20f))
    }

    @Test fun seedsGerminateAndBecomeSeedlings() {
        val s = system()
        s.plant("forest", "oak", 100f, cohortId = "seed")
        val result = s.advance(3f)
        assertTrue(result.treesGerminated > 0f)
        assertTrue(s.reports().single().stageCounts[TreeLifeStage.SEEDLING]!! > 0f)
    }

    @Test fun treeDimensionsAndBiomassIncreaseWithTime() {
        val s = system()
        s.plant("forest", "oak", 10f, stage = TreeLifeStage.SAPLING, ageYears = 4f,
            heightMetres = 2f, diameterCm = 4f, crownRadiusMetres = 1f, biomassKgPerTree = 10f, cohortId = "saplings")
        val before = s.reports().single()
        val result = s.advance(365f)
        val after = s.reports().single()
        assertTrue(after.averageHeightMetres > before.averageHeightMetres)
        assertTrue(after.averageDiameterCm > before.averageDiameterCm)
        assertTrue(after.totalBiomassKg > before.totalBiomassKg)
        assertTrue(result.biomassProducedKg > 0f)
    }

    @Test fun ageAndSizeAdvanceTreesThroughLifeStages() {
        val s = system()
        s.plant("forest", "oak", 2f, stage = TreeLifeStage.POLE, ageYears = 9.9f,
            heightMetres = 15f, diameterCm = 50f, crownRadiusMetres = 4f, biomassKgPerTree = 300f, cohortId = "pole")
        s.advance(365f)
        assertTrue(s.reports().single().stageCounts[TreeLifeStage.MATURE]!! > 0f)
    }

    @Test fun droughtAndDisturbanceReduceTreeGrowth() {
        val good = system(); val stressed = system()
        for (s in listOf(good, stressed)) s.plant("forest", "oak", 20f, stage = TreeLifeStage.SAPLING,
            ageYears = 4f, heightMetres = 3f, diameterCm = 5f, crownRadiusMetres = 1f,
            biomassKgPerTree = 15f, cohortId = "trees")
        stressed.updatePatchConditions("forest", soilWaterLitres = 0f, disturbanceIndex = 0.9f)
        assertTrue(good.advance(365f).biomassProducedKg > stressed.advance(365f).biomassProducedKg)
    }

    @Test fun matureTreesProduceSeedsAndSnapshotRestores() {
        val s = system()
        s.plant("forest", "oak", 5f, stage = TreeLifeStage.MATURE, ageYears = 20f,
            heightMetres = 20f, diameterCm = 60f, crownRadiusMetres = 5f, biomassKgPerTree = 400f, cohortId = "mature")
        val result = s.advance(365f)
        assertTrue(result.seedsProduced > 0f)
        assertEquals(s.snapshot(), TreeGrowthSystem(s.snapshot()).snapshot())
    }

    @Test fun invalidSpeciesAndDuplicateCohortAreRejected() {
        val s = system()
        assertThrows(IllegalStateException::class.java) { s.plant("forest", "unknown", 1f, cohortId = "x") }
        s.plant("forest", "oak", 1f, cohortId = "same")
        assertThrows(IllegalArgumentException::class.java) { s.plant("forest", "oak", 1f, cohortId = "same") }
    }
}
