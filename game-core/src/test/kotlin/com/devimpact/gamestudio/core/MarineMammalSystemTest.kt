package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MarineMammalSystemTest {
    private fun system(): MarineMammalSystem {
        val mammals = MarineMammalSystem()
        mammals.registerSpecies(MarineMammalSpeciesProfile(
            speciesId = "bottlenose_dolphin",
            group = MarineMammalGroup.CETACEAN,
            feedingGuild = MarineMammalFeedingGuild.FISH_EATER,
            adultBodyMassKg = 250f,
            dailyFoodRequirementKgPerIndividual = 8f,
            maximumPopulation = 500f,
            annualCalvingRatePerFemale = 0.18f,
            temperatureMinC = 5f, temperatureOptimalC = 20f, temperatureMaxC = 30f,
            salinityMinPsu = 20f, salinityOptimalPsu = 35f, salinityMaxPsu = 42f,
            oxygenMinimumMgL = 3f, maximumForagingDepthMetres = 300f,
            maximumDiveDurationMinutes = 12f
        ))
        mammals.addFeedingLink(MarineMammalFeedingLink("bottlenose_dolphin", "sardine", 10f))
        mammals.addHabitat(MarineMammalHabitat(
            habitatId = "coastal_bay", waterTemperatureC = 20f, salinityPsu = 35f,
            dissolvedOxygenMgL = 7f, depthMetres = 40f,
            preyBiomassKg = mapOf("sardine" to 10000f),
            carryingCapacityIndividuals = 300f,
            populations = mapOf("bottlenose_dolphin" to MarineMammalPopulation(
                adults = 40f, juveniles = 8f, calves = 4f, averageBodyCondition = 0.8f
            ))
        ))
        return mammals
    }

    @Test fun feedingConsumesPreyAndChangesBodyCondition() {
        val mammals = system()
        val before = mammals.snapshot().habitats.single()
        val report = mammals.advance(10f)
        val after = mammals.snapshot().habitats.single()
        assertTrue(report.preyConsumedKg > 0f)
        assertTrue(after.preyBiomassKg.getValue("sardine") < before.preyBiomassKg.getValue("sardine"))
        assertTrue(after.populations.getValue("bottlenose_dolphin").averageBodyCondition >= 0.8f)
    }

    @Test fun noisePollutionAndFishingPressureReduceHabitatSuitability() {
        val mammals = system()
        val good = mammals.reports().single().habitatSuitability.getValue("bottlenose_dolphin")
        mammals.updateHabitatConditions("coastal_bay", underwaterNoiseIndex = 0.9f,
            pollutionIndex = 0.8f, fishingGearRisk = 0.9f)
        val poor = mammals.reports().single().habitatSuitability.getValue("bottlenose_dolphin")
        assertTrue(poor < good)
    }

    @Test fun poorFoodAndDisturbanceIncreasePopulationStressAndMortality() {
        val mammals = system()
        mammals.setPreyBiomass("coastal_bay", "sardine", 0f)
        mammals.updateHabitatConditions("coastal_bay", vesselStrikeRisk = 1f, underwaterNoiseIndex = 1f)
        val report = mammals.advance(30f)
        assertTrue(report.adultDeaths + report.juvenileDeaths + report.calfDeaths > 0f)
        assertTrue(mammals.snapshot().habitats.single().populations.getValue("bottlenose_dolphin")
            .averageBodyCondition < 0.8f)
    }

    @Test fun reproductionCreatesCalvesWhenAdultsAreHealthy() {
        val mammals = system()
        val report = mammals.advance(365f)
        assertTrue(report.births > 0f)
        val population = mammals.snapshot().habitats.single().populations.getValue("bottlenose_dolphin")
        assertTrue(population.calves > 0f)
        assertTrue(population.juveniles > 8f)
    }

    @Test fun migrationUsesConnectedSuitableHabitatAndRespectsCapacity() {
        val mammals = MarineMammalSystem()
        mammals.registerSpecies(MarineMammalSpeciesProfile(
            "seal", MarineMammalGroup.PINNIPED, MarineMammalFeedingGuild.FISH_EATER,
            120f, 5f, 100f, migrationRatePerDay = 0.05f,
            temperatureMinC = -2f, temperatureOptimalC = 8f, temperatureMaxC = 22f,
            salinityMinPsu = 20f, salinityOptimalPsu = 35f, salinityMaxPsu = 42f
        ))
        mammals.addHabitat(MarineMammalHabitat("warm", 20f, 35f, 7f, 20f,
            emptyMap(), 100f, populations = mapOf("seal" to MarineMammalPopulation(20f))))
        mammals.addHabitat(MarineMammalHabitat("cool", 8f, 35f, 7f, 20f,
            emptyMap(), 100f))
        mammals.connectHabitats("warm", "cool")
        val report = mammals.advance(10f)
        assertTrue(report.migratedIndividuals > 0f)
        assertTrue(mammals.snapshot().habitats.first { it.habitatId == "cool" }
            .populations.getValue("seal").totalIndividuals > 0f)
    }

    @Test fun rescueRemovesOnlyAvailableIndividuals() {
        val mammals = system()
        val report = mammals.rescue("coastal_bay", "bottlenose_dolphin", 1000f)
        assertEquals(52f, report.individualsRescued, 0.001f)
        assertEquals(0f, report.individualsRemaining, 0.001f)
    }

    @Test fun snapshotRoundTripPreservesPopulationAndHabitatState() {
        val mammals = system()
        mammals.advance(12f)
        val restored = MarineMammalSystem(mammals.snapshot())
        assertEquals(mammals.snapshot(), restored.snapshot())
        assertEquals(mammals.reports(), restored.reports())
    }

    @Test fun rejectsInvalidConditionsAndUnknownSpecies() {
        val mammals = system()
        try {
            mammals.updateHabitatConditions("coastal_bay", pollutionIndex = 2f)
            fail("Invalid pollution must be rejected.")
        } catch (_: IllegalArgumentException) { }
        try {
            mammals.setPopulation("coastal_bay", "unknown", MarineMammalPopulation(1f))
            fail("Unknown marine mammal species must be rejected.")
        } catch (_: IllegalStateException) { }
    }
    @Test fun lowAssimilationEfficiencyReducesBodyConditionDespitePreyConsumption() {
        val mammals = MarineMammalSystem()
        mammals.registerSpecies(MarineMammalSpeciesProfile(
            "low_assimilation", MarineMammalGroup.CETACEAN, MarineMammalFeedingGuild.FISH_EATER,
            200f, 5f, 100f, foodAssimilationEfficiency = 0.1f,
            temperatureMinC = 0f, temperatureOptimalC = 20f, temperatureMaxC = 30f,
            salinityMinPsu = 10f, salinityOptimalPsu = 35f, salinityMaxPsu = 42f
        ))
        mammals.addFeedingLink(MarineMammalFeedingLink("low_assimilation", "fish", 10f))
        mammals.addHabitat(MarineMammalHabitat("bay", 20f, 35f, 7f, 20f,
            mapOf("fish" to 10000f), 100f,
            populations = mapOf("low_assimilation" to MarineMammalPopulation(20f, averageBodyCondition = 0.8f))))
        val report = mammals.advance(10f)
        val condition = mammals.snapshot().habitats.single().populations.getValue("low_assimilation").averageBodyCondition
        assertTrue(report.preyConsumedKg > 0f)
        assertTrue(condition < 0.8f)
    }

    @Test fun multipleSourcesCannotOverfillOneMigrationTarget() {
        val mammals = MarineMammalSystem()
        mammals.registerSpecies(MarineMammalSpeciesProfile(
            "seal", MarineMammalGroup.PINNIPED, MarineMammalFeedingGuild.FISH_EATER,
            100f, 0f, 100f, migrationRatePerDay = 1f,
            temperatureMinC = -2f, temperatureOptimalC = 8f, temperatureMaxC = 22f,
            salinityMinPsu = 10f, salinityOptimalPsu = 35f, salinityMaxPsu = 42f
        ))
        for (id in listOf("warm_a", "warm_b")) mammals.addHabitat(
            MarineMammalHabitat(id, 20f, 35f, 7f, 20f, emptyMap(), 100f,
                populations = mapOf("seal" to MarineMammalPopulation(80f)))
        )
        mammals.addHabitat(MarineMammalHabitat("cool", 8f, 35f, 7f, 20f, emptyMap(), 100f))
        mammals.connectHabitats("warm_a", "cool")
        mammals.connectHabitats("warm_b", "cool")
        mammals.advance(1f)
        val target = mammals.snapshot().habitats.first { it.habitatId == "cool" }
        assertTrue(target.populations.values.sumOf { it.totalIndividuals.toDouble() } <= 100.0001)
        assertTrue(target.populations["seal"]?.totalIndividuals ?: 0f <= 100.0001f)
    }

}
