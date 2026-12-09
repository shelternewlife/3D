package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CraftingProductionSystemTest {
 private data class F(val scene:GameObjectScene,val character:GameObject,val system:CraftingProductionSystem)
 private fun fixture():F {
  val scene=GameObjectScene();val character=scene.create(GameObjectType.CHARACTER,"Crafter");val system=CraftingProductionSystem()
  listOf(ProductionItemDefinition("wood","Wood",ProductionItemKind.MATERIAL),ProductionItemDefinition("iron","Iron",ProductionItemKind.MATERIAL),
   ProductionItemDefinition("thread","Thread",ProductionItemKind.MATERIAL),ProductionItemDefinition("coal","Coal",ProductionItemKind.FUEL),
   ProductionItemDefinition("hammer","Hammer",ProductionItemKind.TOOL),ProductionItemDefinition("sword","Sword",ProductionItemKind.CRAFTED),
   ProductionItemDefinition("basket","Basket",ProductionItemKind.HANDICRAFT),ProductionItemDefinition("stew","Stew",ProductionItemKind.FOOD,nutrition=35f),
   ProductionItemDefinition("tea","Tea",ProductionItemKind.DRINK,hydration=25f)).forEach(system::defineItem)
  system.defineRecipe(ProductionRecipe("sword","Forge sword",ProductionDiscipline.CRAFTING,ProductionStationKind.FORGE,mapOf("iron" to 2,"wood" to 1),mapOf("sword" to 1),10f,"hammer","coal",1,2f))
  system.defineRecipe(ProductionRecipe("basket","Weave basket",ProductionDiscipline.HANDICRAFT,ProductionStationKind.LOOM,mapOf("thread" to 3),mapOf("basket" to 1),5f,skillPoints=1f))
  system.defineRecipe(ProductionRecipe("stew","Cook stew",ProductionDiscipline.COOKING,ProductionStationKind.CAMPFIRE,mapOf("wood" to 1,"iron" to 1),mapOf("stew" to 2),4f,fuelItemId="coal",fuelQuantity=1))
  system.defineRecipe(ProductionRecipe("tea","Brew tea",ProductionDiscipline.COOKING,ProductionStationKind.KITCHEN,mapOf("thread" to 1),mapOf("tea" to 1),3f))
  system.addItems(character.id,"wood",3);system.addItems(character.id,"iron",3);system.addItems(character.id,"thread",4)
  system.addItems(character.id,"coal",3);system.addItems(character.id,"hammer",1)
  return F(scene,character,system)
 }
 @Test fun timedCraftConsumesInputsAndOnlyGivesOutputAfterClaim() {
  val (scene,c,s)=fixture();val station=s.createStation(scene,"forge",ProductionStationKind.FORGE,Float3())
  val started=s.start(scene,c.id,station.id,"sword")
  assertEquals(1,started.inventory!!.items["iron"]);assertFalse(started.inventory!!.items.containsKey("sword"))
  s.advance(scene,9f);assertEquals(ProductionJobStatus.RUNNING,s.jobs().single().status)
  s.advance(scene,1f);assertEquals(ProductionJobStatus.COMPLETED,s.jobs().single().status)
  val claimed=s.claim(scene,c.id,started.job!!.id);assertEquals(1,claimed.inventory!!.items["sword"])
  assertEquals(2f,s.skill(c.id,ProductionDiscipline.CRAFTING),0.001f)
  assertNotNull(runCatching { s.claim(scene,c.id,started.job.id) }.exceptionOrNull())
 }
 @Test fun stationTypeBusyAndDisabledChecksWork() {
  val (scene,c,s)=fixture();val wrong=s.createStation(scene,"fire",ProductionStationKind.CAMPFIRE,Float3())
  assertNotNull(runCatching { s.start(scene,c.id,wrong.id,"sword") }.exceptionOrNull())
  val station=s.createStation(scene,"forge",ProductionStationKind.FORGE,Float3());val started=s.start(scene,c.id,station.id,"sword")
  assertNotNull(runCatching { s.start(scene,c.id,station.id,"sword") }.exceptionOrNull())
  s.setStationEnabled(scene,station.id,false);s.advance(scene,20f)
  assertEquals(ProductionJobStatus.RUNNING,s.jobs().first { it.id==started.job!!.id }.status)
 }
 @Test fun cancellationBeforeWorkRefundsIngredientsAndFuel() {
  val (scene,c,s)=fixture();val station=s.createStation(scene,"forge",ProductionStationKind.FORGE,Float3())
  val started=s.start(scene,c.id,station.id,"sword");val cancelled=s.cancel(c.id,started.job!!.id)
  assertEquals(3,cancelled.inventory!!.items["iron"]);assertEquals(3,cancelled.inventory!!.items["coal"])
  assertEquals(ProductionJobStatus.CANCELLED,cancelled.job!!.status)
 }
 @Test fun cookingCreatesFoodAndDrinkThatAffectSurvival() {
  val (scene,c,s)=fixture();val fire=s.createStation(scene,"fire",ProductionStationKind.CAMPFIRE,Float3())
  val stew=s.start(scene,c.id,fire.id,"stew");s.advance(scene,4f);s.claim(scene,c.id,stew.job!!.id)
  val eaten=s.consumeFood(c.id,"stew",1,SurvivalNeedsState(c.id,hunger=10f))
  assertEquals(45f,eaten.survival!!.state.hunger,0.001f)
  val kitchen=s.createStation(scene,"kitchen",ProductionStationKind.KITCHEN,Float3())
  val tea=s.start(scene,c.id,kitchen.id,"tea");s.advance(scene,3f);s.claim(scene,c.id,tea.job!!.id)
  val drunk=s.consumeFood(c.id,"tea",1,SurvivalNeedsState(c.id,thirst=10f))
  assertEquals(35f,drunk.survival!!.state.thirst,0.001f)
 }
 @Test fun handicraftAndSnapshotWork() {
  val (scene,c,s)=fixture();val loom=s.createStation(scene,"loom",ProductionStationKind.LOOM,Float3())
  val started=s.start(scene,c.id,loom.id,"basket");s.advance(scene,5f);s.claim(scene,c.id,started.job!!.id)
  assertEquals(1,s.inventory(c.id).items["basket"])
  val encoded=Json.encodeToString(ProductionSnapshot.serializer(),s.snapshot())
  val restored=CraftingProductionSystem(Json.decodeFromString(encoded));assertEquals(s.snapshot(),restored.snapshot())
 }
}