package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CharacterLifeCycleSystemTest {
    private fun sceneWith(vararg names: String): Pair<GameObjectScene, List<GameObject>> {
        val scene = GameObjectScene()
        return scene to names.map { scene.create(GameObjectType.CHARACTER, it) }
    }

    @Test fun ageAdvancesAndEmitsLifeStageTransitions() {
        val (scene, people) = sceneWith("A")
        val system = CharacterLifeCycleSystem()
        val initial = system.create(scene, people[0].id, ageYears = 17.9f)
        val update = system.advance(scene, people[0].id, 31557600.0 * 0.2)
        assertEquals(CharacterLifeStage.ADULT, update.state.stage)
        assertEquals("LIFE_STAGE_CHANGED", update.events.single().type)
        assertTrue(update.state.ageYears > initial.ageYears)
    }

    @Test fun infantChildTeenAdultAndElderStagesAreDistinct() {
        val (scene, people) = sceneWith("infant", "child", "teen", "adult", "elder")
        val system = CharacterLifeCycleSystem()
        val ages = listOf(0.1f, 8f, 15f, 30f, 70f)
        val expected = listOf(CharacterLifeStage.INFANT, CharacterLifeStage.CHILD, CharacterLifeStage.TEENAGER,
            CharacterLifeStage.ADULT, CharacterLifeStage.ELDER)
        people.zip(ages).forEach { (person, age) ->
            assertEquals(expected[ages.indexOf(age)], system.create(scene, person.id, ageYears = age).stage)
        }
    }

    @Test fun agingRateCanPauseOrAccelerateAge() {
        val (scene, people) = sceneWith("paused", "fast")
        val system = CharacterLifeCycleSystem()
        system.create(scene, people[0].id, ageYears = 20f, agingRate = 0f)
        system.create(scene, people[1].id, ageYears = 20f, agingRate = 4f)
        val paused = system.advance(scene, people[0].id, 31557600.0).state
        val fast = system.advance(scene, people[1].id, 31557600.0).state
        assertEquals(20f, paused.ageYears, 0.0001f)
        assertEquals(24f, fast.ageYears, 0.0001f)
    }

    @Test fun lifeExpectancyTriggersDeathAndStopsFurtherAging() {
        val (scene, people) = sceneWith("elder")
        val system = CharacterLifeCycleSystem()
        system.create(scene, people[0].id, ageYears = 79f, lifeExpectancyYears = 80f)
        val update = system.advance(scene, people[0].id, 2.0 * 31557600.0)
        assertFalse(update.state.alive)
        assertEquals(CharacterLifeStage.DECEASED, update.state.stage)
        assertEquals("DIED_OF_OLD_AGE", update.events.single().type)
        assertTrue(system.advance(scene, people[0].id, 31557600.0).events.isEmpty())
    }

    @Test fun ageEffectsChangeMovementStaminaRecoveryAndBodyScale() {
        val (scene, people) = sceneWith("young", "elder")
        val system = CharacterLifeCycleSystem()
        val young = system.create(scene, people[0].id, ageYears = 25f)
        val elder = system.create(scene, people[1].id, ageYears = 90f)
        assertTrue(system.effects(young).movementSpeedMultiplier > system.effects(elder).movementSpeedMultiplier)
        assertTrue(system.effects(young).bodyHeightMultiplier >= system.effects(elder).bodyHeightMultiplier)
        assertTrue(system.effects(elder).staminaMultiplier < 1f)
    }

    @Test fun parentChildRegistrationUsesExistingSocialRelationshipSystem() {
        val (scene, people) = sceneWith("parent", "child")
        val life = CharacterLifeCycleSystem()
        life.create(scene, people[0].id, ageYears = 35f)
        life.create(scene, people[1].id, ageYears = 8f)
        val bond = life.registerParentChild(scene, SocialRelationshipSystem(), people[0].id, people[1].id)
        assertEquals(FamilyRelation.PARENT, bond.familyRelation)
    }

    @Test fun snapshotRestoresAllLifeStates() {
        val (scene, people) = sceneWith("one")
        val system = CharacterLifeCycleSystem()
        system.create(scene, people[0].id, ageYears = 42f, lifeExpectancyYears = 91f, agingRate = 1.5f)
        val encoded = Json.encodeToString(LifeStageSnapshot.serializer(), system.snapshot())
        val restored = CharacterLifeCycleSystem(Json.decodeFromString(encoded))
        assertEquals(system.state(people[0].id), restored.state(people[0].id))
    }
}
