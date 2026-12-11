package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable enum class ProductionDiscipline { CRAFTING, HANDICRAFT, COOKING }
@Serializable enum class ProductionStationKind { WORKBENCH, FORGE, LOOM, KITCHEN, CAMPFIRE }
@Serializable enum class ProductionItemKind { MATERIAL, TOOL, CRAFTED, HANDICRAFT, FOOD, DRINK, FUEL }
@Serializable enum class ProductionJobStatus { RUNNING, COMPLETED, CLAIMED, CANCELLED }

@Serializable data class ProductionItemDefinition(val id:String,val name:String,val kind:ProductionItemKind,val nutrition:Float=0f,val hydration:Float=0f) {
 init { require(id.isNotBlank() && name.isNotBlank() && nutrition.isFinite() && nutrition>=0f && hydration.isFinite() && hydration>=0f)
  if(kind==ProductionItemKind.FOOD) require(nutrition>0f)
  if(kind==ProductionItemKind.DRINK) require(hydration>0f)
  if(kind!=ProductionItemKind.FOOD) require(nutrition==0f)
  if(kind!=ProductionItemKind.DRINK) require(hydration==0f) }
}
@Serializable data class ProductionRecipe(
 val id:String,val name:String,val discipline:ProductionDiscipline,val station:ProductionStationKind,
 val ingredients:Map<String,Int>,val outputs:Map<String,Int>,val durationSeconds:Float,
 val requiredToolId:String?=null,val fuelItemId:String?=null,val fuelQuantity:Int=0,val skillPoints:Float=1f) {
 init { require(id.isNotBlank() && name.isNotBlank() && ingredients.isNotEmpty() && outputs.isNotEmpty())
  require(ingredients.all { it.key.isNotBlank() && it.value>0 } && outputs.all { it.key.isNotBlank() && it.value>0 })
  require(durationSeconds.isFinite() && durationSeconds>0f)
  require(requiredToolId==null || requiredToolId.isNotBlank())
  require((fuelItemId==null && fuelQuantity==0)||(fuelItemId!=null && fuelItemId.isNotBlank() && fuelQuantity>0))
  require(skillPoints.isFinite() && skillPoints>0f) }
}
@Serializable data class ProductionStation(val id:String,val kind:ProductionStationKind,val sceneObjectId:String,val enabled:Boolean=true) {
 init { require(id.isNotBlank() && sceneObjectId.isNotBlank()) }
}
@Serializable data class ProductionInventory(val characterId:String,val items:Map<String,Int> = emptyMap()) {
 init { require(characterId.isNotBlank() && items.all { it.key.isNotBlank() && it.value>0 }) }
}
@Serializable data class ProductionJob(val id:Long,val characterId:String,val recipeId:String,val stationId:String,
 val elapsedSeconds:Float=0f,val status:ProductionJobStatus=ProductionJobStatus.RUNNING) {
 init { require(id>0 && characterId.isNotBlank() && recipeId.isNotBlank() && stationId.isNotBlank() && elapsedSeconds.isFinite() && elapsedSeconds>=0f) }
}
@Serializable data class ProductionSnapshot(val items:List<ProductionItemDefinition> = emptyList(),val recipes:List<ProductionRecipe> = emptyList(),
 val stations:List<ProductionStation> = emptyList(),val inventories:List<ProductionInventory> = emptyList(),val jobs:List<ProductionJob> = emptyList(),
 val skillPoints:Map<String,Float> = emptyMap(),val nextJobId:Long=1L) {
 init { require(items.map { it.id }.distinct().size==items.size && recipes.map { it.id }.distinct().size==recipes.size &&
  stations.map { it.id }.distinct().size==stations.size && inventories.map { it.characterId }.distinct().size==inventories.size &&
  jobs.map { it.id }.distinct().size==jobs.size && nextJobId>0L && skillPoints.values.all { it.isFinite() && it>=0f }) }
}
data class ProductionResult(val inventory:ProductionInventory?=null,val job:ProductionJob?=null,val station:ProductionStation?=null,
 val survival:SurvivalNeedsUpdate?=null,val message:String)

