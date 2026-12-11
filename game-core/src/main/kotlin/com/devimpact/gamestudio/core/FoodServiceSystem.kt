package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class FoodIngredientKind { RAW_FISH, MEAT, DAIRY, EGG, VEGETABLE, GRAIN, HERB, SEASONING, OIL }

@Serializable
data class FoodIngredientDefinition(val itemId:String,val displayName:String,val kind:FoodIngredientKind,val shelfLifeSeconds:Float) {
    init { require(itemId.isNotBlank() && displayName.isNotBlank() && shelfLifeSeconds.isFinite() && shelfLifeSeconds>0f) }
}

@Serializable
data class FoodIngredientLot(
    val lotId:String,
    val itemId:String,
    val quantity:Int,
    val quality:Float,
    val freshnessSeconds:Float,
    val originalShelfLifeSeconds:Float,
    val spoiled:Boolean=false
) {
    init { require(lotId.isNotBlank() && itemId.isNotBlank() && quantity>0 && quality.isFinite() && quality in 0f..1f && freshnessSeconds.isFinite() && freshnessSeconds>=0f && originalShelfLifeSeconds.isFinite() && originalShelfLifeSeconds>0f) }
}

@Serializable
data class FoodRecipe(
    val recipeId:String,
    val displayName:String,
    val ingredients:Map<String,Int>,
    val preparationSeconds:Float,
    val idealCookingTemperatureC:Float,
    val safeInternalTemperatureC:Float,
    val shelfLifeSeconds:Float,
    val basePrice:Float
) {
    init { require(recipeId.isNotBlank() && displayName.isNotBlank() && ingredients.isNotEmpty() && ingredients.all { it.key.isNotBlank() && it.value>0 });require(listOf(preparationSeconds,idealCookingTemperatureC,safeInternalTemperatureC,shelfLifeSeconds,basePrice).all { it.isFinite() });require(preparationSeconds>=0f && shelfLifeSeconds>0f && safeInternalTemperatureC>0f && basePrice>=0f) }
}

@Serializable
data class PreparedMeal(
    val mealId:String,
    val ownerId:String,
    val recipeId:String,
    val quality:Float,
    val freshnessSeconds:Float,
    val shelfLifeSeconds:Float,
    val safeToEat:Boolean,
    val spoiled:Boolean=false
) {
    init { require(mealId.isNotBlank() && ownerId.isNotBlank() && recipeId.isNotBlank() && quality.isFinite() && quality in 0f..1f && freshnessSeconds.isFinite() && freshnessSeconds>=0f && shelfLifeSeconds.isFinite() && shelfLifeSeconds>0f) }
}

@Serializable
data class FoodRestaurant(
    val id:String,
    val sceneObjectId:String,
    val name:String,
    val ownerId:String,
    val isOpen:Boolean=false,
    val cash:Float=0f,
    val reputation:Float=0.5f
) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && name.isNotBlank() && ownerId.isNotBlank() && cash.isFinite() && cash>=0f && reputation.isFinite() && reputation in 0f..1f) }
}

@Serializable
data class FoodServiceSnapshot(
    val recipes:List<FoodRecipe> = emptyList(),
    val ingredientDefinitions:List<FoodIngredientDefinition> = emptyList(),
    val ingredientLots:List<FoodIngredientLot> = emptyList(),
    val preparedMeals:List<PreparedMeal> = emptyList(),
    val restaurants:List<FoodRestaurant> = emptyList(),
    val elapsedSeconds:Double=0.0
) {
    init { require(recipes.map { it.recipeId }.distinct().size==recipes.size && ingredientDefinitions.map { it.itemId }.distinct().size==ingredientDefinitions.size && ingredientLots.map { it.lotId }.distinct().size==ingredientLots.size && preparedMeals.map { it.mealId }.distinct().size==preparedMeals.size && restaurants.map { it.id }.distinct().size==restaurants.size && elapsedSeconds.isFinite() && elapsedSeconds>=0.0) }
}

data class FoodCookingReport(val meal:PreparedMeal,val ingredientQuality:Float,val cookingAccuracy:Float,val foodSafety:Boolean)

