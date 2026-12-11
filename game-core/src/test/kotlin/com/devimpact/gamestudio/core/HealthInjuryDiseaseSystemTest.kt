package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class HealthInjuryDiseaseSystemTest {
    @Test fun combatDamageCreatesBodyInjuryAndCanKill() {
        val initial = HealthInjuryDiseaseSystem.create("npc")
        val hit = HealthInjuryDiseaseSystem.applyDamage(initial, 40f, BodyRegion.LEFT_LEG)
        assertEquals(60f, hit.state.health, 0.001f)
        assertEquals(InjuryType.FRACTURE, hit.state.injuries.single().type)
        assertEquals(BodyRegion.LEFT_LEG, hit.state.injuries.single().region)
        val fatal = HealthInjuryDiseaseSystem.applyDamage(hit.state, 60f, BodyRegion.TORSO)
        assertFalse(fatal.state.alive)
        assertTrue(fatal.events.any { it.type == "DEATH" })
    }

    @Test fun combatEventsCanBeAppliedToMatchingCharacter() {
        val initial = HealthInjuryDiseaseSystem.create("victim")
        val events = listOf(WeaponEvent(WeaponEventType.HIT, targetId = "victim", amount = 12f, bodyRegion = BodyRegion.RIGHT_ARM))
        val result = HealthInjuryDiseaseSystem.applyCombatEvents(initial, events)
        assertEquals(88f, result.state.health, 0.001f)
        assertEquals(BodyRegion.RIGHT_ARM, result.state.injuries.single().region)
    }

    @Test fun lethalCombatEventIsNotDropped() {
        val initial = HealthInjuryDiseaseSystem.create("victim")
        val event = WeaponEvent(WeaponEventType.DESTROYED, targetId = "victim", amount = 100f, bodyRegion = BodyRegion.HEAD)
        val result = HealthInjuryDiseaseSystem.applyCombatEvents(initial, listOf(event))
        assertEquals(0f, result.state.health, 0.001f)
        assertFalse(result.state.alive)
    }

    @Test fun injuryTreatmentStopsBleedingAndHealingImprovesDuringSleep() {
        val injured = HealthInjuryDiseaseSystem.applyDamage(
            HealthInjuryDiseaseSystem.create("patient"), 20f, BodyRegion.TORSO
        ).state
        val injury = injured.injuries.single()
        val treated = HealthInjuryDiseaseSystem.treatInjury(injured, injury.id, 5f).state
        assertEquals(0f, treated.injuries.single().bleedingPerHour, 0.001f)
        val recovered = HealthInjuryDiseaseSystem.update(treated, 36000f, sleeping = true).state
        assertTrue(recovered.health >= treated.health)
        assertTrue(recovered.injuries.isEmpty())
    }

    @Test fun diseaseIncubatesThenProgressesAndMedicineTreatsIt() {
        val infected = HealthInjuryDiseaseSystem.inflictDisease(
            HealthInjuryDiseaseSystem.create("patient"), DiseaseType.INFECTION, 30f, 2f
        ).state
        assertEquals(DiseaseStage.INCUBATING, infected.diseases.single().stage)
        val active = HealthInjuryDiseaseSystem.update(infected, 7200f).state
        assertEquals(DiseaseStage.ACTIVE, active.diseases.single().stage)
        val treated = HealthInjuryDiseaseSystem.treatDisease(active, DiseaseType.INFECTION, 40f).state
        assertTrue(treated.diseases.isEmpty())
        assertTrue(treated.immunity > active.immunity)
    }

    @Test fun diseaseCanResolveNaturallyAfterTreatment() {
        val sick = HealthInjuryDiseaseSystem.inflictDisease(
            HealthInjuryDiseaseSystem.create("patient"), DiseaseType.FEVER, 10f
        ).state
        val treated = HealthInjuryDiseaseSystem.treatDisease(sick, DiseaseType.FEVER, 10f).state
        val recovered = HealthInjuryDiseaseSystem.update(treated, 3600f).state
        assertTrue(recovered.diseases.isEmpty())
    }

    @Test fun invalidInputsAreRejected() {
        val state = HealthInjuryDiseaseSystem.create("patient")
        assertNotNull(runCatching { HealthInjuryDiseaseSystem.applyDamage(state, -1f, BodyRegion.HEAD) }.exceptionOrNull())
        assertNotNull(runCatching { HealthInjuryDiseaseSystem.update(state, Float.NaN) }.exceptionOrNull())
        assertNotNull(runCatching { HealthInjuryDiseaseSystem.inflictDisease(state, DiseaseType.POISONING, 0f) }.exceptionOrNull())
    }
}
