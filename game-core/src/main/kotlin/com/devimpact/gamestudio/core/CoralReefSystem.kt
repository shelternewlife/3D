package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
data class CoralSpeciesProfile(
    val speciesId: String, val maximumCoverFraction: Float = 1f,
    val calcificationKgPerCoverPerDay: Float = 0.002f,
    val recruitmentRatePerDay: Float = 0.0005f,
    val bleachingTemperatureC: Float = 30f,
    val lethalTemperatureC: Float = 33f,
    val minimumPh: Float = 7.7f,
    val diseaseRatePerDay: Float = 0.0002f,
    val heatSensitivity: Float = 0.08f
) {
    init {
        require(speciesId.isNotBlank())
        require(listOf(maximumCoverFraction, calcificationKgPerCoverPerDay, recruitmentRatePerDay,
            bleachingTemperatureC, lethalTemperatureC, minimumPh, diseaseRatePerDay, heatSensitivity).all { it.isFinite() })
        require(maximumCoverFraction in 0f..1f && calcificationKgPerCoverPerDay >= 0f &&
            recruitmentRatePerDay in 0f..1f && bleachingTemperatureC < lethalTemperatureC &&
            minimumPh in 0f..14f && diseaseRatePerDay in 0f..1f && heatSensitivity >= 0f)
    }
}

