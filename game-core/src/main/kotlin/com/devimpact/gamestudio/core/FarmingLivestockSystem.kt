package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class FarmCropKind { WHEAT, CORN, POTATO, TOMATO, CARROT, COTTON }
@Serializable
enum class FarmAnimalKind { CHICKEN, COW, SHEEP, GOAT }
@Serializable
enum class FarmAction { TILL, PLANT, WATER, FERTILIZE, HARVEST }
@Serializable
data class CropDefinition(
    val kind: FarmCropKind, val seedItemId: String, val produceItemId: String,
    val growthSeconds: Float, val waterPerSecond: Float = 0.02f,
    val fertilizerGrowthBonus: Float = 0.25f, val yieldMin: Int = 2, val yieldMax: Int = 5
) {
    init {
        require(seedItemId.isNotBlank() && produceItemId.isNotBlank())
        require(growthSeconds.isFinite() && growthSeconds > 0f)
        require(waterPerSecond.isFinite() && waterPerSecond >= 0f)
        require(fertilizerGrowthBonus.isFinite() && fertilizerGrowthBonus in 0f..2f)
        require(yieldMin > 0 && yieldMax >= yieldMin)
    }
}
@Serializable
data class FarmPlot(
    val id: String, val ownerCharacterId: String, val position: Float3, val soilObjectId: String,
    val cropObjectId: String = "", val crop: FarmCropKind? = null, val growth: Float = 0f,
    val moisture: Float = 0f, val fertilized: Boolean = false, val tilled: Boolean = false
) {
    init {
        require(id.isNotBlank() && ownerCharacterId.isNotBlank() && soilObjectId.isNotBlank())
        require(growth.isFinite() && growth in 0f..1f && moisture.isFinite() && moisture in 0f..100f)
    }
}
@Serializable
data class FarmAnimalDefinition(
    val kind: FarmAnimalKind, val feedItemId: String, val waterPerSecond: Float = 0.01f,
    val hungerPerSecond: Float = 0.015f, val healthLossWhenNeglectedPerSecond: Float = 0.02f,
    val productItemId: String, val productIntervalSeconds: Float, val productQuantity: Int = 1
) {
    init {
        require(feedItemId.isNotBlank() && productItemId.isNotBlank())
        require(listOf(waterPerSecond,hungerPerSecond,healthLossWhenNeglectedPerSecond,productIntervalSeconds).all { it.isFinite() && it >= 0f })
        require(productIntervalSeconds > 0f && productQuantity > 0)
    }
}
@Serializable
data class FarmAnimal(
    val id: String, val ownerCharacterId: String, val kind: FarmAnimalKind, val sceneObjectId: String,
    val hunger: Float = 100f, val thirst: Float = 100f, val health: Float = 100f,
    val productProgressSeconds: Float = 0f, val alive: Boolean = true
) {
    init {
        require(id.isNotBlank() && ownerCharacterId.isNotBlank() && sceneObjectId.isNotBlank())
        require(listOf(hunger,thirst,health).all { it.isFinite() && it in 0f..100f })
        require(productProgressSeconds.isFinite() && productProgressSeconds >= 0f)
    }
}
@Serializable
data class FarmInventory(val characterId: String, val items: Map<String,Int> = emptyMap()) {
    init { require(characterId.isNotBlank() && items.all { it.key.isNotBlank() && it.value > 0 }) }
}
@Serializable
data class FarmingSnapshot(
    val crops: List<CropDefinition> = emptyList(), val plots: List<FarmPlot> = emptyList(),
    val animals: List<FarmAnimalDefinition> = emptyList(), val livestock: List<FarmAnimal> = emptyList(),
    val inventories: List<FarmInventory> = emptyList()
) {
    init {
        require(crops.map { it.kind }.distinct().size == crops.size)
        require(plots.map { it.id }.distinct().size == plots.size)
        require(animals.map { it.kind }.distinct().size == animals.size)
        require(livestock.map { it.id }.distinct().size == livestock.size)
        require(inventories.map { it.characterId }.distinct().size == inventories.size)
        require(plots.all { p -> p.crop == null || crops.any { it.kind == p.crop } })
        require(livestock.all { a -> animals.any { it.kind == a.kind } })
    }
}
data class FarmOperationResult(val plot: FarmPlot? = null, val animal: FarmAnimal? = null,
    val inventory: FarmInventory? = null, val produced: Int = 0, val message: String)

