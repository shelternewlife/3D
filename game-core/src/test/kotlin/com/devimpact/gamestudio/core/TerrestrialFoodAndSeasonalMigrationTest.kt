package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class TerrestrialFoodAndSeasonalMigrationTest {
    @Test fun terrestrialFoodWebTransfersBiomassAndRecyclesNutrients(){
        val s=TerrestrialFoodWebSystem()
        s.registerSpecies(TerrestrialFoodWebSpecies("grass",EcosystemTrophicRole.PRODUCER,0.1f,1000f,dailyGrowthRate=0.02f,nutrientDemandKgPerKgGrowth=0.1f))
        s.registerSpecies(TerrestrialFoodWebSpecies("hare",EcosystemTrophicRole.HERBIVORE,2f,300f,dailyMaintenanceRate=0.001f))
        s.registerSpecies(TerrestrialFoodWebSpecies("fox",EcosystemTrophicRole.CARNIVORE,5f,100f,dailyMaintenanceRate=0.001f))
        s.registerSpecies(TerrestrialFoodWebSpecies("fungus",EcosystemTrophicRole.DECOMPOSER,0.01f,50f,decompositionRatePerDay=0.5f))
        s.addFeedingRelation(TerrestrialFeedingRelation("hare","grass",0.1f,0.25f))
        s.addFeedingRelation(TerrestrialFeedingRelation("fox","hare",0.03f,0.15f))
        s.addHabitat(TerrestrialFoodWebHabitat("forest",TerrestrialBiomeType.FOREST,
            mapOf("grass" to 700f,"hare" to 80f,"fox" to 20f,"fungus" to 3f),detritusKg=20f,nutrientsKg=30f))
        val before=s.habitat("forest").biomassKg
        val r=s.advance(2f)
        assertTrue(r.consumedBiomassKg>0f)
        assertTrue(r.energyTransferredKj>0f)
        assertTrue(s.habitat("forest").biomassKg.getValue("grass")<before.getValue("grass"))
        assertEquals(3,s.trophicLevels()["fox"])
        assertTrue(r.nutrientsRecycledKg>0f)
    }
    @Test fun competingTerrestrialConsumersCannotOverconsumeOnePreyPool(){
        val s=TerrestrialFoodWebSystem()
        s.registerSpecies(TerrestrialFoodWebSpecies("seed",EcosystemTrophicRole.PRODUCER,1f,100f,dailyGrowthRate=0.001f))
        s.registerSpecies(TerrestrialFoodWebSpecies("birdA",EcosystemTrophicRole.HERBIVORE,1f,100f))
        s.registerSpecies(TerrestrialFoodWebSpecies("birdB",EcosystemTrophicRole.OMNIVORE,1f,100f))
        s.addFeedingRelation(TerrestrialFeedingRelation("birdA","seed",10f,0.2f))
        s.addFeedingRelation(TerrestrialFeedingRelation("birdB","seed",10f,0.2f))
        s.addHabitat(TerrestrialFoodWebHabitat("woodland",TerrestrialBiomeType.FOREST,
            mapOf("seed" to 1f,"birdA" to 1f,"birdB" to 1f)))
        assertTrue(s.advance(1f).consumedBiomassKg<=1.001f)
    }
    @Test fun seasonalMigrationMovesAnimalsWhenSeasonAndDestinationPermit(){
        val s=SeasonalAnimalMigrationSystem()
        s.registerSpecies(SeasonalMigratorySpecies("deer",MigrationSeason.AUTUMN,MigrationSeason.SPRING,
            migrationFractionPerDay=0.5f,minimumDestinationSuitability=0.1f,minimumSuitabilityGain=0.01f))
        s.addHabitat(SeasonalMigrationHabitat("summer_range",TerrestrialBiomeType.MOUNTAIN,10f,50f,100f,shelter=0.2f))
        s.addHabitat(SeasonalMigrationHabitat("winter_range",TerrestrialBiomeType.FOREST,8f,10000f,10000f,shelter=1f))
        s.connect("summer_range","winter_range")
        s.setPopulation("summer_range","deer",listOf(TerrestrialWildlifeCohort(900f,100)))
        s.advance(180f)
        val r=s.advance(2f)
        assertTrue(r.events.sumOf { it.individualsMoved }>0)
        assertEquals(100,r.populationsByHabitat.values.sumOf { it["deer"]?:0 })
    }
    @Test fun seasonalMigrationSnapshotPreservesCalendarAndPopulations(){
        val s=SeasonalAnimalMigrationSystem()
        s.registerSpecies(SeasonalMigratorySpecies("bird",MigrationSeason.AUTUMN,MigrationSeason.SPRING,0.1f))
        s.addHabitat(SeasonalMigrationHabitat("a",TerrestrialBiomeType.FOREST,15f,100f,100f))
        s.setPopulation("a","bird",listOf(TerrestrialWildlifeCohort(100f,50)))
        s.advance(100f)
        assertEquals(s.snapshot(),SeasonalAnimalMigrationSystem(s.snapshot()).snapshot())
    }
}