@Serializable
data class CoralReefPatch(
    val reefId: String, val areaSquareMetres: Float, val waterTemperatureC: Float,
    val acidityPh: Float = 8.1f, val dissolvedOxygenMgL: Float = 6f,
    val turbidity: Float = 0.1f, val pollution: Float = 0f, val nutrientLevel: Float = 0.3f,
    val herbivoreBiomassKg: Float = 0f, val algaeCoverFraction: Float = 0.1f,
    val liveCoralCover: Map<String, Float> = emptyMap(),
    val bleachedCoralCover: Map<String, Float> = emptyMap(),
    val deadCoralCover: Float = 0f, val reefStructureKg: Float = 0f,
    val cumulativeCarbonateKg: Float = 0f, val cumulativeErosionKg: Float = 0f
) {
    init {
        require(reefId.isNotBlank())
        require(listOf(areaSquareMetres, waterTemperatureC, acidityPh, dissolvedOxygenMgL, turbidity,
            pollution, nutrientLevel, herbivoreBiomassKg, algaeCoverFraction, deadCoralCover,
            reefStructureKg, cumulativeCarbonateKg, cumulativeErosionKg).all { it.isFinite() })
        require(areaSquareMetres > 0f && acidityPh in 0f..14f && dissolvedOxygenMgL >= 0f &&
            turbidity in 0f..1f && pollution in 0f..1f && nutrientLevel in 0f..1f &&
            herbivoreBiomassKg >= 0f && algaeCoverFraction in 0f..1f &&
            deadCoralCover in 0f..1f && reefStructureKg >= 0f)
        require((liveCoralCover.values + bleachedCoralCover.values).all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class CoralReefSnapshot(val version: Int = 1, val elapsedDays: Double = 0.0,
    val species: List<CoralSpeciesProfile> = emptyList(), val reefs: List<CoralReefPatch> = emptyList()) {
    init { require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(species.map { it.speciesId }.distinct().size == species.size)
        require(reefs.map { it.reefId }.distinct().size == reefs.size) }
}

data class CoralReefReport(val reefId: String, val liveCoverFraction: Float,
    val bleachedCoverFraction: Float, val deadCoverFraction: Float, val algaeCoverFraction: Float,
    val reefStructureKg: Float, val calcificationKg: Float, val erosionKg: Float,
    val stressIndex: Float)
data class CoralReefAdvanceReport(val daysAdvanced: Float, val calcificationKg: Float,
    val bleachingCoverFraction: Float, val mortalityCoverFraction: Float, val reefs: List<CoralReefReport>)

/** Cohort/cover reef ecology: calcification, bleaching/recovery, disease, algae competition and bioerosion. */
class CoralReefSystem(initial: CoralReefSnapshot = CoralReefSnapshot()) {
    private val species = linkedMapOf<String, CoralSpeciesProfile>().apply { initial.species.forEach { put(it.speciesId, it) } }
    private val reefs = linkedMapOf<String, CoralReefPatch>().apply { initial.reefs.forEach { put(it.reefId, it) } }
    var elapsedDays: Double = initial.elapsedDays
        private set
    init {
        reefs.values.forEach { reef ->
            require(reef.liveCoralCover.keys.all { it in species } && reef.bleachedCoralCover.keys.all { it in species })
            require(totalCover(reef) <= 1.00001f) { "Coral and algae cover exceeds available reef area." }
        }
    }
    fun registerSpecies(profile: CoralSpeciesProfile) {
        require(profile.speciesId !in species); species[profile.speciesId] = profile
    }
    fun addReef(reef: CoralReefPatch) {
        require(reef.reefId !in reefs)
        require(reef.liveCoralCover.keys.all { it in species } && reef.bleachedCoralCover.keys.all { it in species })
        require(totalCover(reef) <= 1.00001f)
        reefs[reef.reefId] = reef
    }
    fun updateWater(reefId: String, temperatureC: Float? = null, acidityPh: Float? = null,
        dissolvedOxygenMgL: Float? = null, turbidity: Float? = null, pollution: Float? = null,
        nutrientLevel: Float? = null, herbivoreBiomassKg: Float? = null) {
        val old = reef(reefId)
        reefs[reefId] = old.copy(waterTemperatureC = temperatureC ?: old.waterTemperatureC,
            acidityPh = acidityPh ?: old.acidityPh, dissolvedOxygenMgL = dissolvedOxygenMgL ?: old.dissolvedOxygenMgL,
            turbidity = turbidity ?: old.turbidity, pollution = pollution ?: old.pollution,
            nutrientLevel = nutrientLevel ?: old.nutrientLevel, herbivoreBiomassKg = herbivoreBiomassKg ?: old.herbivoreBiomassKg)
    }
    fun reef(id: String) = reefs[id] ?: error("Unknown reef: $id")
    fun snapshot() = CoralReefSnapshot(elapsedDays = elapsedDays, species = species.values.toList(), reefs = reefs.values.toList())
    fun reports() = reefs.values.map(::report)
    fun advance(deltaDays: Float): CoralReefAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..30f)
        var remaining = deltaDays; var calcified = 0f; var bleached = 0f; var dead = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 0.25f)
            for ((id, old) in reefs.toMap()) {
                var live = old.liveCoralCover.toMutableMap()
                var pale = old.bleachedCoralCover.toMutableMap()
                var algae = old.algaeCoverFraction
                var deadCover = 0f
                var carbonate = 0f; var erosion = 0f
                val stress = ((old.waterTemperatureC - 27f).coerceAtLeast(0f) / 8f * 0.35f +
                    ((7.9f - old.acidityPh).coerceAtLeast(0f) / 0.5f) * 0.25f +
                    old.turbidity * 0.15f + old.pollution * 0.2f +
                    (1f - old.dissolvedOxygenMgL / 6f).coerceAtLeast(0f) * 0.05f).coerceIn(0f, 1f)
                for (p in species.values) {
                    val cover = live[p.speciesId] ?: 0f
                    val bleachedCover = pale[p.speciesId] ?: 0f
                    val heat = ((old.waterTemperatureC - p.bleachingTemperatureC) /
                        (p.lethalTemperatureC - p.bleachingTemperatureC)).coerceIn(0f, 1f)
                    val bleaching = min(cover, cover * (heat * p.heatSensitivity * (1f + old.pollution) * dt).coerceIn(0f, 1f))
                    live[p.speciesId] = cover - bleaching
                    pale[p.speciesId] = bleachedCover + bleaching
                    bleached += bleaching
                    val recovery = min(pale[p.speciesId] ?: 0f,
                        (pale[p.speciesId] ?: 0f) * (1f - stress) * 0.025f * dt)
                    pale[p.speciesId] = (pale[p.speciesId] ?: 0f) - recovery
                    live[p.speciesId] = (live[p.speciesId] ?: 0f) + recovery
                    val diseaseLoss = (live[p.speciesId] ?: 0f) * (p.diseaseRatePerDay + old.pollution * 0.015f) * dt
                    val heatLoss = if (old.waterTemperatureC >= p.lethalTemperatureC) (live[p.speciesId] ?: 0f) * 0.08f * dt else 0f
                    val loss = min(live[p.speciesId] ?: 0f, diseaseLoss + heatLoss)
                    live[p.speciesId] = ((live[p.speciesId] ?: 0f) - loss).coerceAtLeast(0f)
                    dead += loss
                    deadCover += loss
                    val room = (p.maximumCoverFraction - (live[p.speciesId] ?: 0f) - (pale[p.speciesId] ?: 0f)).coerceAtLeast(0f)
                    val recruitment = min(room, (live[p.speciesId] ?: 0f) * p.recruitmentRatePerDay * (1f - stress) * dt)
                    live[p.speciesId] = (live[p.speciesId] ?: 0f) + recruitment
                    val growth = (live[p.speciesId] ?: 0f) * p.calcificationKgPerCoverPerDay *
                        (old.areaSquareMetres / 100f) * (1f - stress) * (old.acidityPh / 8.2f).coerceIn(0f, 1.1f) * dt
                    carbonate += growth
                }
                val herbivory = min(algae, old.herbivoreBiomassKg * 0.0005f * dt)
                algae = (algae - herbivory).coerceAtLeast(0f)
                val algaeGrowth = algae * (0.015f + old.nutrientLevel * 0.035f) * (1f - stress * 0.5f) * dt
                algae = (algae + algaeGrowth).coerceIn(0f, 1f)
                var totalCoral = live.values.sum() + pale.values.sum()
                if (totalCoral > 1f) {
                    val scale = 1f / totalCoral
                    live.keys.toList().forEach { live[it] = (live[it] ?: 0f) * scale }
                    pale.keys.toList().forEach { pale[it] = (pale[it] ?: 0f) * scale }
                    totalCoral = 1f
                }
                val available = (1f - totalCoral).coerceAtLeast(0f)
                algae = min(algae, available)
                val bioerosion = old.reefStructureKg * (0.0002f + old.pollution * 0.001f +
                    old.herbivoreBiomassKg / max(1f, old.areaSquareMetres) * 0.0001f) * dt
                carbonate = min(carbonate, old.areaSquareMetres * 0.2f)
                erosion += min(old.reefStructureKg, bioerosion)
                reefs[id] = old.copy(liveCoralCover = live, bleachedCoralCover = pale,
                    algaeCoverFraction = algae, deadCoralCover = (old.deadCoralCover + deadCover).coerceIn(0f, 1f),
                    reefStructureKg = (old.reefStructureKg + carbonate - erosion).coerceAtLeast(0f),
                    cumulativeCarbonateKg = old.cumulativeCarbonateKg + carbonate,
                    cumulativeErosionKg = old.cumulativeErosionKg + erosion)
                calcified += carbonate
            }
            elapsedDays += dt.toDouble(); remaining -= dt
        }
        return CoralReefAdvanceReport(deltaDays, calcified, bleached, dead, reports())
    }
    /** Current coral cover can seed a reef-habitat model without coupling simulation clocks. */
    fun exportLiveCover(): Map<String, Map<String, Float>> = reefs.mapValues { it.value.liveCoralCover.toMap() }
    private fun report(r: CoralReefPatch): CoralReefReport {
        val live = r.liveCoralCover.values.sum(); val pale = r.bleachedCoralCover.values.sum()
        val stress = ((r.waterTemperatureC - 27f).coerceAtLeast(0f) / 8f * 0.35f +
            r.turbidity * 0.15f + r.pollution * 0.2f + ((7.9f - r.acidityPh).coerceAtLeast(0f) / 0.5f) * 0.25f).coerceIn(0f, 1f)
        return CoralReefReport(r.reefId, live, pale, r.deadCoralCover, r.algaeCoverFraction,
            r.reefStructureKg, r.cumulativeCarbonateKg, r.cumulativeErosionKg, stress)
    }
    private fun totalCover(r: CoralReefPatch) = r.liveCoralCover.values.sum() + r.bleachedCoralCover.values.sum() + r.algaeCoverFraction
    private companion object { const val EPS = 0.000001f }
}
