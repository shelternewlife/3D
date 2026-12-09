package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MedicalAdvancedCareSystemTest {
    @Test fun pathogenSpecificVaccinationReducesInfectionSeverity() {
        val system = MedicalAdvancedCareSystem()
        system.vaccinate("patient", "respiratory-strain-a", 50f)
        val result = system.infect(
            HealthInjuryDiseaseSystem.create("patient"),
            "respiratory-strain-a", DiseaseType.RESPIRATORY, 40f
        )
        assertEquals(20f, result.state.diseases.single().severity, 0.001f)
        assertEquals(50f, system.protection("patient", "respiratory-strain-a"), 0.001f)
        assertEquals(0f, system.protection("patient", "respiratory-strain-b"), 0.001f)
    }

    @Test fun labOrderStoresSampleAndCanBeRestoredFromSnapshot() {
        val system = MedicalAdvancedCareSystem()
        val health = HealthInjuryDiseaseSystem.inflictDisease(
            HealthInjuryDiseaseSystem.create("patient"), DiseaseType.POISONING, 45f
        ).state
        val test = system.orderLabTest("patient", MedicalLabTestType.TOXICOLOGY, health, 10f)
        val restored = MedicalAdvancedCareSystem(system.snapshot())
        assertEquals(MedicalLabTestStatus.PROCESSING, restored.labTests("patient").single().status)
        assertNotNull(restored.labTests("patient").single().sampledHealth)
        assertEquals(test.id, restored.labTests("patient").single().id)
    }

    @Test fun organDamageAndSurgicalProcedureAreTracked() {
        val system = MedicalAdvancedCareSystem()
        val damaged = system.damageOrgan("patient", MedicalOrgan.HEART, 55f)
        assertEquals(45f, damaged.function, 0.001f)
        val operation = system.startOrganProcedure(
            "patient", "hospital", MedicalOrgan.HEART, OrganProcedureType.REPAIR, 30f
        )
        assertEquals(OrganProcedureStatus.IN_PROGRESS, operation.status)
        assertEquals(1, system.organProcedures().size)
    }

    @Test fun paramedicsUseOnboardBandageToControlBleeding() {
        val system = MedicalAdvancedCareSystem()
        system.registerAmbulance("ambulance-1", AmbulanceCrewState("ambulance-1", paramedics = 2, bandages = 1))
        val injured = HealthInjuryDiseaseSystem.applyDamage(
            HealthInjuryDiseaseSystem.create("patient"), 20f, BodyRegion.TORSO
        ).state
        val treated = system.provideEnRouteCare("ambulance-1", injured)
        assertFalse(treated.state.bleeding)
        assertEquals(0, system.ambulanceCrew("ambulance-1")!!.bandages)
        assertTrue(treated.events.any { it.type == "PARAMEDIC_BLEEDING_CONTROL" })
    }
}