class FoodServiceSystem(initial:FoodServiceSnapshot=FoodServiceSnapshot()) {
    private val recipes=linkedMapOf<String,FoodRecipe>().apply { initial.recipes.forEach { put(it.recipeId,it) } }
    private val ingredientDefinitions=linkedMapOf<String,FoodIngredientDefinition>().apply {
        listOf(
            FoodIngredientDefinition("fish_fillet","Fish fillet",FoodIngredientKind.RAW_FISH,1800f),
            FoodIngredientDefinition("olive_oil","Olive oil",FoodIngredientKind.OIL,2592000f),
            FoodIngredientDefinition("herbs","Fresh herbs",FoodIngredientKind.HERB,3600f),
            FoodIngredientDefinition("egg","Egg",FoodIngredientKind.EGG,604800f),
            FoodIngredientDefinition("milk","Milk",FoodIngredientKind.DAIRY,14400f),
            FoodIngredientDefinition("salt","Salt",FoodIngredientKind.SEASONING,31536000f),
            FoodIngredientDefinition("raw_chicken","Raw chicken",FoodIngredientKind.MEAT,7200f),
            FoodIngredientDefinition("potato","Potato",FoodIngredientKind.VEGETABLE,1209600f),
            FoodIngredientDefinition("tomato","Tomato",FoodIngredientKind.VEGETABLE,432000f),
            FoodIngredientDefinition("onion","Onion",FoodIngredientKind.VEGETABLE,1209600f),
            FoodIngredientDefinition("rice","Rice",FoodIngredientKind.GRAIN,31536000f),
            FoodIngredientDefinition("bread","Bread",FoodIngredientKind.GRAIN,172800f)
        ).forEach { put(it.itemId,it) }
        initial.ingredientDefinitions.forEach { put(it.itemId,it) }
    }
    private val lots=linkedMapOf<String,FoodIngredientLot>().apply { initial.ingredientLots.forEach { put(it.lotId,it) } }
    private val meals=linkedMapOf<String,PreparedMeal>().apply { initial.preparedMeals.forEach { put(it.mealId,it) } }
    private val restaurants=linkedMapOf<String,FoodRestaurant>().apply { initial.restaurants.forEach { put(it.id,it) } }
    var elapsedSeconds:Double=initial.elapsedSeconds
        private set

    fun registerStandardRecipes() {
        val defaults=listOf(
            FoodRecipe("grilled_fish","Grilled fish",mapOf("fish_fillet" to 1,"olive_oil" to 1,"herbs" to 1),20f,190f,63f,1800f,18f),
            FoodRecipe("fish_stew","Fish stew",mapOf("fish_fillet" to 2,"tomato" to 2,"onion" to 1,"salt" to 1),45f,100f,63f,2400f,26f),
            FoodRecipe("omelette","Farm omelette",mapOf("egg" to 2,"milk" to 1,"salt" to 1),15f,165f,71f,1200f,12f),
            FoodRecipe("roast_chicken","Roast chicken",mapOf("raw_chicken" to 1,"potato" to 2,"herbs" to 1),70f,185f,74f,2400f,24f),
            FoodRecipe("vegetable_soup","Vegetable soup",mapOf("tomato" to 2,"potato" to 2,"onion" to 1,"salt" to 1),35f,100f,74f,1800f,14f)
        )
        defaults.forEach { recipes.putIfAbsent(it.recipeId,it) }
    }
    fun recipes():List<FoodRecipe> = recipes.values.toList()
    fun ingredientDefinitions():List<FoodIngredientDefinition> = ingredientDefinitions.values.toList()
    fun defineIngredient(definition:FoodIngredientDefinition) { require(definition.itemId !in ingredientDefinitions);ingredientDefinitions[definition.itemId]=definition }
    fun ingredients(ownerId:String):List<FoodIngredientLot> = lots.values.filter { it.lotId.startsWith(ownerId+"|") }
    fun preparedMeals(ownerId:String):List<PreparedMeal> = meals.values.filter { it.ownerId==ownerId }
    fun restaurants():List<FoodRestaurant> = restaurants.values.toList()

