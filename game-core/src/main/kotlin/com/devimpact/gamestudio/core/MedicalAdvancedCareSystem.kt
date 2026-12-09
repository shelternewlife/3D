package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class PathogenImmunityRecord(val characterId: String, val pathogenId: String, val protection: Float) {
    init { require(characterId.isNotBlank() && pathogenId.isNotBlank() && protection.isFinite() && protection in 0f..100f) }
}
@Serializable
enum class MedicalLabTestType { BLOOD_COUNT, BACTERIAL_CULTURE, VIRAL_PANEL, TOXICOLOGY, RESPIRATORY_PANEL, METABOLIC_PANEL }
@Serializable
enum class MedicalLabTestStatus { PROCESSING, COMPLETED, FAILED }
@Serializable
data class MedicalLabTest(
    val id: String, val patientId: String, val type: MedicalLabTestType,
    val status: MedicalLabTestStatus, val remainingSeconds: Float,
    val numericResults: Map<String, Float> = emptyMap(),
    val detectedDisease: DiseaseType? = null,
    val sampledHealth: CharacterHealthState? = null
) {
    init { require(id.isNotBlank() && patientId.isNotBlank() && remainingSeconds.isFinite() && remainingSeconds >= 0f) }
}
@Serializable
enum class MedicalOrgan { HEART, LUNGS, LIVER, KIDNEYS, BRAIN }
@Serializable
data class MedicalOrganState(val characterId: String, val organ: MedicalOrgan, val function: Float = 100f) {
    init { require(characterId.isNotBlank() && function.isFinite() && function in 0f..100f) }
}
@Serializable
enum class OrganProcedureType { REPAIR, TRANSPLANT }
@Serializable
enum class OrganProcedureStatus { IN_PROGRESS, COMPLETED, FAILED }
@Serializable
data class OrganProcedure(
    val id: String, val patientId: String, val hospitalId: String, val organ: MedicalOrgan,
    val type: OrganProcedureType, val remainingSeconds: Float,
    val status: OrganProcedureStatus = OrganProcedureStatus.IN_PROGRESS
) {
    init { require(id.isNotBlank() && patientId.isNotBlank() && hospitalId.isNotBlank() && remainingSeconds.isFinite() && remainingSeconds >= 0f) }
}
@Serializable
data class AmbulanceCrewState(
    val ambulanceId: String, val paramedics: Int = 2, val firstAidKits: Int = 3,
    val bandages: Int = 6, val oxygenUnits: Int = 2
) {
    init { require(ambulanceId.isNotBlank() && paramedics >= 0 && firstAidKits >= 0 && bandages >= 0 && oxygenUnits >= 0) }
}
@Serializable
data class MedicalAdvancedCareSnapshot(
    val immunity: List<PathogenImmunityRecord> = emptyList(),
    val labTests: List<MedicalLabTest> = emptyList(),
    val organs: List<MedicalOrganState> = emptyList(),
    val organProcedures: List<OrganProcedure> = emptyList(),
    val ambulanceCrews: List<AmbulanceCrewState> = emptyList(),
    val nextId: Long = 1L
) {
    init {
        require(nextId > 0L)
        require(immunity.map { it.characterId to it.pathogenId }.distinct().size == immunity.size)
        require(labTests.map { it.id }.distinct().size == labTests.size)
        require(organProcedures.map { it.id }.distinct().size == organProcedures.size)
        require(ambulanceCrews.map { it.ambulanceId }.distinct().size == ambulanceCrews.size)
    }
}

/**
 * Advanced simulation layer for strain-specific immunity, laboratory diagnostics,
 * organ-level treatment and real paramedic actions during ambulance transport.
 * Values are gameplay abstractions, not clinical decision support.
 */
class MedicalAdvancedCareSystem(initial: MedicalAdvancedCareSnapshot = MedicalAdvancedCareSnapshot()) {
    private val immunity = linkedMapOf<Pair<String, String>, Float>().apply {
        initial.immunity.forEach { put(it.characterId to it.pathogenId, it.protection) }
    }
    private val tests = linkedMapOf<String, MedicalLabTest>().apply { initial.labTests.forEach { put(it.id, it) } }
    private val organs = linkedMapOf<Pair<String, MedicalOrgan>, MedicalOrganState>().apply {
        initial.organs.forEach { put(it.characterId to it.organ, it) }
    }
    private val operations = linkedMapOf<String, OrganProcedure>().apply { initial.organProcedures.forEach { put(it.id, it) } }
    private val crews = linkedMapOf<String, AmbulanceCrewState>().apply { initial.ambulanceCrews.forEach { put(it.ambulanceId, it) } }
    private val sampledHealth = mutableMapOf<String, CharacterHealthState>()
    private var nextId = initial.nextId

    fun protection(characterId: String, pathogenId: String): Float =
        immunity[characterId to pathogenId.lowercase()] ?: 0f

