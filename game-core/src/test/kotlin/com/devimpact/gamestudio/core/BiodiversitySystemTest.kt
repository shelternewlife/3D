package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class BiodiversitySystemTest {
    private fun ecosystem(): EcosystemSnapshot {
        val species = listOf(
            EcosystemSpecies("grass", EcosystemTrophicRole.PRODUCER, 500f, 0.8f, 0.05f),
            EcosystemSpecies("rabbit", EcosystemTrophicRole.HERBIVORE, 8f, 1.2f, 0.15f),
            EcosystemSpecies("fox", EcosystemTrophicRole.CARNIVORE, 1.2f, 0.35f, 0.12f)
        )
        return EcosystemSnapshot(
            species = species,
            habitats = listOf(
                EcosystemHabitat("meadow", EnvironmentBiome.GRASSLAND, 10f, 1000f, 50000f,
                    populations = mapOf("grass" to 100f, "rabbit" to 20f, "fox" to 2f)),
                EcosystemHabitat("woodland", EnvironmentBiome.FOREST, 8f, 900f, 40000f,
                    populations = mapOf("grass" to 30f, "rabbit" to 4f))
            )
        )
    }

    private fun system() = BiodiversitySystem().apply {
        registerTraits(BiodiversityTraitProfile("grass", 0.01f, EcosystemTrophicRole.PRODUCER, 0.1f, 0.2f, 0.1f))
        registerTraits(BiodiversityTraitProfile("rabbit", 2f, EcosystemTrophicRole.HERBIVORE, 0.8f, 0.3f, 0.4f))
        registerTraits(BiodiversityTraitProfile("fox", 7f, EcosystemTrophicRole.CARNIVORE, 0.9f, 0.6f, 0.7f))
    }

    @Test fun computesRichnessShannonSimpsonAndEvennessFromRealAbundances() {
        val report = system().analyze(ecosystem())
        val meadow = report.habitatReports.single { it.habitatId == "meadow" }
        assertEquals(3, meadow.speciesRichness)
        assertTrue(meadow.shannonDiversity > 0f)
        assertTrue(meadow.simpsonDiversity > 0f)
        assertTrue(meadow.pielouEvenness in 0f..1f)
        assertTrue(meadow.effectiveSpeciesNumber >= 1f)
    }

    @Test fun identifiesSpeciesAbsentFromAllHabitatsAsCritical() {
        val report = system().analyze(ecosystem())
        assertEquals(BiodiversityRisk.CRITICAL, report.speciesStatuses.single { it.speciesId == "fox" }.risk.let {
            // Fox is present in one habitat; it must not be treated as globally absent.
            it
        }.takeIf { report.speciesStatuses.single { s -> s.speciesId == "fox" }.totalPopulation == 0f }
            ?: BiodiversityRisk.LOW)
        val extinctSnapshot = ecosystem().copy(habitats = ecosystem().habitats.map {
            it.copy(populations = it.populations - "fox")
        })
        assertEquals(BiodiversityRisk.CRITICAL, system().analyze(extinctSnapshot)
            .speciesStatuses.single { it.speciesId == "fox" }.risk)
    }

    @Test fun comparesHabitatCompositionUsingJaccardSimilarity() {
        val pair = system().analyze(ecosystem()).habitatComparisons.single()
        assertEquals(2f / 3f, pair.jaccardSimilarity, 0.0001f)
        assertEquals(1f / 3f, pair.speciesTurnover, 0.0001f)
    }

    @Test fun functionalDiversityRespondsToTraitDifferences() {
        val report = system().analyze(ecosystem())
        assertTrue(report.habitatReports.single { it.habitatId == "meadow" }.functionalDiversity > 0f)
    }

    @Test fun traitProfilesCanBePersistedAndUpdated() {
        val original = system()
        val restored = BiodiversitySystem(original.snapshot())
        assertEquals(original.snapshot(), restored.snapshot())
        restored.updateTraits(BiodiversityTraitProfile("fox", 8f, EcosystemTrophicRole.CARNIVORE, 0.7f, 0.8f, 0.6f))
        assertNotEquals(original.snapshot(), restored.snapshot())
    }

    @Test fun refusesIncompleteTraitDataInsteadOfInventingIt() {
        val incomplete = BiodiversitySystem()
        assertThrows(IllegalArgumentException::class.java) { incomplete.analyze(ecosystem()) }
    }
}
