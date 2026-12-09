package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class FoodChainSystemTest {
    private fun system(): FoodChainSystem {
        val food = FoodChainSystem()
        food.registerSpecies(FoodChainSpeciesProfile("grass", EcosystemTrophicRole.PRODUCER,
            biomassPerIndividualKg = 0.1f, maximumBiomassKg = 1000f, dailyGrowthRate = 0.04f,
            energyKjPerKg = 18000f, nutrientDemandKgPerKgGrowth = 0.1f))
        food.registerSpecies(FoodChainSpeciesProfile("rabbit", EcosystemTrophicRole.HERBIVORE,
            biomassPerIndividualKg = 2f, maximumBiomassKg = 500f, dailyMaintenanceRate = 0.001f,
            dailyMortalityRate = 0.0001f, energyKjPerKg = 5000f))
        food.registerSpecies(FoodChainSpeciesProfile("fox", EcosystemTrophicRole.CARNIVORE,
            biomassPerIndividualKg = 7f, maximumBiomassKg = 200f, dailyMaintenanceRate = 0.001f))
        food.registerSpecies(FoodChainSpeciesProfile("fungi", EcosystemTrophicRole.DECOMPOSER,
            biomassPerIndividualKg = 0.01f, maximumBiomassKg = 100f, decompositionRatePerDay = 0.5f))
        food.addFeedingLink(FoodChainFeedingLink("rabbit", "grass", 0.12f, 0.25f))
        food.addFeedingLink(FoodChainFeedingLink("fox", "rabbit", 0.03f, 0.12f))
        food.addHabitat(FoodChainHabitatState("meadow",
            mapOf("grass" to 800f, "rabbit" to 80f, "fox" to 25f, "fungi" to 4f),
            detritusBiomassKg = 20f, availableNutrientsKg = 50f))
        return food
    }

    @Test fun feedingTransfersBiomassAndEnergy() {
        val food = system()
        val before = food.snapshot().habitats.single().speciesBiomassKg
        val report = food.advance(2f)
        val after = food.snapshot().habitats.single().speciesBiomassKg
        assertTrue(after.getValue("grass") < before.getValue("grass"))
        assertTrue(report.totalConsumedBiomassKg > 0f)
        assertTrue(report.totalEnergyTransferredKj > 0f)
        assertTrue(after.getValue("rabbit") > 0f)
    }

    @Test fun competingConsumersCannotConsumeMoreThanAvailablePrey() {
        val food = FoodChainSystem()
        food.registerSpecies(FoodChainSpeciesProfile("plant", EcosystemTrophicRole.PRODUCER, 1f, 100f, dailyGrowthRate = 0.001f))
        food.registerSpecies(FoodChainSpeciesProfile("grazerA", EcosystemTrophicRole.HERBIVORE, 1f, 100f))
        food.registerSpecies(FoodChainSpeciesProfile("grazerB", EcosystemTrophicRole.OMNIVORE, 1f, 100f))
        food.addFeedingLink(FoodChainFeedingLink("grazerA", "plant", 10f, 0.2f))
        food.addFeedingLink(FoodChainFeedingLink("grazerB", "plant", 10f, 0.2f))
        food.addHabitat(FoodChainHabitatState("patch", mapOf("plant" to 1f, "grazerA" to 1f, "grazerB" to 1f)))
        val report = food.advance(1f)
        assertTrue(report.totalConsumedBiomassKg <= 1.001f)
        assertTrue(food.snapshot().habitats.single().speciesBiomassKg.getValue("plant") >= 0f)
    }

    @Test fun decomposersRecycleNutrientsFromDetritus() {
        val food = system()
        val before = food.snapshot().habitats.single()
        val report = food.advance(2f)
        val after = food.snapshot().habitats.single()
        assertTrue(report.nutrientsRecycledKg > 0f)
        assertTrue(after.availableNutrientsKg > before.availableNutrientsKg)
        assertTrue(after.detritusBiomassKg < before.detritusBiomassKg + report.biomassConvertedToDetritusKg)
    }

    @Test fun trophicLevelsFollowFoodRelationships() {
        val food = system()
        val levels = food.trophicLevels()
        assertEquals(1, levels["grass"])
        assertEquals(2, levels["rabbit"])
        assertEquals(3, levels["fox"])
    }

    @Test fun snapshotRestoresTheFoodWebAndItsState() {
        val food = system()
        food.advance(3f)
        val restored = FoodChainSystem(food.snapshot())
        assertEquals(food.snapshot(), restored.snapshot())
        assertEquals(food.reports(), restored.reports())
    }

    @Test fun rejectsUnknownFoodSpecies() {
        val food = FoodChainSystem()
        food.registerSpecies(FoodChainSpeciesProfile("fox", EcosystemTrophicRole.CARNIVORE, 1f, 10f))
        try {
            food.addFeedingLink(FoodChainFeedingLink("fox", "rabbit", 0.1f))
            fail("Unknown food species must be rejected.")
        } catch (_: IllegalArgumentException) { }
    }
}
