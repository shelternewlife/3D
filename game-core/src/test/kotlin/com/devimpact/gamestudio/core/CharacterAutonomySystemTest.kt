package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CharacterAutonomySystemTest {
    @Test fun hungryResidentChoosesNearestShopBuysAndConsumesFood() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Resident").also{it.character=CharacterComponent()}
        val shopObject=scene.create(GameObjectType.CUBE,"Food Shop")
        val food=FoodCommerceSystem()
        food.defineProduct(MarketProduct("bread","Bread",ConsumableKind.FOOD,2.0,nutrition=28f))
        food.registerShop(scene,"market","Market",shopObject.id,mapOf("bread" to 4))
        food.setWallet(resident.id,20.0)
        val autonomy=CharacterAutonomySystem()
        val initial=SurvivalNeedsSystem.create(scene,resident.id).copy(hunger=8f,thirst=80f)
        autonomy.register(scene,resident.id,survival=initial)
        val movement=PopulationMovementSystem(scene)
        movement.registerResident(resident.id)
        val update=autonomy.advance(scene,movement,food,HousingSystem(),EmploymentSystem(),
            SocialRelationshipSystem(),0.25f,WorkDay.MONDAY,12f)

        val state=autonomy.state(resident.id)!!
        assertEquals(CharacterGoal.IDLE,state.goal)
        assertTrue(state.survival.hunger>8f)
        assertEquals(0,food.inventory(resident.id).items["bread"]?:0)
        assertEquals(18.0,food.wallet(resident.id).balance,0.0001)
        assertTrue(update.events.any{it.type=="NEED_SATISFIED" && it.goal==CharacterGoal.SEEK_FOOD})
    }

    @Test fun residentConsumesFoodAlreadyInInventoryWithoutNeedingShopOrMoney() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Resident").also{it.character=CharacterComponent()}
        val food=FoodCommerceSystem()
        food.defineProduct(MarketProduct("apple","Apple",ConsumableKind.FOOD,1.0,nutrition=18f))
        val autonomy=CharacterAutonomySystem()
        val initial=SurvivalNeedsSystem.create(scene,resident.id).copy(hunger=12f)
        autonomy.register(scene,resident.id,survival=initial)
        val movement=PopulationMovementSystem(scene)
        movement.registerResident(resident.id)
        // Seed a legitimate inventory transaction by purchasing before the resident's needs become urgent.
        val shopObject=scene.create(GameObjectType.CUBE,"Shop")
        food.registerShop(scene,"shop","Shop",shopObject.id,mapOf("apple" to 1))
        food.setWallet(resident.id,2.0)
        food.buy(scene,resident.id,"shop","apple",1)
        val depleted=autonomy.state(resident.id)!!.copy(survival=initial.copy(hunger=12f))
        val restored=CharacterAutonomySystem(CharacterAutonomySnapshot(listOf(depleted)))
        val update=restored.advance(scene,movement,food,HousingSystem(),EmploymentSystem(),
            SocialRelationshipSystem(),0.25f,WorkDay.MONDAY,12f)
        assertTrue(restored.state(resident.id)!!.survival.hunger>12f)
        assertEquals(0,food.inventory(resident.id).items["apple"]?:0)
        assertTrue(update.events.any{it.type=="NEED_SATISFIED"})
    }

    @Test fun characterDecisionStateSurvivesSnapshotRestore() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Resident").also{it.character=CharacterComponent()}
        val system=CharacterAutonomySystem()
        system.register(scene,resident.id)
        val restored=CharacterAutonomySystem(system.snapshot())
        assertEquals(system.state(resident.id),restored.state(resident.id))
    }
}
