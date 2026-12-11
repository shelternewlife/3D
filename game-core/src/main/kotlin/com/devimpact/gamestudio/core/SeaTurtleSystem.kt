package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
data class SeaTurtleSpeciesProfile(val speciesId: String, val maximumPopulation: Int,
    val dailyAdultMortality: Float = 0.0002f, val dailyJuvenileMortality: Float = 0.001f,
    val maturityAgeDays: Float = 3650f, val incubationDays: Float = 55f,
    val eggsPerNest: Int = 100, val nestsPerFemalePerSeason: Int = 3,
    val nestingSeasonDaysPerYear: Float = 90f, val hatchRate: Float = 0.75f,
    val hatchlingSurvival: Float = 0.02f, val migrationRatePerDay: Float = 0.005f,
    val bycatchRisk: Float = 0.0f, val plasticRisk: Float = 0.0f, val dailyFoodKgPerTurtle: Float = 0.02f) {
    init {
        require(speciesId.isNotBlank() && maximumPopulation > 0 && eggsPerNest > 0 && nestsPerFemalePerSeason > 0)
        require(listOf(dailyAdultMortality, dailyJuvenileMortality, maturityAgeDays, incubationDays,
            nestingSeasonDaysPerYear, hatchRate, hatchlingSurvival, migrationRatePerDay, bycatchRisk, plasticRisk, dailyFoodKgPerTurtle).all { it.isFinite() })
        require(dailyAdultMortality in 0f..1f && dailyJuvenileMortality in 0f..1f &&
            maturityAgeDays > 0f && incubationDays > 0f && nestingSeasonDaysPerYear in 1f..365f &&
            hatchRate in 0f..1f && hatchlingSurvival in 0f..1f && migrationRatePerDay in 0f..1f &&
            bycatchRisk in 0f..1f && plasticRisk in 0f..1f && dailyFoodKgPerTurtle >= 0f)
    }
}

@Serializable
data class SeaTurtleCohort(val ageDays: Float, val count: Int, val bodyCondition: Float = 1f, val mortalityRemainder: Float = 0f) {
    init { require(ageDays.isFinite() && ageDays >= 0f && count >= 0 && bodyCondition.isFinite() && bodyCondition in 0f..1f && mortalityRemainder.isFinite() && mortalityRemainder in 0f..1f) }
}

@Serializable
data class SeaTurtleHabitat(val habitatId: String, val waterTemperatureC: Float,
    val foodBiomassKg: Float, val foodRegrowthPerDayKg: Float = 0f,
    val nestingBeach: Boolean = false, val beachQuality: Float = 0.5f,
    val pollution: Float = 0f, val fishingPressure: Float = 0f,
    val connectedHabitatIds: List<String> = emptyList(),
    val cohorts: Map<String, List<SeaTurtleCohort>> = emptyMap(),
    val pendingEggs: Map<String, Float> = emptyMap()) {
    init {
        require(habitatId.isNotBlank())
        require(listOf(waterTemperatureC, foodBiomassKg, foodRegrowthPerDayKg, beachQuality, pollution, fishingPressure).all { it.isFinite() })
        require(foodBiomassKg >= 0f && foodRegrowthPerDayKg >= 0f && beachQuality in 0f..1f &&
            pollution in 0f..1f && fishingPressure in 0f..1f)
        require(connectedHabitatIds.none { it == habitatId } && connectedHabitatIds.distinct().size == connectedHabitatIds.size)
        require(cohorts.values.flatten().all { it.count >= 0 } && pendingEggs.values.all { it.isFinite() && it >= 0f })
    }
}

@Serializable
data class SeaTurtleSnapshot(val version: Int = 1, val elapsedDays: Double = 0.0,
    val dayOfYear: Int = 1, val species: List<SeaTurtleSpeciesProfile> = emptyList(),
    val habitats: List<SeaTurtleHabitat> = emptyList()) {
    init { require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0 && dayOfYear in 1..365)
        require(species.map { it.speciesId }.distinct().size == species.size)
        require(habitats.map { it.habitatId }.distinct().size == habitats.size) }
}

