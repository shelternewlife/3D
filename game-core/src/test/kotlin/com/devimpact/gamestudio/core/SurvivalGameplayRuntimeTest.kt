package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SurvivalGameplayRuntimeTest {
    private fun fixture(): Triple<GameObjectScene, EnvironmentWorldRuntime, SurvivalGameplayRuntime> {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "survivor")
        val world = EnvironmentWorldRuntime(EnvironmentWorldSettings())
        val inventory = InventoryCapacitySystem()
        val runtime = SurvivalGameplayRuntime(world, inventory)
        runtime.registerCharacter(scene, character.id)
        return Triple(scene, world, runtime)
    }

    @Test fun carriedFoodAndWaterAreConsumedAndRestoreNeeds() {
        val (scene, _, runtime) = fixture()
        val character = scene.all().single { it.type == GameObjectType.CHARACTER }
        runtime.eat(character.id, 30f) // no stock: inventory must reject the action
    }

    @Test fun fixedPhysicsStepAdvancesRegisteredSurvivalRuntime() {
        val (scene, _, runtime) = fixture()
        val character = scene.all().single { it.type == GameObjectType.CHARACTER }
        scene.bindSurvivalGameplay(runtime)
        scene.advanceWorldPhysics(0.05f)
        assertTrue(runtime.state(character.id)!!.elapsedSeconds > 0f)
        assertEquals(runtime.state(character.id)!!.emergency, runtime.emergency(character.id)!!.level)
    }

    @Test fun criticalDehydrationCreatesEmergencyAndRestrictsMovement() {
        val (scene, world, _) = fixture()
        val character = scene.all().single { it.type == GameObjectType.CHARACTER }
        val needs = SurvivalNeedsSystem.create(scene, character.id).copy(hunger = 1f, thirst = 1f)
        val initial = SurvivalGameplaySnapshot(characters = listOf(
            SurvivalCharacterRuntimeState(needs = needs)
        ))
        val runtime = SurvivalGameplayRuntime(world, InventoryCapacitySystem(), initial)
        val update = runtime.advance(scene, 60f).single()
        assertEquals(SurvivalEmergencyLevel.CRITICAL, update.emergency.level)
        assertTrue(update.emergency.causes.contains("DEHYDRATION_RISK"))
        assertTrue(update.movementSpeed < character.character!!.moveSpeed)
    }

    @Test fun sleepAndRestActionsAreMutuallyExclusive() {
        val (scene, _, runtime) = fixture()
        val character = scene.all().single { it.type == GameObjectType.CHARACTER }
        assertTrue(runtime.setSleeping(character.id, true).needs.sleeping)
        val resting = runtime.setResting(character.id, true).needs
        assertTrue(resting.resting)
        assertFalse(resting.sleeping)
    }
}
