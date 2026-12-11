package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class MarineMicrobeGuild { PHYTOPLANKTON, ZOOPLANKTON, BACTERIA, BENTHIC_MICROBE }

@Serializable
data class MarineMicrobeProfile(val speciesId: String, val guild: MarineMicrobeGuild,
    val maximumBiomassKg: Float, val growthRatePerDay: Float, val mortalityRatePerDay: Float,
    val nutrientDemandKgPerKgGrowth: Float = 0.02f, val oxygenDemandKgPerKgBiomassPerDay: Float = 0f,
    val lightRequirement: Float = 0f, val temperatureMinC: Float = 0f, val temperatureMaxC: Float = 35f) {
    init {
        require(speciesId.isNotBlank() && maximumBiomassKg.isFinite() && maximumBiomassKg > 0f)
        require(listOf(growthRatePerDay, mortalityRatePerDay, nutrientDemandKgPerKgGrowth,
            oxygenDemandKgPerKgBiomassPerDay, lightRequirement, temperatureMinC, temperatureMaxC).all { it.isFinite() })
        require(growthRatePerDay in 0f..2f && mortalityRatePerDay in 0f..1f &&
            nutrientDemandKgPerKgGrowth >= 0f && oxygenDemandKgPerKgBiomassPerDay >= 0f &&
            lightRequirement in 0f..1f && temperatureMinC < temperatureMaxC)
    }
}

@Serializable
data class MarineMicrobeHabitat(val habitatId: String, val waterVolumeLitres: Float,
    val temperatureC: Float, val dissolvedNutrientsKg: Float, val dissolvedOxygenKg: Float,
    val lightAvailability: Float = 0.5f, val pollution: Float = 0f,
    val detritusKg: Float = 0f, val biomassKg: Map<String, Float> = emptyMap()) {
    init {
        require(habitatId.isNotBlank())
        require(listOf(waterVolumeLitres, temperatureC, dissolvedNutrientsKg, dissolvedOxygenKg,
            lightAvailability, pollution, detritusKg).all { it.isFinite() })
        require(waterVolumeLitres > 0f && dissolvedNutrientsKg >= 0f && dissolvedOxygenKg >= 0f &&
            lightAvailability in 0f..1f && pollution in 0f..1f && detritusKg >= 0f)
        require(biomassKg.values.all { it.isFinite() && it >= 0f })
    }
}

@Serializable
data class MarineMicrobeSnapshot(val version: Int = 1, val elapsedDays: Double = 0.0,
    val species: List<MarineMicrobeProfile> = emptyList(), val habitats: List<MarineMicrobeHabitat> = emptyList()) {
    init { require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(species.map { it.speciesId }.distinct().size == species.size)
        require(habitats.map { it.habitatId }.distinct().size == habitats.size) }
}

data class MarineMicrobeReport(val habitatId: String, val totalBiomassKg: Float,
    val phytoplanktonKg: Float, val zooplanktonKg: Float, val bacteriaKg: Float,
    val nutrientKg: Float, val oxygenKg: Float, val detritusKg: Float)
data class MarineMicrobeAdvanceReport(val daysAdvanced: Float, val primaryProductionKg: Float,
    val consumedBiomassKg: Float, val decomposedDetritusKg: Float, val oxygenProducedKg: Float,
    val oxygenConsumedKg: Float, val habitats: List<MarineMicrobeReport>)

