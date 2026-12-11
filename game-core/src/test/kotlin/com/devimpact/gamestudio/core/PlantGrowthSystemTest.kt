package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PlantGrowthSystemTest {
    private fun profile()=PlantSpeciesProfile("oak",20f,10000f,2f,10f,30f,0.08f,0.2f,0.3f,0.01f,2f,22f,42f,
        seedProductionPerMaturePlant=100f,mortalityRatePerDay=0.001f)
    private fun system()=PlantGrowthSystem().apply {
        registerSpecies(profile())
        addPatch(PlantGrowthPatch("field",EnvironmentBiome.FOREST,100f,10000f,12000f,100f,150f,
            sunlightHoursPerDay=10f,temperatureC=22f))
    }
    @Test fun biomassGrowthConsumesWaterAndNutrients() {
        val s=system(); s.plant("field","oak",10f,initialBiomassKgPerPlant=0.2f,ageDays=50f)
        val before=s.reports().single(); val result=s.advance(10f); val after=s.reports().single()
        assertTrue(after.totalBiomassKg>before.totalBiomassKg)
        assertTrue(after.soilWaterLitres<before.soilWaterLitres)
        assertTrue(after.soilNutrientsKg<before.soilNutrientsKg)
        assertTrue(result.biomassProducedKg>0f)
    }
    @Test fun seedsGerminateIntoSeedlings() {
        val s=system(); s.plant("field","oak",100f,PlantLifeStage.SEED,0f)
        val result=s.advance(2f)
        assertTrue(result.plantsGerminated>0f)
        assertTrue(s.reports().single().stageCounts[PlantLifeStage.SEEDLING]!!>0f)
    }
    @Test fun droughtAndPollutionReduceGrowthAndIncreaseDeaths() {
        val good=system(); val bad=system()
        good.plant("field","oak",20f,initialBiomassKgPerPlant=0.5f,ageDays=50f)
        bad.plant("field","oak",20f,initialBiomassKgPerPlant=0.5f,ageDays=50f)
        bad.updatePatchConditions("field",soilWaterLitres=0f,sunlightHoursPerDay=1f,pollutionIndex=0.8f)
        val a=good.advance(15f); val b=bad.advance(15f)
        assertTrue(a.biomassProducedKg>b.biomassProducedKg); assertTrue(b.plantsDied>a.plantsDied)
    }
    @Test fun maturePlantsProduceSeedsAndSnapshotsRestore() {
        val s=system(); s.plant("field","oak",5f,initialBiomassKgPerPlant=19f,ageDays=80f)
        assertTrue(s.advance(30f).seedsProduced>0f)
        assertEquals(s.snapshot(),PlantGrowthSystem(s.snapshot()).snapshot())
    }
    @Test fun seedDispersalUsesPatchCoordinatesAndRadius() {
        val s=PlantGrowthSystem(); s.registerSpecies(profile().copy(seedDispersalRadiusMetres=15f))
        s.addPatch(PlantGrowthPatch("source",EnvironmentBiome.FOREST,100f,10000f,12000f,100f,150f,centerXMetres=0f))
        s.addPatch(PlantGrowthPatch("near",EnvironmentBiome.FOREST,100f,10000f,12000f,100f,150f,centerXMetres=10f))
        s.addPatch(PlantGrowthPatch("far",EnvironmentBiome.FOREST,100f,10000f,12000f,100f,150f,centerXMetres=40f))
        s.plant("source","oak",5f,initialBiomassKgPerPlant=19f,ageDays=80f)
        s.advance(30f)
        assertTrue(s.reports().single { it.patchId=="near" }.stageCounts[PlantLifeStage.SEED]!!>0f)
        assertEquals(0f,s.reports().single { it.patchId=="far" }.stageCounts[PlantLifeStage.SEED]!!,0.0001f)
    }
    @Test fun invalidSpeciesAndDuplicateCohortAreRejected() {
        val s=system()
        assertThrows(IllegalStateException::class.java) { s.plant("field","unknown",1f) }
        s.plant("field","oak",1f,cohortId="same")
        assertThrows(IllegalArgumentException::class.java) { s.plant("field","oak",1f,cohortId="same") }
    }
    @Test fun zeroDurationPreservesSnapshot() {
        val s=system(); s.plant("field","oak",1f); val before=s.snapshot()
        s.advance(0f); assertEquals(before,s.snapshot())
    }
}
