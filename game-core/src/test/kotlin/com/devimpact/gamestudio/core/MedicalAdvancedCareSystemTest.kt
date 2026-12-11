package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MedicalAdvancedCareSystemTest {
    @Test fun diseaseCatalogContainsSpecificProfilesAndCasesPersist() {
        val system = MedicalAdvancedCareSystem()
        assertTrue(MedicalDiseaseCatalog.all().size >= 20)
        assertNotNull(MedicalDiseaseCatalog.get("cholera"))
        assertEquals(DiseaseTransmission.WATERBORNE, MedicalDiseaseCatalog.get("cholera")!!.transmission)
        val contracted = system.contractDisease(
            HealthInjuryDiseaseSystem.create("patient"), "cholera", 60f
        )
        assertTrue(contracted.state.diseases.isNotEmpty())
        assertEquals("cholera", system.diseaseCaseRecords("patient").single().profileId)
        val restored = MedicalAdvancedCareSystem(system.snapshot())
        assertEquals(60f, restored.diseaseCaseRecords("patient").single().severity, 0.001f)
    }

    @Test fun diseaseProfileCanCoexistWithAnotherProfileInSameClinicalFamily() {
        val system = MedicalAdvancedCareSystem()
        var health = system.contractDisease(HealthInjuryDiseaseSystem.create("patient"), "influenza-a", 40f).state
        val second = system.contractDisease(health, "pneumonia", 30f)
        assertEquals(health, second.state)
        assertEquals(2, system.diseaseCaseRecords("patient").size)
    }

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

    @Test fun surgicalProcedureCreatesAndUpdatesSceneAnatomyMeshes() {
        val scene = GameObjectScene()
        val patient = scene.create(GameObjectType.CHARACTER, "Patient")
        val procedure = OrganProcedure(
            "operation-visual", patient.id, "hospital", MedicalOrgan.HEART,
            OrganProcedureType.REPAIR, 30f
        )
        val runtime = MedicalSurgicalAnatomyRuntime()
        val ids = runtime.begin(scene, procedure)
        assertEquals(4, ids.size)
        assertTrue(ids.all { scene.find(it) != null })
        assertNotNull(scene.find(ids[1])!!.editableMesh)
        runtime.advance(scene, procedure.copy(remainingSeconds = 15f))
        assertNotNull(scene.find(ids[3]))
        runtime.advance(scene, procedure.copy(remainingSeconds = 30f, status = OrganProcedureStatus.COMPLETED))
        assertNull(scene.find(ids[3]))
        assertNotNull(scene.find(ids[1]))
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
