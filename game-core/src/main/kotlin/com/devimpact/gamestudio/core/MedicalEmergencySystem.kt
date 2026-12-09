package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class MedicalSymptom {
    FEVER, CHILLS, FATIGUE, PAIN, BLEEDING, SWELLING, WOUND_REDNESS,
    COUGH, SHORTNESS_OF_BREATH, NAUSEA, VOMITING, DIARRHEA, DIZZINESS,
    CONFUSION, DEHYDRATION, CHEST_PAIN, BURNING_SKIN, LOSS_OF_CONSCIOUSNESS, HEADACHE, MUSCLE_SPASM, SKIN_RASH
}
@Serializable
data class CharacterSymptom(
    val type: MedicalSymptom,
    val severity: Float,
    val onsetHours: Float,
    val source: String = "OBSERVED"
) {
    init { require(severity.isFinite() && severity in 0f..100f && onsetHours.isFinite() && onsetHours >= 0f) }
}
@Serializable
data class DiagnosisCandidate(val disease: DiseaseType, val confidence: Float, val supportingSymptoms: List<MedicalSymptom>)
@Serializable
data class MedicalDiagnosis(
    val characterId: String,
    val candidates: List<DiagnosisCandidate>,
    val primary: DiseaseType?,
    val assessedAtHours: Float,
    val requiresEmergencyCare: Boolean,
    val diseaseProfileIds: List<String> = emptyList()
)
@Serializable
enum class MedicationKind { ANTIBIOTIC, ANTIVIRAL, ANTIPYRETIC, ANTIDOTE, ANALGESIC, ANTISEPTIC, BANDAGE, BROAD_SPECTRUM, VACCINE }
@Serializable
data class MedicationDefinition(
    val itemId: String,
    val kind: MedicationKind,
    val diseaseTargets: Set<DiseaseType> = emptySet(),
    val injuryTargets: Set<InjuryType> = emptySet(),
    val effectiveness: Float = 20f,
    val healthRestoration: Float = 0f
) {
    init {
        require(itemId.isNotBlank() && effectiveness.isFinite() && effectiveness in 0.1f..100f)
        require(healthRestoration.isFinite() && healthRestoration in 0f..100f)
    }
}
@Serializable
enum class HospitalDepartment { EMERGENCY, SURGERY, GENERAL_WARD, PHARMACY, DIAGNOSTICS }
@Serializable
data class HospitalFacility(
    val id: String,
    val sceneObjectId: String,
    val name: String,
    val position: Float3,
    val beds: Int,
    val staffedBeds: Int,
    val surgeons: Int,
    val stock: Map<String, Int> = emptyMap(),
    val occupiedPatientIds: List<String> = emptyList(),
    val departments: Set<HospitalDepartment> = HospitalDepartment.values().toSet()
) {
    init {
        require(id.isNotBlank() && sceneObjectId.isNotBlank() && name.isNotBlank())
        require(beds > 0 && staffedBeds in 0..beds && surgeons >= 0)
        require(stock.values.all { it >= 0 } && occupiedPatientIds.distinct().size == occupiedPatientIds.size)
    }
}
@Serializable
enum class SurgicalProcedureType { WOUND_REPAIR, FRACTURE_FIXATION, BURN_DEBRIDEMENT, TRAUMA_SURGERY }
@Serializable
enum class ProcedureStatus { SCHEDULED, IN_PROGRESS, COMPLETED, CANCELLED, FAILED }
@Serializable
data class SurgicalProcedure(
    val id: String,
    val patientId: String,
    val hospitalId: String,
    val injuryId: String,
    val type: SurgicalProcedureType,
    val durationSeconds: Float,
    val elapsedSeconds: Float = 0f,
    val status: ProcedureStatus = ProcedureStatus.SCHEDULED
) {
    init {
        require(id.isNotBlank() && patientId.isNotBlank() && hospitalId.isNotBlank() && injuryId.isNotBlank())
        require(durationSeconds.isFinite() && durationSeconds >= 1f && elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
    }
}
@Serializable
enum class HealthConditionStatus { STABLE, OBSERVATION, UNDER_TREATMENT, RECOVERING, CRITICAL, DECEASED }
@Serializable
enum class MedicalTriageLevel { ROUTINE, URGENT, EMERGENCY, IMMEDIATE, DECEASED }
@Serializable
enum class AmbulanceMissionStatus { TO_PATIENT, PICKUP, TO_HOSPITAL, ARRIVED, FAILED, CANCELLED }
@Serializable
data class AmbulanceMission(
    val id: String,
    val ambulanceId: String,
    val patientId: String,
    val hospitalId: String,
    val status: AmbulanceMissionStatus,
    val createdAtHours: Float,
    val failureReason: String? = null
) {
    init { require(id.isNotBlank() && ambulanceId.isNotBlank() && patientId.isNotBlank() && hospitalId.isNotBlank()) }
}
@Serializable
data class MedicalCharacterRecord(
    val characterId: String,
    val symptoms: List<CharacterSymptom> = emptyList(),
    val lastDiagnosis: MedicalDiagnosis? = null,
    val triage: MedicalTriageLevel = MedicalTriageLevel.ROUTINE,
    val admittedHospitalId: String? = null,
    val conditionStatus: HealthConditionStatus = HealthConditionStatus.STABLE
)
@Serializable
data class MedicalEmergencySnapshot(
    val characters: List<MedicalCharacterRecord> = emptyList(),
    val hospitals: List<HospitalFacility> = emptyList(),
    val procedures: List<SurgicalProcedure> = emptyList(),
    val ambulances: List<AmbulanceMission> = emptyList(),
    val transport: VehicleTransportSnapshot = VehicleTransportSnapshot(),
    val elapsedHours: Float = 0f,
    val advancedCare: MedicalAdvancedCareSnapshot = MedicalAdvancedCareSnapshot()
) {
    init {
        require(characters.map { it.characterId }.distinct().size == characters.size)
        require(hospitals.map { it.id }.distinct().size == hospitals.size)
        require(procedures.map { it.id }.distinct().size == procedures.size)
        require(ambulances.map { it.id }.distinct().size == ambulances.size)
        require(elapsedHours.isFinite() && elapsedHours >= 0f)
    }
}
data class MedicalEmergencyUpdate(
    val snapshot: MedicalEmergencySnapshot,
    val events: List<String>
)

/**
 * Functional medical gameplay runtime: symptom observation and differential diagnosis,
 * contact-based disease transmission, medicine and dressing consumption, hospital beds,
 * staffed surgical procedures, triage and autonomously driven ambulance missions.
 * It is intentionally a game simulation, not a clinical model.
 */
class MedicalEmergencySystem(
    private val inventory: InventoryCapacitySystem,
    initial: MedicalEmergencySnapshot = MedicalEmergencySnapshot()
) {
    private val records = linkedMapOf<String, MedicalCharacterRecord>().apply { initial.characters.forEach { put(it.characterId, it) } }
    private val hospitals = linkedMapOf<String, HospitalFacility>().apply { initial.hospitals.forEach { put(it.id, it) } }
    private val procedures = linkedMapOf<String, SurgicalProcedure>().apply { initial.procedures.forEach { put(it.id, it) } }
    private val missions = linkedMapOf<String, AmbulanceMission>().apply { initial.ambulances.forEach { put(it.id, it) } }
    private val exposureHours = linkedMapOf<Pair<String, String>, Float>()
    private val transport = VehicleTransportLogisticsSystem(initial.transport)
    private val medications = linkedMapOf<String, MedicationDefinition>()
    private val advancedCare = MedicalAdvancedCareSystem(initial.advancedCare)
    private val surgicalAnatomy = MedicalSurgicalAnatomyRuntime()
    private var elapsedHours = initial.elapsedHours
    private var nextId = ((initial.ambulances.mapNotNull { it.id.substringAfterLast('-').toLongOrNull() } +
        initial.procedures.mapNotNull { it.id.substringAfterLast('-').toLongOrNull() }).maxOrNull() ?: 0L) + 1L

    init {
        val catalog = listOf(
            MedicationDefinition("antibiotic", MedicationKind.ANTIBIOTIC, setOf(DiseaseType.INFECTION), effectiveness = 24f),
            MedicationDefinition("antiviral", MedicationKind.ANTIVIRAL, setOf(DiseaseType.RESPIRATORY), effectiveness = 18f),
            MedicationDefinition("antipyretic", MedicationKind.ANTIPYRETIC, setOf(DiseaseType.FEVER), effectiveness = 22f),
            MedicationDefinition("antidote", MedicationKind.ANTIDOTE, setOf(DiseaseType.POISONING), effectiveness = 40f),
            MedicationDefinition("analgesic", MedicationKind.ANALGESIC, effectiveness = 10f, healthRestoration = 4f),
            MedicationDefinition("antiseptic", MedicationKind.ANTISEPTIC, injuryTargets = setOf(InjuryType.WOUND, InjuryType.BURN), effectiveness = 16f),
            MedicationDefinition("medical_bandage", MedicationKind.BANDAGE, injuryTargets = setOf(InjuryType.WOUND, InjuryType.BURN), effectiveness = 28f),
            MedicationDefinition("broad_spectrum_medicine", MedicationKind.BROAD_SPECTRUM,
                diseaseTargets = setOf(DiseaseType.INFECTION, DiseaseType.FEVER, DiseaseType.RESPIRATORY, DiseaseType.POISONING),
                injuryTargets = setOf(InjuryType.WOUND, InjuryType.BURN, InjuryType.CONTUSION), effectiveness = 14f)
        )
        catalog.forEach { medications[it.itemId] = it }
        catalog.forEach { if (inventory.definitions().none { d -> d.id == it.itemId }) inventory.defineItem(CarryItemDefinition(it.itemId, it.itemId.replace('_', ' '), 0.08f, 20)) }
        if (inventory.definitions().none { it.id == "vaccine" }) inventory.defineItem(CarryItemDefinition("vaccine", "Vaccine", 0.06f, 10))
        if (inventory.definitions().none { it.id == "sterile_surgical_kit" }) inventory.defineItem(CarryItemDefinition("sterile_surgical_kit", "Sterile surgical kit", 1.2f, 5))
        MedicalDiseaseCatalog.all().flatMap { it.treatmentItemIds }.distinct().forEach { itemId ->
            if (inventory.definitions().none { it.id == itemId }) {
                inventory.defineItem(CarryItemDefinition(itemId, itemId.replace('_', ' '), 0.08f, 20))
            }
        }
    }

    fun registerMedication(definition: MedicationDefinition) {
        medications[definition.itemId] = definition
        if (inventory.definitions().none { it.id == definition.itemId }) inventory.defineItem(
            CarryItemDefinition(definition.itemId, definition.itemId.replace('_', ' '), 0.08f, 20))
    }
    fun medicationCatalog(): List<MedicationDefinition> = medications.values.toList()

    fun vaccinate(survival: SurvivalGameplayRuntime, characterId: String, immunityBoost: Float = 25f): HealthUpdate {
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        return vaccinate(characterId, health, immunityBoost).also { survival.updateMedicalHealth(characterId, it.state) }
    }

    fun vaccinate(characterId: String, health: CharacterHealthState, immunityBoost: Float = 25f): HealthUpdate {
        require(health.characterId == characterId && health.alive)
        require(immunityBoost.isFinite() && immunityBoost in 1f..60f)
        inventory.remove(characterId, "vaccine", 1)
        val next = health.copy(immunity = (health.immunity + immunityBoost).coerceAtMost(100f))
        return HealthUpdate(next, listOf(HealthEvent("IMMUNITY_INCREASED", characterId, next.immunity - health.immunity, "VACCINATION")))
    }
    fun diagnose(survival: SurvivalGameplayRuntime, characterId: String): MedicalDiagnosis {
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        return diagnose(characterId, health)
    }

    fun infectWound(survival: SurvivalGameplayRuntime, characterId: String, injuryId: String, severity: Float = 25f): HealthUpdate {
        require(severity.isFinite() && severity in 1f..100f)
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        val injury = health.injuries.firstOrNull { it.id == injuryId && !it.resolved } ?: error("Active injury not found.")
        val updatedInjury = injury.copy(infected = true)
        val withWound = health.copy(injuries = health.injuries.map { if (it.id == injuryId) updatedInjury else it })
        val infection = HealthInjuryDiseaseSystem.inflictDisease(withWound, DiseaseType.INFECTION, severity, incubationHours = 2f)
        survival.updateMedicalHealth(characterId, infection.state)
        return HealthUpdate(infection.state, infection.events + HealthEvent("WOUND_INFECTED", characterId, severity, injuryId))
    }

    fun characterRecord(id: String): MedicalCharacterRecord? = records[id]
    fun hospitals(): List<HospitalFacility> = hospitals.values.toList()
    fun procedures(): List<SurgicalProcedure> = procedures.values.toList()
    fun ambulanceMissions(): List<AmbulanceMission> = missions.values.toList()
    fun advancedCareSnapshot(): MedicalAdvancedCareSnapshot = advancedCare.snapshot()
    fun diseaseCatalog(): List<DiseaseProfile> = advancedCare.diseaseCatalog()
    fun diseaseCases(characterId: String? = null): List<MedicalDiseaseCase> = advancedCare.diseaseCaseRecords(characterId)

    fun contractSpecificDisease(survival: SurvivalGameplayRuntime, characterId: String, profileId: String, severity: Float = 35f): HealthUpdate {
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        val result = advancedCare.contractDisease(health, profileId, severity)
        survival.updateMedicalHealth(characterId, result.state)
        return result
    }

    fun exposeThroughRoute(
        survival: SurvivalGameplayRuntime, characterId: String, profileId: String,
        exposureRoute: DiseaseTransmission, severity: Float = 25f
    ): HealthUpdate {
        val profile = MedicalDiseaseCatalog.get(profileId) ?: error("Unknown disease profile.")
        require(profile.transmission == exposureRoute) { "The exposure route does not match the disease profile." }
        require(exposureRoute in setOf(DiseaseTransmission.FOODBORNE, DiseaseTransmission.WATERBORNE,
            DiseaseTransmission.VECTOR, DiseaseTransmission.BLOODBORNE, DiseaseTransmission.ENVIRONMENTAL))
        return contractSpecificDisease(survival, characterId, profileId, severity)
    }

    fun treatSpecificDisease(survival: SurvivalGameplayRuntime, characterId: String, profileId: String, itemId: String): MedicalDiseaseCase? {
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        require(health.alive)
        val profile = MedicalDiseaseCatalog.get(profileId) ?: error("Unknown disease profile.")
        require(itemId in profile.treatmentItemIds) { "This item is not listed as a treatment for this disease." }
        inventory.remove(characterId, itemId, 1)
        val treated = advancedCare.treatDiseaseProfile(characterId, profileId, itemId, 22f)
        if (treated != null) {
            val base = health.diseases.firstOrNull { it.type == profile.engineType }
            if (base != null) {
                val result = HealthInjuryDiseaseSystem.treatDisease(health, profile.engineType, 22f)
                survival.updateMedicalHealth(characterId, result.state)
            }
        }
        return treated
    }

    fun vaccinateAgainstPathogen(survival: SurvivalGameplayRuntime, characterId: String, pathogenId: String, boost: Float = 35f): Float {
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        require(health.alive)
        inventory.remove(characterId, "vaccine", 1)
        return advancedCare.vaccinate(characterId, pathogenId, boost)
    }

    fun orderLabTest(survival: SurvivalGameplayRuntime, patientId: String, type: MedicalLabTestType, processingSeconds: Float = 8f): MedicalLabTest {
        val record = records[patientId] ?: error("Patient medical record is not registered.")
        val hospitalId = record.admittedHospitalId ?: error("Patient must be admitted before laboratory testing.")
        val hospital = hospitals[hospitalId] ?: error("Hospital does not exist.")
        require(HospitalDepartment.DIAGNOSTICS in hospital.departments) { "Hospital has no diagnostics department." }
        val stock = hospital.stock["lab_test_kit"] ?: 0
        require(stock > 0) { "Laboratory test kits are unavailable." }
        val health = survival.state(patientId)?.health ?: error("Patient health state is not registered.")
        val test = advancedCare.orderLabTest(patientId, type, health, processingSeconds)
        hospitals[hospitalId] = hospital.copy(stock = hospital.stock + ("lab_test_kit" to stock - 1))
        return test
    }

    fun labTests(patientId: String? = null): List<MedicalLabTest> = advancedCare.labTests(patientId)
    fun organState(patientId: String, organ: MedicalOrgan): MedicalOrganState = advancedCare.organState(patientId, organ)
    fun damageOrgan(patientId: String, organ: MedicalOrgan, damage: Float): MedicalOrganState =
        advancedCare.damageOrgan(patientId, organ, damage)

    fun startOrganProcedure(
        survival: SurvivalGameplayRuntime, patientId: String, hospitalId: String, organ: MedicalOrgan,
        type: OrganProcedureType, durationSeconds: Float = 90f
    ): OrganProcedure {
        val health = survival.state(patientId)?.health ?: error("Patient health state is not registered.")
        require(health.alive)
        val hospital = hospitals[hospitalId] ?: error("Hospital does not exist.")
        require(patientId in hospital.occupiedPatientIds) { "Patient must be admitted for organ surgery." }
        require(hospital.surgeons > 0 && HospitalDepartment.SURGERY in hospital.departments)
        require(operationsAvailable(hospitalId)) { "All surgical teams are currently occupied." }
        val stockItem = if (type == OrganProcedureType.TRANSPLANT) "donor_${organ.name.lowercase()}" else "sterile_surgical_kit"
        val stock = hospital.stock[stockItem] ?: 0
        require(stock > 0) { "Required surgical supply is unavailable: $stockItem." }
        val procedure = advancedCare.startOrganProcedure(patientId, hospitalId, organ, type, durationSeconds)
        hospitals[hospitalId] = hospital.copy(stock = hospital.stock + (stockItem to stock - 1))
        return procedure
    }

    fun startOrganProcedure(
        scene: GameObjectScene, survival: SurvivalGameplayRuntime, patientId: String, hospitalId: String,
        organ: MedicalOrgan, type: OrganProcedureType, durationSeconds: Float = 90f
    ): OrganProcedure {
        val procedure = startOrganProcedure(survival, patientId, hospitalId, organ, type, durationSeconds)
        surgicalAnatomy.begin(scene, procedure)
        return procedure
    }

    private fun operationsAvailable(hospitalId: String): Boolean =
        procedures.values.count { it.hospitalId == hospitalId && it.status == ProcedureStatus.IN_PROGRESS } +
            advancedCare.organProcedures().count { it.hospitalId == hospitalId && it.status == OrganProcedureStatus.IN_PROGRESS } <
            (hospitals[hospitalId]?.surgeons ?: 0)

    fun configureAmbulanceCrew(ambulanceId: String, paramedics: Int, firstAidKits: Int, bandages: Int, oxygenUnits: Int) {
        advancedCare.registerAmbulance(ambulanceId, AmbulanceCrewState(ambulanceId, paramedics, firstAidKits, bandages, oxygenUnits))
    }

    fun restockHospital(hospitalId: String, itemId: String, quantity: Int) {
        require(itemId.isNotBlank() && quantity > 0)
        val hospital = hospitals[hospitalId] ?: error("Hospital does not exist.")
        hospitals[hospitalId] = hospital.copy(stock = hospital.stock + (itemId to ((hospital.stock[itemId] ?: 0) + quantity)))
    }

    fun createHospital(
        scene: GameObjectScene, id: String, name: String, position: Float3,
        beds: Int = 12, staffedBeds: Int = beds, surgeons: Int = 2,
        initialStock: Map<String, Int> = mapOf("antibiotic" to 30, "antiviral" to 20, "antipyretic" to 30,
            "antidote" to 10, "analgesic" to 40, "antiseptic" to 30, "medical_bandage" to 60,
            "broad_spectrum_medicine" to 15, "sterile_surgical_kit" to 8, "vaccine" to 25,
            "lab_test_kit" to 40, "donor_heart" to 1, "donor_lungs" to 1, "donor_liver" to 1,
            "donor_kidneys" to 2, "donor_brain" to 0, "antimalarial" to 15, "supportive_care" to 40,
            "oxygen" to 30, "cooling_kit" to 12, "antitoxin" to 8, "rabies_vaccine" to 10, "immunoglobulin" to 6)
    ): HospitalFacility {
        require(id.isNotBlank() && id !in hospitals && name.isNotBlank())
        require(beds > 0 && staffedBeds in 0..beds && surgeons >= 0 && initialStock.values.all { it >= 0 })
        val building = scene.create(GameObjectType.CUBE, name)
        building.transform = ObjectTransform(position = position, scale = Float3(12f, 5f, 10f))
        building.material = MaterialComponent(Float3(0.88f, 0.9f, 0.92f), 0.18f, 0.55f)
        building.collider = ColliderComponent(ColliderShape.BOX, radius = 6f, height = 5f)
        val next = HospitalFacility(id, building.id, name, position, beds, staffedBeds, surgeons, initialStock.toMap())
        hospitals[id] = next
        return next
    }

    fun admit(scene: GameObjectScene, hospitalId: String, patientId: String, radius: Float = 16f): HospitalFacility {
        require(radius.isFinite() && radius > 0f)
        val hospital = hospitals[hospitalId] ?: error("Hospital does not exist.")
        val patient = scene.find(patientId) ?: error("Patient does not exist.")
        require(patient.active && patient.type == GameObjectType.CHARACTER)
        require(distance(patient.transform.position, hospital.position) <= radius) { "Patient is not at the hospital." }
        require(hospital.staffedBeds > hospital.occupiedPatientIds.size) { "No staffed hospital bed is available." }
        val updated = hospital.copy(occupiedPatientIds = hospital.occupiedPatientIds + patientId)
        hospitals[hospitalId] = updated
        records[patientId] = (records[patientId] ?: MedicalCharacterRecord(patientId)).copy(admittedHospitalId = hospitalId)
        return updated
    }

    fun discharge(hospitalId: String, patientId: String): HospitalFacility {
        val hospital = hospitals[hospitalId] ?: error("Hospital does not exist.")
        require(patientId in hospital.occupiedPatientIds)
        val updated = hospital.copy(occupiedPatientIds = hospital.occupiedPatientIds - patientId)
        hospitals[hospitalId] = updated
        records[patientId]?.let { records[patientId] = it.copy(admittedHospitalId = null) }
        return updated
    }

    fun dispenseFromHospital(hospitalId: String, patientId: String, itemId: String, quantity: Int = 1) {
        require(quantity > 0)
        val hospital = hospitals[hospitalId] ?: error("Hospital does not exist.")
        require(patientId in hospital.occupiedPatientIds) { "Patient must be admitted before receiving hospital medicine." }
        val available = hospital.stock[itemId] ?: 0
        require(available >= quantity) { "Hospital pharmacy stock is insufficient." }
        inventory.add(patientId, itemId, quantity)
        hospitals[hospitalId] = hospital.copy(stock = hospital.stock + (itemId to available - quantity))
    }

    fun reportSymptom(characterId: String, symptom: MedicalSymptom, severity: Float, source: String = "OBSERVED"): MedicalCharacterRecord {
        require(severity.isFinite() && severity in 0f..100f)
        val record = records[characterId] ?: MedicalCharacterRecord(characterId)
        val existing = record.symptoms.firstOrNull { it.type == symptom }
        val nextSymptoms = if (existing == null) record.symptoms + CharacterSymptom(symptom, severity, elapsedHours, source)
            else record.symptoms.map { if (it.type == symptom) it.copy(severity = severity, source = source) else it }
        return record.copy(symptoms = nextSymptoms).also { records[characterId] = it }
    }

    fun diagnose(characterId: String, health: CharacterHealthState): MedicalDiagnosis {
        require(health.characterId == characterId)
        val record = records[characterId] ?: MedicalCharacterRecord(characterId)
        val observed = (record.symptoms.map { it.type } + symptomsFromHealth(health)).toSet()
        val signatures = mapOf(
            DiseaseType.INFECTION to setOf(MedicalSymptom.FEVER, MedicalSymptom.FATIGUE, MedicalSymptom.WOUND_REDNESS, MedicalSymptom.PAIN),
            DiseaseType.FEVER to setOf(MedicalSymptom.FEVER, MedicalSymptom.CHILLS, MedicalSymptom.PAIN, MedicalSymptom.FATIGUE),
            DiseaseType.POISONING to setOf(MedicalSymptom.NAUSEA, MedicalSymptom.VOMITING, MedicalSymptom.DIARRHEA, MedicalSymptom.DIZZINESS),
            DiseaseType.RESPIRATORY to setOf(MedicalSymptom.COUGH, MedicalSymptom.SHORTNESS_OF_BREATH, MedicalSymptom.FEVER, MedicalSymptom.FATIGUE)
        )
        val symptomCandidates = signatures.map { (disease, signature) ->
            val matched = signature.intersect(observed).toList()
            val confidence = if (matched.isEmpty()) 0f else (matched.size.toFloat() / signature.size * 100f).coerceAtMost(98f)
            DiagnosisCandidate(disease, confidence, matched)
        }.filter { it.confidence >= 20f }
        val laboratoryEvidence = advancedCare.labTests(characterId)
            .filter { it.status == MedicalLabTestStatus.COMPLETED }
            .mapNotNull { it.detectedDisease }.toSet()
        val candidates = (symptomCandidates + laboratoryEvidence.map { disease ->
            DiagnosisCandidate(disease, 92f, emptyList())
        }).groupBy { it.disease }.map { (_, matches) ->
            matches.maxBy { it.confidence }
        }.sortedByDescending { it.confidence }
        val emergency = health.health <= 20f || health.bleeding ||
            observed.any { it in setOf(MedicalSymptom.SHORTNESS_OF_BREATH, MedicalSymptom.CHEST_PAIN, MedicalSymptom.LOSS_OF_CONSCIOUSNESS) }
        val profileCases = advancedCare.diseaseCaseRecords(characterId)
        val diagnosis = MedicalDiagnosis(characterId, candidates, candidates.firstOrNull()?.disease, elapsedHours, emergency,
            profileCases.map { it.profileId })
        records[characterId] = record.copy(lastDiagnosis = diagnosis)
        return diagnosis
    }

    fun triage(health: CharacterHealthState, symptoms: List<CharacterSymptom> = emptyList()): MedicalTriageLevel {
        if (!health.alive) return MedicalTriageLevel.DECEASED
        val types = symptoms.map { it.type }.toSet()
        return when {
            health.health <= 15f || MedicalSymptom.LOSS_OF_CONSCIOUSNESS in types ||
                MedicalSymptom.CHEST_PAIN in types || MedicalSymptom.SHORTNESS_OF_BREATH in types -> MedicalTriageLevel.IMMEDIATE
            health.bleeding || health.health <= 40f || health.criticalInjuries.isNotEmpty() -> MedicalTriageLevel.EMERGENCY
            health.diseases.any { it.severity >= 65f } -> MedicalTriageLevel.URGENT
            health.diseases.isNotEmpty() || health.injuries.any { !it.resolved } -> MedicalTriageLevel.URGENT
            else -> MedicalTriageLevel.ROUTINE
        }
    }

    fun applyFirstAid(survival: SurvivalGameplayRuntime, characterId: String, injuryId: String, itemId: String = "first_aid"): HealthUpdate {
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        return applyFirstAid(characterId, health, injuryId, itemId).also { survival.updateMedicalHealth(characterId, it.state) }
    }

    fun applyFirstAid(characterId: String, health: CharacterHealthState, injuryId: String, itemId: String = "first_aid"): HealthUpdate {
        require(health.characterId == characterId && health.alive)
        require(health.injuries.any { it.id == injuryId && !it.resolved }) { "Active injury not found." }
        inventory.remove(characterId, itemId, 1)
        val result = HealthInjuryDiseaseSystem.treatInjury(health, injuryId, 35f)
        records[characterId] = (records[characterId] ?: MedicalCharacterRecord(characterId))
            .copy(triage = triage(result.state))
        return result
    }

    fun applyBandage(survival: SurvivalGameplayRuntime, characterId: String, injuryId: String): HealthUpdate {
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        return applyBandage(characterId, health, injuryId).also { survival.updateMedicalHealth(characterId, it.state) }
    }

    fun applyBandage(characterId: String, health: CharacterHealthState, injuryId: String): HealthUpdate {
        require(health.characterId == characterId && health.alive)
        val injury = health.injuries.firstOrNull { it.id == injuryId && !it.resolved } ?: error("Active injury not found.")
        require(injury.type in setOf(InjuryType.WOUND, InjuryType.BURN)) { "Bandages are not suitable for this injury type." }
        inventory.remove(characterId, "medical_bandage", 1)
        return HealthInjuryDiseaseSystem.treatInjury(health, injuryId, 24f)
    }

    fun administerMedication(survival: SurvivalGameplayRuntime, characterId: String, itemId: String): HealthUpdate {
        val health = survival.state(characterId)?.health ?: error("Character health state is not registered.")
        return administerMedication(characterId, health, itemId).also { survival.updateMedicalHealth(characterId, it.state) }
    }

    fun administerMedication(characterId: String, health: CharacterHealthState, itemId: String): HealthUpdate {
        require(health.characterId == characterId && health.alive)
        val medicine = medications[itemId] ?: error("Medication is not registered.")
        val disease = health.diseases.firstOrNull { it.type in medicine.diseaseTargets && it.stage != DiseaseStage.RECOVERING }
        val injury = health.injuries.firstOrNull { !it.resolved && it.type in medicine.injuryTargets }
        require(disease != null || injury != null || medicine.healthRestoration > 0f) {
            "No current condition matches this medication."
        }
        inventory.remove(characterId, itemId, 1)
        var state = health
        val events = mutableListOf<HealthEvent>()
        if (disease != null) {
            val treated = HealthInjuryDiseaseSystem.treatDisease(state, disease.type, medicine.effectiveness)
            state = treated.state; events += treated.events
        }
        if (injury != null) {
            val treated = HealthInjuryDiseaseSystem.treatInjury(state, injury.id, medicine.effectiveness)
            state = treated.state; events += treated.events
        }
        if (medicine.healthRestoration > 0f) {
            val restored = HealthInjuryDiseaseSystem.restoreHealth(state, medicine.healthRestoration)
            state = restored.state; events += restored.events
        }
        return HealthUpdate(state, events)
    }

    fun createAmbulance(scene: GameObjectScene, name: String = "Emergency ambulance", position: Float3 = Float3()): String {
        val vehicle = scene.createVehicle(VehicleKind.AMBULANCE, name, position)
        scene.setVehicleLighting(vehicle.rootId, headlights = true, emergency = true)
        scene.setVehicleSiren(vehicle.rootId, true)
        advancedCare.registerAmbulance(vehicle.rootId)
        return vehicle.rootId
    }

    fun dispatchAmbulance(scene: GameObjectScene, ambulanceId: String, patientId: String, hospitalId: String? = null): AmbulanceMission {
        require(missions.values.none { it.ambulanceId == ambulanceId && it.status in setOf(AmbulanceMissionStatus.TO_PATIENT, AmbulanceMissionStatus.PICKUP, AmbulanceMissionStatus.TO_HOSPITAL) }) {
            "Ambulance already has an active mission."
        }
        val ambulance = scene.find(ambulanceId) ?: error("Ambulance does not exist.")
        val patient = scene.find(patientId) ?: error("Patient does not exist.")
        require(ambulance.vehicle?.kind == VehicleKind.AMBULANCE && patient.type == GameObjectType.CHARACTER && patient.active)
        val hospital = if (hospitalId != null) hospitals[hospitalId] ?: error("Hospital does not exist.")
            else hospitals.values.filter { it.staffedBeds > it.occupiedPatientIds.size }
                .minByOrNull { distance(it.position, patient.transform.position) } ?: error("No staffed hospital bed is available.")
        require(hospital.staffedBeds > hospital.occupiedPatientIds.size) { "The selected hospital has no staffed bed available." }
        val dx = ambulance.transform.position.x - patient.transform.position.x
        val dz = ambulance.transform.position.z - patient.transform.position.z
        val length = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
        val approach = Float3(patient.transform.position.x + dx / length * 3f, patient.transform.position.y,
            patient.transform.position.z + dz / length * 3f)
        val id = "ambulance-mission-$nextId"
        nextId++
        VehicleNavigationSystem.start(scene, ambulanceId, listOf(approach), targetSpeed = 13f, waypointRadius = 3f)
        val mission = AmbulanceMission(id, ambulanceId, patientId, hospital.id, AmbulanceMissionStatus.TO_PATIENT, elapsedHours)
        missions[id] = mission
        return mission
    }

    fun startSurgery(
        survival: SurvivalGameplayRuntime, patientId: String, hospitalId: String, injuryId: String,
        type: SurgicalProcedureType, durationSeconds: Float = 60f
    ): SurgicalProcedure {
        val health = survival.state(patientId)?.health ?: error("Patient health state is not registered.")
        require(health.alive) { "The patient must be alive for surgery." }
        val injury = health.injuries.firstOrNull { it.id == injuryId && !it.resolved }
            ?: error("The selected patient does not have an active injury for this procedure.")
        val compatible = when (type) {
            SurgicalProcedureType.WOUND_REPAIR -> injury.type == InjuryType.WOUND || injury.type == InjuryType.CONTUSION
            SurgicalProcedureType.FRACTURE_FIXATION -> injury.type == InjuryType.FRACTURE
            SurgicalProcedureType.BURN_DEBRIDEMENT -> injury.type == InjuryType.BURN
            SurgicalProcedureType.TRAUMA_SURGERY -> injury.severity >= 60f
        }
        require(compatible) { "The selected procedure is not appropriate for this injury type." }
        return startSurgery(patientId, hospitalId, injuryId, type, durationSeconds)
    }

    private fun startSurgery(
        patientId: String, hospitalId: String, injuryId: String,
        type: SurgicalProcedureType, durationSeconds: Float = 60f
    ): SurgicalProcedure {
        require(durationSeconds.isFinite() && durationSeconds in 1f..7200f)
        val hospital = hospitals[hospitalId] ?: error("Hospital does not exist.")
        require(patientId in hospital.occupiedPatientIds && hospital.surgeons > 0)
        require(procedures.values.count { it.hospitalId == hospitalId && it.status == ProcedureStatus.IN_PROGRESS } < hospital.surgeons) {
            "All surgical teams are currently occupied."
        }
        val availableKits = hospital.stock["sterile_surgical_kit"] ?: 0
        require(availableKits > 0) { "The hospital has no sterile surgical kits." }
        require(HospitalDepartment.SURGERY in hospital.departments)
        val procedureId = "procedure-$nextId"; nextId++
        val procedure = SurgicalProcedure(procedureId, patientId, hospitalId, injuryId, type, durationSeconds,
            status = ProcedureStatus.IN_PROGRESS)
        hospitals[hospitalId] = hospital.copy(stock = hospital.stock + ("sterile_surgical_kit" to availableKits - 1))
        procedures[procedureId] = procedure
        return procedure
    }

    fun advance(scene: GameObjectScene, survival: SurvivalGameplayRuntime, deltaSeconds: Float): MedicalEmergencyUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        if (deltaSeconds == 0f) return MedicalEmergencyUpdate(snapshot(), emptyList())
        val events = mutableListOf<String>()
        events += advancedCare.advance(deltaSeconds, survival)
        advancedCare.organProcedures().forEach { surgicalAnatomy.advance(scene, it) }
        elapsedHours += deltaSeconds / 3600f
        val active = scene.all().filter { it.active && it.type == GameObjectType.CHARACTER && it.character != null }
        active.forEach { character ->
            val health = survival.state(character.id)?.health ?: return@forEach
            val current = records[character.id] ?: MedicalCharacterRecord(character.id)
            records[character.id] = current.copy(symptoms = deriveSymptoms(health, current.symptoms))
            val triageLevel = triage(health, records.getValue(character.id).symptoms)
            val condition = when {
                !health.alive -> HealthConditionStatus.DECEASED
                triageLevel == MedicalTriageLevel.IMMEDIATE || triageLevel == MedicalTriageLevel.EMERGENCY -> HealthConditionStatus.CRITICAL
                health.diseases.any { it.stage == DiseaseStage.ACTIVE } || health.injuries.any { !it.resolved } -> HealthConditionStatus.UNDER_TREATMENT
                health.diseases.any { it.stage == DiseaseStage.RECOVERING } -> HealthConditionStatus.RECOVERING
                triageLevel == MedicalTriageLevel.URGENT -> HealthConditionStatus.OBSERVATION
                else -> HealthConditionStatus.STABLE
            }
            records[character.id] = records.getValue(character.id).copy(triage = triageLevel, conditionStatus = condition)
            if (health.diseases.isNotEmpty() || health.injuries.any { !it.resolved }) {
                val previousPrimary = records[character.id]?.lastDiagnosis?.primary
                val diagnosis = diagnose(character.id, health)
                if (diagnosis.primary != null && diagnosis.primary != previousPrimary)
                    events += "DIAGNOSIS_UPDATED:${character.id}:${diagnosis.primary}"
            }
        }
        // Automatically dispatch a free ambulance for immediate/emergency triage when a hospital exists.
        if (hospitals.isNotEmpty()) {
            active.filter { character ->
                val record = records[character.id]
                record != null && record.triage in setOf(MedicalTriageLevel.IMMEDIATE, MedicalTriageLevel.EMERGENCY) &&
                    record.admittedHospitalId == null &&
                    missions.values.none { it.patientId == character.id && it.status !in setOf(
                        AmbulanceMissionStatus.FAILED, AmbulanceMissionStatus.CANCELLED) }
            }.forEach { patient ->
                val freeAmbulance = scene.all().filter { it.active && it.vehicle?.kind == VehicleKind.AMBULANCE }
                    .firstOrNull { ambulance -> missions.values.none { it.ambulanceId == ambulance.id && it.status in setOf(
                        AmbulanceMissionStatus.TO_PATIENT, AmbulanceMissionStatus.PICKUP, AmbulanceMissionStatus.TO_HOSPITAL) } }
                if (freeAmbulance != null) {
                    try {
                        dispatchAmbulance(scene, freeAmbulance.id, patient.id)
                        events += "EMERGENCY_AMBULANCE_DISPATCHED:${patient.id}:${freeAmbulance.id}"
                    } catch (_: IllegalArgumentException) {
                        events += "EMERGENCY_AMBULANCE_UNAVAILABLE:${patient.id}"
                    }
                }
            }
        }
        // Pathogen-specific close-contact spread uses each catalog profile's route and infectiousness.
        active.forEach { source ->
            val sourceHealth = survival.state(source.id)?.health ?: return@forEach
            sourceHealth.diseases.filter { it.stage == DiseaseStage.ACTIVE }.forEach { disease ->
                val specificCases = advancedCare.diseaseCaseRecords(source.id).filter {
                    MedicalDiseaseCatalog.get(it.profileId)?.engineType == disease.type
                }
                val transmissionProfiles = if (specificCases.isNotEmpty()) specificCases.mapNotNull {
                    MedicalDiseaseCatalog.get(it.profileId)
                }.filter { it.transmission in setOf(DiseaseTransmission.RESPIRATORY, DiseaseTransmission.CONTACT) }
                else emptyList()
                val routes = if (transmissionProfiles.isNotEmpty()) transmissionProfiles else emptyList()
                val genericInfectiousness = when (disease.type) {
                    DiseaseType.INFECTION -> 0.32f
                    DiseaseType.RESPIRATORY, DiseaseType.FEVER -> 0.85f
                    DiseaseType.POISONING -> 0f
                }
                val exposureTargets = if (routes.isNotEmpty()) routes.map { it.id to it.infectiousness }
                    else listOf("generic:${disease.type.name}" to genericInfectiousness)
                exposureTargets.filter { it.second > 0f }.forEach { (pathogenId, infectiousness) ->
                    active.filter { it.id != source.id && distance(it.transform.position, source.transform.position) <= 3f }.forEach { target ->
                        val targetHealth = survival.state(target.id)?.health ?: return@forEach
                        if (!targetHealth.alive) return@forEach
                        if (advancedCare.diseaseCaseRecords(target.id).any { it.profileId == pathogenId }) return@forEach
                        if (pathogenId.startsWith("generic:") && targetHealth.diseases.any { it.type == disease.type && it.stage != DiseaseStage.RECOVERING }) return@forEach
                        val protection = if (pathogenId.startsWith("generic:"))
                            (targetHealth.immunity * 0.008f).coerceIn(0f, 0.8f)
                            else advancedCare.protection(target.id, pathogenId) / 100f
                        val key = target.id to pathogenId
                        val load = (exposureHours[key] ?: 0f) + deltaSeconds / 3600f * infectiousness * (1f - protection)
                        exposureHours[key] = load
                        if (load >= 0.025f) {
                            val contracted = if (pathogenId.startsWith("generic:"))
                                advancedCare.infect(targetHealth, pathogenId, disease.type,
                                    (disease.severity * 0.55f).coerceIn(8f, 55f),
                                    if (disease.type == DiseaseType.INFECTION) 10f else 4f)
                            else advancedCare.contractDisease(targetHealth, pathogenId, (disease.severity * 0.55f).coerceIn(8f, 55f))
                            survival.updateMedicalHealth(target.id, contracted.state)
                            exposureHours.remove(key)
                            events += "PATHOGEN_TRANSMITTED:${source.id}:${target.id}:$pathogenId"
                        }
                    }
                }
            }
        }
        procedures.values.filter { it.status == ProcedureStatus.IN_PROGRESS }.toList().forEach { procedure ->
            val patientHealth = survival.state(procedure.patientId)?.health
            if (patientHealth == null || !patientHealth.alive) {
                procedures[procedure.id] = procedure.copy(status = ProcedureStatus.FAILED)
                events += "SURGERY_FAILED:${procedure.id}"
            } else {
                val elapsed = procedure.elapsedSeconds + deltaSeconds
                if (elapsed >= procedure.durationSeconds) {
                    if (patientHealth.injuries.none { it.id == procedure.injuryId && !it.resolved }) {
                    procedures[procedure.id] = procedure.copy(status = ProcedureStatus.FAILED)
                    events += "SURGERY_FAILED_INJURY_NOT_FOUND:${procedure.id}"
                    return@forEach
                }
                val treated = HealthInjuryDiseaseSystem.treatInjury(patientHealth, procedure.injuryId, 85f)
                    val recovered = if (treated.state.health < treated.state.maximumHealth * 0.65f)
                        HealthInjuryDiseaseSystem.restoreHealth(treated.state, 18f).state else treated.state
                    survival.updateMedicalHealth(procedure.patientId, recovered)
                    procedures[procedure.id] = procedure.copy(elapsedSeconds = procedure.durationSeconds, status = ProcedureStatus.COMPLETED)
                    events += "SURGERY_COMPLETED:${procedure.id}"
                } else procedures[procedure.id] = procedure.copy(elapsedSeconds = elapsed)
            }
        }
        advanceAmbulances(scene, survival, deltaSeconds, events)
        return MedicalEmergencyUpdate(snapshot(), events)
    }

    private fun advanceAmbulances(scene: GameObjectScene, survival: SurvivalGameplayRuntime, dt: Float, events: MutableList<String>) {
        missions.values.filter { it.status in setOf(AmbulanceMissionStatus.TO_PATIENT, AmbulanceMissionStatus.PICKUP, AmbulanceMissionStatus.TO_HOSPITAL) }
            .toList().forEach { mission ->
                val ambulance = scene.find(mission.ambulanceId)
                val patient = scene.find(mission.patientId)
                val hospital = hospitals[mission.hospitalId]
                if (ambulance?.active != true || ambulance.vehicle == null || patient?.active != true || hospital == null) {
                    missions[mission.id] = mission.copy(status = AmbulanceMissionStatus.FAILED, failureReason = "Vehicle, patient or hospital unavailable.")
                    events += "AMBULANCE_MISSION_FAILED:${mission.id}"
                    return@forEach
                }
                val input = VehicleNavigationSystem.advance(scene, mission.ambulanceId, dt)
                VehicleSystem.advance(scene, mission.ambulanceId, input, dt)
                val navStatus = scene.find(mission.ambulanceId)?.vehicle?.navigation?.status
                when (mission.status) {
                    AmbulanceMissionStatus.TO_PATIENT -> {
                        if (navStatus == "BLOCKED" && scene.find(mission.ambulanceId)?.vehicle?.navigation?.enabled == false) {
                            missions[mission.id] = mission.copy(status = AmbulanceMissionStatus.FAILED, failureReason = "Patient cannot be reached.")
                        } else if (distance(ambulance.transform.position, patient.transform.position) <= 7f) {
                            try {
                                transport.board(scene, mission.ambulanceId, mission.patientId, radius = 7.5f)
                                val hx = hospital.position.x - ambulance.transform.position.x
                                val hz = hospital.position.z - ambulance.transform.position.z
                                val hl = sqrt(hx * hx + hz * hz).coerceAtLeast(0.001f)
                                val hospitalApproach = Float3(hospital.position.x - hx / hl * 11f, hospital.position.y, hospital.position.z - hz / hl * 11f)
                                VehicleNavigationSystem.start(scene, mission.ambulanceId, listOf(hospitalApproach), 12f, 4f)
                                missions[mission.id] = mission.copy(status = AmbulanceMissionStatus.TO_HOSPITAL)
                                events += "AMBULANCE_PATIENT_PICKED_UP:${mission.patientId}"
                            } catch (_: IllegalArgumentException) {
                                missions[mission.id] = mission.copy(status = AmbulanceMissionStatus.FAILED, failureReason = "Patient pickup failed.")
                            }
                        }
                    }
                    AmbulanceMissionStatus.TO_HOSPITAL -> {
                        survival.state(mission.patientId)?.health?.let { patientHealth ->
                            val care = advancedCare.provideEnRouteCare(mission.ambulanceId, patientHealth)
                            if (care.state != patientHealth) {
                                survival.updateMedicalHealth(mission.patientId, care.state)
                                care.events.forEach { events += "${it.type}:${it.characterId}:${it.detail}" }
                            }
                        }
                        transport.advance(scene, dt)
                        if (navStatus == "ARRIVED" || distance(ambulance.transform.position, hospital.position) <= 12f) {
                            try {
                                transport.exit(scene, mission.ambulanceId, mission.patientId)
                                admit(scene, hospital.id, mission.patientId, radius = 18f)
                                missions[mission.id] = mission.copy(status = AmbulanceMissionStatus.ARRIVED)
                                scene.setVehicleSiren(mission.ambulanceId, false)
                                scene.setVehicleLighting(mission.ambulanceId, true, false)
                                events += "AMBULANCE_PATIENT_ADMITTED:${mission.patientId}:${hospital.id}"
                            } catch (_: IllegalArgumentException) {
                                missions[mission.id] = mission.copy(status = AmbulanceMissionStatus.FAILED, failureReason = "Hospital admission failed.")
                            }
                        }
                    }
                    else -> Unit
                }
            }
        transport.advance(scene, dt)
    }

    private fun deriveSymptoms(health: CharacterHealthState, previous: List<CharacterSymptom>): List<CharacterSymptom> {
        val derived = linkedMapOf<MedicalSymptom, Float>()
        advancedCare.diseaseCaseRecords(health.characterId).forEach { case ->
            val profile = MedicalDiseaseCatalog.get(case.profileId) ?: return@forEach
            profile.symptoms.forEach { (symptom, weight) ->
                derived[symptom] = maxOf(derived[symptom] ?: 0f, weight * case.severity / 100f)
            }
        }
        health.diseases.forEach { disease ->
            when (disease.type) {
                DiseaseType.INFECTION -> { derived[MedicalSymptom.FEVER] = disease.severity * 0.55f; derived[MedicalSymptom.FATIGUE] = disease.severity * 0.65f }
                DiseaseType.FEVER -> { derived[MedicalSymptom.FEVER] = disease.severity; derived[MedicalSymptom.CHILLS] = disease.severity * 0.7f; derived[MedicalSymptom.PAIN] = disease.severity * 0.35f }
                DiseaseType.POISONING -> { derived[MedicalSymptom.NAUSEA] = disease.severity * 0.8f; derived[MedicalSymptom.VOMITING] = disease.severity * 0.55f; derived[MedicalSymptom.DIZZINESS] = disease.severity * 0.4f }
                DiseaseType.RESPIRATORY -> { derived[MedicalSymptom.COUGH] = disease.severity * 0.75f; derived[MedicalSymptom.SHORTNESS_OF_BREATH] = disease.severity * 0.45f; derived[MedicalSymptom.FEVER] = disease.severity * 0.35f }
            }
        }
        health.injuries.filterNot { it.resolved }.forEach { injury ->
            derived[MedicalSymptom.PAIN] = maxOf(derived[MedicalSymptom.PAIN] ?: 0f, injury.severity * 0.7f)
            if (injury.bleedingPerHour > 0f) derived[MedicalSymptom.BLEEDING] = (injury.bleedingPerHour * 120f).coerceAtMost(100f)
            if (injury.infected) derived[MedicalSymptom.WOUND_REDNESS] = injury.severity * 0.6f
            if (injury.type == InjuryType.BURN) derived[MedicalSymptom.BURNING_SKIN] = injury.severity
            if (injury.type == InjuryType.CONTUSION || injury.type == InjuryType.FRACTURE) derived[MedicalSymptom.SWELLING] = injury.severity * 0.5f
        }
        val manual = previous.filter { it.source != "DERIVED" }
        val auto = derived.map { (type, severity) -> CharacterSymptom(type, severity.coerceIn(0f, 100f), elapsedHours, "DERIVED") }
        return (manual + auto).distinctBy { it.type }.take(32)
    }

    private fun symptomsFromHealth(health: CharacterHealthState): Set<MedicalSymptom> = deriveSymptoms(health, emptyList()).map { it.type }.toSet()

    fun snapshot() = MedicalEmergencySnapshot(records.values.toList(), hospitals.values.toList(), procedures.values.toList(), missions.values.toList(), transport.snapshot(), elapsedHours, advancedCare.snapshot())

    private fun distance(a: Float3, b: Float3): Float {
        val x = a.x - b.x; val y = a.y - b.y; val z = a.z - b.z
        return sqrt(x * x + y * y + z * z)
    }
}
