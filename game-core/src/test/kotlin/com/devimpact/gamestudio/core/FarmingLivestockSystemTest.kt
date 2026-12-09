package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FarmingLivestockSystemTest {
    private data class Fixture(val scene:GameObjectScene,val character:GameObject,val system:FarmingLivestockSystem)
    private fun fixture():Fixture {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Farmer")
        val system=FarmingLivestockSystem()
        system.defineCrop(CropDefinition(FarmCropKind.WHEAT,"wheat_seed","wheat",10f,0.01f,0.5f,2,5))
        system.defineAnimal(FarmAnimalDefinition(kind=FarmAnimalKind.CHICKEN,feedItemId="feed",productItemId="egg",productIntervalSeconds=10f,waterPerSecond=0.01f,hungerPerSecond=0.01f,healthLossWhenNeglectedPerSecond=0.02f,productQuantity=1))
        system.defineAnimal(FarmAnimalDefinition(kind=FarmAnimalKind.COW,feedItemId="hay",productItemId="milk",productIntervalSeconds=12f,waterPerSecond=0.01f,hungerPerSecond=0.01f,healthLossWhenNeglectedPerSecond=0.02f,productQuantity=2))
        system.addItems(character.id,"wheat_seed",2)
        system.addItems(character.id,"feed",5)
        system.addItems(character.id,"hay",3)
        system.addItems(character.id,"fertilizer",2)
        return Fixture(scene,character,system)
    }
    @Test fun cropLifecycleConsumesSeedGrowsAndHarvestsIntoInventory() {
        val (scene,character,system)=fixture()
        val plot=system.createPlot(scene,"plot-1",character.id,Float3())
        system.till(scene,plot.id,character.id)
        system.plant(scene,plot.id,character.id,FarmCropKind.WHEAT)
        system.water(scene,plot.id,character.id,100f)
        system.fertilize(scene,plot.id,character.id)
        system.advance(scene,10f)
        assertEquals(1f,system.plots().single().growth,0.0001f)
        val result=system.harvest(scene,plot.id,character.id)
        assertTrue(result.produced>=2)
        assertTrue((system.inventory(character.id).items["wheat"]?:0)>=2)
        assertNull(system.plots().single().crop)
    }
    @Test fun cropCannotBePlantedWithoutTillingOrSeeds() {
        val (scene,character,system)=fixture()
        val plot=system.createPlot(scene,"plot-2",character.id,Float3())
        assertNotNull(runCatching { system.plant(scene,plot.id,character.id,FarmCropKind.WHEAT) }.exceptionOrNull())
        system.till(scene,plot.id,character.id)
        system.plant(scene,plot.id,character.id,FarmCropKind.WHEAT)
        val second=system.createPlot(scene,"plot-2b",character.id,Float3(1f,0f,0f))
        system.till(scene,second.id,character.id)
        system.plant(scene,second.id,character.id,FarmCropKind.WHEAT)
        val third=system.createPlot(scene,"plot-2c",character.id,Float3(2f,0f,0f))
        system.till(scene,third.id,character.id)
        assertNotNull(runCatching { system.plant(scene,third.id,character.id,FarmCropKind.WHEAT) }.exceptionOrNull())
    }
    @Test fun livestockMustBeFedAndWateredBeforeProductsCanBeCollected() {
        val (scene,character,system)=fixture()
        val animal=system.spawnAnimal(scene,"hen-1",character.id,FarmAnimalKind.CHICKEN,Float3())
        system.advance(scene,10f)
        assertNotNull(runCatching { system.collectProduct(scene,animal.id,character.id) }.exceptionOrNull())
        system.feed(scene,animal.id,character.id)
        system.giveWater(scene,animal.id,character.id)
        system.advance(scene,10f)
        val result=system.collectProduct(scene,animal.id,character.id)
        assertEquals(1,result.produced)
        assertEquals(1,system.inventory(character.id).items["egg"])
    }
    @Test fun neglectReducesAnimalHealthAndDeathDisablesSceneObject() {
        val (scene,character,system)=fixture()
        val animal=system.spawnAnimal(scene,"hen-2",character.id,FarmAnimalKind.CHICKEN,Float3())
        system.advance(scene,12000f)
        assertFalse(system.animals().single().alive)
        assertFalse(scene.find(animal.sceneObjectId)!!.active)
    }
    @Test fun breedingProducesAnOffspringAfterGestation() {
        val (scene,character,system)=fixture()
        val female=system.spawnAnimal(scene,"cow-f",character.id,FarmAnimalKind.COW,Float3(),sex=FarmAnimalSex.FEMALE)
        val male=system.spawnAnimal(scene,"cow-m",character.id,FarmAnimalKind.COW,Float3(1f,0f,0f),sex=FarmAnimalSex.MALE)
        system.advance(scene,60f)
        system.breed(scene,female.id,male.id,character.id,gestationSeconds=5f,radius=4f)
        system.advance(scene,5f)
        assertEquals(1,system.animals().first { it.id==female.id }.offspringCount)
        assertTrue(system.animals().any { it.id=="cow-f-offspring-1" })
    }
    @Test fun standardLivestockDefinitionsCoverAllFarmSpecies() {
        val system=FarmingLivestockSystem()
        system.registerStandardLivestock()
        assertEquals(6,system.snapshot().animals.size)
        assertTrue(system.snapshot().animals.any { it.kind==FarmAnimalKind.COW && it.productItemId=="milk" })
        assertTrue(system.snapshot().animals.any { it.kind==FarmAnimalKind.CHICKEN && it.productItemId=="egg" })
    }
    @Test fun breedingProducesAnOffspringAfterGestation() {
        val (scene,character,system)=fixture()
        val female=system.spawnAnimal(scene,"cow-f",character.id,FarmAnimalKind.COW,Float3(),sex=FarmAnimalSex.FEMALE)
        val male=system.spawnAnimal(scene,"cow-m",character.id,FarmAnimalKind.COW,Float3(1f,0f,0f),sex=FarmAnimalSex.MALE)
        system.advance(scene,60f)
        system.breed(scene,female.id,male.id,character.id,gestationSeconds=5f,radius=4f)
        system.advance(scene,5f)
        assertEquals(1,system.animals().first { it.id==female.id }.offspringCount)
        assertTrue(system.animals().any { it.id=="cow-f-offspring-1" })
    }
    @Test fun standardLivestockDefinitionsCoverCattleSheepGoatsAndPoultry() {
        val system=FarmingLivestockSystem()
        system.registerStandardLivestock()
        assertEquals(6,system.snapshot().animals.size)
        assertTrue(system.snapshot().animals.any { it.kind==FarmAnimalKind.COW && it.productItemId=="milk" })
        assertTrue(system.snapshot().animals.any { it.kind==FarmAnimalKind.CHICKEN && it.productItemId=="egg" })
    }
    @Test fun saveAndRestorePreservesFarmsAnimalsAndInventory() {
        val (scene,character,system)=fixture()
        val plot=system.createPlot(scene,"plot-3",character.id,Float3())
        system.till(scene,plot.id,character.id)
        system.plant(scene,plot.id,character.id,FarmCropKind.WHEAT)
        system.spawnAnimal(scene,"cow-1",character.id,FarmAnimalKind.COW,Float3(1f,0f,0f))
        val encoded=Json.encodeToString(FarmingSnapshot.serializer(),system.snapshot())
        val restored=FarmingLivestockSystem(Json.decodeFromString(encoded))
        assertEquals(system.snapshot(),restored.snapshot())
    }
}
