package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class FoodServiceSystemTest {
    @Test fun processingCookingQualityAndSpoilageUseRealInventory() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Fisher")
        val hunting=HuntingGatheringSystem()
        hunting.addItems(character.id,"fish_sardine",2)
        val food=FoodServiceSystem()
        food.registerStandardRecipes()
        assertTrue(food.ingredientDefinitions().any { it.itemId=="fish_fillet" })
        food.processFish(character.id,hunting,"fish_sardine",2)
        food.addIngredient(character.id,"olive_oil",1,0.95f,500f)
        food.addIngredient(character.id,"herbs",1,0.9f,500f)
        val report=food.cook(character.id,"grilled_fish",190f,20f)
        assertTrue(report.foodSafety)
        assertTrue(report.meal.quality>0.5f)
        food.advance(1800f)
        assertTrue(food.preparedMeals(character.id).single().spoiled)
        try { food.consumeMeal(character.id,report.meal.mealId);fail("Spoiled food must not be consumed.") } catch(_:IllegalArgumentException) {}
    }

    @Test fun restaurantMustBeOpenAndSellsOnlyItsOwnSafeMeal() {
        val scene=GameObjectScene()
        val food=FoodServiceSystem()
        food.registerStandardRecipes()
        val restaurant=food.createRestaurant(scene,"harbour-cafe","Harbour Cafe",Float3(2f,0f,1f),"owner")
        food.addIngredient(restaurant.id,"egg",2,1f,600f)
        food.addIngredient(restaurant.id,"milk",1,1f,600f)
        food.addIngredient(restaurant.id,"salt",1,1f,600f)
        val meal=food.cook(restaurant.id,"omelette",165f,15f).meal
        try { food.sellMeal(restaurant.id,meal.mealId,12f);fail("Closed restaurant must not sell.") } catch(_:IllegalArgumentException) {}
        food.setRestaurantOpen(restaurant.id,true)
        val sold=food.sellMeal(restaurant.id,meal.mealId,12f)
        assertEquals(12f,sold.cash,0.001f)
        assertTrue(scene.find(restaurant.sceneObjectId)!=null)
    }

    @Test fun fishingBaitAndWaterWeatherConditionsChangeCatchProgress() {
        val scene=GameObjectScene()
        val fisher=scene.create(GameObjectType.CHARACTER,"Fisher")
        val hunt=HuntingGatheringSystem()
        hunt.registerStandardBaits()
        hunt.addItems(fisher.id,"worm_bait",1)
        val spot=hunt.createFishingSpot(scene,"river",Float3(),"fish",5,8f,0f,FishingLocationKind.RIVER,
            FishingConditions(waterTemperatureC=17f,currentSpeed=0.1f,waterClarity=0.9f,weather=FishingWeather.CLEAR,timeOfDayHour=7f,depthMetres=2f))
        hunt.startFishing(scene,fisher.id,spot.id,"worm_bait")
        hunt.advance(scene,4f)
        val session=hunt.snapshot().fishingSessions.single()
        assertTrue(session.elapsedSeconds>4f)
        assertEquals(0,hunt.inventory(fisher.id).items["worm_bait"]?:0)
    }
}
