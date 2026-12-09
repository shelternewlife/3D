package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class TreeLifeStage { SEED, GERMINATING, SEEDLING, SAPLING, POLE, MATURE, VETERAN, SENESCENT, DEAD }

@Serializable
data class TreeSpeciesProfile(
    val id: String,
    val matureAgeYears: Float,
    val veteranAgeYears: Float,
    val senescentAgeYears: Float,
    val maximumHeightMetres: Float,
    val maximumDiameterCm: Float,
    val maximumCrownRadiusMetres: Float,
    val heightGrowthMetresPerYear: Float,
    val diameterGrowthCmPerYear: Float,
    val crownGrowthMetresPerYear: Float,
    val biomassKgAtMaturity: Float,
    val waterLitresPerKgBiomassPerDay: Float = 0.02f,
    val nutrientsKgPerKgBiomassPerDay: Float = 0.0005f,
    val seedProductionPerMatureTreePerYear: Float = 100f,
    val germinationDays: Float = 14f,
    val seedlingAgeYears: Float = 1f,
    val saplingAgeYears: Float = 5f,
    val poleAgeYears: Float = 15f,
    val temperatureMinC: Float = -5f,
    val temperatureOptimalC: Float = 20f,
    val temperatureMaxC: Float = 42f,
    val droughtTolerance: Float = 0.2f,
    val shadeTolerance: Float = 0.3f,
    val preferredBiomes: Map<EnvironmentBiome, Float> = EnvironmentBiome.values().associateWith { 1f }
) {
    init {
        require(id.isNotBlank())
        require(listOf(matureAgeYears, veteranAgeYears, senescentAgeYears, maximumHeightMetres,
            maximumDiameterCm, maximumCrownRadiusMetres, heightGrowthMetresPerYear,
            diameterGrowthCmPerYear, crownGrowthMetresPerYear, biomassKgAtMaturity,
            waterLitresPerKgBiomassPerDay, nutrientsKgPerKgBiomassPerDay,
            seedProductionPerMatureTreePerYear, germinationDays, seedlingAgeYears,
            saplingAgeYears, poleAgeYears, temperatureMinC, temperatureOptimalC,
            temperatureMaxC, droughtTolerance, shadeTolerance).all { it.isFinite() })
        require(matureAgeYears > 0f && veteranAgeYears >= matureAgeYears && senescentAgeYears >= veteranAgeYears)
        require(seedlingAgeYears >= 0f && saplingAgeYears >= seedlingAgeYears && poleAgeYears >= saplingAgeYears)
        require(maximumHeightMetres > 0f && maximumDiameterCm > 0f && maximumCrownRadiusMetres > 0f && biomassKgAtMaturity > 0f)
        require(heightGrowthMetresPerYear >= 0f && diameterGrowthCmPerYear >= 0f && crownGrowthMetresPerYear >= 0f)
        require(waterLitresPerKgBiomassPerDay >= 0f && nutrientsKgPerKgBiomassPerDay >= 0f)
        require(seedProductionPerMatureTreePerYear >= 0f && germinationDays >= 0f)
        require(temperatureMinC < temperatureOptimalC && temperatureOptimalC < temperatureMaxC)
        require(droughtTolerance in 0f..1f && shadeTolerance in 0f..1f)
        require(preferredBiomes.values.all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class TreeCohort(
    val id: String,
    val speciesId: String,
    val count: Float,
    val ageYears: Float,
    val heightMetres: Float,
    val diameterCm: Float,
    val crownRadiusMetres: Float,
    val biomassKgPerTree: Float,
    val health: Float = 1f,
    val stage: TreeLifeStage = TreeLifeStage.SEEDLING,
    val daysInGermination: Float = 0f
) {
    init {
        require(id.isNotBlank() && speciesId.isNotBlank())
        require(listOf(count, ageYears, heightMetres, diameterCm, crownRadiusMetres,
            biomassKgPerTree, health, daysInGermination).all { it.isFinite() })
        require(count >= 0f && ageYears >= 0f && heightMetres >= 0f && diameterCm >= 0f)
        require(crownRadiusMetres >= 0f && biomassKgPerTree >= 0f && health in 0f..1f && daysInGermination >= 0f)
    }
}

@Serializable
data class TreeGrowthPatch(
    val id: String,
    val biome: EnvironmentBiome,
    val areaSquareMetres: Float,
    val soilWaterLitres: Float,
    val soilWaterCapacityLitres: Float,
    val soilNutrientsKg: Float,
    val soilNutrientCapacityKg: Float,
    val sunlightHoursPerDay: Float = 8f,
    val shadeFraction: Float = 0f,
    val temperatureC: Float = 20f,
    val pollutionIndex: Float = 0f,
    val disturbanceIndex: Float = 0f,
    val trees: List<TreeCohort> = emptyList()
) {
    init {
        require(id.isNotBlank() && areaSquareMetres.isFinite() && areaSquareMetres > 0f)
        require(listOf(soilWaterLitres, soilWaterCapacityLitres, soilNutrientsKg, soilNutrientCapacityKg).all { it.isFinite() && it >= 0f })
        require(soilWaterLitres <= soilWaterCapacityLitres && soilNutrientsKg <= soilNutrientCapacityKg)
        require(sunlightHoursPerDay.isFinite() && sunlightHoursPerDay in 0f..24f)
        require(shadeFraction.isFinite() && shadeFraction in 0f..1f && temperatureC.isFinite())
        require(pollutionIndex.isFinite() && pollutionIndex in 0f..1f && disturbanceIndex.isFinite() && disturbanceIndex in 0f..1f)
        require(trees.map { it.id }.distinct().size == trees.size)
    }
}

@Serializable
data class TreeGrowthSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val species: List<TreeSpeciesProfile> = emptyList(),
    val patches: List<TreeGrowthPatch> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(species.map { it.id }.distinct().size == species.size)
        require(patches.map { it.id }.distinct().size == patches.size)
    }
}

data class TreePatchReport(
    val patchId: String,
    val totalTrees: Float,
    val livingTrees: Float,
    val totalBiomassKg: Float,
    val averageHeightMetres: Float,
    val averageDiameterCm: Float,
    val averageHealth: Float,
    val stageCounts: Map<TreeLifeStage, Float>,
    val speciesCounts: Map<String, Float>,
    val soilWaterLitres: Float,
    val soilNutrientsKg: Float
)

data class TreeGrowthAdvanceReport(
    val daysAdvanced: Float,
    val biomassProducedKg: Float,
    val treesGerminated: Float,
    val seedsProduced: Float,
    val treesDied: Float,
    val waterConsumedLitres: Float,
    val nutrientsConsumedKg: Float,
    val patches: List<TreePatchReport>
)

/** Cohort-based forest tree lifecycle and growth simulation; it does not create render meshes. */
class TreeGrowthSystem(initial: TreeGrowthSnapshot = TreeGrowthSnapshot()) {
    private val species = linkedMapOf<String, TreeSpeciesProfile>().apply { initial.species.forEach { put(it.id, it) } }
    private val patches = linkedMapOf<String, TreeGrowthPatch>().apply { initial.patches.forEach { put(it.id, it) } }
    var elapsedDays: Double = initial.elapsedDays
        private set

    init { validateReferences() }

    fun registerSpecies(profile: TreeSpeciesProfile) {
        require(profile.id !in species) { "Tree species already registered: ${profile.id}" }
        species[profile.id] = profile
    }

    fun addPatch(patch: TreeGrowthPatch) {
        require(patch.id !in patches) { "Tree patch already exists: ${patch.id}" }
        require(patch.trees.all { it.speciesId in species }) { "Patch contains an unknown tree species." }
        patches[patch.id] = patch
    }

    fun plant(
        patchId: String,
        speciesId: String,
        count: Float,
        stage: TreeLifeStage = TreeLifeStage.SEED,
        ageYears: Float = 0f,
        heightMetres: Float = 0f,
        diameterCm: Float = 0f,
        crownRadiusMetres: Float = 0f,
        biomassKgPerTree: Float = 0f,
        cohortId: String
    ): TreeCohort {
        require(count.isFinite() && count > 0f)
        val profile = species[speciesId] ?: error("Unknown tree species: $speciesId")
        val patch = patches[patchId] ?: error("Unknown tree patch: $patchId")
        require(patch.trees.none { it.id == cohortId })
        require(ageYears.isFinite() && ageYears >= 0f)
        val tree = TreeCohort(cohortId, speciesId, count, ageYears,
            heightMetres.coerceIn(0f, profile.maximumHeightMetres),
            diameterCm.coerceIn(0f, profile.maximumDiameterCm),
            crownRadiusMetres.coerceIn(0f, profile.maximumCrownRadiusMetres),
            biomassKgPerTree.coerceIn(0f, profile.biomassKgAtMaturity),
            stage = stage)
        patches[patchId] = patch.copy(trees = patch.trees + tree)
        return tree
    }

    fun removeCohort(patchId: String, cohortId: String): Boolean {
        val patch = patches[patchId] ?: return false
        val next = patch.trees.filterNot { it.id == cohortId }
        if (next.size == patch.trees.size) return false
        patches[patchId] = patch.copy(trees = next)
        return true
    }

    fun updatePatchConditions(
        patchId: String,
        soilWaterLitres: Float? = null,
        soilNutrientsKg: Float? = null,
        sunlightHoursPerDay: Float? = null,
        shadeFraction: Float? = null,
        temperatureC: Float? = null,
        pollutionIndex: Float? = null,
        disturbanceIndex: Float? = null
    ) {
        val p = patches[patchId] ?: error("Unknown tree patch: $patchId")
        val water = soilWaterLitres ?: p.soilWaterLitres
        val nutrients = soilNutrientsKg ?: p.soilNutrientsKg
        require(water.isFinite() && water in 0f..p.soilWaterCapacityLitres)
        require(nutrients.isFinite() && nutrients in 0f..p.soilNutrientCapacityKg)
        val updated = p.copy(soilWaterLitres = water, soilNutrientsKg = nutrients,
            sunlightHoursPerDay = sunlightHoursPerDay ?: p.sunlightHoursPerDay,
            shadeFraction = shadeFraction ?: p.shadeFraction, temperatureC = temperatureC ?: p.temperatureC,
            pollutionIndex = pollutionIndex ?: p.pollutionIndex, disturbanceIndex = disturbanceIndex ?: p.disturbanceIndex)
        patches[patchId] = updated
    }

    fun snapshot() = TreeGrowthSnapshot(elapsedDays = elapsedDays, species = species.values.toList(), patches = patches.values.toList())
    fun reports() = patches.values.map(::report)

    fun advance(deltaDays: Float): TreeGrowthAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..3650f)
        var remaining = deltaDays
        var biomass = 0f; var germinated = 0f; var seeds = 0f; var deaths = 0f
        var waterUsed = 0f; var nutrientsUsed = 0f
        while (remaining > 0.00001f) {
            val dt = min(remaining, 1f)
            for ((patchId, p) in patches.toMap()) {
                var water = p.soilWaterLitres
                var nutrients = p.soilNutrientsKg
                val liveDensity = p.trees.filter { it.stage != TreeLifeStage.DEAD }.sumOf { it.count.toDouble() }.toFloat() / p.areaSquareMetres
                val next = mutableListOf<TreeCohort>()
                for (tree in p.trees) {
                    if (tree.stage == TreeLifeStage.DEAD || tree.count <= EPS) { next += tree; continue }
                    val sp = species.getValue(tree.speciesId)
                    val tempFactor = temperatureFactor(sp, p.temperatureC)
                    val biomeFactor = sp.preferredBiomes[p.biome] ?: 0f
                    val lightFactor = (p.sunlightHoursPerDay / 12f * (1f - p.shadeFraction * (1f - sp.shadeTolerance))).coerceIn(0f, 1f)
                    val waterFactor = (water / max(EPS, p.soilWaterCapacityLitres)).coerceIn(0f, 1f)
                    val nutrientFactor = (nutrients / max(EPS, p.soilNutrientCapacityKg)).coerceIn(0f, 1f)
                    val stress = (1f - p.pollutionIndex * 0.7f) * (1f - p.disturbanceIndex * 0.8f)
                    val suitability = biomeFactor * tempFactor * max(sp.droughtTolerance, waterFactor) *
                        (0.3f + 0.7f * lightFactor) * stress
                    if (tree.stage == TreeLifeStage.SEED || tree.stage == TreeLifeStage.GERMINATING) {
                        val germDays = tree.daysInGermination + dt * suitability
                        val fraction = if (sp.germinationDays <= EPS) 1f else (germDays / sp.germinationDays).coerceIn(0f, 1f)
                        val emerged = tree.count * fraction
                        germinated += max(0f, emerged - if (tree.stage == TreeLifeStage.GERMINATING) tree.count else 0f)
                        if (fraction >= 1f) next += tree.copy(count = tree.count, stage = TreeLifeStage.SEEDLING, ageYears = 0f,
                            heightMetres = 0.05f, diameterCm = 0.1f, crownRadiusMetres = 0.03f, biomassKgPerTree = 0.02f, daysInGermination = germDays)
                        else next += tree.copy(stage = TreeLifeStage.GERMINATING, daysInGermination = germDays)
                        continue
                    }
                    val competition = (1f - liveDensity / max(EPS, 0.08f)).coerceIn(0.15f, 1f)
                    val resourceFactor = min(waterFactor, nutrientFactor)
                    val growthFactor = suitability.coerceIn(0f, 1f) * competition * resourceFactor
                    val ageFactor = (1f - tree.ageYears / (sp.senescentAgeYears * 1.25f)).coerceIn(0.08f, 1f)
                    val heightGain = min(sp.maximumHeightMetres - tree.heightMetres, sp.heightGrowthMetresPerYear * dt / 365f * growthFactor * ageFactor)
                    val diameterGain = min(sp.maximumDiameterCm - tree.diameterCm, sp.diameterGrowthCmPerYear * dt / 365f * growthFactor * ageFactor)
                    val crownGain = min(sp.maximumCrownRadiusMetres - tree.crownRadiusMetres, sp.crownGrowthMetresPerYear * dt / 365f * growthFactor * ageFactor)
                    val biomassGain = sp.biomassKgAtMaturity * ((tree.heightMetres + heightGain) / sp.maximumHeightMetres) *
                        ((tree.diameterCm + diameterGain) / sp.maximumDiameterCm) * 0.0008f
                    val waterNeed = tree.count * max(0.02f, tree.biomassKgPerTree) * sp.waterLitresPerKgBiomassPerDay * dt
                    val nutrientNeed = tree.count * max(0.02f, tree.biomassKgPerTree) * sp.nutrientsKgPerKgBiomassPerDay * dt
                    val uptakeFactor = min(1f, min(if (waterNeed <= EPS) 1f else water / waterNeed,
                        if (nutrientNeed <= EPS) 1f else nutrients / nutrientNeed))
                    val actualBiomassGain = biomassGain * uptakeFactor
                    val actualHeightGain = heightGain * uptakeFactor
                    val actualDiameterGain = diameterGain * uptakeFactor
                    val actualCrownGain = crownGain * uptakeFactor
                    val usedW = min(water, waterNeed * uptakeFactor)
                    val usedN = min(nutrients, nutrientNeed * uptakeFactor)
                    water -= usedW; nutrients -= usedN; waterUsed += usedW; nutrientsUsed += usedN
                    biomass += actualBiomassGain * tree.count
                    val mortality = (0.00002f + (1f - waterFactor) * 0.00012f + (1f - nutrientFactor) * 0.00004f +
                        p.pollutionIndex * 0.00008f + p.disturbanceIndex * 0.0003f + (1f - tempFactor) * 0.00008f)
                    val survivors = tree.count * exp(-mortality * dt)
                    deaths += tree.count - survivors
                    val age = tree.ageYears + dt / 365f
                    val height = tree.heightMetres + actualHeightGain
                    val diameter = tree.diameterCm + actualDiameterGain
                    val stage = when {
                        age >= sp.senescentAgeYears -> TreeLifeStage.SENESCENT
                        age >= sp.veteranAgeYears -> TreeLifeStage.VETERAN
                        age >= sp.matureAgeYears && diameter >= sp.maximumDiameterCm * 0.45f -> TreeLifeStage.MATURE
                        age >= sp.poleAgeYears -> TreeLifeStage.POLE
                        age >= sp.saplingAgeYears -> TreeLifeStage.SAPLING
                        age >= sp.seedlingAgeYears -> TreeLifeStage.SEEDLING
                        else -> TreeLifeStage.SEEDLING
                    }
                    val health = (tree.health + (growthFactor * 0.025f - (1f - waterFactor) * 0.04f -
                        p.pollutionIndex * 0.03f - p.disturbanceIndex * 0.05f) * dt).coerceIn(0f, 1f)
                    val seedOutput = if (stage == TreeLifeStage.MATURE || stage == TreeLifeStage.VETERAN) {
                        sp.seedProductionPerMatureTreePerYear * survivors * dt / 365f * health * suitability.coerceIn(0f, 1f)
                    } else 0f
                    seeds += seedOutput
                    next += tree.copy(count = survivors, ageYears = age, heightMetres = height,
                        diameterCm = diameter, crownRadiusMetres = tree.crownRadiusMetres + actualCrownGain,
                        biomassKgPerTree = min(sp.biomassKgAtMaturity, tree.biomassKgPerTree + actualBiomassGain),
                        health = health, stage = stage)
                }
                patches[patchId] = p.copy(soilWaterLitres = water.coerceAtLeast(0f),
                    soilNutrientsKg = nutrients.coerceAtLeast(0f), trees = next)
                if (seeds > EPS) {
                    val seedId = "seed-${patchId}-${(elapsedDays + dt).toLong()}-${species.keys.sorted().joinToString("-")}"
                    val seedSpecies = p.trees.filter { it.stage == TreeLifeStage.MATURE || it.stage == TreeLifeStage.VETERAN }
                        .groupBy { it.speciesId }
                    for ((speciesId, cohorts) in seedSpecies) {
                        val amount = cohorts.sumOf { it.count.toDouble() }.toFloat() *
                            species.getValue(speciesId).seedProductionPerMatureTreePerYear * dt / 365f
                        if (amount > EPS) {
                            val current = patches.getValue(patchId)
                            patches[patchId] = current.copy(trees = current.trees + TreeCohort(
                                "${seedId}-${speciesId}", speciesId, amount, 0f, 0f, 0f, 0f, 0f, stage = TreeLifeStage.SEED))
                        }
                    }
                }
            }
            elapsedDays += dt.toDouble()
            remaining -= dt
        }
        return TreeGrowthAdvanceReport(deltaDays, biomass, germinated, seeds, deaths, waterUsed, nutrientsUsed, reports())
    }

    private fun temperatureFactor(s: TreeSpeciesProfile, t: Float) = when {
        t <= s.temperatureMinC || t >= s.temperatureMaxC -> 0f
        t <= s.temperatureOptimalC -> ((t - s.temperatureMinC) / (s.temperatureOptimalC - s.temperatureMinC)).coerceIn(0f, 1f)
        else -> ((s.temperatureMaxC - t) / (s.temperatureMaxC - s.temperatureOptimalC)).coerceIn(0f, 1f)
    }

    private fun report(p: TreeGrowthPatch): TreePatchReport {
        val live = p.trees.filter { it.stage != TreeLifeStage.DEAD && it.count > EPS }
        val count = live.sumOf { it.count.toDouble() }.toFloat()
        val stages = TreeLifeStage.values().associateWith { stage -> live.filter { it.stage == stage }.sumOf { it.count.toDouble() }.toFloat() }
        return TreePatchReport(p.id, p.trees.sumOf { it.count.toDouble() }.toFloat(), count,
            live.sumOf { (it.count * it.biomassKgPerTree).toDouble() }.toFloat(),
            if (count <= EPS) 0f else live.sumOf { (it.count * it.heightMetres).toDouble() }.toFloat() / count,
            if (count <= EPS) 0f else live.sumOf { (it.count * it.diameterCm).toDouble() }.toFloat() / count,
            if (count <= EPS) 0f else live.sumOf { (it.count * it.health).toDouble() }.toFloat() / count,
            stages, live.groupBy { it.speciesId }.mapValues { (_, xs) -> xs.sumOf { it.count.toDouble() }.toFloat() },
            p.soilWaterLitres, p.soilNutrientsKg)
    }

    private fun validateReferences() {
        require(patches.values.all { p -> p.trees.all { it.speciesId in species } }) { "Tree patch contains an unknown tree species." }
    }

    private companion object { const val EPS = 0.000001f }
}