class FarmingLivestockSystem(initial: FarmingSnapshot = FarmingSnapshot()) {
    private val cropDefinitions = linkedMapOf<FarmCropKind,CropDefinition>().apply { initial.crops.forEach { put(it.kind,it) } }
    private val plots = linkedMapOf<String,FarmPlot>().apply { initial.plots.forEach { put(it.id,it) } }
    private val animalDefinitions = linkedMapOf<FarmAnimalKind,FarmAnimalDefinition>().apply { initial.animals.forEach { put(it.kind,it) } }
    private val livestock = linkedMapOf<String,FarmAnimal>().apply { initial.livestock.forEach { put(it.id,it) } }
    private val inventories = linkedMapOf<String,FarmInventory>().apply { initial.inventories.forEach { put(it.characterId,it) } }

    fun defineCrop(definition: CropDefinition) { require(definition.kind !in cropDefinitions); cropDefinitions[definition.kind]=definition }
    fun defineAnimal(definition: FarmAnimalDefinition) { require(definition.kind !in animalDefinitions); animalDefinitions[definition.kind]=definition }
    fun plots(): List<FarmPlot> = plots.values.toList()
    fun animals(): List<FarmAnimal> = livestock.values.toList()
    fun inventory(characterId: String): FarmInventory = inventories[characterId] ?: FarmInventory(characterId)

    fun addItems(characterId: String, itemId: String, quantity: Int): FarmInventory {
        require(itemId.isNotBlank() && quantity > 0)
        val next=inventory(characterId).let { it.copy(items=it.items+(itemId to ((it.items[itemId]?:0)+quantity))) }
        inventories[characterId]=next
        return next
    }

    fun createPlot(scene: GameObjectScene, id: String, ownerCharacterId: String, position: Float3, size: Float = 2f): FarmPlot {
        require(id.isNotBlank() && id !in plots && size.isFinite() && size in 0.5f..20f)
        requireCharacter(scene,ownerCharacterId)
        require(listOf(position.x,position.y,position.z).all { it.isFinite() })
        val soil=scene.create(GameObjectType.CUBE,"Farm soil: $id")
        soil.transform=ObjectTransform(position=position,scale=Float3(size,0.12f,size))
        soil.material=MaterialComponent(Float3(0.34f,0.22f,0.12f),roughness=1f)
        soil.collider=ColliderComponent()
        return FarmPlot(id,ownerCharacterId,position,soil.id).also { plots[id]=it }
    }

    fun till(scene: GameObjectScene, plotId: String, characterId: String, radius: Float = 3f): FarmOperationResult {
        val plot=ownedPlot(scene,plotId,characterId,radius)
        require(plot.crop==null) { "Harvest or remove the current crop before tilling." }
        val next=plot.copy(tilled=true)
        plots[plotId]=next
        scene.find(plot.soilObjectId)?.material=MaterialComponent(Float3(0.24f,0.14f,0.07f),roughness=1f)
        return FarmOperationResult(plot=next,message="Soil tilled.")
    }

