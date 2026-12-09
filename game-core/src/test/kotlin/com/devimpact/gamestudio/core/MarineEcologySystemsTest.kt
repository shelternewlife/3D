package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MarineEcologySystemsTest {
    @Test fun coralBleachingAndCalcificationRespondToHeatAndAcidity() {
        val system = CoralReefSystem()
        system.registerSpecies(CoralSpeciesProfile("staghorn", calcificationKgPerCoverPerDay = 0.01f,
            bleachingTemperatureC = 29f, lethalTemperatureC = 33f, heatSensitivity = 0.5f))
        system.addReef(CoralReefPatch("reef", 1000f, 31f, acidityPh = 7.8f,
            liveCoralCover = mapOf("staghorn" to 0.5f), reefStructureKg = 1000f))
        val before = system.reports().single()
        val result = system.advance(5f)
        val after = system.reports().single()
        assertTrue(result.bleachingCoverFraction > 0f)
        assertTrue(after.liveCoverFraction < before.liveCoverFraction)
        assertTrue(after.reefStructureKg > 0f)
    }

    @Test fun microbesGrowAndRecycleDetritus() {
        val system = MarineMicroorganismSystem()
        system.registerSpecies(MarineMicrobeProfile("phyto", MarineMicrobeGuild.PHYTOPLANKTON,
            1000f, 0.2f, 0.001f, lightRequirement = 0.1f))
        system.registerSpecies(MarineMicrobeProfile("bacteria", MarineMicrobeGuild.BACTERIA,
            500f, 0.3f, 0.001f))
        system.addHabitat(MarineMicrobeHabitat("bay", 100000f, 20f, 100f, 50f,
            lightAvailability = 0.9f, detritusKg = 100f,
            biomassKg = mapOf("phyto" to 50f, "bacteria" to 10f)))
        val report = system.advance(2f)
        assertTrue(report.primaryProductionKg > 0f)
        assertTrue(report.decomposedDetritusKg > 0f)
        assertTrue(system.reports().single().nutrientKg > 0f)
    }

    @Test fun turtlesFeedNestHatchAndRespectPopulationCaps() {
        val system = SeaTurtleSystem()
        system.registerSpecies(SeaTurtleSpeciesProfile("green_turtle", 10000,
            maturityAgeDays = 100f, incubationDays = 10f, eggsPerNest = 10,
            nestsPerFemalePerSeason = 1, nestingSeasonDaysPerYear = 90f,
            hatchRate = 1f, hatchlingSurvival = 0.5f, dailyAdultMortality = 0f,
            dailyJuvenileMortality = 0f))
        system.addHabitat(SeaTurtleHabitat("nesting_bay", 28f, 10000f,
            nestingBeach = true, beachQuality = 1f,
            cohorts = mapOf("green_turtle" to listOf(SeaTurtleCohort(200f, 20)))))
        val report = system.advance(5f)
        assertTrue(report.eggsLaid > 0f)
        assertTrue(report.consumedFoodKg > 0f)
        assertTrue(system.reports().single().totalTurtles >= 10)
    }

    @Test fun turtleRescueIsBoundedAndSnapshotsRoundTrip() {
        val system = SeaTurtleSystem()
        system.registerSpecies(SeaTurtleSpeciesProfile("loggerhead", 100))
        system.addHabitat(SeaTurtleHabitat("coast", 25f, 100f,
            cohorts = mapOf("loggerhead" to listOf(SeaTurtleCohort(500f, 7)))))
        assertEquals(7, system.rescue("coast", "loggerhead", 99).rescued)
        assertEquals(system.snapshot(), SeaTurtleSystem(system.snapshot()).snapshot())
    }
}
