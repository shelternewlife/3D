package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class PsychologicalStateSystemTest {
    private fun character(): Pair<GameObjectScene, GameObject> {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "mind")
        return scene to character
    }

    @Test fun threateningEnvironmentRaisesFearAndStressAndEmitsDistress() {
        val (scene, character) = character()
        val initial = PsychologicalStateSystem.create(scene, character.id)
        val result = PsychologicalStateSystem.update(scene, initial, 10f,
            environment = PsychologicalEnvironment(threatLevel = 1f, safety = 0f, painLevel = 0.5f))
        assertTrue(result.state.fear > initial.fear)
        assertTrue(result.state.stress > initial.stress)
        assertTrue(result.events.any { it.type == "DISTRESS_STARTED" })
    }

    @Test fun safetyAndSupportAllowFearAndStressToRecover() {
        val (scene, character) = character()
        val initial = PsychologicalStateSystem.create(scene, character.id).copy(fear = 80f, stress = 90f)
        val result = PsychologicalStateSystem.update(scene, initial, 20f,
            environment = PsychologicalEnvironment(safety = 1f, socialSupport = 1f, comfort = 1f))
        assertTrue(result.state.fear < initial.fear)
        assertTrue(result.state.stress < initial.stress)
    }

    @Test fun positiveEventsImproveHappinessConfidenceAndMorale() {
        val (scene, character) = character()
        val initial = PsychologicalStateSystem.create(scene, character.id)
        val result = PsychologicalStateSystem.applyStimulus(initial,
            PsychologicalStimulus("VICTORY", happinessDelta = 30f, confidenceDelta = 20f, moraleDelta = 15f))
        assertEquals(85f, result.state.happiness, 0.001f)
        assertEquals(70f, result.state.confidence, 0.001f)
        assertEquals(70f, result.state.morale, 0.001f)
        assertTrue(result.events.any { it.type == "STIMULUS_APPLIED" })
    }

    @Test fun unmetSurvivalAndDailyNeedsIncreasePsychologicalPressure() {
        val (scene, character) = character()
        val initial = PsychologicalStateSystem.create(scene, character.id)
        val survival = SurvivalNeedsSystem.create(scene, character.id).copy(hunger = 0f, thirst = 0f)
        val daily = HygieneDailyNeedsSystem.create(character.id).copy(hygiene = 0f, bladder = 100f)
        val result = PsychologicalStateSystem.update(scene, initial, 10f, survival = survival, dailyNeeds = daily)
        assertTrue(result.state.stress > initial.stress)
    }

    @Test fun panicRestrictsSprintAndReducesAccuracy() {
        val state = PsychologicalState("npc", fear = 95f, stress = 96f)
        val effects = PsychologicalStateSystem.effects(state)
        assertFalse(effects.sprintAllowed)
        assertTrue(effects.accuracyMultiplier < 1f)
        assertTrue(effects.decisionDelayMultiplier > 1f)
    }

    @Test fun facialWeightsMapToRealAvailableBlendShapeTargets() {
        val state = PsychologicalState("npc", fear = 90f, stress = 80f)
        val weights = PsychologicalStateSystem.facialWeights(state)
        assertTrue(weights.isNotEmpty())
        assertTrue(weights.keys.all { it in FacialBlendShapes.expressionIds })
        assertTrue(weights.values.all { it in 0f..1f })
    }

    @Test fun angerSadnessAndAnxietyHaveIndependentEnvironmentalDynamics() {
        val (scene, character) = character()
        val initial = PsychologicalStateSystem.create(scene, character.id)
        val result = PsychologicalStateSystem.update(scene, initial, 12f,
            environment = PsychologicalEnvironment(provocation = 1f, frustration = 0.8f, loss = 1f, uncertainty = 1f))
        assertTrue(result.state.anger > 0f)
        assertTrue(result.state.sadness > 0f)
        assertTrue(result.state.anxiety > 0f)
        assertTrue(result.events.any { it.type == "ANGER_HIGH" })
        assertTrue(result.events.any { it.type == "SADNESS_HIGH" })
        assertTrue(result.events.any { it.type == "ANXIETY_HIGH" })
    }

    @Test fun betrayalDamagesTrustAndReassuranceReducesFearAndAnxiety() {
        val initial = PsychologicalState("npc")
        val betrayed = PsychologicalStateSystem.applyStimulus(initial, PsychologicalStimulus.betrayal()).state
        assertTrue(betrayed.anger > initial.anger)
        assertTrue(betrayed.trust < initial.trust)
        val reassured = PsychologicalStateSystem.applyStimulus(
            betrayed.copy(fear = 50f, anxiety = 60f), PsychologicalStimulus.reassurance()).state
        assertTrue(reassured.fear < 50f)
        assertTrue(reassured.anxiety < 60f)
    }

    @Test fun lowMoraleAndEmotionalOverloadAffectGameplay() {
        val state = PsychologicalState("npc", anger = 85f, sadness = 90f, anxiety = 88f, morale = 15f)
        assertTrue(state.emotionallyOverloaded)
        val effects = PsychologicalStateSystem.effects(state)
        assertTrue(effects.decisionDelayMultiplier > 1f)
        assertTrue(effects.socialEngagementMultiplier < 1f)
    }

    @Test fun stateIsSerializableAndInvalidInputsAreRejected() {
        val (scene, character) = character()
        val state = PsychologicalStateSystem.create(scene, character.id)
        val encoded = kotlinx.serialization.json.Json.encodeToString(PsychologicalState.serializer(), state)
        assertEquals(state, kotlinx.serialization.json.Json.decodeFromString(PsychologicalState.serializer(), encoded))
        assertNotNull(runCatching { PsychologicalEnvironment(threatLevel = 2f) }.exceptionOrNull())
        assertNotNull(runCatching { PsychologicalStateSystem.update(scene, state, -1f) }.exceptionOrNull())
    }
}
