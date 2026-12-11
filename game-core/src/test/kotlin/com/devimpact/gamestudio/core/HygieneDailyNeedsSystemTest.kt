package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class HygieneDailyNeedsSystemTest {
    private fun setup(biome: EnvironmentBiome = EnvironmentBiome.GRASSLAND): Triple<GameObjectScene, GameObject, EnvironmentWorldRuntime> {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "survivor")
        return Triple(scene, character, EnvironmentWorldRuntime(EnvironmentWorldSettings(biome = biome)))
    }

    @Test fun hygieneClothingAndToiletNeedsProgressWithGameTime() {
        val (scene, character, world) = setup()
        val initial = HygieneDailyNeedsSystem.create(character.id)
        val result = HygieneDailyNeedsSystem.update(scene, world, initial, 3600f)
        assertEquals(98.4f, result.state.hygiene, 0.001f)
        assertEquals(99.1f, result.state.clothingCleanliness, 0.001f)
        assertEquals(7f, result.state.bladder, 0.001f)
        assertEquals(3.2f, result.state.bowel, 0.001f)
    }

    @Test fun toiletActionRelievesBothNeedsAndMovementPenaltyWorks() {
        val state = HygieneDailyNeedsSystem.create("p").copy(bladder = 90f, bowel = 88f)
        assertTrue(HygieneDailyNeedsSystem.movementSpeedMultiplier(state) < 1f)
        val result = HygieneDailyNeedsSystem.useToilet(state)
        assertEquals(0f, result.state.bladder, 0.001f)
        assertEquals(0f, result.state.bowel, 0.001f)
        assertTrue(result.events.any { it.type == "TOILET_USED" })
    }

    @Test fun washingConsumesWaterAndReducesContamination() {
        val dirty = HygieneDailyNeedsSystem.create("p").copy(hygiene = 10f, contamination = 60f)
        val washed = HygieneDailyNeedsSystem.wash(dirty, 8f).state
        assertEquals(55f, washed.hygiene, 0.001f)
        assertEquals(19.5f, washed.contamination, 0.001f)
        assertTrue(washed.wetness > dirty.wetness)
    }

    @Test fun worldBiomeAndTimeChangeAmbientTemperature() {
        val desert = EnvironmentWorldSettings(biome = EnvironmentBiome.DESERT)
        val mountain = EnvironmentWorldSettings(biome = EnvironmentBiome.MOUNTAIN)
        val hot = HygieneDailyNeedsSystem.ambientTemperatureC(desert, 14f)
        val cold = HygieneDailyNeedsSystem.ambientTemperatureC(mountain, 2f)
        assertTrue(hot > cold + 20f)
    }

    @Test fun clothingAndShelterProtectBodyTemperature() {
        val (scene, character, world) = setup(EnvironmentBiome.MOUNTAIN)
        val initial = HygieneDailyNeedsSystem.create(character.id).copy(bodyTemperatureC = 36f)
        val exposed = HygieneDailyNeedsSystem.update(scene, world, initial, 86400f,
            shelterProtection = 0f, clothingInsulation = 0f)
        val protected = HygieneDailyNeedsSystem.update(scene, world, initial, 86400f,
            shelterProtection = 1f, clothingInsulation = 0.9f)
        assertTrue(protected.state.bodyTemperatureC > exposed.state.bodyTemperatureC)
    }

    @Test fun thermalExposureCanDamagePersistentHealthAndPoorHygieneCanCauseInfection() {
        val state = HygieneDailyNeedsSystem.create("p").copy(
            hygiene = 0f, contamination = 90f, bodyTemperatureC = 40f
        )
        val health = HealthInjuryDiseaseSystem.create("p")
        val consequence = HygieneDailyNeedsSystem.applyHealthConsequences(state, health, thermalDamage = 2f)
        assertTrue(consequence.health.state.health < health.health)
        assertTrue(consequence.health.state.diseases.any { it.type == DiseaseType.INFECTION })
        assertTrue(consequence.dailyNeeds.infectionTriggered)
    }

    @Test fun severeHeatExposureProducesTimeScaledHealthDamage() {
        val (scene, character, world) = setup(EnvironmentBiome.DESERT)
        val initial = HygieneDailyNeedsSystem.create(character.id)
        val result = HygieneDailyNeedsSystem.update(scene, world, initial, 86400f,
            shelterProtection = 0f, clothingInsulation = 0f)
        assertTrue(result.state.bodyTemperatureC > initial.bodyTemperatureC)
        assertTrue(result.healthDamage > 0f)
        val health = HealthInjuryDiseaseSystem.create(character.id)
        val consequence = HygieneDailyNeedsSystem.applyHealthConsequences(result.state, health, result.healthDamage)
        assertTrue(consequence.health.state.health < health.health)
    }

    @Test fun wetnessCanBeManagedAndInvalidInputsAreRejected() {
        val state = HygieneDailyNeedsSystem.create("p")
        val wet = HygieneDailyNeedsSystem.getWet(state, 70f).state
        assertEquals(70f, HygieneDailyNeedsSystem.dryOff(wet, 20f).state.wetness, 0.001f)
        val (scene, character, world) = setup()
        assertNotNull(runCatching { HygieneDailyNeedsSystem.update(scene, world, state, Float.NaN) }.exceptionOrNull())
        assertNotNull(runCatching { HygieneDailyNeedsSystem.wash(state, -1f) }.exceptionOrNull())
    }
}