/** Timed, scene-backed production for crafting, handicrafts and cooking. */
class CraftingProductionSystem(initial:ProductionSnapshot=ProductionSnapshot()) {
 private val items=linkedMapOf<String,ProductionItemDefinition>().apply { initial.items.forEach { put(it.id,it) } }
 private val recipes=linkedMapOf<String,ProductionRecipe>().apply { initial.recipes.forEach { put(it.id,it) } }
 private val stations=linkedMapOf<String,ProductionStation>().apply { initial.stations.forEach { put(it.id,it) } }
 private val inventories=linkedMapOf<String,ProductionInventory>().apply { initial.inventories.forEach { put(it.characterId,it) } }
 private val jobs=linkedMapOf<Long,ProductionJob>().apply { initial.jobs.forEach { put(it.id,it) } }
 private val skillPoints=linkedMapOf<String,Float>().apply { putAll(initial.skillPoints) }
 private var nextJobId=initial.nextJobId

 fun defineItem(item:ProductionItemDefinition) { require(item.id !in items);items[item.id]=item }
 fun defineRecipe(recipe:ProductionRecipe) {
  require(recipe.id !in recipes && recipe.ingredients.keys.all { it in items } && recipe.outputs.keys.all { it in items })
  require(recipe.requiredToolId==null || items[recipe.requiredToolId]?.kind==ProductionItemKind.TOOL)
  require(recipe.fuelItemId==null || items[recipe.fuelItemId]?.kind==ProductionItemKind.FUEL)
  when(recipe.discipline) {
   ProductionDiscipline.CRAFTING -> require(recipe.outputs.keys.all { items.getValue(it).kind==ProductionItemKind.CRAFTED })
   ProductionDiscipline.HANDICRAFT -> require(recipe.outputs.keys.all { items.getValue(it).kind==ProductionItemKind.HANDICRAFT })
   ProductionDiscipline.COOKING -> require(recipe.outputs.keys.all { items.getValue(it).kind in setOf(ProductionItemKind.FOOD,ProductionItemKind.DRINK) })
  }
  recipes[recipe.id]=recipe
 }
 fun inventory(characterId:String)=inventories[characterId] ?: ProductionInventory(characterId)
 fun recipes(discipline:ProductionDiscipline?=null)=recipes.values.filter { discipline==null || it.discipline==discipline }
 fun stations()=stations.values.toList()
 fun jobs(characterId:String?=null)=jobs.values.filter { characterId==null || it.characterId==characterId }
 fun skill(characterId:String,discipline:ProductionDiscipline)=skillPoints[characterId+":"+discipline.name] ?: 0f
 fun addItems(characterId:String,itemId:String,quantity:Int):ProductionInventory {
  require(characterId.isNotBlank() && itemId in items && quantity>0);val old=inventory(characterId)
  return old.copy(items=old.items+(itemId to ((old.items[itemId]?:0)+quantity))).also { inventories[characterId]=it }
 }
 fun removeItems(characterId:String,itemId:String,quantity:Int):ProductionInventory {
  require(quantity>0 && itemId in items);val old=inventory(characterId);require((old.items[itemId]?:0)>=quantity)
  val left=old.items.getValue(itemId)-quantity
  return old.copy(items=if(left==0) old.items-itemId else old.items+(itemId to left)).also { inventories[characterId]=it }
 }
 fun createStation(scene:GameObjectScene,id:String,kind:ProductionStationKind,position:Float3):ProductionStation {
  require(id.isNotBlank() && id !in stations && listOf(position.x,position.y,position.z).all { it.isFinite() })
  val obj=scene.create(GameObjectType.CUBE,"Production station: "+kind.name)
  obj.transform=ObjectTransform(position=position,scale=when(kind) {
   ProductionStationKind.FORGE->Float3(1.5f,1.1f,1.2f);ProductionStationKind.LOOM->Float3(1.6f,1.4f,0.8f)
   ProductionStationKind.KITCHEN->Float3(1.8f,1f,1f);ProductionStationKind.CAMPFIRE->Float3(0.9f,0.45f,0.9f)
   ProductionStationKind.WORKBENCH->Float3(1.6f,0.9f,0.9f) })
  obj.material=MaterialComponent(when(kind) {
   ProductionStationKind.FORGE->Float3(0.28f,0.3f,0.34f);ProductionStationKind.LOOM->Float3(0.48f,0.3f,0.18f)
   ProductionStationKind.KITCHEN->Float3(0.68f,0.68f,0.64f);ProductionStationKind.CAMPFIRE->Float3(0.34f,0.18f,0.1f)
   ProductionStationKind.WORKBENCH->Float3(0.42f,0.25f,0.13f) })
  obj.collider=ColliderComponent(shape=ColliderShape.BOX,radius=0.8f,height=1f)
  return ProductionStation(id,kind,obj.id).also { stations[id]=it }
 }
 fun setStationEnabled(scene:GameObjectScene,stationId:String,enabled:Boolean):ProductionStation {
  val station=stations[stationId] ?: error("Station does not exist.");val obj=scene.find(station.sceneObjectId) ?: error("Station object missing.")
  obj.active=enabled;obj.collider=obj.collider?.copy(enabled=enabled)
  return station.copy(enabled=enabled).also { stations[stationId]=it }
 }
 fun start(scene:GameObjectScene,characterId:String,stationId:String,recipeId:String,interactionRadius:Float=3f):ProductionResult {
  val character=scene.find(characterId) ?: error("Character does not exist.")
  require(character.active && character.type==GameObjectType.CHARACTER && character.character!=null)
  val station=stations[stationId] ?: error("Station does not exist.");val obj=scene.find(station.sceneObjectId) ?: error("Station object missing.")
  require(station.enabled && obj.active && obj.collider?.enabled!=false && interactionRadius.isFinite() && interactionRadius>0f)
  require(distanceSquared(character.transform.position,obj.transform.position)<=interactionRadius*interactionRadius) { "Move closer to the station." }
  require(jobs.values.none { it.stationId==stationId && it.status==ProductionJobStatus.RUNNING }) { "Station is busy." }
  val recipe=recipes[recipeId] ?: error("Recipe does not exist.");require(recipe.station==station.kind)
  val old=inventory(characterId)
  recipe.ingredients.forEach { (id,n)->require((old.items[id]?:0)>=n) { "Missing ingredient: "+id } }
  recipe.requiredToolId?.let { require((old.items[it]?:0)>0) { "Required tool missing." } }
  recipe.fuelItemId?.let { require((old.items[it]?:0)>=recipe.fuelQuantity) { "Not enough fuel." } }
  val left=old.items.toMutableMap()
  recipe.ingredients.forEach { (id,n)->subtract(left,id,n) }
  if(recipe.fuelItemId!=null) subtract(left,recipe.fuelItemId,recipe.fuelQuantity)
  val next=old.copy(items=left);val job=ProductionJob(nextJobId++,characterId,recipeId,stationId)
  inventories[characterId]=next;jobs[job.id]=job
  return ProductionResult(next,job,station,message="Production started.")
 }
 fun advance(scene:GameObjectScene,deltaSeconds:Float):List<ProductionJob> {
  require(deltaSeconds.isFinite() && deltaSeconds in 0f..60f);val changed=mutableListOf<ProductionJob>()
  jobs.values.filter { it.status==ProductionJobStatus.RUNNING }.toList().forEach { job ->
   val station=stations[job.stationId] ?: return@forEach;val obj=scene.find(station.sceneObjectId)
   if(!station.enabled || obj==null || !obj.active || obj.collider?.enabled==false) return@forEach
   val recipe=recipes.getValue(job.recipeId);val elapsed=(job.elapsedSeconds+deltaSeconds).coerceAtMost(recipe.durationSeconds)
   val next=job.copy(elapsedSeconds=elapsed,status=if(elapsed>=recipe.durationSeconds) ProductionJobStatus.COMPLETED else ProductionJobStatus.RUNNING)
   jobs[job.id]=next;changed+=next
   if(next.status==ProductionJobStatus.COMPLETED) { val key=job.characterId+":"+recipe.discipline.name;skillPoints[key]=(skillPoints[key]?:0f)+recipe.skillPoints }
  }
  return changed
 }
 fun claim(scene:GameObjectScene,characterId:String,jobId:Long,interactionRadius:Float=3f):ProductionResult {
  val job=jobs[jobId] ?: error("Job does not exist.")
  require(job.characterId==characterId && job.status==ProductionJobStatus.COMPLETED) { "Job is not claimable by this character." }
  val station=stations.getValue(job.stationId);val obj=scene.find(station.sceneObjectId) ?: error("Station object missing.")
  val character=scene.find(characterId) ?: error("Character does not exist.")
  require(interactionRadius.isFinite() && interactionRadius>0f && character.active &&
   distanceSquared(character.transform.position,obj.transform.position)<=interactionRadius*interactionRadius)
  val recipe=recipes.getValue(job.recipeId);var inv=inventory(characterId)
  recipe.outputs.forEach { (id,n)->inv=inv.copy(items=inv.items+(id to ((inv.items[id]?:0)+n))) }
  inventories[characterId]=inv;val claimed=job.copy(status=ProductionJobStatus.CLAIMED);jobs[jobId]=claimed
  return ProductionResult(inv,claimed,station,message="Production output collected.")
 }
 fun cancel(characterId:String,jobId:Long):ProductionResult {
  val job=jobs[jobId] ?: error("Job does not exist.")
  require(job.characterId==characterId && job.status==ProductionJobStatus.RUNNING && job.elapsedSeconds==0f) { "Only untouched jobs can be cancelled." }
  val recipe=recipes.getValue(job.recipeId);var inv=inventory(characterId)
  recipe.ingredients.forEach { (id,n)->inv=inv.copy(items=inv.items+(id to ((inv.items[id]?:0)+n))) }
  if(recipe.fuelItemId!=null) inv=inv.copy(items=inv.items+(recipe.fuelItemId to ((inv.items[recipe.fuelItemId]?:0)+recipe.fuelQuantity)))
  inventories[characterId]=inv;val cancelled=job.copy(status=ProductionJobStatus.CANCELLED);jobs[jobId]=cancelled
  return ProductionResult(inv,cancelled,stations[job.stationId],message="Inputs refunded.")
 }
 fun consumeFood(characterId:String,itemId:String,quantity:Int,survival:SurvivalNeedsState):ProductionResult {
  require(quantity>0 && survival.characterId==characterId && survival.alive)
  val definition=items[itemId] ?: error("Item is not defined.")
  require(definition.kind==ProductionItemKind.FOOD || definition.kind==ProductionItemKind.DRINK)
  val old=inventory(characterId);require((old.items[itemId]?:0)>=quantity);var state=survival
  repeat(quantity) { state=if(definition.kind==ProductionItemKind.FOOD) SurvivalNeedsSystem.eat(state,definition.nutrition).state
   else SurvivalNeedsSystem.drink(state,definition.hydration).state }
  val left=old.items.getValue(itemId)-quantity;val next=old.copy(items=if(left==0) old.items-itemId else old.items+(itemId to left))
  inventories[characterId]=next
  return ProductionResult(next,survival=SurvivalNeedsUpdate(state,listOf(SurvivalNeedsEvent(
   if(definition.kind==ProductionItemKind.FOOD) "ATE" else "DRANK",characterId,
   if(definition.kind==ProductionItemKind.FOOD) state.hunger else state.thirst,"Crafted food consumed."))),message="Food consumed.")
 }
 fun snapshot()=ProductionSnapshot(items.values.toList(),recipes.values.toList(),stations.values.toList(),inventories.values.toList(),
  jobs.values.toList(),skillPoints.toMap(),nextJobId)
 private fun subtract(map:MutableMap<String,Int>,id:String,n:Int) { val left=(map[id]?:0)-n;require(left>=0);if(left==0) map.remove(id) else map[id]=left }
 private fun distanceSquared(a:Float3,b:Float3):Float { val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return x*x+y*y+z*z }
}