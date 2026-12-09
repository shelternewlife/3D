package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class ConsumableKind { FOOD, DRINK, INGREDIENT }

@Serializable
data class MarketProduct(
    val id: String,
    val name: String,
    val kind: ConsumableKind,
    val unitPrice: Double,
    val nutrition: Float = 0f,
    val hydration: Float = 0f,
    val ingredients: Map<String, Int> = emptyMap()
) {
    init {
        require(id.isNotBlank() && id.length <= 80 && name.isNotBlank() && name.length <= 120)
        require(unitPrice.isFinite() && unitPrice >= 0.0)
        require(nutrition.isFinite() && nutrition >= 0f && hydration.isFinite() && hydration >= 0f)
        require(ingredients.all { it.key.isNotBlank() && it.value > 0 })
        when (kind) {
            ConsumableKind.FOOD -> require(nutrition > 0f)
            ConsumableKind.DRINK -> require(hydration > 0f)
            ConsumableKind.INGREDIENT -> require(nutrition == 0f && hydration == 0f)
        }
    }
}

@Serializable
data class MarketStock(val productId: String, val quantity: Int) {
    init { require(productId.isNotBlank() && quantity >= 0) }
}

@Serializable
data class FoodShop(
    val id: String,
    val name: String,
    val sceneObjectId: String,
    val stock: List<MarketStock>,
    val priceMultiplier: Double = 1.0
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && sceneObjectId.isNotBlank())
        require(stock.map { it.productId }.distinct().size == stock.size)
        require(priceMultiplier.isFinite() && priceMultiplier > 0.0)
    }
}

@Serializable
data class CookingRecipe(
    val id: String,
    val name: String,
    val ingredients: Map<String, Int>,
    val outputProductId: String,
    val outputQuantity: Int = 1
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && ingredients.isNotEmpty())
        require(ingredients.all { it.key.isNotBlank() && it.value > 0 })
        require(outputProductId.isNotBlank() && outputQuantity > 0)
    }
}

@Serializable
data class FoodInventory(val characterId: String, val items: Map<String, Int> = emptyMap()) {
    init {
        require(characterId.isNotBlank() && items.all { it.key.isNotBlank() && it.value > 0 })
    }
}

@Serializable
data class FoodWallet(val characterId: String, val balance: Double = 0.0, val lifetimeSpent: Double = 0.0) {
    init {
        require(characterId.isNotBlank() && balance.isFinite() && balance >= 0.0)
        require(lifetimeSpent.isFinite() && lifetimeSpent >= 0.0)
    }
}

@Serializable
data class FoodTransaction(
    val id: Long,
    val characterId: String,
    val shopId: String,
    val productId: String,
    val quantity: Int,
    val totalPrice: Double
)

@Serializable
data class FoodCommerceSnapshot(
    val products: List<MarketProduct> = emptyList(),
    val shops: List<FoodShop> = emptyList(),
    val recipes: List<CookingRecipe> = emptyList(),
    val inventories: List<FoodInventory> = emptyList(),
    val wallets: List<FoodWallet> = emptyList(),
    val transactions: List<FoodTransaction> = emptyList(),
    val nextTransactionId: Long = 1L
) {
    init {
        require(products.map { it.id }.distinct().size == products.size)
        require(shops.map { it.id }.distinct().size == shops.size)
        require(recipes.map { it.id }.distinct().size == recipes.size)
        require(inventories.map { it.characterId }.distinct().size == inventories.size)
        require(wallets.map { it.characterId }.distinct().size == wallets.size)
        require(nextTransactionId > 0L)
    }
}

data class FoodActionResult(
    val inventory: FoodInventory?,
    val wallet: FoodWallet?,
    val survival: SurvivalNeedsUpdate? = null,
    val transaction: FoodTransaction? = null,
    val message: String
)