    fun plant(scene: GameObjectScene, plotId: String, characterId: String, kind: FarmCropKind, radius: Float = 3f): FarmOperationResult {
        val plot=ownedPlot(scene,plotId,characterId,radius)
        require(plot.tilled && plot.crop==null) { "The plot must be tilled and empty." }
        val definition=cropDefinitions[kind] ?: error("Crop definition is missing.")
        val inv=inventory(characterId)
        require((inv.items[definition.seedItemId]?:0)>0) { "No seeds available." }
        val nextInventory=inv.copy(items=consume(inv.items,definition.seedItemId,1))
        val cropObject=scene.create(GameObjectType.SPHERE,"Crop: \${kind.name}")
        cropObject.transform=ObjectTransform(position=plot.position.copy(y=plot.position.y+0.2f),scale=Float3(0.25f,0.25f,0.25f))
        cropObject.material=MaterialComponent(Float3(0.22f,0.48f,0.16f))
        cropObject.collider=ColliderComponent(shape=ColliderShape.SPHERE,radius=0.25f,height=0.5f,isTrigger=true)
        val next=plot.copy(crop=kind,growth=0f,moisture=35f,cropObjectId=cropObject.id,fertilized=false)
        plots[plotId]=next;inventories[characterId]=nextInventory
        return FarmOperationResult(plot=next,inventory=nextInventory,message="Seeds planted.")
    }

    fun water(scene: GameObjectScene, plotId: String, characterId: String, amount: Float = 35f, radius: Float = 3f): FarmOperationResult {
        require(amount.isFinite() && amount in 1f..100f)
        val plot=ownedPlot(scene,plotId,characterId,radius)
        require(plot.crop!=null) { "There is no crop to water." }
        val next=plot.copy(moisture=(plot.moisture+amount).coerceAtMost(100f))
        plots[plotId]=next
        return FarmOperationResult(plot=next,message="Crop watered.")
    }

    fun fertilize(scene: GameObjectScene, plotId: String, characterId: String, fertilizerItemId: String = "fertilizer", radius: Float = 3f): FarmOperationResult {
        val plot=ownedPlot(scene,plotId,characterId,radius)
        require(plot.crop!=null && !plot.fertilized) { "Only an unfertilized growing crop can be fertilized." }
        val inv=inventory(characterId)
        require((inv.items[fertilizerItemId]?:0)>0) { "No fertilizer available." }
        val nextInventory=inv.copy(items=consume(inv.items,fertilizerItemId,1))
        val next=plot.copy(fertilized=true)
        plots[plotId]=next;inventories[characterId]=nextInventory
        return FarmOperationResult(plot=next,inventory=nextInventory,message="Fertilizer applied.")
    }

    fun harvest(scene: GameObjectScene, plotId: String, characterId: String, radius: Float = 3f): FarmOperationResult {
        val plot=ownedPlot(scene,plotId,characterId,radius)
        val kind=plot.crop ?: error("There is no crop to harvest.")
        require(plot.growth>=1f) { "Crop is not mature." }
        val definition=cropDefinitions.getValue(kind)
        val yield=definition.yieldMin+((definition.yieldMax-definition.yieldMin)*plot.moisture/100f).toInt()
        val inv=addItems(characterId,definition.produceItemId,yield)
        plot.cropObjectId.takeIf { it.isNotBlank() }?.let(scene::remove)
        val next=plot.copy(crop=null,growth=0f,moisture=0f,fertilized=false,cropObjectId="")
        plots[plotId]=next
        return FarmOperationResult(plot=next,inventory=inv,produced=yield,message="Crop harvested.")
    }

    fun spawnAnimal(scene: GameObjectScene, id: String, ownerCharacterId: String, kind: FarmAnimalKind, position: Float3, radius: Float = 3f): FarmAnimal {
        require(id.isNotBlank() && id !in livestock && listOf(position.x,position.y,position.z).all { it.isFinite() })
        requireCharacter(scene,ownerCharacterId)
        val definition=animalDefinitions[kind] ?: error("Animal definition is missing.")
        val animal=scene.create(GameObjectType.SPHERE,"Livestock: \${kind.name}")
        animal.transform=ObjectTransform(position=position,scale=when(kind) {
            FarmAnimalKind.CHICKEN -> Float3(0.35f,0.3f,0.45f)
            FarmAnimalKind.COW -> Float3(0.9f,0.7f,1.25f)
            FarmAnimalKind.SHEEP -> Float3(0.65f,0.55f,0.8f)
            FarmAnimalKind.GOAT -> Float3(0.55f,0.65f,0.7f)
        })
        animal.material=MaterialComponent(when(kind) {
            FarmAnimalKind.CHICKEN -> Float3(0.88f,0.78f,0.58f)
            FarmAnimalKind.COW -> Float3(0.82f,0.82f,0.78f)
            FarmAnimalKind.SHEEP -> Float3(0.9f,0.88f,0.82f)
            FarmAnimalKind.GOAT -> Float3(0.55f,0.38f,0.24f)
        })
        animal.collider=ColliderComponent(shape=ColliderShape.SPHERE,radius=0.5f,height=1f)
        return FarmAnimal(id,ownerCharacterId,kind,animal.id).also { livestock[id]=it }
    }

