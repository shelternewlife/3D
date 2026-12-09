package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class InsectEvolutionSystemTest {
    private fun system(mode: InsectReproductionMode = InsectReproductionMode.OVIPAROUS): InsectEvolutionSystem =
        InsectEvolutionSystem().also { it.registerSpecies(InsectSpeciesProfile(
            "aphid", eggDays = 1f, larvaDays = 1f, pupaDays = 1f, adultLifeDays = 100f,
            reproductionMode = mode, gestationDays = if (mode == InsectReproductionMode.VIVIPAROUS) 2f else 0f,
            offspringPerBirth = 3, dailyFoodKgPerAdult = 0.01f, dailyMortality = 0f,
            mutationRate = 0f, social = true
        )) }

    @Test fun eggsDevelopThroughLarvaPupaAndAdult() {
        val s = system()
        val mother = s.createFounder("mother", "aphid", InsectSex.FEMALE)
        val father = s.createFounder("father", "aphid", InsectSex.MALE)
        val eggs = s.mate(mother.id, father.id)
        assertEquals(3, eggs.size)
        assertTrue(eggs.all { it.stage == InsectLifeStage.EGG && it.genome.generation == 1 })
        s.advance(6f)
        assertTrue(eggs.all { s.individual(it.id).stage == InsectLifeStage.ADULT })
    }

    @Test fun liveBearingSpeciesGestateAndGiveBirth() {
        val s = system(InsectReproductionMode.VIVIPAROUS)
        val mother = s.createFounder("mother", "aphid", InsectSex.FEMALE)
        val father = s.createFounder("father", "aphid", InsectSex.MALE)
        assertTrue(s.mate(mother.id, father.id).isEmpty())
        assertNotNull(s.individual(mother.id).pregnancy)
        val report = s.advance(2f)
        assertEquals(3, report.liveBirths)
        assertNull(s.individual(mother.id).pregnancy)
        assertEquals(3, s.allIndividuals("aphid").count { it.stage == InsectLifeStage.LARVA })
    }

    @Test fun offspringInheritBothParentsGenesAndRecordLineage() {
        val s = system()
        val mother = s.createFounder("mother", "aphid", InsectSex.FEMALE,
            traits = GeneticTrait.values().associateWith { 0.2f })
        val father = s.createFounder("father", "aphid", InsectSex.MALE,
            traits = GeneticTrait.values().associateWith { 0.8f })
        val child = s.mate(mother.id, father.id).first()
        assertEquals("mother", child.genome.motherId)
        assertEquals("father", child.genome.fatherId)
        assertEquals(1, child.genome.generation)
        assertTrue(child.genome.trait(GeneticTrait.BODY_SIZE) in 0.2f..0.8f)
        assertEquals(3, s.lineage(child.id).size)
    }

    @Test fun colonyRolesFoodAndCapacityAreSimulated() {
        val s = system()
        val queen = s.createFounder("queen", "aphid", InsectSex.FEMALE)
        val worker = s.createFounder("worker", "aphid", InsectSex.FEMALE)
        val colony = s.createColony("nest-1", "aphid", "meadow", queen.id, 1f, 10)
        s.assignToColony(worker.id, colony.colonyId, InsectColonyRole.WORKER)
        val before = s.colony("nest-1").foodKg
        s.advance(1f)
        assertTrue(s.colony("nest-1").foodKg < before)
        assertEquals(1, s.colonyReports().single().workers)
    }

    @Test fun queenOffspringJoinTheColonyAndBecomeWorkersOrDrones() {
        val s = system()
        val queen = s.createFounder("queen", "aphid", InsectSex.FEMALE)
        val drone = s.createFounder("drone", "aphid", InsectSex.MALE)
        s.createColony("hive", "aphid", "meadow", queen.id, 10f, 20)
        val brood = s.mate(queen.id, drone.id, 4)
        assertEquals(4, s.colony("hive").memberIds.size - 1)
        assertTrue(brood.all { it.colonyId == "hive" && it.colonyRole == InsectColonyRole.BROOD })
        s.advance(6f)
        assertTrue(brood.all { s.individual(it.id).stage == InsectLifeStage.ADULT })
        assertTrue(brood.all { s.individual(it.id).colonyRole == InsectColonyRole.WORKER ||
            s.individual(it.id).colonyRole == InsectColonyRole.DRONE })
    }

    @Test fun namedStrainsAndHybridGenerationsAreTracked() {
        val s = system()
        val mother = s.createFounder("strain-a", "aphid", InsectSex.FEMALE, strainId = "amber")
        val father = s.createFounder("strain-b", "aphid", InsectSex.MALE, strainId = "silver")
        val child = s.mate(mother.id, father.id).first()
        assertEquals("hybrid:amber+silver", child.genome.strainId)
        val generation = s.evolutionSummary("aphid").single { it.generation == 1 }
        assertEquals(3, generation.strainPopulations.values.sum())
        assertEquals(3, generation.strainPopulations["hybrid:amber+silver"])
    }

    @Test fun snapshotsPreserveGeneticsPregnancyAndColonies() {
        val s = system(InsectReproductionMode.VIVIPAROUS)
        val mother = s.createFounder("mother", "aphid", InsectSex.FEMALE)
        val father = s.createFounder("father", "aphid", InsectSex.MALE)
        s.mate(mother.id, father.id)
        val restored = InsectEvolutionSystem(s.snapshot())
        assertEquals(s.snapshot(), restored.snapshot())
    }
}
