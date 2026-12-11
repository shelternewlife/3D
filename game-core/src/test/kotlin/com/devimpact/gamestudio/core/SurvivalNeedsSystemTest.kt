package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SurvivalNeedsSystemTest {
    private fun character(): Pair<GameObjectScene, GameObject> {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "survivor")
        return scene to character
    }

    @Test fun needsDecreaseWithElapsedGameTime() {
        val (scene, character) = character()
        val initial = SurvivalNeedsSystem.create(scene, character.id)
        val result = SurvivalNeedsSystem.update(scene, initial, 3600f)
        assertEquals(96f, result.state.hunger, 0.001f)
        assertEquals(94f, result.state.thirst, 0.001f)
        assertEquals(3f, result.state.sleepiness, 0.001f)
        assertEquals(0f, result.state.fatigue, 0.001f)
    }

    @Test fun foodAndWaterRestoreTheirOwnNeedsAndClampAtMaximum() {
        val (scene, character) = character()
        val depleted = SurvivalNeedsSystem.update(scene, SurvivalNeedsSystem.create(scene, character.id), 3600f).state
        val fed = SurvivalNeedsSystem.eat(depleted, 50f).state
        val hydrated = SurvivalNeedsSystem.drink(fed, 60f).state
        assertEquals(100f, hydrated.hunger, 0.001f)
        assertEquals(100f, hydrated.thirst, 0.001f)
    }

    @Test fun sleepingReducesSleepinessAndFatigueWhileRestingRecoversFatigue() {
        val (scene, character) = character()
        val initial = SurvivalNeedsSystem.create(scene, character.id).copy(sleepiness = 80f, fatigue = 70f)
        val sleeping = SurvivalNeedsSystem.setSleeping(initial, true).state
        val afterSleep = SurvivalNeedsSystem.update(scene, sleeping, 3600f).state
        assertEquals(62f, afterSleep.sleepiness, 0.001f)
        assertEquals(0f, afterSleep.fatigue, 0.001f)
        val resting = SurvivalNeedsSystem.setResting(initial, true).state
        val afterRest = SurvivalNeedsSystem.update(scene, resting, 60f).state
        assertEquals(65f, afterRest.fatigue, 0.001f)
    }

    @Test fun movementRaisesFatigueAndNeedsAffectMovementAndSprint() {
        val (scene, character) = character()
        val initial = SurvivalNeedsSystem.create(scene, character.id)
        character.transform = character.transform.copy(position = Float3(5f, 0f, 0f))
        val moved = SurvivalNeedsSystem.update(scene, initial, 1f).state
        assertTrue(moved.fatigue > initial.fatigue)
        val exhausted = moved.copy(fatigue = 100f, sleepiness = 100f, hunger = 0f, thirst = 0f)
        assertFalse(SurvivalNeedsSystem.effects(exhausted).sprintAllowed)
        assertTrue(SurvivalNeedsSystem.effectiveMoveSpeed(5f, exhausted) < 5f)
    }

    @Test fun starvationAndDehydrationCauseDamageAndDeathEvent() {
        val (scene, character) = character()
        val critical = SurvivalNeedsSystem.create(scene, character.id).copy(hunger = 0f, thirst = 0f, health = 0.001f)
        val result = SurvivalNeedsSystem.update(scene, critical, 1f)
        assertEquals(0f, result.state.health, 0.0001f)
        assertTrue(result.events.any { it.type == "SURVIVAL_DEATH" })
        assertFalse(result.state.alive)
    }

    @Test fun invalidDeltaAndInvalidConsumablesAreRejected() {
        val (scene, character) = character()
        val state = SurvivalNeedsSystem.create(scene, character.id)
        assertNotNull(runCatching { SurvivalNeedsSystem.update(scene, state, -1f) }.exceptionOrNull())
        assertNotNull(runCatching { SurvivalNeedsSystem.eat(state, 0f) }.exceptionOrNull())
        assertNotNull(runCatching { SurvivalNeedsSystem.drink(state, Float.NaN) }.exceptionOrNull())
    }
}