    fun addIngredient(ownerId:String,itemId:String,quantity:Int,quality:Float=1f,shelfLifeSeconds:Float?=null):FoodIngredientLot {
        val definition=ingredientDefinitions[itemId] ?: error("Ingredient is not registered: "+itemId)
        val life=shelfLifeSeconds ?: definition.shelfLifeSeconds
        require(ownerId.isNotBlank() && itemId.isNotBlank() && quantity>0 && quality.isFinite() && quality in 0f..1f && life.isFinite() && life>0f)
        val boundedLife=min(life,definition.shelfLifeSeconds)
        val lot=FoodIngredientLot(ownerId+"|"+UUID.randomUUID().toString(),itemId,quantity,quality,boundedLife,boundedLife)
        lots[lot.lotId]=lot
        return lot
    }

    fun processFish(ownerId:String,hunting:HuntingGatheringSystem,rawFishItemId:String,quantity:Int,filletYieldPerFish:Int=1,quality:Float=0.9f):FoodIngredientLot {
        require(quantity>0 && filletYieldPerFish>0 && quality.isFinite() && quality in 0f..1f)
        hunting.removeItems(ownerId,rawFishItemId,quantity)
        return addIngredient(ownerId,"fish_fillet",quantity*filletYieldPerFish,quality,1800f)
    }

    fun createRestaurant(scene:GameObjectScene,id:String,name:String,position:Float3,ownerId:String):FoodRestaurant {
        require(id.isNotBlank() && id !in restaurants && name.isNotBlank() && ownerId.isNotBlank())
        require(listOf(position.x,position.y,position.z).all { it.isFinite() })
        val obj=scene.create(GameObjectType.CUBE,"Restaurant: "+name)
        obj.transform=ObjectTransform(position=position,scale=Float3(5f,2.5f,4f))
        obj.material=MaterialComponent(Float3(0.62f,0.34f,0.16f),roughness=0.8f)
        obj.collider=ColliderComponent(shape=ColliderShape.BOX,radius=3f,height=2.5f)
        return FoodRestaurant(id,obj.id,name,ownerId).also { restaurants[id]=it }
    }
    fun setRestaurantOpen(id:String,open:Boolean):FoodRestaurant {
        val r=restaurants[id] ?: error("Restaurant does not exist.")
        return r.copy(isOpen=open).also { restaurants[id]=it }
    }
    fun stockRestaurant(restaurantId:String,fromOwnerId:String,itemId:String,quantity:Int):FoodIngredientLot {
        val r=restaurants[restaurantId] ?: error("Restaurant does not exist.")
        val source=lots.values.filter { it.lotId.startsWith(fromOwnerId+"|") && it.itemId==itemId && !it.spoiled && it.freshnessSeconds>0f }
        val available=source.sumOf { it.quantity }
        require(available>=quantity && quantity>0) { "Not enough fresh ingredients to stock the restaurant." }
        val transferred=consumeLots(fromOwnerId,itemId,quantity)
        val total=transferred.sumOf { it.quantity }.coerceAtLeast(1)
        val quality=transferred.fold(0f) { sum,lot -> sum+lot.quality*lot.quantity }/total
        val remainingLife=transferred.minOf { it.freshnessSeconds }
        val newLot=FoodIngredientLot(r.id+"|"+UUID.randomUUID().toString(),itemId,quantity,quality,remainingLife,remainingLife)
        lots[newLot.lotId]=newLot
        return newLot
    }