data class SeaTurtleHabitatReport(val habitatId: String, val populations: Map<String, Int>,
    val totalTurtles: Int, val foodBiomassKg: Float, val pendingEggs: Float,
    val nestingSuitability: Float, val mortalityRisk: Float)
data class SeaTurtleAdvanceReport(val daysAdvanced: Float, val eggsLaid: Float,
    val hatchlingsProduced: Int, val deaths: Int, val migratedTurtles: Int,
    val consumedFoodKg: Float, val habitats: List<SeaTurtleHabitatReport>)
data class SeaTurtleRescueReport(val habitatId: String, val speciesId: String,
    val requested: Int, val rescued: Int, val remaining: Int)

/** Age-structured turtle cohorts, feeding, nesting, incubation, hatchling survival, mortality and corridor migration. */
class SeaTurtleSystem(initial: SeaTurtleSnapshot = SeaTurtleSnapshot()) {
    private val species = linkedMapOf<String, SeaTurtleSpeciesProfile>().apply { initial.species.forEach { put(it.speciesId, it) } }
    private val habitats = linkedMapOf<String, SeaTurtleHabitat>().apply { initial.habitats.forEach { put(it.habitatId, it) } }
    var elapsedDays: Double = initial.elapsedDays
        private set
    var dayOfYear: Int = initial.dayOfYear
        private set
    init { habitats.values.forEach { require(it.cohorts.keys.all { key -> key in species } && it.pendingEggs.keys.all { key -> key in species }) } }
    fun registerSpecies(p: SeaTurtleSpeciesProfile) { require(p.speciesId !in species); species[p.speciesId] = p }
    fun addHabitat(h: SeaTurtleHabitat) { require(h.habitatId !in habitats && h.cohorts.keys.all { it in species }); habitats[h.habitatId] = h }
    fun connectHabitats(from: String, to: String) {
        require(from != to && to in habitats)
        val h = habitat(from); require(to !in h.connectedHabitatIds)
        habitats[from] = h.copy(connectedHabitatIds = h.connectedHabitatIds + to)
    }
    fun setPopulation(habitatId: String, speciesId: String, cohorts: List<SeaTurtleCohort>) {
        require(speciesId in species)
        val h = habitat(habitatId); val other = h.cohorts.filterKeys { it != speciesId }.values.flatten().sumOf { it.count }
        require(other + cohorts.sumOf { it.count } <= species.getValue(speciesId).maximumPopulation)
        habitats[habitatId] = h.copy(cohorts = h.cohorts + (speciesId to cohorts))
    }
    fun updatePressures(id: String, pollution: Float? = null, fishingPressure: Float? = null,
        foodBiomassKg: Float? = null, beachQuality: Float? = null, waterTemperatureC: Float? = null) {
        val h = habitat(id)
        habitats[id] = h.copy(pollution = pollution ?: h.pollution, fishingPressure = fishingPressure ?: h.fishingPressure,
            foodBiomassKg = foodBiomassKg ?: h.foodBiomassKg, beachQuality = beachQuality ?: h.beachQuality,
            waterTemperatureC = waterTemperatureC ?: h.waterTemperatureC)
    }
    fun rescue(id: String, speciesId: String, requested: Int): SeaTurtleRescueReport {
        require(requested >= 0 && speciesId in species)
        val h = habitat(id); val groups = h.cohorts[speciesId].orEmpty().toMutableList()
        var left = requested; var rescued = 0
        for (i in groups.indices) {
            if (left == 0) break
            val take = min(left, groups[i].count); groups[i] = groups[i].copy(count = groups[i].count - take)
            rescued += take; left -= take
        }
        habitats[id] = h.copy(cohorts = h.cohorts + (speciesId to groups.filter { it.count > 0 }))
        return SeaTurtleRescueReport(id, speciesId, requested, rescued, groups.sumOf { it.count })
    }
    fun habitat(id: String) = habitats[id] ?: error("Unknown turtle habitat: $id")
    fun snapshot() = SeaTurtleSnapshot(elapsedDays = elapsedDays, dayOfYear = dayOfYear,
        species = species.values.toList(), habitats = habitats.values.toList())
    fun reports() = habitats.values.map(::report)
    fun advance(deltaDays: Float): SeaTurtleAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..30f)
        var remaining = deltaDays; var eggs = 0f; var hatchlings = 0; var deaths = 0
        var migrated = 0; var consumed = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 1f)
            for ((id, old) in habitats.toMap()) {
                var food = old.foodBiomassKg + old.foodRegrowthPerDayKg * dt
                val cohorts = old.cohorts.mapValues { it.value.toMutableList() }.toMutableMap()
                var pending = old.pendingEggs.toMutableMap()
                for (p in species.values) {
                    val groups = cohorts[p.speciesId] ?: mutableListOf()
                    var next = mutableListOf<SeaTurtleCohort>()
                    for (g in groups) {
                        val foodNeed = g.count * p.dailyFoodKgPerTurtle * dt
                        val eaten = min(food, foodNeed); food -= eaten; consumed += eaten
                        val foodFit = if (foodNeed <= EPS) 1f else (eaten / foodNeed).coerceIn(0f, 1f)
                        val condition = (g.bodyCondition + (foodFit - 0.55f) * 0.015f * dt -
                            old.pollution * 0.004f * dt).coerceIn(0f, 1f)
                        val juvenile = g.ageDays < p.maturityAgeDays
                        val risk = if (juvenile) p.dailyJuvenileMortality else p.dailyAdultMortality
                        val mortalityRate = (risk + old.fishingPressure * p.bycatchRisk * 0.03f +
                            old.pollution * p.plasticRisk * 0.02f + (1f - condition) * 0.01f).coerceIn(0f, 1f)
                        val expectedDeaths = g.count * mortalityRate * dt + g.mortalityRemainder
                        val lost = min(g.count, expectedDeaths.toInt())
                        val remainder = if (lost >= g.count) 0f else (expectedDeaths - lost).coerceIn(0f, 0.999999f)
                        deaths += lost
                        val survivors = g.count - lost
                        if (survivors > 0) {
                            val age = g.ageDays + dt
                            val matureNow = g.ageDays < p.maturityAgeDays && age >= p.maturityAgeDays
                            if (matureNow) {
                                val fraction = (p.maturityAgeDays - g.ageDays) / dt
                                val before = (survivors * fraction).toInt()
                                if (before > 0) next += SeaTurtleCohort(g.ageDays + dt * 0.5f, before, condition, remainder)
                                if (survivors - before > 0) next += SeaTurtleCohort(age, survivors - before, condition, remainder)
                            } else next += SeaTurtleCohort(age, survivors, condition, remainder)
                        }
                    }
                    val adults = next.filter { it.ageDays >= p.maturityAgeDays }.sumOf { it.count }
                    val femaleAdults = adults / 2
                    val season = dayOfYear <= p.nestingSeasonDaysPerYear.toInt()
                    if (season && old.nestingBeach && old.beachQuality > 0.1f && old.waterTemperatureC in 20f..34f) {
                        val laid = femaleAdults * p.eggsPerNest.toFloat() * p.nestsPerFemalePerSeason /
                            p.nestingSeasonDaysPerYear * dt * old.beachQuality * (1f - old.pollution)
                        pending[p.speciesId] = (pending[p.speciesId] ?: 0f) + laid
                        eggs += laid
                    }
                    val incubated = (pending[p.speciesId] ?: 0f) * (dt / p.incubationDays)
                    val emerged = incubated * p.hatchRate
                    pending[p.speciesId] = ((pending[p.speciesId] ?: 0f) - incubated).coerceAtLeast(0f)
                    val hatchCount = (emerged * p.hatchlingSurvival).toInt()
                    if (hatchCount > 0) { next += SeaTurtleCohort(0f, hatchCount, 0.7f); hatchlings += hatchCount }
                    val capped = capCohorts(next, p.maximumPopulation)
                    cohorts[p.speciesId] = capped
                }
                habitats[id] = old.copy(foodBiomassKg = food, cohorts = cohorts, pendingEggs = pending)
            }
            migrated += migrate(dt)
            elapsedDays += dt.toDouble()
            dayOfYear = ((dayOfYear - 1 + dt.toInt()) % 365) + 1
            remaining -= dt
        }
        return SeaTurtleAdvanceReport(deltaDays, eggs, hatchlings, deaths, migrated, consumed, reports())
    }
    private fun migrate(dt: Float): Int {
        var moved = 0
        for (sourceId in habitats.keys.toList()) {
            for (p in species.values) {
                val source = habitats[sourceId] ?: continue
                val groups = source.cohorts[p.speciesId].orEmpty()
                if (groups.isEmpty()) continue
                val target = source.connectedHabitatIds.mapNotNull { habitats[it] }
                    .maxByOrNull { suitability(it, p) } ?: continue
                if (suitability(target, p) <= suitability(source, p) + 0.1f) continue
                val targetSpeciesCount = target.cohorts[p.speciesId].orEmpty().sumOf { it.count }
                val capacity = (p.maximumPopulation - targetSpeciesCount).coerceAtLeast(0)
                val amount = min((groups.sumOf { it.count } * p.migrationRatePerDay * dt).toInt(), capacity)
                if (amount <= 0) continue
                var left = amount
                val remaining = mutableListOf<SeaTurtleCohort>()
                val transfers = mutableListOf<SeaTurtleCohort>()
                for (g in groups) {
                    val take = min(left, g.count)
                    if (take > 0) transfers += g.copy(count = take)
                    if (g.count - take > 0) remaining += g.copy(count = g.count - take)
                    left -= take
                }
                val currentSource = habitats.getValue(sourceId)
                val currentTarget = habitats.getValue(target.habitatId)
                habitats[sourceId] = currentSource.copy(cohorts = currentSource.cohorts + (p.speciesId to remaining))
                habitats[target.habitatId] = currentTarget.copy(
                    cohorts = currentTarget.cohorts + (p.speciesId to (currentTarget.cohorts[p.speciesId].orEmpty() + transfers)))
                moved += amount
            }
        }
        return moved
    }
    private fun suitability(h: SeaTurtleHabitat, p: SeaTurtleSpeciesProfile) =
        ((1f - h.pollution * 0.4f) * (1f - h.fishingPressure * 0.3f) *
            (0.4f + min(1f, h.foodBiomassKg / 1000f) * 0.6f) *
            if (h.waterTemperatureC in 18f..34f) 1f else 0.2f).coerceIn(0f, 1f)
    private fun capCohorts(groups: List<SeaTurtleCohort>, cap: Int): MutableList<SeaTurtleCohort> {
        val total = groups.sumOf { it.count }
        if (total <= cap || total == 0) return groups.toMutableList()
        var remaining = cap
        return groups.mapIndexedNotNull { index, g ->
            val count = if (index == groups.lastIndex) remaining else (g.count.toLong() * cap / total).toInt().also { remaining -= it }
            if (count > 0) g.copy(count = count) else null
        }.toMutableList()
    }
    private fun report(h: SeaTurtleHabitat): SeaTurtleHabitatReport {
        val populations = h.cohorts.mapValues { it.value.sumOf { g -> g.count } }
        val nesting = if (!h.nestingBeach) 0f else h.beachQuality * (1f - h.pollution) *
            if (h.waterTemperatureC in 20f..34f) 1f else 0.2f
        return SeaTurtleHabitatReport(h.habitatId, populations, populations.values.sum(), h.foodBiomassKg,
            h.pendingEggs.values.sum(), nesting, (h.pollution * 0.5f + h.fishingPressure * 0.5f).coerceIn(0f, 1f))
    }
    private companion object { const val EPS = 0.000001f }
}
