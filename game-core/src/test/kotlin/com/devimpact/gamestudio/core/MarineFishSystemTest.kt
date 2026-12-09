package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MarineFishSystemTest {
    private fun system(): MarineFishSystem {
        val fish = MarineFishSystem()
        fish.registerSpecies(MarineFishSpeciesProfile(
            "sardine", MarineFishGuild.PLANKTIVORE, 1000f, 0.025f, 0.002f,
            dailyRecruitmentRate = 0.004f, foodIntakePerBiomassPerDay = 0.03f,
            temperatureMinC = 8f, temperatureOptimalC = 20f, temperatureMaxC = 29f,
            salinityMinPsu = 28f, salinityOptimalPsu = 35f, salinityMaxPsu = 40f,
            oxygenMinimumMgL = 4f, depthMinMetres = 0f, depthMaxMetres = 150f
        ))
        fish.registerSpecies(MarineFishSpeciesProfile(
            "tuna", MarineFishGuild.CARNIVORE, 500f, 0.015f, 0.001f,
            dailyRecruitmentRate = 0.001f, temperatureMinC = 10f,
            temperatureOptimalC = 22f, temperatureMaxC = 30f,
            salinityMinPsu = 30f, salinityOptimalPsu = 35f, salinityMaxPsu = 40f,
            oxygenMinimumMgL = 4f, depthMinMetres = 0f, depthMaxMetres = 500f
        ))
        fish.addFeedingLink(MarineFishFeedingLink("tuna", "sardine", 0.02f, 0.2f))
        fish.addHabitat(MarineFishHabitat(
            "coastal", 40f, 20f, 35f, 7f, carryingCapacityKg = 1200f,
            planktonBiomassKg = 300f, fishBiomassKg = mapOf("sardine" to 300f, "tuna" to 80f)
        ))
        return fish
    }

    @Test fun feedingTransfersBiomassAndCannotOverconsumePrey() {
        val fish = system()
        val before = fish.snapshot().habitats.single().fishBiomassKg.getValue("sardine")
        val report = fish.advance(2f)
        val after = fish.snapshot().habitats.single().fishBiomassKg.getValue("sardine")
        assertTrue(report.consumedPreyBiomassKg > 0f)
        assertTrue(report.growthBiomassKg > 0f)
        assertTrue(after >= 0f && after <= before + 1f)
    }

    @Test fun poorWaterQualityReducesHabitatSuitability() {
        val fish = system()
        val good = fish.reports().single().habitatSuitability.getValue("sardine")
        fish.updateWaterConditions("coastal", dissolvedOxygenMgL = 1f, pollutionIndex = 0.9f)
        val poor = fish.reports().single().habitatSuitability.getValue("sardine")
        assertTrue(poor < good)
    }

    @Test fun harvestNeverExceedsAvailablePopulation() {
        val fish = system()
        val catchReport = fish.harvest("coastal", "sardine", 10000f)
        assertEquals(300f, catchReport.caughtKg, 0.001f)
        assertEquals(0f, catchReport.remainingBiomassKg, 0.001f)
    }

    @Test fun migrationMovesFishTowardMoreSuitableConnectedHabitat() {
        val fish = MarineFishSystem()
        fish.registerSpecies(MarineFishSpeciesProfile(
            "reef_fish", MarineFishGuild.OMNIVORE, 1000f, 0.01f, 0f,
            temperatureMinC = 10f, temperatureOptimalC = 24f, temperatureMaxC = 32f,
            salinityMinPsu = 28f, salinityOptimalPsu = 35f, salinityMaxPsu = 40f,
            oxygenMinimumMgL = 3f, depthMinMetres = 0f, depthMaxMetres = 100f
        ))
        fish.addHabitat(MarineFishHabitat("hot", 20f, 31f, 35f, 7f,
            carryingCapacityKg = 1000f, fishBiomassKg = mapOf("reef_fish" to 100f)))
        fish.addHabitat(MarineFishHabitat("reef", 20f, 24f, 35f, 7f,
            carryingCapacityKg = 1000f))
        fish.connectHabitats("hot", "reef")
        val report = fish.advance(5f)
        assertTrue(report.migratedBiomassKg > 0f)
        assertTrue(fish.snapshot().habitats.first { it.habitatId == "reef" }
            .fishBiomassKg.getValue("reef_fish") > 0f)
    }

    @Test fun snapshotRoundTripPreservesSimulation() {
        val fish = system()
        fish.advance(3f)
        val restored = MarineFishSystem(fish.snapshot())
        assertEquals(fish.snapshot(), restored.snapshot())
        assertEquals(fish.reports(), restored.reports())
    }

    @Test fun standardCatalogueRegistersFreshwaterAndMarineSpeciesAndFoodWeb() {
        val fish=MarineFishSystem()
        fish.registerStandardSpecies()
        assertTrue(fish.speciesProfiles().any { it.speciesId=="tuna" })
        assertTrue(fish.speciesProfiles().any { it.speciesId=="trout" })
        assertTrue(fish.snapshot().feedingLinks.any { it.consumerSpeciesId=="tuna" && it.preySpeciesId=="sardine" })
    }

    @Test fun rejectsUnknownSpeciesAndInvalidWaterValues() {
        val fish = system()
        try {
            fish.harvest("coastal", "unknown", 1f)
            fail("Unknown fish species must be rejected.")
        } catch (_: IllegalArgumentException) { }
        try {
            fish.updateWaterConditions("coastal", pollutionIndex = 2f)
            fail("Invalid pollution index must be rejected.")
        } catch (_: IllegalArgumentException) { }
    }
}
