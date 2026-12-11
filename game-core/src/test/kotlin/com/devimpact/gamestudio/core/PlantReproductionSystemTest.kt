package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PlantReproductionSystemTest {
    private fun profile(mode: PlantReproductionMode = PlantReproductionMode.CROSS_POLLINATING) =
        PlantReproductionProfile(
            speciesId = "wildflower", mode = mode, seedsPerParentPerYear = 1000f,
            pollenRangeMetres = 20f, dispersalRangeMetres = 50f, seedViability = 0.8f,
            germinationProbability = 0.8f, germinationDays = 2f, dormancyDays = 1f,
            minimumAgeDays = 10f, floweringStartDay = 1, floweringEndDay = 365,
            asexualOffshootsPerParentPerYear = 200f
        )

    private fun system(mode: PlantReproductionMode = PlantReproductionMode.CROSS_POLLINATING) =
        PlantReproductionSystem().apply {
            registerProfile(profile(mode))
            addPatch(PlantReproductionPatch("meadow", EnvironmentBiome.FOREST, 0f, 0f, soilMoisture = 0.9f))
            addPatch(PlantReproductionPatch("near", EnvironmentBiome.FOREST, 10f, 0f, soilMoisture = 0.9f))
        }

    @Test fun crossPollinationRequiresNearbyFloweringDonor() {
        val s = system()
        s.addPopulation(ReproductivePlantPopulation("a", "wildflower", "meadow", 10f, 50f, flowering = true))
        assertEquals(0f, s.advance(30f).seedsProduced, 0.0001f)
        s.addPopulation(ReproductivePlantPopulation("b", "wildflower", "near", 10f, 50f, flowering = true))
        assertTrue(s.advance(30f).seedsProduced > 0f)
    }

    @Test fun selfPollinatingPlantsProduceSeedsWithoutDonor() {
        val s = system(PlantReproductionMode.SELF_POLLINATING)
        s.addPopulation(ReproductivePlantPopulation("a", "wildflower", "meadow", 10f, 50f, flowering = true))
        assertTrue(s.advance(30f).seedsProduced > 0f)
    }

    @Test fun seedBankGerminatesAfterDormancyInSuitableMoisture() {
        val s = system(PlantReproductionMode.SELF_POLLINATING)
        s.addSeeds(PlantSeedLot("lot", "wildflower", "meadow", "near", 100f, 0f, 0.8f,
            SeedDispersalMode.WATER, "parent"))
        val report = s.advance(5f)
        assertTrue(report.seedsGerminated > 0f)
        assertTrue(report.seedlingsEstablished > 0f)
        assertTrue(s.exportSeedlings().isNotEmpty())
    }

    @Test fun asexualReproductionCreatesClonalOffshoots() {
        val s = system(PlantReproductionMode.ASEXUAL)
        s.addPopulation(ReproductivePlantPopulation("parent", "wildflower", "meadow", 10f, 100f, flowering = true))
        val report = s.advance(30f)
        assertTrue(report.asexualOffshoots > 0f)
        assertTrue(s.exportSeedlings().any { it.id.startsWith("clone-") })
    }

    @Test fun seedDispersalSelectsSuitableNeighbourPatch() {
        val s = system(PlantReproductionMode.SELF_POLLINATING)
        s.addPopulation(ReproductivePlantPopulation("parent", "wildflower", "meadow", 10f, 100f, flowering = true))
        val report = s.advance(30f, SeedDispersalMode.ANIMAL)
        assertTrue(report.seedBank.any { it.targetPatchId == "near" })
    }

    @Test fun snapshotsRestoreReproductionState() {
        val s = system(PlantReproductionMode.SELF_POLLINATING)
        s.addPopulation(ReproductivePlantPopulation("parent", "wildflower", "meadow", 3f, 100f, flowering = true))
        s.advance(10f)
        assertEquals(s.snapshot(), PlantReproductionSystem(s.snapshot()).snapshot())
    }

    @Test fun invalidDuplicateAndUnknownEntitiesAreRejected() {
        val s = system()
        assertThrows(IllegalArgumentException::class.java) {
            s.addPopulation(ReproductivePlantPopulation("x", "unknown", "meadow", 1f, 10f))
        }
        s.addPopulation(ReproductivePlantPopulation("x", "wildflower", "meadow", 1f, 10f))
        assertThrows(IllegalArgumentException::class.java) {
            s.addPopulation(ReproductivePlantPopulation("x", "wildflower", "meadow", 1f, 10f))
        }
    }
}
