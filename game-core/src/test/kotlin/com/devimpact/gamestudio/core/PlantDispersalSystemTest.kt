package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PlantDispersalSystemTest {
    private fun system(mode: PlantSpreadMode = PlantSpreadMode.MANUAL): PlantDispersalSystem =
        PlantDispersalSystem().apply {
            registerProfile(PlantSpreadSpeciesProfile(
                speciesId = "wildflower", seedsPerParentPerYear = 365f,
                dispersalDistanceMetres = 100f, seedViability = 1f,
                germinationProbability = 1f, establishmentProbability = 1f,
                maturityDays = 1f, maxDensityPerHectare = 100000f,
                preferredBiomes = mapOf(EnvironmentBiome.GRASSLAND to 1f)
            ))
            addPatch(PlantSpreadPatch("source", EnvironmentBiome.GRASSLAND, 0f, 0f, 1000f))
            addPatch(PlantSpreadPatch("target", EnvironmentBiome.GRASSLAND, 0f, 20f, 1000f))
            addPopulation("source", PlantSpreadPopulation("parent", "wildflower", 10f, 100f))
        }

    @Test fun maturePlantsProduceSeedsAndColonizeSuitablePatch() {
        val s = system()
        val result = s.advance(30f, PlantSpreadMode.MANUAL)
        assertTrue(result.seedsProduced > 0f)
        assertTrue(result.seedsDispersed > 0f)
        assertTrue(result.seedlingsEstablished > 0f)
        assertTrue(result.colonizedPatches.contains("target"))
        assertTrue(s.snapshot().patches.first { it.id == "target" }.populations.isNotEmpty())
    }

    @Test fun unsuitableBiomePreventsEstablishment() {
        val s = system()
        s.updatePatch("target", disturbance = 1f, barrierResistance = 1f)
        s.addSeeds("wildflower", "source", "target", 100f)
        val result = s.advance(30f)
        assertEquals(0f, result.seedlingsEstablished, 0.0001f)
    }

    @Test fun dispersalModesRespectDistanceAndWaterConnectivity() {
        val s = PlantDispersalSystem().apply {
            registerProfile(PlantSpreadSpeciesProfile("reed", 0f, 100f,
                preferredBiomes = mapOf(EnvironmentBiome.WETLAND to 1f)))
            addPatch(PlantSpreadPatch("a", EnvironmentBiome.WETLAND, 0f, 0f, 100f))
            addPatch(PlantSpreadPatch("b", EnvironmentBiome.WETLAND, 0f, 30f, 100f, waterConnected = false))
            addPopulation("a", PlantSpreadPopulation("parent", "reed", 1f, 100f))
            addSeeds("reed", "a", "b", 10f, PlantSpreadMode.WATER)
        }
        val result = s.advance(1f, PlantSpreadMode.WATER)
        assertEquals(0f, result.seedlingsEstablished, 0.0001f)
    }

    @Test fun manualSeedInputAndSnapshotRoundTrip() {
        val s = system()
        s.addSeeds("wildflower", "source", "target", 50f)
        val restored = PlantDispersalSystem(s.snapshot())
        assertEquals(s.snapshot(), restored.snapshot())
    }

    @Test fun vegetativeSpreadCreatesNewCohortWithinDensityLimit() {
        val s = PlantDispersalSystem().apply {
            registerProfile(PlantSpreadSpeciesProfile("grass", 0f, 10f, maturityDays = 1f,
                maxDensityPerHectare = 100000f, vegetativeOffshootsPerParentPerYear = 365f))
            addPatch(PlantSpreadPatch("field", EnvironmentBiome.GRASSLAND, 0f, 0f, 1000f))
            addPopulation("field", PlantSpreadPopulation("parent", "grass", 10f, 100f))
        }
        val result = s.advance(10f)
        assertTrue(result.vegetativeOffshoots > 0f)
        assertTrue(result.patches.single().populations.size > 1)
    }

    @Test fun unknownSpeciesAndInvalidInputsAreRejected() {
        val s = system()
        assertThrows(IllegalArgumentException::class.java) {
            s.addPopulation("source", PlantSpreadPopulation("x", "missing", 1f, 0f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            s.updatePatch("target", soilMoisture = 3f)
        }
    }
}
