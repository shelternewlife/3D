package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.ln
import kotlin.math.sqrt

@Serializable
data class BiodiversityTraitProfile(
    val speciesId: String,
    val bodyMassKg: Float,
    val trophicRole: EcosystemTrophicRole,
    val mobility: Float,
    val habitatSpecialization: Float,
    val dietBreadth: Float
) {
    init {
        require(speciesId.isNotBlank())
        require(bodyMassKg.isFinite() && bodyMassKg > 0f)
        require(listOf(mobility, habitatSpecialization, dietBreadth).all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class BiodiversitySnapshot(
    val version: Int = 1,
    val traits: List<BiodiversityTraitProfile> = emptyList()
) {
    init {
        require(version == 1)
        require(traits.map { it.speciesId }.distinct().size == traits.size)
    }
}

@Serializable
enum class BiodiversityRisk { NOT_ASSESSED, LOW, MODERATE, HIGH, CRITICAL }

data class BiodiversitySpeciesStatus(
    val speciesId: String,
    val totalPopulation: Float,
    val occupiedHabitatCount: Int,
    val relativeAbundance: Float,
    val risk: BiodiversityRisk,
    val priorityScore: Float
)

data class BiodiversityHabitatReport(
    val habitatId: String,
    val speciesRichness: Int,
    val totalPopulation: Float,
    val shannonDiversity: Float,
    val simpsonDiversity: Float,
    val pielouEvenness: Float,
    val effectiveSpeciesNumber: Float,
    val functionalDiversity: Float,
    val trophicRoleCount: Int,
    val rareSpeciesIds: List<String>
)

data class BiodiversityPairReport(
    val firstHabitatId: String,
    val secondHabitatId: String,
    val jaccardSimilarity: Float,
    val speciesTurnover: Float
)

data class BiodiversityReport(
    val totalSpecies: Int,
    val observedSpecies: Int,
    val totalPopulation: Float,
    val globalShannonDiversity: Float,
    val globalSimpsonDiversity: Float,
    val habitatReports: List<BiodiversityHabitatReport>,
    val speciesStatuses: List<BiodiversitySpeciesStatus>,
    val habitatComparisons: List<BiodiversityPairReport>,
    val conservationPrioritySpecies: List<String>
)

/**
 * Calculates taxonomic, abundance, functional and between-habitat biodiversity from measured
 * ecosystem population estimates. It does not invent organisms: all abundance values come
 * from EcosystemSnapshot, while trait profiles are explicit user-authored ecological inputs.
 */
class BiodiversitySystem(initial: BiodiversitySnapshot = BiodiversitySnapshot()) {
    private val traits = linkedMapOf<String, BiodiversityTraitProfile>().apply {
        initial.traits.forEach { put(it.speciesId, it) }
    }

    fun registerTraits(profile: BiodiversityTraitProfile) {
        require(profile.speciesId !in traits) { "Traits already registered for ${profile.speciesId}." }
        traits[profile.speciesId] = profile
    }

    fun updateTraits(profile: BiodiversityTraitProfile) {
        require(profile.speciesId in traits) { "Unknown species: ${profile.speciesId}" }
        traits[profile.speciesId] = profile
    }

    fun removeTraits(speciesId: String): Boolean = traits.remove(speciesId) != null

    fun snapshot(): BiodiversitySnapshot = BiodiversitySnapshot(traits = traits.values.toList())

    fun analyze(ecosystem: EcosystemSnapshot): BiodiversityReport {
        require(ecosystem.species.all { it.id in traits }) {
            "Register functional trait profiles for every ecosystem species before analysis."
        }
        val speciesIds = ecosystem.species.map { it.id }.toSet()
        require(ecosystem.habitats.all { habitat -> habitat.populations.keys.all { it in speciesIds } }) {
            "Habitat contains a population for a species absent from the ecosystem."
        }

        val totals = speciesIds.associateWith { id ->
            ecosystem.habitats.sumOf { (it.populations[id] ?: 0f).toDouble() }.toFloat()
        }
        val totalPopulation = totals.values.sum()
        val observed = totals.filterValues { it > POPULATION_EPSILON }
        val globalShannon = shannon(observed.values)
        val globalSimpson = simpson(observed.values)

        val habitatReports = ecosystem.habitats.map { habitat ->
            val abundance = habitat.populations.filter { (id, count) ->
                id in speciesIds && count > POPULATION_EPSILON
            }
            val present = abundance.keys
            val functional = functionalDiversity(present)
            val shannon = shannon(abundance.values)
            val richness = present.size
            BiodiversityHabitatReport(
                habitatId = habitat.id,
                speciesRichness = richness,
                totalPopulation = abundance.values.sum(),
                shannonDiversity = shannon,
                simpsonDiversity = simpson(abundance.values),
                pielouEvenness = if (richness <= 1) 0f else (shannon / ln(richness.toDouble()).toFloat()).coerceIn(0f, 1f),
                effectiveSpeciesNumber = kotlin.math.exp(shannon.toDouble()).toFloat(),
                functionalDiversity = functional,
                trophicRoleCount = present.mapNotNull { traits[it]?.trophicRole }.distinct().size,
                rareSpeciesIds = present.filter { id ->
                    val local = abundance[id] ?: 0f
                    val global = totals[id] ?: 0f
                    local / abundance.values.sum().coerceAtLeast(POPULATION_EPSILON) < RARE_RELATIVE_ABUNDANCE ||
                        global / totalPopulation.coerceAtLeast(POPULATION_EPSILON) < RARE_RELATIVE_ABUNDANCE
                }.sorted()
            )
        }

        val statuses = speciesIds.map { id ->
            val population = totals[id] ?: 0f
            val occupied = ecosystem.habitats.count { (it.populations[id] ?: 0f) > POPULATION_EPSILON }
            val relative = population / totalPopulation.coerceAtLeast(POPULATION_EPSILON)
            val maxCapacity = ecosystem.habitats.sumOf { habitat ->
                (ecosystem.species.first { it.id == id }.maxDensityPerHectare * habitat.areaHectares).toDouble()
            }.toFloat()
            val occupancyRatio = if (ecosystem.habitats.isEmpty()) 0f else occupied.toFloat() / ecosystem.habitats.size
            val capacityRatio = if (maxCapacity <= 0f) 0f else population / maxCapacity
            val risk = when {
                population <= POPULATION_EPSILON -> BiodiversityRisk.CRITICAL
                occupied == 1 && ecosystem.habitats.size > 1 && capacityRatio < 0.05f -> BiodiversityRisk.HIGH
                occupancyRatio < 0.25f || capacityRatio < 0.1f -> BiodiversityRisk.MODERATE
                else -> BiodiversityRisk.LOW
            }
            val priority = (riskWeight(risk) * (1f - occupancyRatio * 0.5f) *
                (1f - capacityRatio.coerceIn(0f, 1f) * 0.25f)).coerceIn(0f, 1f)
            BiodiversitySpeciesStatus(id, population, occupied, relative, risk, priority)
        }.sortedWith(compareByDescending<BiodiversitySpeciesStatus> { it.priorityScore }.thenBy { it.speciesId })

        val comparisons = mutableListOf<BiodiversityPairReport>()
        for (i in ecosystem.habitats.indices) {
            for (j in i + 1 until ecosystem.habitats.size) {
                val a = ecosystem.habitats[i]
                val b = ecosystem.habitats[j]
                val aSet = a.populations.filterValues { it > POPULATION_EPSILON }.keys
                val bSet = b.populations.filterValues { it > POPULATION_EPSILON }.keys
                val union = aSet union bSet
                val similarity = if (union.isEmpty()) 1f else (aSet intersect bSet).size.toFloat() / union.size
                comparisons += BiodiversityPairReport(a.id, b.id, similarity, 1f - similarity)
            }
        }

        return BiodiversityReport(
            totalSpecies = speciesIds.size,
            observedSpecies = observed.size,
            totalPopulation = totalPopulation,
            globalShannonDiversity = globalShannon,
            globalSimpsonDiversity = globalSimpson,
            habitatReports = habitatReports,
            speciesStatuses = statuses,
            habitatComparisons = comparisons,
            conservationPrioritySpecies = statuses.filter { it.risk in setOf(BiodiversityRisk.HIGH, BiodiversityRisk.CRITICAL) }
                .map { it.speciesId }
        )
    }

    private fun functionalDiversity(ids: Set<String>): Float {
        if (ids.size < 2) return 0f
        val profiles = ids.map { traits.getValue(it) }
        var total = 0.0
        var pairs = 0
        for (i in profiles.indices) for (j in i + 1 until profiles.size) {
            val a = profiles[i]
            val b = profiles[j]
            val massDistance = (kotlin.math.ln(a.bodyMassKg) - kotlin.math.ln(b.bodyMassKg)).let {
                (kotlin.math.abs(it) / 12f).coerceIn(0f, 1f)
            }
            val roleDistance = if (a.trophicRole == b.trophicRole) 0f else 1f
            val distance = sqrt((massDistance * massDistance + roleDistance * roleDistance +
                (a.mobility - b.mobility) * (a.mobility - b.mobility) +
                (a.habitatSpecialization - b.habitatSpecialization) *
                (a.habitatSpecialization - b.habitatSpecialization) +
                (a.dietBreadth - b.dietBreadth) * (a.dietBreadth - b.dietBreadth)) / 5f)
            total += distance
            pairs++
        }
        return (total / pairs).toFloat().coerceIn(0f, 1f)
    }

    private fun shannon(values: Collection<Float>): Float {
        val total = values.sum()
        if (total <= POPULATION_EPSILON) return 0f
        return values.filter { it > POPULATION_EPSILON }.sumOf { value ->
            val p = (value / total).toDouble()
            -p * ln(p)
        }.toFloat()
    }

    private fun simpson(values: Collection<Float>): Float {
        val total = values.sum()
        if (total <= POPULATION_EPSILON) return 0f
        val concentration = values.filter { it > POPULATION_EPSILON }.sumOf { value ->
            val p = (value / total).toDouble()
            p * p
        }
        return (1.0 - concentration).toFloat().coerceIn(0f, 1f)
    }

    private fun riskWeight(risk: BiodiversityRisk): Float = when (risk) {
        BiodiversityRisk.NOT_ASSESSED -> 0f
        BiodiversityRisk.LOW -> 0.15f
        BiodiversityRisk.MODERATE -> 0.45f
        BiodiversityRisk.HIGH -> 0.75f
        BiodiversityRisk.CRITICAL -> 1f
    }

    private companion object {
        const val POPULATION_EPSILON = 0.0001f
        const val RARE_RELATIVE_ABUNDANCE = 0.01f
    }
}