/** Real cooking, consumption, shop stock, purchases and per-character inventory/economy. */
class FoodCommerceSystem(initial: FoodCommerceSnapshot = FoodCommerceSnapshot()) {
    private val products = linkedMapOf<String, MarketProduct>().apply { initial.products.forEach { put(it.id, it) } }
    private val shops = linkedMapOf<String, FoodShop>().apply { initial.shops.forEach { put(it.id, it) } }
    private val recipes = linkedMapOf<String, CookingRecipe>().apply { initial.recipes.forEach { put(it.id, it) } }
    private val inventories = linkedMapOf<String, FoodInventory>().apply { initial.inventories.forEach { put(it.characterId, it) } }
    private val wallets = linkedMapOf<String, FoodWallet>().apply { initial.wallets.forEach { put(it.characterId, it) } }
    private val transactions = initial.transactions.toMutableList()
    private var nextTransactionId = initial.nextTransactionId

    fun defineProduct(product: MarketProduct) {
        require(product.id !in products) { "Product already exists." }
        products[product.id] = product
    }
    fun defineRecipe(recipe: CookingRecipe) {
        require(recipe.id !in recipes) { "Recipe already exists." }
        require(products[recipe.outputProductId]?.kind == ConsumableKind.FOOD) { "Recipe output must be a defined food product." }
        require(recipe.ingredients.keys.all { products[it]?.kind == ConsumableKind.INGREDIENT }) { "Recipe ingredients must be defined ingredients." }
        recipes[recipe.id] = recipe
    }
    fun registerShop(scene: GameObjectScene, id: String, name: String, sceneObjectId: String,
        stock: Map<String, Int>, priceMultiplier: Double = 1.0): FoodShop {
        val shopObject = scene.find(sceneObjectId) ?: error("Shop scene object does not exist.")
        require(shopObject.active && stock.isNotEmpty() && stock.all { products.containsKey(it.key) && it.value >= 0 })
        require(id !in shops && name.isNotBlank() && priceMultiplier.isFinite() && priceMultiplier > 0.0)
        val shop = FoodShop(id, name, sceneObjectId, stock.map { MarketStock(it.key, it.value) }, priceMultiplier)
        shops[id] = shop
        return shop
    }
    fun setWallet(characterId: String, balance: Double): FoodWallet {
        require(balance.isFinite() && balance >= 0.0)
        val wallet = (wallets[characterId] ?: FoodWallet(characterId)).copy(balance = balance)
        wallets[characterId] = wallet
        return wallet
    }
    fun inventory(characterId: String): FoodInventory = inventories[characterId] ?: FoodInventory(characterId)
    fun wallet(characterId: String): FoodWallet = wallets[characterId] ?: FoodWallet(characterId)
    fun product(productId: String): MarketProduct? = products[productId]
    fun shop(shopId: String): FoodShop? = shops[shopId]
    fun recipes(): List<CookingRecipe> = recipes.values.toList()

    fun buy(scene: GameObjectScene, characterId: String, shopId: String, productId: String,
        quantity: Int, interactionRadius: Float = 4f): FoodActionResult {
        val character = requireCharacter(scene, characterId)
        val shop = shops[shopId] ?: error("Shop does not exist.")
        val shopObject = scene.find(shop.sceneObjectId) ?: error("Shop object is missing.")
        require(shopObject.active && interactionRadius.isFinite() && interactionRadius > 0f)
        require(distanceSquared(character.transform.position, shopObject.transform.position) <= interactionRadius * interactionRadius) {
            "Character must be near the shop to buy."
        }
        require(quantity in 1..10000)
        val product = products[productId] ?: error("Product does not exist.")
        val stock = shop.stock.firstOrNull { it.productId == productId } ?: error("Shop does not sell this product.")
        require(stock.quantity >= quantity) { "Insufficient shop stock." }
        val total = product.unitPrice * shop.priceMultiplier * quantity
        require(total.isFinite())
        val oldWallet = wallet(characterId)
        require(oldWallet.balance >= total) { "Insufficient funds." }
        val oldInventory = inventory(characterId)
        val nextWallet = oldWallet.copy(balance = oldWallet.balance - total, lifetimeSpent = oldWallet.lifetimeSpent + total)
        val nextInventory = oldInventory.copy(items = oldInventory.items + (productId to ((oldInventory.items[productId] ?: 0) + quantity)))
        val nextShop = shop.copy(stock = shop.stock.map { if (it.productId == productId) it.copy(quantity = it.quantity - quantity) else it })
        val transaction = FoodTransaction(nextTransactionId++, characterId, shopId, productId, quantity, total)
        wallets[characterId] = nextWallet
        inventories[characterId] = nextInventory
        shops[shopId] = nextShop
        transactions += transaction
        return FoodActionResult(nextInventory, nextWallet, transaction = transaction, message = "Purchase completed.")
    }

