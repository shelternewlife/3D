package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class MedicalDiseaseCase(
    val characterId: String, val profileId: String, val severity: Float,
    val elapsedHours: Float = 0f, val treated: Float = 0f
) {
    init { require(characterId.isNotBlank() && MedicalDiseaseCatalog.get(profileId) != null); require(severity.isFinite() && severity in 0f..100f); require(elapsedHours.isFinite() && elapsedHours >= 0f); require(treated.isFinite() && treated in 0f..100f) }
}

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
enum class ParamedicRole { TEAM_LEADER, TRAUMA, AIRWAY, TRIAGE }

@Serializable
data class AmbulanceCrewState(
    val ambulanceId: String, val paramedics: Int = 2, val firstAidKits: Int = 3,
    val bandages: Int = 6, val oxygenUnits: Int = 2,
    val roles: List<ParamedicRole> = listOf(ParamedicRole.TEAM_LEADER, ParamedicRole.TRAUMA, ParamedicRole.AIRWAY, ParamedicRole.TRIAGE)
) {
    init { require(ambulanceId.isNotBlank() && paramedics >= 0 && firstAidKits >= 0 && bandages >= 0 && oxygenUnits >= 0); require(roles.distinct().size == roles.size) }
}
@Serializable
data class MedicalAdvancedCareSnapshot(
    val immunity: List<PathogenImmunityRecord> = emptyList(),
    val labTests: List<MedicalLabTest> = emptyList(),
    val organs: List<MedicalOrganState> = emptyList(),
    val organProcedures: List<OrganProcedure> = emptyList(),
    val ambulanceCrews: List<AmbulanceCrewState> = emptyList(),
    val nextId: Long = 1L,
    val diseaseCases: List<MedicalDiseaseCase> = emptyList()
) {
    init {
        require(nextId > 0L)
        require(immunity.map { it.characterId to it.pathogenId }.distinct().size == immunity.size)
        require(labTests.map { it.id }.distinct().size == labTests.size)
        require(organProcedures.map { it.id }.distinct().size == organProcedures.size)
        require(ambulanceCrews.map { it.ambulanceId }.distinct().size == ambulanceCrews.size)
        require(diseaseCases.map { it.characterId to it.profileId }.distinct().size == diseaseCases.size)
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
    private val diseaseCases = linkedMapOf<Pair<String, String>, MedicalDiseaseCase>().apply {
        initial.diseaseCases.forEach { put(it.characterId to it.profileId, it) }
    }
    private val sampledHealth = mutableMapOf<String, CharacterHealthState>()
    private var nextId = initial.nextId

    fun diseaseCatalog(): List<DiseaseProfile> = MedicalDiseaseCatalog.all()
    fun diseaseCaseRecords(characterId: String? = null): List<MedicalDiseaseCase> =
        diseaseCases.values.filter { characterId == null || it.characterId == characterId }

    fun contractDisease(health: CharacterHealthState, profileId: String, severity: Float = 35f): HealthUpdate {
        val profile = MedicalDiseaseCatalog.get(profileId) ?: error("Unknown disease profile: $profileId")
        require(severity.isFinite() && severity in 1f..100f && health.alive)
        val key = health.characterId to profile.id
        require(diseaseCases[key] == null) { "This character already has this disease profile." }
        val protection = protection(health.characterId, profile.id)
        if (protection >= 95f) return HealthUpdate(health, listOf(
            HealthEvent("PATHOGEN_NEUTRALIZED", health.characterId, protection, profile.id)))
        val effectiveSeverity = (severity * (1f - protection / 100f)).coerceAtLeast(1f)
        val existingBaseDisease = health.diseases.any { it.type == profile.engineType && it.stage != DiseaseStage.RECOVERING }
        val infection = if (existingBaseDisease) {
            HealthUpdate(health, listOf(HealthEvent("SPECIFIC_DISEASE_PROFILE_ATTACHED", health.characterId, effectiveSeverity, profile.id)))
        } else HealthInjuryDiseaseSystem.inflictDisease(health, profile.engineType, effectiveSeverity, profile.incubationHours)
        diseaseCases[key] = MedicalDiseaseCase(health.characterId, profile.id, effectiveSeverity)
        return infection
    }

    fun treatDiseaseProfile(characterId: String, profileId: String, itemId: String, effectiveness: Float): MedicalDiseaseCase? {
        val profile = MedicalDiseaseCatalog.get(profileId) ?: error("Unknown disease profile.")
        require(itemId in profile.treatmentItemIds) { "This treatment is not listed for the disease profile." }
        require(effectiveness.isFinite() && effectiveness in 0.1f..100f)
        val key = characterId to profile.id
        val current = diseaseCases[key] ?: return null
        val updated = current.copy(severity = (current.severity - effectiveness).coerceAtLeast(0f),
            treated = (current.treated + effectiveness).coerceAtMost(100f))
        if (updated.severity <= 0f) diseaseCases.remove(key) else diseaseCases[key] = updated
        return updated
    }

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
        val traumaInjury = next.injuries.filter { !it.resolved }.maxByOrNull { it.severity }
        if (ParamedicRole.TRAUMA in crew.roles && bleeding != null && crew.bandages > 0) {
            val treated = HealthInjuryDiseaseSystem.treatInjury(next, bleeding.id, 22f)
            next = treated.state
            events += treated.events
            crews[ambulanceId] = crew.copy(bandages = crew.bandages - 1)
            events += HealthEvent("PARAMEDIC_BLEEDING_CONTROL", health.characterId, 22f, ambulanceId)
        } else if (ParamedicRole.TRAUMA in crew.roles && traumaInjury != null && traumaInjury.type in setOf(InjuryType.FRACTURE, InjuryType.BURN) && crew.bandages > 0) {
            val treated = HealthInjuryDiseaseSystem.treatInjury(next, traumaInjury.id, 12f)
            next = treated.state
            events += treated.events
            crews[ambulanceId] = crew.copy(bandages = crew.bandages - 1)
            events += HealthEvent(if (traumaInjury.type == InjuryType.FRACTURE) "PARAMEDIC_SPLINT_APPLIED" else "PARAMEDIC_BURN_DRESSING", health.characterId, 12f, ambulanceId)
        } else if (ParamedicRole.TEAM_LEADER in crew.roles && next.health < next.maximumHealth * 0.45f && crew.firstAidKits > 0) {
            val restored = HealthInjuryDiseaseSystem.restoreHealth(next, 6f)
            next = restored.state
            crews[ambulanceId] = crew.copy(firstAidKits = crew.firstAidKits - 1)
            events += restored.events
            events += HealthEvent("PARAMEDIC_FIRST_AID", health.characterId, 6f, ambulanceId)
        }
        if (ParamedicRole.TRIAGE in crew.roles) {
            val priority = when {
                !next.alive || next.health <= 15f -> "RED_IMMEDIATE"
                next.bleeding || next.health <= 40f -> "ORANGE_EMERGENCY"
                next.diseases.any { it.severity >= 65f } -> "YELLOW_URGENT"
                else -> "GREEN_STABLE"
            }
            events += HealthEvent("PARAMEDIC_TRIAGE", health.characterId, next.health, priority)
        }
        val breath = next.diseases.firstOrNull { it.type == DiseaseType.RESPIRATORY && it.stage == DiseaseStage.ACTIVE }
        val latestCrew = crews[ambulanceId] ?: crew
        if (ParamedicRole.AIRWAY in latestCrew.roles && breath != null && latestCrew.oxygenUnits > 0) {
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
        diseaseCases.values.toList().forEach { case ->
            val profile = MedicalDiseaseCatalog.get(case.profileId) ?: return@forEach
            val updated = case.copy(elapsedHours = case.elapsedHours + deltaSeconds / 3600f,
                severity = (case.severity + profile.untreatedSeverityPerHour * deltaSeconds / 3600f -
                    case.treated * 0.0008f * deltaSeconds / 3600f).coerceIn(0f, 100f))
            diseaseCases[case.characterId to case.profileId] = updated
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
        val cases = diseaseCases.values.filter { it.characterId == health.characterId }
        val matchingCase = cases.firstOrNull { case ->
            val profile = MedicalDiseaseCatalog.get(case.profileId) ?: return@firstOrNull false
            profile.engineType == when (type) {
                MedicalLabTestType.BACTERIAL_CULTURE -> DiseaseType.INFECTION
                MedicalLabTestType.VIRAL_PANEL, MedicalLabTestType.RESPIRATORY_PANEL -> DiseaseType.RESPIRATORY
                MedicalLabTestType.TOXICOLOGY -> DiseaseType.POISONING
                else -> profile.engineType
            }
        }
        val profile = matchingCase?.let { MedicalDiseaseCatalog.get(it.profileId) }
        val infection = health.diseases.firstOrNull { it.type == DiseaseType.INFECTION || it.type == DiseaseType.FEVER }
        val respiratory = health.diseases.firstOrNull { it.type == DiseaseType.RESPIRATORY }
        val poisoning = health.diseases.firstOrNull { it.type == DiseaseType.POISONING }
        val markers = profile?.labMarkers.orEmpty().mapValues { (_, baseline) ->
            val severity = matchingCase?.severity ?: 0f
            baseline * (severity / 100f)
        }
        return when (type) {
            MedicalLabTestType.BLOOD_COUNT, MedicalLabTestType.BACTERIAL_CULTURE ->
                (mapOf("inflammation_index" to (infection?.severity ?: 0f), "hemoglobin_estimate" to (health.health / health.maximumHealth * 14f)) + markers) to
                    (profile?.engineType ?: if (infection != null) infection.type else null)
            MedicalLabTestType.VIRAL_PANEL, MedicalLabTestType.RESPIRATORY_PANEL ->
                (mapOf("viral_marker" to (respiratory?.severity ?: 0f), "oxygenation_estimate" to (100f - (respiratory?.severity ?: 0f) * 0.55f)) + markers) to
                    (profile?.engineType ?: respiratory?.type)
            MedicalLabTestType.TOXICOLOGY ->
                (mapOf("toxin_marker" to (poisoning?.severity ?: 0f)) + markers) to
                    (profile?.engineType ?: poisoning?.type)
            MedicalLabTestType.METABOLIC_PANEL ->
                (mapOf("metabolic_stress" to ((100f - health.health) * 0.5f)) + markers) to profile?.engineType
        }
    }

    fun snapshot() = MedicalAdvancedCareSnapshot(
        immunity.map { PathogenImmunityRecord(it.key.first, it.key.second, it.value) },
        tests.values.toList(), organs.values.toList(), operations.values.toList(), crews.values.toList(), nextId,
        diseaseCases.values.toList()
    )
}