    fun vaccinate(characterId: String, pathogenId: String, boost: Float = 35f): Float {
        require(characterId.isNotBlank() && pathogenId.isNotBlank() && boost.isFinite() && boost in 0.1f..100f)
        val key = characterId to pathogenId.lowercase()
        val before = immunity[key] ?: 0f
        val after = (before + boost).coerceAtMost(100f)
        immunity[key] = after
        return after - before
    }

    fun infect(
        health: CharacterHealthState, pathogenId: String, type: DiseaseType,
        severity: Float, incubationHours: Float = 0f
    ): HealthUpdate {
        require(pathogenId.isNotBlank())
        val protection = protection(health.characterId, pathogenId)
        if (protection >= 95f) return HealthUpdate(health, listOf(
            HealthEvent("PATHOGEN_NEUTRALIZED", health.characterId, protection, pathogenId)))
        val adjusted = (severity * (1f - protection / 100f)).coerceAtLeast(1f)
        val result = HealthInjuryDiseaseSystem.inflictDisease(health, type, adjusted, incubationHours)
        return HealthUpdate(result.state, result.events + HealthEvent(
            "PATHOGEN_EXPOSURE", health.characterId, protection, pathogenId))
    }

    fun orderLabTest(patientId: String, type: MedicalLabTestType, health: CharacterHealthState, processingSeconds: Float = 8f): MedicalLabTest {
        require(patientId == health.characterId && health.alive)
        require(processingSeconds.isFinite() && processingSeconds in 0.1f..3600f)
        val id = "lab-test-${nextId++}"
        val test = MedicalLabTest(id, patientId, type, MedicalLabTestStatus.PROCESSING, processingSeconds, sampledHealth = health)
        tests[id] = test
        sampledHealth[id] = health
        return test
    }

    fun labTests(patientId: String? = null): List<MedicalLabTest> =
        tests.values.filter { patientId == null || it.patientId == patientId }

    fun organState(characterId: String, organ: MedicalOrgan): MedicalOrganState =
        organs[characterId to organ] ?: MedicalOrganState(characterId, organ)

    fun damageOrgan(characterId: String, organ: MedicalOrgan, damage: Float): MedicalOrganState {
        require(damage.isFinite() && damage in 0.1f..100f)
        val before = organState(characterId, organ)
        return before.copy(function = (before.function - damage).coerceAtLeast(0f))
            .also { organs[characterId to organ] = it }
    }

    fun startOrganProcedure(
        patientId: String, hospitalId: String, organ: MedicalOrgan,
        type: OrganProcedureType, durationSeconds: Float = 90f
    ): OrganProcedure {
        require(patientId.isNotBlank() && hospitalId.isNotBlank())
        require(durationSeconds.isFinite() && durationSeconds in 1f..7200f)
        require(organState(patientId, organ).function < 100f) { "The organ does not require an operation." }
        require(operations.values.none { it.patientId == patientId && it.status == OrganProcedureStatus.IN_PROGRESS })
        val procedure = OrganProcedure("organ-procedure-${nextId++}", patientId, hospitalId, organ, type, durationSeconds)
        operations[procedure.id] = procedure
        return procedure
    }

    fun organProcedures(): List<OrganProcedure> = operations.values.toList()

    fun registerAmbulance(ambulanceId: String, crew: AmbulanceCrewState = AmbulanceCrewState(ambulanceId)) {
        require(crew.ambulanceId == ambulanceId)
        crews[ambulanceId] = crew
    }

    fun ambulanceCrew(ambulanceId: String): AmbulanceCrewState? = crews[ambulanceId]

    /** Paramedics stabilize one highest-priority injury and support respiratory distress during transport. */
    fun provideEnRouteCare(ambulanceId: String, health: CharacterHealthState): HealthUpdate {
        val crew = crews[ambulanceId] ?: return HealthUpdate(health)
        if (crew.paramedics <= 0 || !health.alive) return HealthUpdate(health)
        var next = health
        val events = mutableListOf<HealthEvent>()
        val bleeding = next.injuries.filter { !it.resolved && it.bleedingPerHour > 0f }.maxByOrNull { it.severity }
        if (bleeding != null && crew.bandages > 0) {
            val treated = HealthInjuryDiseaseSystem.treatInjury(next, bleeding.id, 22f)
            next = treated.state
            events += treated.events
            crews[ambulanceId] = crew.copy(bandages = crew.bandages - 1)
            events += HealthEvent("PARAMEDIC_BLEEDING_CONTROL", health.characterId, 22f, ambulanceId)
        } else if (next.health < next.maximumHealth * 0.45f && crew.firstAidKits > 0) {
            val restored = HealthInjuryDiseaseSystem.restoreHealth(next, 6f)
            next = restored.state
            crews[ambulanceId] = crew.copy(firstAidKits = crew.firstAidKits - 1)
            events += restored.events
            events += HealthEvent("PARAMEDIC_FIRST_AID", health.characterId, 6f, ambulanceId)
        }
        val breath = next.diseases.firstOrNull { it.type == DiseaseType.RESPIRATORY && it.stage == DiseaseStage.ACTIVE }
        val latestCrew = crews[ambulanceId] ?: crew
        if (breath != null && latestCrew.oxygenUnits > 0) {
            val updated = breath.copy(severity = (breath.severity - 5f).coerceAtLeast(0f))
            next = next.copy(diseases = next.diseases.map { if (it == breath) updated else it })
            crews[ambulanceId] = latestCrew.copy(oxygenUnits = latestCrew.oxygenUnits - 1)
            events += HealthEvent("PARAMEDIC_OXYGEN_SUPPORT", health.characterId, 5f, ambulanceId)
        }
        return HealthUpdate(next, events)
    }

