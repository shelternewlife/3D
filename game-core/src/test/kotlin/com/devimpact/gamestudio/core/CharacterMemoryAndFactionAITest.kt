package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CharacterMemoryAndFactionAITest {
    @Test fun memoryLearnsFromSuccessfulActionsAndSurvivesRestore() {
        val memory = CharacterMemorySystem()
        memory.observe(CharacterDecisionEvent("resident", "GOAL_SELECTED", CharacterGoal.SOCIALIZE))
        memory.observe(CharacterDecisionEvent("resident", "SOCIAL_INTERACTION", CharacterGoal.SOCIALIZE, "neighbor"))
        memory.observe(CharacterDecisionEvent("resident", "SOCIAL_INTERACTION", CharacterGoal.SOCIALIZE, "neighbor"))
        assertTrue(memory.learnedUtility("resident", CharacterGoal.SOCIALIZE) > 0f)
        assertEquals("SOCIAL_INTERACTION", memory.recall("resident", 1).first().eventType)
        val restored = CharacterMemorySystem(memory.snapshot())
        assertEquals(memory.recall("resident"), restored.recall("resident"))
        assertEquals(memory.learnedUtility("resident", CharacterGoal.SOCIALIZE),
            restored.learnedUtility("resident", CharacterGoal.SOCIALIZE), 0.0001f)
    }

    @Test fun memoryCapacityIsBoundedPerCharacter() {
        val memory = CharacterMemorySystem(CharacterMemorySnapshot(capacityPerCharacter = 8))
        repeat(20) { index -> memory.remember("resident", "EVENT_$index", CharacterGoal.WANDER, detail = "experience $index") }
        assertEquals(8, memory.recall("resident", 8).size)
        assertEquals("EVENT_19", memory.recall("resident", 1).first().eventType)
    }

    @Test fun autonomyFeedsRealFoodOutcomeIntoPersistentMemory() {
        val scene = GameObjectScene()
        val resident = scene.create(GameObjectType.CHARACTER, "Resident").also { it.character = CharacterComponent() }
        val shopObject = scene.create(GameObjectType.CUBE, "Food Shop")
        val food = FoodCommerceSystem()
        food.defineProduct(MarketProduct("bread", "Bread", ConsumableKind.FOOD, 2.0, nutrition = 28f))
        food.registerShop(scene, "market", "Market", shopObject.id, mapOf("bread" to 4))
        food.setWallet(resident.id, 20.0)
        val autonomy = CharacterAutonomySystem()
        val needs = SurvivalNeedsSystem.create(scene, resident.id).copy(hunger = 8f, thirst = 80f)
        autonomy.register(scene, resident.id, survival = needs)
        val memory = CharacterMemorySystem()
        val movement = PopulationMovementSystem(scene)
        autonomy.advance(scene, movement, food, HousingSystem(), EmploymentSystem(), SocialRelationshipSystem(),
            0.25f, WorkDay.MONDAY, 12f, memory = memory)

        assertTrue(memory.recall(resident.id).any { it.eventType == "NEED_SATISFIED" })
        assertTrue(memory.learnedUtility(resident.id, CharacterGoal.SEEK_FOOD) > 0f)
    }

    @Test fun civilianEvacuatesFromHostileFactionAndReturnsToSafeState() {
        val scene = GameObjectScene()
        val civilian = scene.create(GameObjectType.CHARACTER, "Civilian").also { it.character = CharacterComponent() }
        val enemy = scene.create(GameObjectType.CHARACTER, "Hostile").also {
            it.character = CharacterComponent()
            it.transform = it.transform.copy(position = Float3(5f, 0f, 0f))
        }
        val teams = TeamSystem()
        teams.createTeam("civilians", "Civilians")
        teams.createTeam("raiders", "Raiders")
        teams.assign(scene, civilian.id, "civilians")
        teams.assign(scene, enemy.id, "raiders")
        teams.setRelation("civilians", "raiders", TeamRelation.HOSTILE)
        val movement = PopulationMovementSystem(scene)
        val ai = CharacterFactionAISystem()
        ai.registerCivilian(scene, civilian.id, panicRadius = 20f, fleeDistance = 25f)
        val update = ai.advance(scene, teams, movement, 0.25f)

        assertTrue(ai.state(civilian.id)!!.fleeing)
        assertEquals(1, update.civiliansEvacuating)
        assertTrue(update.events.any { it.startsWith("CIVILIAN_EVACUATING:") })
        val destination = movement.agents().first { it.objectId == civilian.id }.destination
        assertNotNull(destination)
        assertTrue(destination!!.x < civilian.transform.position.x)

        enemy.transform = enemy.transform.copy(position = Float3(500f, 0f, 0f))
        ai.advance(scene, teams, movement, 2f)
        ai.advance(scene, teams, movement, 2f)
        assertFalse(ai.state(civilian.id)!!.fleeing)
    }
}