/** Plankton and microbial loop model with nutrient limitation, grazing, decomposition and oxygen exchange. */
class MarineMicroorganismSystem(initial: MarineMicrobeSnapshot = MarineMicrobeSnapshot()) {
    private val species = linkedMapOf<String, MarineMicrobeProfile>().apply { initial.species.forEach { put(it.speciesId, it) } }
    private val habitats = linkedMapOf<String, MarineMicrobeHabitat>().apply { initial.habitats.forEach { put(it.habitatId, it) } }
    var elapsedDays: Double = initial.elapsedDays
        private set
    init { habitats.values.forEach { require(it.biomassKg.keys.all { key -> key in species }) } }
    fun registerSpecies(p: MarineMicrobeProfile) { require(p.speciesId !in species); species[p.speciesId] = p }
    fun addHabitat(h: MarineMicrobeHabitat) {
        require(h.habitatId !in habitats && h.biomassKg.keys.all { it in species }); habitats[h.habitatId] = h
    }
    fun updateHabitat(id: String, temperatureC: Float? = null, dissolvedNutrientsKg: Float? = null,
        dissolvedOxygenKg: Float? = null, lightAvailability: Float? = null, pollution: Float? = null,
        detritusKg: Float? = null) {
        val h = habitat(id)
        habitats[id] = h.copy(temperatureC = temperatureC ?: h.temperatureC,
            dissolvedNutrientsKg = dissolvedNutrientsKg ?: h.dissolvedNutrientsKg,
            dissolvedOxygenKg = dissolvedOxygenKg ?: h.dissolvedOxygenKg,
            lightAvailability = lightAvailability ?: h.lightAvailability,
            pollution = pollution ?: h.pollution, detritusKg = detritusKg ?: h.detritusKg)
    }
    fun setBiomass(id: String, speciesId: String, biomassKg: Float) {
        require(speciesId in species && biomassKg.isFinite() && biomassKg >= 0f)
        val h = habitat(id); habitats[id] = h.copy(biomassKg = h.biomassKg + (speciesId to min(biomassKg, species.getValue(speciesId).maximumBiomassKg)))
    }
    fun habitat(id: String) = habitats[id] ?: error("Unknown microbial habitat: $id")
    fun snapshot() = MarineMicrobeSnapshot(elapsedDays = elapsedDays, species = species.values.toList(), habitats = habitats.values.toList())
    fun reports() = habitats.values.map(::report)
    fun advance(deltaDays: Float): MarineMicrobeAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..30f)
        var remaining = deltaDays; var production = 0f; var eatenTotal = 0f; var decomposed = 0f
        var oxygenProduced = 0f; var oxygenUsed = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 0.1f)
            for ((id, h) in habitats.toMap()) {
                val biomass = h.biomassKg.toMutableMap()
                var nutrients = h.dissolvedNutrientsKg; var oxygen = h.dissolvedOxygenKg
                var detritus = h.detritusKg
                for (p in species.values) {
                    val current = biomass[p.speciesId] ?: 0f
                    val tempFit = ((h.temperatureC - p.temperatureMinC) /
                        (p.temperatureMaxC - p.temperatureMinC)).coerceIn(0f, 1f)
                    val fit = tempFit * (1f - h.pollution * 0.7f)
                    when (p.guild) {
                        MarineMicrobeGuild.PHYTOPLANKTON -> {
                            val light = ((h.lightAvailability - p.lightRequirement) / max(0.05f, 1f - p.lightRequirement)).coerceIn(0f, 1f)
                            val potential = current * p.growthRatePerDay * fit * light * dt
                            val nutrientLimited = if (p.nutrientDemandKgPerKgGrowth <= EPS) potential else min(potential, nutrients / p.nutrientDemandKgPerKgGrowth)
                            val growth = min(p.maximumBiomassKg - current, nutrientLimited).coerceAtLeast(0f)
                            biomass[p.speciesId] = current + growth; nutrients = (nutrients - growth * p.nutrientDemandKgPerKgGrowth).coerceAtLeast(0f)
                            val oxygenMade = growth * 1.4f; oxygen += oxygenMade; oxygenProduced += oxygenMade; production += growth
                        }
                        MarineMicrobeGuild.BACTERIA, MarineMicrobeGuild.BENTHIC_MICROBE -> {
                            val decay = min(detritus, detritus * p.growthRatePerDay * fit * dt)
                            val growth = min(p.maximumBiomassKg - current, decay * 0.35f)
                            detritus -= decay; nutrients += decay * 0.45f; oxygen -= min(oxygen, decay * 0.2f)
                            biomass[p.speciesId] = current + growth; decomposed += decay
                        }
                        MarineMicrobeGuild.ZOOPLANKTON -> {
                            val prey = species.values.filter { it.guild == MarineMicrobeGuild.PHYTOPLANKTON }
                            val available = prey.sumOf { (biomass[it.speciesId] ?: 0f).toDouble() }.toFloat()
                            val grazing = min(available, current * p.growthRatePerDay * fit * dt)
                            if (available > EPS && grazing > 0f) {
                                prey.forEach { preyProfile ->
                                    val share = grazing * (biomass[preyProfile.speciesId] ?: 0f) / available
                                    biomass[preyProfile.speciesId] = ((biomass[preyProfile.speciesId] ?: 0f) - share).coerceAtLeast(0f)
                                }
                            }
                            val growth = min(p.maximumBiomassKg - current, grazing * 0.25f)
                            biomass[p.speciesId] = current + growth; detritus += grazing - growth; eatenTotal += grazing
                        }
                    }
                    val after = biomass[p.speciesId] ?: 0f
                    val deaths = min(after, after * (p.mortalityRatePerDay + h.pollution * 0.02f) * dt)
                    biomass[p.speciesId] = after - deaths; detritus += deaths
                    val respiration = (biomass[p.speciesId] ?: 0f) * p.oxygenDemandKgPerKgBiomassPerDay * dt
                    val used = min(oxygen, respiration); oxygen -= used; oxygenUsed += used
                }
                habitats[id] = h.copy(biomassKg = biomass, dissolvedNutrientsKg = nutrients,
                    dissolvedOxygenKg = oxygen, detritusKg = detritus)
            }
            elapsedDays += dt.toDouble(); remaining -= dt
        }
        return MarineMicrobeAdvanceReport(deltaDays, production, eatenTotal, decomposed, oxygenProduced, oxygenUsed, reports())
    }
    /** Compatible biomass feedstock for MarineFishSystem planktonBiomassKg. */
    fun exportPhytoplanktonBiomass(): Map<String, Float> = habitats.mapValues { (_, h) ->
        species.values.filter { it.guild == MarineMicrobeGuild.PHYTOPLANKTON }.sumOf { (h.biomassKg[it.speciesId] ?: 0f).toDouble() }.toFloat()
    }
    private fun report(h: MarineMicrobeHabitat): MarineMicrobeReport {
        fun sum(g: MarineMicrobeGuild) = species.values.filter { it.guild == g }.sumOf { (h.biomassKg[it.speciesId] ?: 0f).toDouble() }.toFloat()
        return MarineMicrobeReport(h.habitatId, h.biomassKg.values.sum(), sum(MarineMicrobeGuild.PHYTOPLANKTON),
            sum(MarineMicrobeGuild.ZOOPLANKTON), sum(MarineMicrobeGuild.BACTERIA) + sum(MarineMicrobeGuild.BENTHIC_MICROBE),
            h.dissolvedNutrientsKg, h.dissolvedOxygenKg, h.detritusKg)
    }
    private companion object { const val EPS = 0.000001f }
}
