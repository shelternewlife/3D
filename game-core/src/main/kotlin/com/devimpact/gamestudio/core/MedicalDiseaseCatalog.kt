package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class DiseaseTransmission { RESPIRATORY, CONTACT, FOODBORNE, WATERBORNE, VECTOR, BLOODBORNE, ENVIRONMENTAL, NONE }
@Serializable
enum class DiseaseSystem { RESPIRATORY, DIGESTIVE, SKIN, NERVOUS, CIRCULATORY, URINARY, SYSTEMIC, TOXICOLOGICAL }
@Serializable
data class DiseaseProfile(
    val id: String, val displayName: String, val category: DiseaseSystem,
    val engineType: DiseaseType, val transmission: DiseaseTransmission,
    val incubationHours: Float, val infectiousness: Float,
    val symptoms: Map<MedicalSymptom, Float>,
    val treatmentItemIds: Set<String>, val labMarkers: Map<String, Float>,
    val untreatedSeverityPerHour: Float = 0.12f
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank())
        require(incubationHours.isFinite() && incubationHours >= 0f)
        require(infectiousness.isFinite() && infectiousness in 0f.0.1f)
        require(untreatedSeverityPerHour.isFinite() && untreatedSeverityPerHour >= 0f)
        require(symptoms.values.all { it.isFinite() && it in 0f.0.100f })
        require(labMarkers.values.all { it.isFinite() && it >= 0f })
    }
}

/** Deterministic game-world disease reference data. It is not a real-world medical database. */
object MedicalDiseaseCatalog {
    private fun profile(
        id: String, name: String, system: DiseaseSystem, type: DiseaseType,
        route: DiseaseTransmission, incubation: Float, contagious: Float,
        symptoms: Map<MedicalSymptom, Float>, medicines: Set<String>,
        markers: Map<String, Float>, progression: Float = 0.12f
    ) = DiseaseProfile(id, name, system, type, route, incubation, contagious, symptoms, medicines, markers, progression)