    fun consume(characterId: String, productId: String, quantity: Int, survival: SurvivalNeedsState): FoodActionResult {
        require(quantity in 1..10000 && survival.characterId == characterId && survival.alive)
        val product = products[productId] ?: error("Product does not exist.")
        require(product.kind != ConsumableKind.INGREDIENT) { "Raw ingredients must be cooked before consumption." }
        val old = inventory(characterId)
        require((old.items[productId] ?: 0) >= quantity) { "Not enough items in inventory." }
        var state = survival
        repeat(quantity) {
            state = when (product.kind) {
                ConsumableKind.FOOD -> SurvivalNeedsSystem.eat(state, product.nutrition).state
                ConsumableKind.DRINK -> SurvivalNeedsSystem.drink(state, product.hydration).state
                ConsumableKind.INGREDIENT -> error("Ingredients cannot be consumed directly.")
            }
        }
        val remaining = old.items.getValue(productId) - quantity
        val items = if (remaining == 0) old.items - productId else old.items + (productId to remaining)
        val next = old.copy(items = items)
        inventories[characterId] = next
        val event = if (product.kind == ConsumableKind.FOOD) "Food consumed." else "Drink consumed."
        return FoodActionResult(next, wallet(characterId), SurvivalNeedsUpdate(state,
            listOf(SurvivalNeedsEvent(if (product.kind == ConsumableKind.FOOD) "ATE" else "DRANK", characterId,
                if (product.kind == ConsumableKind.FOOD) state.hunger else state.thirst, event))), message = event)
    }

    fun cook(scene: GameObjectScene, characterId: String, cookingStationObjectId: String, recipeId: String,
        survival: SurvivalNeedsState, interactionRadius: Float = 3f): FoodActionResult {
        val character = requireCharacter(scene, characterId)
        require(survival.characterId == characterId && survival.alive)
        val station = scene.find(cookingStationObjectId) ?: error("Cooking station does not exist.")
        require(station.active && interactionRadius.isFinite() && interactionRadius > 0f)
        require(distanceSquared(character.transform.position, station.transform.position) <= interactionRadius * interactionRadius) {
            "Character must be near the cooking station."
        }
        val recipe = recipes[recipeId] ?: error("Recipe does not exist.")
        val old = inventory(characterId)
        recipe.ingredients.forEach { (id, amount) ->
            require((old.items[id] ?: 0) >= amount) { "Missing ingredient: $id." }
        }
        val items = old.items.toMutableMap()
        recipe.ingredients.forEach { (id, amount) ->
            val remaining = items.getValue(id) - amount
            if (remaining == 0) items.remove(id) else items[id] = remaining
        }
        items[recipe.outputProductId] = (items[recipe.outputProductId] ?: 0) + recipe.outputQuantity
        val next = old.copy(items = items)
        inventories[characterId] = next
        return FoodActionResult(next, wallet(characterId), message = "Cooking completed: ${recipe.name}.")
    }

    fun restock(shopId: String, productId: String, quantity: Int) {
        require(quantity > 0)
        val shop = shops[shopId] ?: error("Shop does not exist.")
        require(productId in products)
        val current = shop.stock.firstOrNull { it.productId == productId }
        val stock = if (current == null) shop.stock + MarketStock(productId, quantity)
            else shop.stock.map { if (it.productId == productId) it.copy(quantity = it.quantity + quantity) else it }
        shops[shopId] = shop.copy(stock = stock)
    }

    fun snapshot(): FoodCommerceSnapshot = FoodCommerceSnapshot(products.values.toList(), shops.values.toList(),
        recipes.values.toList(), inventories.values.toList(), wallets.values.toList(), transactions.toList(), nextTransactionId)

    private fun requireCharacter(scene: GameObjectScene, id: String): GameObject {
        val character = scene.find(id) ?: error("Character does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        return character
    }
    private fun distanceSquared(a: Float3, b: Float3): Float {
        val x = a.x - b.x; val y = a.y - b.y; val z = a.z - b.z
        return x * x + y * y + z * z
    }
}
