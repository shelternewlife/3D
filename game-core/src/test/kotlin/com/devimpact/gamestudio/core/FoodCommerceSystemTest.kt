package com.devimpact.gamestudio.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FoodCommerceSystemTest {
    private data class Fixture(val scene: GameObjectScene, val worker: GameObject, val shopObject: GameObject, val station: GameObject, val system: FoodCommerceSystem)

    private fun fixture(): Fixture {
        val scene = GameObjectScene()
        val worker = scene.create(GameObjectType.CHARACTER, "Customer")
        val shopObject = scene.create(GameObjectType.CUBE, "Grocery Shop")
        val station = scene.create(GameObjectType.CUBE, "Cooking Stove")
        val system = FoodCommerceSystem()
        system.defineProduct(MarketProduct("bread", "Bread", ConsumableKind.FOOD, 2.0, nutrition = 25f))
        system.defineProduct(MarketProduct("water", "Water", ConsumableKind.DRINK, 1.0, hydration = 35f))
        system.defineProduct(MarketProduct("flour", "Flour", ConsumableKind.INGREDIENT, 3.0))
        system.defineProduct(MarketProduct("egg", "Egg", ConsumableKind.INGREDIENT, 1.0))
        system.defineProduct(MarketProduct("omelette", "Omelette", ConsumableKind.FOOD, 0.0, nutrition = 40f))
        system.defineRecipe(CookingRecipe("omelette-recipe", "Omelette", mapOf("egg" to 2), "omelette", 1))
        system.registerShop(scene, "market", "Local Market", shopObject.id,
            mapOf("bread" to 10, "water" to 10, "flour" to 10, "egg" to 10))
        system.setWallet(worker.id, 20.0)
        return Fixture(scene, worker, shopObject, station, system)
    }

    @Test fun purchaseDebitsWalletAddsInventoryAndReducesShopStock() {
        val (scene, worker, _, _, system) = fixture()
        val result = system.buy(scene, worker.id, "market", "bread", 2)
        assertEquals(4.0, result.transaction!!.totalPrice, 0.0001)
        assertEquals(16.0, result.wallet!!.balance, 0.0001)
        assertEquals(2, result.inventory!!.items["bread"])
        assertEquals(8, system.shop("market")!!.stock.first { it.productId == "bread" }.quantity)
        assertEquals(1, system.snapshot().transactions.size)
    }

    @Test fun shoppingRequiresProximityStockAndSufficientFunds() {
        val (scene, worker, shop, _, system) = fixture()
        worker.transform = worker.transform.copy(position = Float3(100f, 0f, 0f))
        assertNotNull(runCatching { system.buy(scene, worker.id, "market", "bread", 1) }.exceptionOrNull())
        worker.transform = worker.transform.copy(position = Float3())
        assertNotNull(runCatching { system.buy(scene, worker.id, "market", "bread", 11) }.exceptionOrNull())
        system.setWallet(worker.id, 0.0)
        assertNotNull(runCatching { system.buy(scene, worker.id, "market", "bread", 1) }.exceptionOrNull())
    }

    @Test fun foodAndDrinkConsumptionChangesRealSurvivalNeedsAndRemovesItems() {
        val (scene, worker, _, _, system) = fixture()
        system.buy(scene, worker.id, "market", "bread", 1)
        system.buy(scene, worker.id, "market", "water", 1)
        val hungry = SurvivalNeedsSystem.create(scene, worker.id).copy(hunger = 20f, thirst = 15f)
        val ate = system.consume(worker.id, "bread", 1, hungry)
        assertEquals(45f, ate.survival!!.state.hunger, 0.001f)
        val drank = system.consume(worker.id, "water", 1, ate.survival.state)
        assertEquals(50f, drank.survival!!.state.thirst, 0.001f)
        assertTrue(system.inventory(worker.id).items.isEmpty())
    }

    @Test fun cookingConsumesIngredientsAndProducesAConsumableMeal() {
        val (scene, worker, _, station, system) = fixture()
        system.buy(scene, worker.id, "market", "egg", 2)
        val result = system.cook(scene, worker.id, station.id, "omelette-recipe", SurvivalNeedsSystem.create(scene, worker.id))
        assertEquals(1, result.inventory!!.items["omelette"])
        assertFalse(result.inventory.items.containsKey("egg"))
        val eaten = system.consume(worker.id, "omelette", 1, SurvivalNeedsSystem.create(scene, worker.id).copy(hunger = 10f))
        assertEquals(50f, eaten.survival!!.state.hunger, 0.001f)
    }

    @Test fun cookingRequiresStationProximityAndAllIngredients() {
        val (scene, worker, _, station, system) = fixture()
        assertNotNull(runCatching {
            system.cook(scene, worker.id, station.id, "omelette-recipe", SurvivalNeedsSystem.create(scene, worker.id))
        }.exceptionOrNull())
        system.buy(scene, worker.id, "market", "egg", 2)
        worker.transform = worker.transform.copy(position = Float3(100f, 0f, 0f))
        assertNotNull(runCatching {
            system.cook(scene, worker.id, station.id, "omelette-recipe", SurvivalNeedsSystem.create(scene, worker.id))
        }.exceptionOrNull())
    }

    @Test fun snapshotRestorePreservesCatalogStockInventoryWalletAndTransactions() {
        val (scene, worker, _, _, system) = fixture()
        system.buy(scene, worker.id, "market", "bread", 2)
        val restored = FoodCommerceSystem(Json.decodeFromString<FoodCommerceSnapshot>(
            Json.encodeToString(FoodCommerceSnapshot.serializer(), system.snapshot())))
        assertEquals(2, restored.inventory(worker.id).items["bread"])
        assertEquals(16.0, restored.wallet(worker.id).balance, 0.0001)
        assertEquals(8, restored.shop("market")!!.stock.first { it.productId == "bread" }.quantity)
        assertEquals(1, restored.snapshot().transactions.size)
    }

    @Test fun restockingAddsProductsToExistingShop() {
        val (_, _, _, _, system) = fixture()
        system.restock("market", "bread", 15)
        assertEquals(25, system.shop("market")!!.stock.first { it.productId == "bread" }.quantity)
    }
}
