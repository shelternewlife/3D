package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class TerrestrialInvertebrateSystemTest {
    @Test fun beesConsumeNectarAndProvidePollination(){
        val s=TerrestrialInvertebrateSystem()
        s.registerSpecies(InvertebrateSpeciesProfile("honeybee",InvertebrateKind.BEE,dailyFoodNeed=0.1f,
            pollinationPerAdultPerDay=2f,dailyReproduction=0.01f))
        s.addHabitat(InvertebrateHabitat("orchard",100f,100f,50f,10f,20f,5f))
        s.setPopulation("orchard","honeybee",listOf(InvertebrateCohort(20f,100)))
        val r=s.advance(1f)
        assertTrue(r.pollinationEvents>0f)
        assertTrue(s.habitat("orchard").nectarUnits<100f)
    }
    @Test fun antsForageAndSpidersCapturePrey(){
        val s=TerrestrialInvertebrateSystem()
        s.registerSpecies(InvertebrateSpeciesProfile("ant",InvertebrateKind.ANT,dailyFoodNeed=0.1f))
        s.registerSpecies(InvertebrateSpeciesProfile("spider",InvertebrateKind.SPIDER,predationPerAdultPerDay=0.2f))
        s.addHabitat(InvertebrateHabitat("meadow",0f,0f,0f,100f,10f,50f))
        s.setPopulation("meadow","ant",listOf(InvertebrateCohort(10f,20)))
        s.setPopulation("meadow","spider",listOf(InvertebrateCohort(10f,10)))
        val r=s.advance(1f)
        assertTrue(r.detritusConsumedKg>0f)
        assertTrue(r.preyConsumedKg>0f)
    }
    @Test fun butterfliesProgressThroughLifeStagesAndPollinateAsAdults(){
        val s=TerrestrialInvertebrateSystem()
        s.registerSpecies(InvertebrateSpeciesProfile("monarch",InvertebrateKind.BUTTERFLY,
            eggDurationDays=5f,larvalDurationDays=10f,pupaDurationDays=10f,dailyFoodNeed=0.01f,pollinationPerAdultPerDay=1f,dailyReproduction=0f))
        s.addHabitat(InvertebrateHabitat("garden",100f,100f,100f,0f,0f,0f))
        s.setPopulation("garden","monarch",listOf(InvertebrateCohort(0f,10,butterflyStage=ButterflyLifeStage.EGG)))
        s.advance(30f)
        assertTrue(s.habitat("garden").populations.getValue("monarch").any { it.butterflyStage==ButterflyLifeStage.ADULT })
    }
    @Test fun fliesAndWormsRecycleOrganicMatterAndWormsAerateSoil(){
        val s=TerrestrialInvertebrateSystem()
        s.registerSpecies(InvertebrateSpeciesProfile("fly",InvertebrateKind.FLY,dailyFoodNeed=0.01f,decompositionPerAdultPerDay=0.02f))
        s.registerSpecies(InvertebrateSpeciesProfile("earthworm",InvertebrateKind.WORM,dailyFoodNeed=0.01f,
            decompositionPerAdultPerDay=0.02f,soilAerationPerAdultPerDay=0.001f))
        s.addHabitat(InvertebrateHabitat("soil",0f,0f,0f,100f,100f,0f))
        s.setPopulation("soil","fly",listOf(InvertebrateCohort(5f,50)))
        s.setPopulation("soil","earthworm",listOf(InvertebrateCohort(10f,100)))
        val r=s.advance(2f)
        assertTrue(r.nutrientsReleasedKg>0f)
        assertTrue(r.soilAerationAdded>0f)
        assertTrue(s.habitat("soil").soilOrganicMatterKg<100f)
    }
    @Test fun snapshotRestoresAllInvertebrateState(){
        val s=TerrestrialInvertebrateSystem()
        s.registerSpecies(InvertebrateSpeciesProfile("bee",InvertebrateKind.BEE,pollinationPerAdultPerDay=1f))
        s.addHabitat(InvertebrateHabitat("field",10f,10f,10f,10f,10f,10f))
        s.setPopulation("field","bee",listOf(InvertebrateCohort(5f,20)))
        s.advance(2f)
        assertEquals(s.snapshot(),TerrestrialInvertebrateSystem(s.snapshot()).snapshot())
    }
}