    fun feed(scene: GameObjectScene, animalId: String, characterId: String, quantity: Int = 1, radius: Float = 3f): FarmOperationResult {
        require(quantity>0)
        val animal=ownedAnimal(scene,animalId,characterId,radius)
        require(animal.alive) { "Animal is not alive." }
        val definition=animalDefinitions.getValue(animal.kind)
        val inv=inventory(characterId)
        require((inv.items[definition.feedItemId]?:0)>=quantity) { "Not enough animal feed." }
        val nextInv=inv.copy(items=consume(inv.items,definition.feedItemId,quantity))
        val next=animal.copy(hunger=(animal.hunger+35f*quantity).coerceAtMost(100f))
        inventories[characterId]=nextInv;livestock[animalId]=next
        return FarmOperationResult(animal=next,inventory=nextInv,message="Animal fed.")
    }

    fun giveWater(scene: GameObjectScene, animalId: String, characterId: String, amount: Float = 40f, radius: Float = 3f): FarmOperationResult {
        require(amount.isFinite() && amount in 1f..100f)
        val animal=ownedAnimal(scene,animalId,characterId,radius)
        require(animal.alive)
        val next=animal.copy(thirst=(animal.thirst+amount).coerceAtMost(100f))
        livestock[animalId]=next
        return FarmOperationResult(animal=next,message="Animal given water.")
    }

    fun collectProduct(scene: GameObjectScene, animalId: String, characterId: String, radius: Float = 3f): FarmOperationResult {
        val animal=ownedAnimal(scene,animalId,characterId,radius)
        require(animal.alive && animal.health>0f) { "Animal cannot produce." }
        val definition=animalDefinitions.getValue(animal.kind)
        require(animal.hunger>=25f && animal.thirst>=25f) { "Animal must be fed and watered." }
        require(animal.productProgressSeconds>=definition.productIntervalSeconds) { "Product is not ready." }
        val inv=addItems(characterId,definition.productItemId,definition.productQuantity)
        val next=animal.copy(productProgressSeconds=animal.productProgressSeconds-definition.productIntervalSeconds)
        livestock[animalId]=next
        return FarmOperationResult(animal=next,inventory=inv,produced=definition.productQuantity,message="Animal product collected.")
    }