    fun cook(ownerId:String,recipeId:String,cookingTemperatureC:Float,cookingSeconds:Float,internalTemperatureC:Float=cookingTemperatureC):FoodCookingReport {
        require(cookingTemperatureC.isFinite() && cookingSeconds.isFinite() && cookingSeconds>=0f && internalTemperatureC.isFinite())
        val recipe=recipes[recipeId] ?: error("Recipe does not exist.")
        recipe.ingredients.forEach { (item,qty) ->
            val available=ingredients(ownerId).filter { it.itemId==item && !it.spoiled && it.freshnessSeconds>0f }.sumOf { it.quantity }
            require(available>=qty) { "Missing ingredient: "+item }
        }
        val used=recipe.ingredients.flatMap { (item,qty) -> consumeLots(ownerId,item,qty) }
        val total=used.sumOf { it.quantity }.coerceAtLeast(1)
        val ingredientQuality=used.fold(0f) { sum,lot -> sum+lot.quality*lot.quantity }/total
        val freshness=used.fold(0f) { sum,lot -> sum+(lot.freshnessSeconds/lot.originalShelfLifeSeconds).coerceIn(0f,1f)*lot.quantity }/total
        val tempAccuracy=(1f-abs(cookingTemperatureC-recipe.idealCookingTemperatureC)/max(80f,recipe.idealCookingTemperatureC)).coerceIn(0f,1f)
        val timeAccuracy=(1f-abs(cookingSeconds-recipe.preparationSeconds)/max(30f,recipe.preparationSeconds)).coerceIn(0f,1f)
        val safe=internalTemperatureC>=recipe.safeInternalTemperatureC
        val quality=(ingredientQuality*(0.45f+0.25f*tempAccuracy+0.2f*timeAccuracy+0.1f*freshness)*(if(safe) 1f else 0.35f)).coerceIn(0f,1f)
        val meal=PreparedMeal(UUID.randomUUID().toString(),ownerId,recipeId,quality,recipe.shelfLifeSeconds,recipe.shelfLifeSeconds,safe)
        meals[meal.mealId]=meal
        return FoodCookingReport(meal,ingredientQuality,tempAccuracy,safe)
    }

    fun consumeMeal(ownerId:String,mealId:String):PreparedMeal {
        val meal=meals[mealId] ?: error("Meal does not exist.")
        require(meal.ownerId==ownerId && meal.safeToEat && !meal.spoiled && meal.freshnessSeconds>0f) { "Meal is unsafe, spoiled, or unavailable." }
        meals.remove(mealId)
        return meal
    }

    fun sellMeal(restaurantId:String,mealId:String,price:Float):FoodRestaurant {
        require(price.isFinite() && price>=0f)
        val restaurant=restaurants[restaurantId] ?: error("Restaurant does not exist.")
        require(restaurant.isOpen) { "Restaurant is closed." }
        val meal=meals[mealId] ?: error("Prepared meal does not exist.")
        require(meal.ownerId==restaurantId && meal.safeToEat && !meal.spoiled && meal.freshnessSeconds>0f) { "Only fresh, safe meals prepared by this restaurant can be sold." }
        meals.remove(mealId)
        val next=restaurant.copy(cash=restaurant.cash+price,reputation=(restaurant.reputation+(meal.quality-0.65f)*0.04f).coerceIn(0f,1f))
        restaurants[restaurantId]=next
        return next
    }

    fun advance(deltaSeconds:Float) {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..3600f)
        elapsedSeconds+=deltaSeconds.toDouble()
        lots.values.toList().forEach { lot ->
            val remaining=(lot.freshnessSeconds-deltaSeconds).coerceAtLeast(0f)
            lots[lot.lotId]=lot.copy(freshnessSeconds=remaining,quality=if(remaining<=0f) 0f else lot.quality,spoiled=remaining<=0f)
        }
        meals.values.toList().forEach { meal ->
            val remaining=(meal.freshnessSeconds-deltaSeconds).coerceAtLeast(0f)
            meals[meal.mealId]=meal.copy(freshnessSeconds=remaining,quality=if(remaining<=0f) 0f else meal.quality,spoiled=remaining<=0f)
        }
    }

    fun snapshot()=FoodServiceSnapshot(recipes.values.toList(),ingredientDefinitions.values.toList(),lots.values.toList(),meals.values.toList(),restaurants.values.toList(),elapsedSeconds)

    private fun consumeLots(ownerId:String,itemId:String,quantity:Int):List<FoodIngredientLot> {
        require(quantity>0)
        var remaining=quantity
        val used=mutableListOf<FoodIngredientLot>()
        lots.values.filter { it.lotId.startsWith(ownerId+"|") && it.itemId==itemId && !it.spoiled && it.freshnessSeconds>0f }.sortedBy { it.freshnessSeconds }.toList().forEach { lot ->
            if(remaining<=0) return@forEach
            val take=min(remaining,lot.quantity)
            used+=lot.copy(quantity=take)
            if(take==lot.quantity) lots.remove(lot.lotId) else lots[lot.lotId]=lot.copy(quantity=lot.quantity-take)
            remaining-=take
        }
        require(remaining==0) { "Not enough fresh ingredients." }
        return used
    }
}
