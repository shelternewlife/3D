package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class EcosystemBalanceSystemTest {
    private fun baseSystem(): EcosystemBalanceSystem {
        val system = EcosystemBalanceSystem()
        system.registerSpecies(EcosystemSpecies("grass", EcosystemTrophicRole.PRODUCER, 500f, 0.8f, 0.05f))
        system.registerSpecies(EcosystemSpecies("rabbit", EcosystemTrophicRole.HERBIVORE, 8f, 1.2f, 0.15f, 12f, 4f))
        system.registerSpecies(EcosystemSpecies("fox", EcosystemTrophicRole.CARNIVORE, 1.2f, 0.35f, 0.12f, 80f, 8f))
        system.addPredationLink(EcosystemPredationLink("fox", "rabbit", 2.5f, 2f, 0.1f))
        system.addHabitat(EcosystemHabitat("meadow", EnvironmentBiome.GRASSLAND, 20f, 12000f, 2_000_000f,
            populations = mapOf("grass" to 100f, "rabbit" to 40f, "fox" to 5f)))
        return system
    }

    @Test fun populationsAndResourcesActuallyChangeOverTime() {
        val system = baseSystem()
        val before = system.snapshot().habitats.single()
        val report = system.advance(30f)
        val after = system.snapshot().habitats.single()
        assertNotEquals(before.populations["rabbit"], after.populations["rabbit"])
        assertTrue(after.vegetationBiomassKg != before.vegetationBiomassKg)
        assertTrue(after.freshwaterLitres < before.freshwaterLitres)
        assertTrue(report.births > 0f || report.naturalDeaths > 0f)
    }

    @Test fun predationReducesPreyAndReportsKills() {
        val system = baseSystem()
        val before = system.snapshot().habitats.single().populations.getValue("rabbit")
        val report = system.advance(30f)
        val after = system.snapshot().habitats.single().populations.getValue("rabbit")
        assertTrue(after < before || report.predationDeaths > 0f)
        assertTrue(report.predationDeaths > 0f)
    }

    @Test fun pollutionAndDisturbanceReduceHabitatQuality() {
        val system = baseSystem()
        val habitat = system.snapshot().habitats.single()
        val clean = system.habitatQuality(habitat)
        system.updateHabitatConditions("meadow", pollutionIndex = 1f, disturbanceIndex = 1f)
        assertTrue(system.habitatQuality(system.snapshot().habitats.single()) < clean)
    }

    @Test fun snapshotsRestoreCompleteSimulationState() {
        val system = baseSystem()
        system.advance(12f)
        val restored = EcosystemBalanceSystem(system.snapshot())
        assertEquals(system.snapshot(), restored.snapshot())
        assertEquals(system.habitatReports(), restored.habitatReports())
    }

    @Test fun zeroTimeDoesNotChangeState() {
        val system = baseSystem()
        val before = system.snapshot()
        system.advance(0f)
        assertEquals(before, system.snapshot())
    }

    @Test fun habitatCorridorsMovePopulationBetweenPatches() {
        val system = EcosystemBalanceSystem()
        system.registerSpecies(EcosystemSpecies("deer", EcosystemTrophicRole.HERBIVORE, 4f, 1f, 0.1f))
        system.addHabitat(EcosystemHabitat("b", EnvironmentBiome.GRASSLAND, 10f, 10000f, 1000000f))
        system.addHabitat(EcosystemHabitat("a", EnvironmentBiome.FOREST, 10f, 10000f, 1000000f,
            connectedHabitatIds = listOf("b"), populations = mapOf("deer" to 100f)))
        val before = system.snapshot().habitats.first { it.id == "b" }.populations["deer"] ?: 0f
        val report = system.advance(30f)
        val after = system.snapshot().habitats.first { it.id == "b" }.populations["deer"] ?: 0f
        assertTrue(after > before)
        assertTrue(report.migratedIndividuals > 0f)
    }
}