    fun advance(scene: GameObjectScene, deltaSeconds: Float): List<FarmAnimal> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f)
        val changed=mutableListOf<FarmAnimal>()
        plots.values.toList().forEach { plot ->
            val kind=plot.crop ?: return@forEach
            val definition=cropDefinitions.getValue(kind)
            val waterUsed=(definition.waterPerSecond*deltaSeconds).coerceAtMost(plot.moisture)
            val moisture=plot.moisture-waterUsed
            val growthGain=if(moisture>0f) deltaSeconds/definition.growthSeconds*(if(plot.fertilized) 1f+definition.fertilizerGrowthBonus else 1f) else 0f
            val next=plot.copy(growth=(plot.growth+growthGain).coerceAtMost(1f),moisture=moisture)
            plots[plot.id]=next
            scene.find(plot.cropObjectId)?.let { obj ->
                val scale=0.25f+0.8f*next.growth
                obj.transform=obj.transform.copy(scale=Float3(scale,scale,scale))
                obj.material=MaterialComponent(if(next.growth>=1f) Float3(0.86f,0.72f,0.24f) else Float3(0.22f+0.25f*next.growth,0.48f,0.16f))
            }
        }
        livestock.values.toList().forEach { animal ->
            if(!animal.alive) return@forEach
            val definition=animalDefinitions.getValue(animal.kind)
            val hunger=(animal.hunger-definition.hungerPerSecond*deltaSeconds).coerceAtLeast(0f)
            val thirst=(animal.thirst-definition.waterPerSecond*deltaSeconds).coerceAtLeast(0f)
            val neglect=(if(hunger<=0f) deltaSeconds else 0f)+(if(thirst<=0f) deltaSeconds else 0f)
            val health=(animal.health-definition.healthLossWhenNeglectedPerSecond*neglect).coerceAtLeast(0f)
            val canProduce=hunger>=25f && thirst>=25f && health>0f
            val progress=if(canProduce) animal.productProgressSeconds+deltaSeconds else animal.productProgressSeconds
            val next=animal.copy(hunger=hunger,thirst=thirst,health=health,productProgressSeconds=progress,alive=health>0f)
            livestock[animal.id]=next;changed+=next
            scene.find(animal.sceneObjectId)?.let { obj ->
                obj.active=next.alive
                obj.material=MaterialComponent(if(!next.alive) Float3(0.2f,0.2f,0.2f) else if(next.health<30f) Float3(0.65f,0.25f,0.18f) else when(next.kind) {
                    FarmAnimalKind.CHICKEN -> Float3(0.88f,0.78f,0.58f)
                    FarmAnimalKind.COW -> Float3(0.82f,0.82f,0.78f)
                    FarmAnimalKind.SHEEP -> Float3(0.9f,0.88f,0.82f)
                    FarmAnimalKind.GOAT -> Float3(0.55f,0.38f,0.24f)
                })
            }
        }
        return changed
    }

    fun snapshot(): FarmingSnapshot = FarmingSnapshot(cropDefinitions.values.toList(),plots.values.toList(),
        animalDefinitions.values.toList(),livestock.values.toList(),inventories.values.toList())

    private fun ownedPlot(scene: GameObjectScene,id:String,characterId:String,radius:Float):FarmPlot {
        val plot=plots[id] ?: error("Farm plot does not exist.")
        require(plot.ownerCharacterId==characterId) { "Only the plot owner can work this land." }
        requireCharacter(scene,characterId)
        require(radius.isFinite() && radius>0f)
        require(distanceSquared(scene.find(characterId)!!.transform.position,plot.position)<=radius*radius) { "Character must be near the plot." }
        require(scene.find(plot.soilObjectId)!=null) { "Farm soil object is missing." }
        return plot
    }
    private fun ownedAnimal(scene:GameObjectScene,id:String,characterId:String,radius:Float):FarmAnimal {
        val animal=livestock[id] ?: error("Animal does not exist.")
        require(animal.ownerCharacterId==characterId) { "Only the owner can care for this animal." }
        requireCharacter(scene,characterId)
        val obj=scene.find(animal.sceneObjectId) ?: error("Animal scene object is missing.")
        require(obj.active && animal.alive)
        require(radius.isFinite() && radius>0f)
        require(distanceSquared(scene.find(characterId)!!.transform.position,obj.transform.position)<=radius*radius) { "Character must be near the animal." }
        return animal
    }
    private fun requireCharacter(scene:GameObjectScene,id:String) {
        val character=scene.find(id) ?: error("Character does not exist.")
        require(character.active && character.type==GameObjectType.CHARACTER && character.character!=null)
    }
    private fun consume(items:Map<String,Int>,id:String,quantity:Int):Map<String,Int> {
        val remaining=(items[id]?:0)-quantity
        require(remaining>=0)
        return if(remaining==0) items-id else items+(id to remaining)
    }
    private fun distanceSquared(a:Float3,b:Float3):Float {
        val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z
        return x*x+y*y+z*z
    }
}