    fun advance(deltaSeconds: Float, survival: SurvivalGameplayRuntime): List<String> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        val events = mutableListOf<String>()
        tests.values.filter { it.status == MedicalLabTestStatus.PROCESSING }.toList().forEach { test ->
            val remaining = (test.remainingSeconds - deltaSeconds).coerceAtLeast(0f)
            if (remaining > 0f) tests[test.id] = test.copy(remainingSeconds = remaining)
            else {
                val sample = test.sampledHealth ?: sampledHealth[test.id]
                if (sample == null) tests[test.id] = test.copy(status = MedicalLabTestStatus.FAILED, remainingSeconds = 0f)
                else {
                    val result = analyze(test.type, sample)
                    tests[test.id] = test.copy(status = MedicalLabTestStatus.COMPLETED, remainingSeconds = 0f,
                        numericResults = result.first, detectedDisease = result.second, sampledHealth = null)
                    events += "LAB_TEST_COMPLETED:${test.id}:${result.second ?: "NO_MATCH"}"
                }
                sampledHealth.remove(test.id)
            }
        }
        operations.values.filter { it.status == OrganProcedureStatus.IN_PROGRESS }.toList().forEach { procedure ->
            val remaining = (procedure.remainingSeconds - deltaSeconds).coerceAtLeast(0f)
            if (remaining > 0f) operations[procedure.id] = procedure.copy(remainingSeconds = remaining)
            else {
                val current = survival.state(procedure.patientId)?.health
                if (current == null || !current.alive) {
                    operations[procedure.id] = procedure.copy(remainingSeconds = 0f, status = OrganProcedureStatus.FAILED)
                    events += "ORGAN_PROCEDURE_FAILED:${procedure.id}"
                } else {
                    val before = organState(procedure.patientId, procedure.organ)
                    val restored = when (procedure.type) {
                        OrganProcedureType.REPAIR -> (before.function + 35f).coerceAtMost(85f)
                        OrganProcedureType.TRANSPLANT -> 92f
                    }
                    organs[procedure.patientId to procedure.organ] = before.copy(function = restored)
                    operations[procedure.id] = procedure.copy(remainingSeconds = 0f, status = OrganProcedureStatus.COMPLETED)
                    events += "ORGAN_PROCEDURE_COMPLETED:${procedure.id}"
                }
            }
        }
        return events
    }

    private fun analyze(type: MedicalLabTestType, health: CharacterHealthState): Pair<Map<String, Float>, DiseaseType?> {
        val infection = health.diseases.firstOrNull { it.type == DiseaseType.INFECTION || it.type == DiseaseType.FEVER }
        val respiratory = health.diseases.firstOrNull { it.type == DiseaseType.RESPIRATORY }
        val poisoning = health.diseases.firstOrNull { it.type == DiseaseType.POISONING }
        return when (type) {
            MedicalLabTestType.BLOOD_COUNT, MedicalLabTestType.BACTERIAL_CULTURE ->
                mapOf("inflammation_index" to (infection?.severity ?: 0f), "hemoglobin_estimate" to (health.health / health.maximumHealth * 14f)) to
                    if (infection != null) infection.type else null
            MedicalLabTestType.VIRAL_PANEL, MedicalLabTestType.RESPIRATORY_PANEL ->
                mapOf("viral_marker" to (respiratory?.severity ?: 0f), "oxygenation_estimate" to (100f - (respiratory?.severity ?: 0f) * 0.55f)) to
                    respiratory?.type
            MedicalLabTestType.TOXICOLOGY ->
                mapOf("toxin_marker" to (poisoning?.severity ?: 0f)) to poisoning?.type
            MedicalLabTestType.METABOLIC_PANEL ->
                mapOf("metabolic_stress" to ((100f - health.health) * 0.5f)) to null
        }
    }

    fun snapshot() = MedicalAdvancedCareSnapshot(
        immunity.map { PathogenImmunityRecord(it.key.first, it.key.second, it.value) },
        tests.values.toList(), organs.values.toList(), operations.values.toList(), crews.values.toList(), nextId
    )
}
