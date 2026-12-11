package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MarineAndTerrestrialEcologyTest {
    @Test fun marineBehaviorChangesStateConsumesFoodAndMovesAgents(){
        val s=MarineBehaviorSystem()
        s.registerProfile(MarineBehaviorProfile("dolphin",2f,8f,10f,socialRadiusMetres=30f))
        s.addAgent(MarineBehaviorAgent("d1","dolphin",0f,0f,0f))
        s.addAgent(MarineBehaviorAgent("d2","dolphin",2f,0f,2f))
        s.updateEnvironment(preyBiomassKg=100f)
        val r=s.advance(60f)
        assertTrue(r.preyConsumedKg>0f)
        assertTrue(s.agents().any { it.x!=0f||it.z!=0f })
    }
    @Test fun marineMigrationMovesPopulationOnlyToBetterConnectedHabitat(){
        val s=MarineMigrationSystem()
        s.registerSpecies(MarineMigrationSpecies("tuna",0.5f,22f,8f,4f))
        s.addHabitat(MarineMigrationHabitat("warm",12f,3f,10f))
        s.addHabitat(MarineMigrationHabitat("feeding",22f,7f,10000f))
        s.connect("warm","feeding");s.setPopulation("warm","tuna",1000)
        val r=s.advance(2f)
        assertTrue(r.movements.sumOf { it.individualsMoved }>0)
        assertEquals(1000,r.populationsByHabitat.values.sumOf { it["tuna"]?:0 })
    }
    @Test fun fourTerrestrialBiomesRunResourceAndWildlifeSimulation(){
        val s=TerrestrialBiomeSystem()
        for(b in TerrestrialBiomeType.values()){
            val id=b.name.lowercase()
            val temp=when(b){TerrestrialBiomeType.FOREST->18f;TerrestrialBiomeType.DESERT->32f;TerrestrialBiomeType.MOUNTAIN->4f;TerrestrialBiomeType.POLAR->-15f}
            s.registerSpecies(TerrestrialSpeciesProfile("animal_$id",b,TerrestrialDiet.HERBIVORE,temp,20f,1f,0.2f,0.01f,0.001f,0f))
            s.addHabitat(TerrestrialBiomeHabitat(id,b,100f,temp,2f,50000f,100000f,5000f,1000f,
                snowCover=if(b==TerrestrialBiomeType.POLAR)0.8f else 0.1f,
                populations=mapOf("animal_$id" to listOf(TerrestrialWildlifeCohort(700f,100)))))
        }
        val r=s.advance(3f)
        assertTrue(r.foodConsumedKg>0f)
        assertEquals(4,r.habitats.size)
        assertTrue(r.habitats.all { it.totalAnimals>0 })
    }
    @Test fun terrestrialMigrationHonorsHabitatCaps(){
        val s=TerrestrialBiomeSystem()
        s.registerSpecies(TerrestrialSpeciesProfile("wolf",TerrestrialBiomeType.FOREST,TerrestrialDiet.CARNIVORE,
            10f,20f,2f,0.1f,0f,0f,1f,100))
        s.addHabitat(TerrestrialBiomeHabitat("poor",TerrestrialBiomeType.FOREST,10f,10f,0f,100f,100f,0f,1f))
        s.addHabitat(TerrestrialBiomeHabitat("rich",TerrestrialBiomeType.FOREST,10f,10f,0f,100f,100f,0f,1000f))
        s.connect("poor","rich");s.setPopulation("poor","wolf",listOf(TerrestrialWildlifeCohort(500f,80)))
        s.advance(2f)
        assertTrue(s.habitat("rich").populations["wolf"].orEmpty().sumOf { it.count }<=100)
    }
}