    private val entries = listOf(
        profile("influenza-a","Influenza A",DiseaseSystem.RESPIRATORY,DiseaseType.RESPIRATORY,DiseaseTransmission.RESPIRATORY,24f,0.82f,mapOf(MedicalSymptom.FEVER to 70f,MedicalSymptom.COUGH to 65f,MedicalSymptom.CHILLS to 55f,MedicalSymptom.FATIGUE to 75f),"antiviral".let { setOf(it) },mapOf("viral_load" to 82f,"inflammation" to 60f)),
        profile("influenza-b","Influenza B",DiseaseSystem.RESPIRATORY,DiseaseType.RESPIRATORY,DiseaseTransmission.RESPIRATORY,30f,0.74f,mapOf(MedicalSymptom.FEVER to 62f,MedicalSymptom.COUGH to 58f,MedicalSymptom.FATIGUE to 68f),setOf("antiviral"),mapOf("viral_load" to 70f,"inflammation" to 52f)),
        profile("common-cold","Common cold",DiseaseSystem.RESPIRATORY,DiseaseType.RESPIRATORY,DiseaseTransmission.RESPIRATORY,18f,0.48f,mapOf(MedicalSymptom.COUGH to 35f,MedicalSymptom.FATIGUE to 25f),emptySet(),mapOf("viral_load" to 35f)),
        profile("pneumonia","Pneumonia",DiseaseSystem.RESPIRATORY,DiseaseType.RESPIRATORY,DiseaseTransmission.RESPIRATORY,48f,0.30f,mapOf(MedicalSymptom.FEVER to 75f,MedicalSymptom.COUGH to 82f,MedicalSymptom.SHORTNESS_OF_BREATH to 88f,MedicalSymptom.CHEST_PAIN to 50f),setOf("antibiotic"),mapOf("inflammation" to 90f,"oxygenation_deficit" to 75f),0.35f),
        profile("bronchitis","Acute bronchitis",DiseaseSystem.RESPIRATORY,DiseaseType.RESPIRATORY,DiseaseTransmission.RESPIRATORY,24f,0.42f,mapOf(MedicalSymptom.COUGH to 70f,MedicalSymptom.FATIGUE to 35f),setOf("analgesic"),mapOf("airway_inflammation" to 62f)),
        profile("tuberculosis","Tuberculosis",DiseaseSystem.RESPIRATORY,DiseaseType.INFECTION,DiseaseTransmission.RESPIRATORY,720f,0.58f,mapOf(MedicalSymptom.COUGH to 75f,MedicalSymptom.FATIGUE to 72f,MedicalSymptom.FEVER to 48f),setOf("antibiotic"),mapOf("bacterial_load" to 86f,"inflammation" to 72f),0.24f),
        profile("gastroenteritis","Gastroenteritis",DiseaseSystem.DIGESTIVE,DiseaseType.INFECTION,DiseaseTransmission.FOODBORNE,12f,0.52f,mapOf(MedicalSymptom.NAUSEA to 75f,MedicalSymptom.VOMITING to 70f,MedicalSymptom.DIARRHEA to 82f,MedicalSymptom.FEVER to 30f),setOf("antibiotic"),mapOf("stool_pathogen" to 72f,"dehydration" to 55f)),
        profile("salmonellosis","Salmonellosis",DiseaseSystem.DIGESTIVE,DiseaseType.INFECTION,DiseaseTransmission.FOODBORNE,18f,0.64f,mapOf(MedicalSymptom.FEVER to 65f,MedicalSymptom.DIARRHEA to 78f,MedicalSymptom.VOMITING to 54f),setOf("antibiotic"),mapOf("bacterial_load" to 80f)),
        profile("cholera","Cholera",DiseaseSystem.DIGESTIVE,DiseaseType.INFECTION,DiseaseTransmission.WATERBORNE,10f,0.92f,mapOf(MedicalSymptom.DIARRHEA to 100f,MedicalSymptom.DEHYDRATION to 95f,MedicalSymptom.VOMITING to 70f),setOf("antibiotic"),mapOf("stool_pathogen" to 96f,"electrolyte_loss" to 98f),0.6f),
        profile("hepatitis-a","Hepatitis A",DiseaseSystem.DIGESTIVE,DiseaseType.INFECTION,DiseaseTransmission.FOODBORNE,672f,0.42f,mapOf(MedicalSymptom.NAUSEA to 52f,MedicalSymptom.FATIGUE to 75f,MedicalSymptom.FEVER to 35f),emptySet(),mapOf("liver_injury" to 78f)),
        profile("cellulitis","Cellulitis",DiseaseSystem.SKIN,DiseaseType.INFECTION,DiseaseTransmission.CONTACT,24f,0.12f,mapOf(MedicalSymptom.WOUND_REDNESS to 90f,MedicalSymptom.SWELLING to 78f,MedicalSymptom.PAIN to 70f,MedicalSymptom.FEVER to 38f),setOf("antibiotic","antiseptic"),mapOf("bacterial_load" to 70f,"inflammation" to 82f)),
        profile("impetigo","Impetigo",DiseaseSystem.SKIN,DiseaseType.INFECTION,DiseaseTransmission.CONTACT,48f,0.48f,mapOf(MedicalSymptom.WOUND_REDNESS to 70f,MedicalSymptom.SWELLING to 35f),setOf("antibiotic","antiseptic"),mapOf("skin_pathogen" to 68f)),
        profile("meningitis","Meningitis",DiseaseSystem.NERVOUS,DiseaseType.INFECTION,DiseaseTransmission.RESPIRATORY,72f,0.25f,mapOf(MedicalSymptom.FEVER to 88f,MedicalSymptom.HEADACHE to 92f,MedicalSymptom.CONFUSION to 80f,MedicalSymptom.LOSS_OF_CONSCIOUSNESS to 40f),setOf("antibiotic"),mapOf("cerebrospinal_inflammation" to 95f),0.7f),
        profile("sepsis","Sepsis",DiseaseSystem.SYSTEMIC,DiseaseType.INFECTION,DiseaseTransmission.NONE,0f,0f,mapOf(MedicalSymptom.FEVER to 90f,MedicalSymptom.CONFUSION to 75f,MedicalSymptom.FATIGUE to 95f),setOf("antibiotic"),mapOf("systemic_inflammation" to 98f,"lactate" to 88f),0.9f),
        profile("malaria","Malaria",DiseaseSystem.SYSTEMIC,DiseaseType.INFECTION,DiseaseTransmission.VECTOR,240f,0.0f,mapOf(MedicalSymptom.FEVER to 92f,MedicalSymptom.CHILLS to 90f,MedicalSymptom.FATIGUE to 85f),setOf("antimalarial"),mapOf("parasite_load" to 90f)),
        profile("dengue","Dengue fever",DiseaseSystem.SYSTEMIC,DiseaseType.FEVER,DiseaseTransmission.VECTOR,96f,0.0f,mapOf(MedicalSymptom.FEVER to 95f,MedicalSymptom.PAIN to 88f,MedicalSymptom.NAUSEA to 50f),setOf("supportive_care"),mapOf("viral_marker" to 88f,"platelet_deficit" to 70f)),
        profile("urinary-infection","Urinary tract infection",DiseaseSystem.URINARY,DiseaseType.INFECTION,DiseaseTransmission.NONE,24f,0.0f,mapOf(MedicalSymptom.FEVER to 35f,MedicalSymptom.PAIN to 65f,MedicalSymptom.FATIGUE to 32f),setOf("antibiotic"),mapOf("urine_bacteria" to 82f)),
        profile("food-poisoning","Food poisoning",DiseaseSystem.TOXICOLOGICAL,DiseaseType.POISONING,DiseaseTransmission.FOODBORNE,2f,0.0f,mapOf(MedicalSymptom.NAUSEA to 85f,MedicalSymptom.VOMITING to 80f,MedicalSymptom.DIARRHEA to 65f),setOf("antidote","supportive_care"),mapOf("toxin_marker" to 86f)),
        profile("carbon-monoxide","Carbon monoxide poisoning",DiseaseSystem.TOXICOLOGICAL,DiseaseType.POISONING,DiseaseTransmission.ENVIRONMENTAL,0f,0.0f,mapOf(MedicalSymptom.DIZZINESS to 82f,MedicalSymptom.CONFUSION to 72f,MedicalSymptom.HEADACHE to 88f),setOf("oxygen"),mapOf("carboxyhemoglobin" to 92f),0.5f),
        profile("heatstroke","Heatstroke",DiseaseSystem.SYSTEMIC,DiseaseType.FEVER,DiseaseTransmission.NONE,0f,0.0f,mapOf(MedicalSymptom.CONFUSION to 78f,MedicalSymptom.DIZZINESS to 75f,MedicalSymptom.NAUSEA to 55f),setOf("cooling_kit"),mapOf("core_temperature" to 41f),0.8f),
        profile("tetanus","Tetanus",DiseaseSystem.NERVOUS,DiseaseType.INFECTION,DiseaseTransmission.NONE,168f,0.0f,mapOf(MedicalSymptom.PAIN to 85f,MedicalSymptom.MUSCLE_SPASM to 90f,MedicalSymptom.FEVER to 40f),setOf("antibiotic","antitoxin"),mapOf("toxin_marker" to 92f),0.65f),
        profile("rabies","Rabies",DiseaseSystem.NERVOUS,DiseaseType.INFECTION,DiseaseTransmission.BLOODBORNE,720f,0.0f,mapOf(MedicalSymptom.FEVER to 55f,MedicalSymptom.CONFUSION to 92f,MedicalSymptom.MUSCLE_SPASM to 78f),setOf("rabies_vaccine","immunoglobulin"),mapOf("viral_marker" to 95f),0.8f),
        profile("measles","Measles",DiseaseSystem.SYSTEMIC,DiseaseType.INFECTION,DiseaseTransmission.RESPIRATORY,240f,0.95f,mapOf(MedicalSymptom.FEVER to 85f,MedicalSymptom.COUGH to 68f,MedicalSymptom.SKIN_RASH to 92f),setOf("supportive_care"),mapOf("viral_marker" to 90f)),
        profile("norovirus","Norovirus",DiseaseSystem.DIGESTIVE,DiseaseType.INFECTION,DiseaseTransmission.CONTACT,18f,0.94f,mapOf(MedicalSymptom.VOMITING to 92f,MedicalSymptom.DIARRHEA to 90f,MedicalSymptom.NAUSEA to 88f),setOf("supportive_care"),mapOf("stool_pathogen" to 91f))
    ).associateBy { it.id }

    fun all(): List<DiseaseProfile> = entries.values.toList()
    fun get(id: String): DiseaseProfile? = entries[id.lowercase()]
    fun search(query: String): List<DiseaseProfile> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return all()
        return entries.values.filter { it.id.contains(q) || it.displayName.lowercase().contains(q) || it.category.name.lowercase().contains(q) }
    }
}
