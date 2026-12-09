package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class HuntingGatheringSystemTest {
    private data class Fixture(val scene:GameObjectScene,val character:GameObject,val system:HuntingGatheringSystem)
    private fun fixture():Fixture {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Hunter")
        val system=HuntingGatheringSystem()
        system.defineWildlife(WildlifeDefinition(WildlifeKind.RABBIT,20f,"raw_meat",2,8f,2f))
        system.defineWildlife(WildlifeDefinition(WildlifeKind.DEER,40f,"venison",5,10f,3f))
        system.defineForage(ForageDefinition(ForageKind.BERRY_BUSH,"berries",2,4,20f))
        system.defineForage(ForageDefinition(ForageKind.MUSHROOM,"mushrooms",1,3,30f))
        system.addItems(character.id,"bait",3)
        return Fixture(scene,character,system)
    }
    @Test fun huntingUsesRealWeaponRaycastAndCarcassHarvest() {
        val (scene,character,system)=fixture()
        val animal=system.spawnWildlife(scene,"rabbit-1",WildlifeKind.RABBIT,Float3(0f,0f,5f))
        val definition=WeaponDefinition("test-hunt","Hunting tool",WeaponClass.RIFLE,30f,100f,1f,5,10,1f)
        var state=WeaponSystem.equip(WeaponBattleState(),"hunter-weapon",character.id,definition)
        state=system.registerWildlifeHealth(state,scene)
        val result=system.hunt(scene,state,"hunter-weapon",animal.id)
        assertFalse(result.wildlife!!.alive)
        val meat=system.harvestCarcass(scene,character.id,animal.id)
        assertEquals(2,meat.collected)
        assertEquals(2,system.inventory(character.id).items["raw_meat"])
        assertNotNull(runCatching { system.harvestCarcass(scene,character.id,animal.id) }.exceptionOrNull())
    }
    @Test fun standardWildlifeDefinitionsProvideHuntableSpecies() {
        val system=HuntingGatheringSystem()
        system.registerStandardWildlife()
        assertEquals(5,system.snapshot().wildlifeDefinitions.size)
        assertTrue(system.snapshot().wildlifeDefinitions.any { it.kind==WildlifeKind.DEER })
    }
    @Test fun foragingConsumesFiniteNodeAndRespawns() {
        val (scene,character,system)=fixture()
        val node=system.spawnForage(scene,"berries-1",ForageKind.BERRY_BUSH,Float3())
        val result=system.forage(scene,character.id,node.id,4)
        assertEquals(4,result.collected)
        assertFalse(result.forage!!.active)
        system.advance(scene,20f)
        assertTrue(system.forageNodes().single().active)
    }
    @Test fun fishingRequiresTimeAndConsumesStock() {
        val (scene,character,system)=fixture()
        val spot=system.createFishingSpot(scene,"lake-1",Float3())
        system.startFishing(scene,character.id,spot.id,"bait")
        assertNotNull(runCatching { system.catchFish(scene,character.id) }.exceptionOrNull())
        system.advance(scene,spot.biteSeconds)
        val result=system.catchFish(scene,character.id)
        assertEquals(1,result.collected)
        assertEquals(1,system.inventory(character.id).items["fish"])
    }
    @Test fun huntedWildlifeFleesAndFoodConsumptionUpdatesSurvival() {
        val (scene,character,system)=fixture()
        val animal=system.spawnWildlife(scene,"deer-1",WildlifeKind.DEER,Float3(0f,0f,2f))
        system.advance(scene,1f)
        assertTrue(system.wildlife().single().fleeing)
        system.addItems(character.id,"berries",2)
        val survival=SurvivalNeedsState(character.id,hunger=10f)
        val (inventory,update)=system.consume(character.id,"berries",1,survival,25f)
        assertEquals(35f,update.state.hunger,0.001f)
        assertEquals(1,inventory.items["berries"])
        assertTrue(scene.find(animal.sceneObjectId)!!.transform.position.z>2f)
    }
    @Test fun wildlifeLeavesQueryableSceneTracks() {
        val (scene,character,system)=fixture()
        system.spawnWildlife(scene,"tracked-deer",WildlifeKind.DEER,Float3(0f,0f,2f))
        system.advance(scene,1f)
        val tracks=system.tracksNear(Float3(0f,0f,2f),20f)
        assertTrue(tracks.isNotEmpty())
        assertTrue(tracks.all { scene.find(it.sceneObjectId)!=null })
    }
    @Test fun speciesFishingConsumesBiomassFromTheSelectedHabitat() {
        val (scene,character,system)=fixture()
        val fish=MarineFishSystem()
        fish.registerSpecies(MarineFishSpeciesProfile("sardine",MarineFishGuild.PLANKTIVORE,100f,0f,0f,
            temperatureMinC=5f,temperatureOptimalC=18f,temperatureMaxC=28f,
            salinityMinPsu=25f,salinityOptimalPsu=35f,salinityMaxPsu=42f))
        fish.addHabitat(MarineFishHabitat("coast",10f,18f,35f,7f,carryingCapacityKg=100f,fishBiomassKg=mapOf("sardine" to 20f)))
        system.bindMarineFishSimulation(fish)
        val spot=system.createSpeciesFishingSpot(scene,"sardine-spot",Float3(),"coast","sardine",biomassPerCatchKg=2f,biteSeconds=1f)
        system.startFishing(scene,character.id,spot.id)
        system.advance(scene,1f)
        val before=fish.snapshot().habitats.single().fishBiomassKg.getValue("sardine")
        val caught=system.catchFish(scene,character.id)
        val after=fish.snapshot().habitats.single().fishBiomassKg.getValue("sardine")
        assertEquals(1,caught.collected)
        assertTrue(after<before)
    }
    @Test fun wildlifeLeavesQueryableSceneTracks() {
        val (scene,character,system)=fixture()
        system.spawnWildlife(scene,"tracked-deer",WildlifeKind.DEER,Float3(0f,0f,2f))
        system.advance(scene,1f)
        val tracks=system.tracksNear(Float3(0f,0f,2f),20f)
        assertTrue(tracks.isNotEmpty())
        assertTrue(tracks.all { scene.find(it.sceneObjectId)!=null })
    }
    @Test fun speciesFishingConsumesBiomassFromTheSelectedHabitat() {
        val (scene,character,system)=fixture()
        val fish=MarineFishSystem()
        fish.registerSpecies(MarineFishSpeciesProfile("sardine",MarineFishGuild.PLANKTIVORE,100f,0f,0f,
            dailyRecruitmentRate=0f,foodIntakePerBiomassPerDay=0f,
            temperatureMinC=5f,temperatureOptimalC=18f,temperatureMaxC=28f,
            salinityMinPsu=25f,salinityOptimalPsu=35f,salinityMaxPsu=42f))
        fish.addHabitat(MarineFishHabitat("coast",10f,18f,35f,7f,carryingCapacityKg=100f,fishBiomassKg=mapOf("sardine" to 20f)))
        system.bindMarineFishSimulation(fish)
        val spot=system.createSpeciesFishingSpot(scene,"sardine-spot",Float3(),"coast","sardine",biomassPerCatchKg=2f,biteSeconds=1f)
        system.startFishing(scene,character.id,spot.id)
        system.advance(scene,1f)
        val before=fish.snapshot().habitats.single().fishBiomassKg.getValue("sardine")
        val caught=system.catchFish(scene,character.id)
        val after=fish.snapshot().habitats.single().fishBiomassKg.getValue("sardine")
        assertEquals(1,caught.collected)
        assertTrue(after<before)
    }
    @Test fun snapshotRestoresWildlifeForageFishingAndInventory() {
        val (scene,character,system)=fixture()
        system.spawnWildlife(scene,"fox-1",WildlifeKind.FOX,Float3(0f,0f,10f))
        system.spawnForage(scene,"mushroom-1",ForageKind.MUSHROOM,Float3())
        val spot=system.createFishingSpot(scene,"river-1",Float3(3f,0f,0f))
        system.startFishing(scene,character.id,spot.id)
        val encoded=Json.encodeToString(HuntGatherSnapshot.serializer(),system.snapshot())
        val restored=HuntingGatheringSystem(Json.decodeFromString(encoded))
        assertEquals(system.snapshot(),restored.snapshot())
    }
}
