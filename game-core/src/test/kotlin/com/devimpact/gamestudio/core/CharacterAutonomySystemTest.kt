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

    @Test fun unemployedResidentFindsAndAcceptsAvailableEntryLevelWork() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Worker").also{it.character=CharacterComponent()}
        val worksite=scene.create(GameObjectType.CUBE,"Workshop")
        val employment=EmploymentSystem()
        employment.defineJob(JobDefinition("workshop-job","Workshop Worker","Entry-level work",12f,
            worksiteObjectId=worksite.id,workRadius=5f))
        val autonomy=CharacterAutonomySystem()
        autonomy.register(scene,resident.id)
        val movement=PopulationMovementSystem(scene)
        val update=autonomy.advance(scene,movement,FoodCommerceSystem(),HousingSystem(),employment,
            SocialRelationshipSystem(),0.5f,WorkDay.MONDAY,10f)

        val employee=employment.employee(resident.id)
        assertNotNull(employee)
        assertEquals("workshop-job",employee!!.jobId)
        assertTrue(employee.clockedIn)
        assertTrue(employee.totalWorkedSeconds>0.0)
        assertTrue(update.events.any{it.type=="JOB_ACCEPTED"})
        assertTrue(update.events.any{it.type=="CLOCKED_IN"})
    }

    @Test fun residentInitiatesConversationAndCreatesPersistentRelationship() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Resident").also{it.character=CharacterComponent()}
        val neighbor=scene.create(GameObjectType.CHARACTER,"Neighbor").also{it.character=CharacterComponent()}
        val autonomy=CharacterAutonomySystem()
        autonomy.register(scene,resident.id)
        val social=SocialRelationshipSystem()
        val movement=PopulationMovementSystem(scene)
        val update=autonomy.advance(scene,movement,FoodCommerceSystem(),HousingSystem(),EmploymentSystem(),
            social,0.25f,WorkDay.MONDAY,12f)

        val bond=social.relationship(resident.id,neighbor.id)
        assertNotNull(bond)
        assertEquals(2f,bond!!.friendship,0.001f)
        assertEquals(1,bond.interactions)
        assertTrue(update.events.any{it.type=="SOCIAL_INTERACTION"})
        assertTrue(update.events.any{it.type=="INTERACTION_RECORDED"})
    }

    @Test fun tiredResidentWalksToChairAndStartsResting() {
        val scene=GameObjectScene()
        val resident=scene.create(GameObjectType.CHARACTER,"Resident").also{it.character=CharacterComponent()}
        val housing=HousingSystem()
        val home=housing.createHome(scene,resident.id,"Resident Home")
        housing.addFurniture(scene,home.id,HomeFurnitureKind.CHAIR,Float3())
        val autonomy=CharacterAutonomySystem()
        val needs=SurvivalNeedsSystem.create(scene,resident.id).copy(fatigue=90f,sleepiness=20f)
        autonomy.register(scene,resident.id,survival=needs)
        val movement=PopulationMovementSystem(scene)
        val update=autonomy.advance(scene,movement,FoodCommerceSystem(),housing,EmploymentSystem(),
            SocialRelationshipSystem(),0.25f,WorkDay.MONDAY,12f)

        assertTrue(autonomy.state(resident.id)!!.survival.resting)
        assertTrue(update.events.any{it.type=="NEED_ACTION_STARTED" || it.type=="REST_STARTED"})
    }
}
