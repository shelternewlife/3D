package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class MarineFishGuild { PLANKTIVORE, HERBIVORE, CARNIVORE, OMNIVORE }

@Serializable
data class MarineFishSpeciesProfile(
    val speciesId: String,
    val guild: MarineFishGuild,
    val maximumBiomassKg: Float,
    val dailyGrowthRate: Float,
    val dailyMortalityRate: Float,
    val dailyRecruitmentRate: Float = 0.001f,
    val foodIntakePerBiomassPerDay: Float = 0.02f,
    val assimilationEfficiency: Float = 0.2f,
    val temperatureMinC: Float = 2f,
    val temperatureOptimalC: Float = 18f,
    val temperatureMaxC: Float = 30f,
    val salinityMinPsu: Float = 25f,
    val salinityOptimalPsu: Float = 35f,
    val salinityMaxPsu: Float = 42f,
    val oxygenMinimumMgL: Float = 3f,
    val depthMinMetres: Float = 0f,
    val depthMaxMetres: Float = 500f,
    val maturityBiomassFraction: Float = 0.35f,
    val migrationRatePerDay: Float = 0.01f
) {
    init {
        require(speciesId.isNotBlank() && maximumBiomassKg.isFinite() && maximumBiomassKg > 0f)
        require(listOf(dailyGrowthRate, dailyMortalityRate, dailyRecruitmentRate, foodIntakePerBiomassPerDay,
            assimilationEfficiency, maturityBiomassFraction, migrationRatePerDay).all { it.isFinite() })
        require(dailyGrowthRate in 0f..1f && dailyMortalityRate in 0f..1f &&
            dailyRecruitmentRate in 0f..1f && foodIntakePerBiomassPerDay >= 0f &&
            assimilationEfficiency in 0f..1f && maturityBiomassFraction in 0f..1f &&
            migrationRatePerDay in 0f..1f)
        require(temperatureMinC.isFinite() && temperatureOptimalC.isFinite() && temperatureMaxC.isFinite() &&
            temperatureMinC < temperatureOptimalC && temperatureOptimalC < temperatureMaxC)
        require(salinityMinPsu.isFinite() && salinityOptimalPsu.isFinite() && salinityMaxPsu.isFinite() &&
            salinityMinPsu < salinityOptimalPsu && salinityOptimalPsu < salinityMaxPsu)
        require(oxygenMinimumMgL.isFinite() && oxygenMinimumMgL >= 0f)
        require(depthMinMetres.isFinite() && depthMaxMetres.isFinite() &&
            depthMinMetres >= 0f && depthMinMetres < depthMaxMetres)
    }
}

@Serializable
data class MarineFishFeedingLink(
    val consumerSpeciesId: String,
    val preySpeciesId: String,
    val maximumDailyIntakePerConsumerBiomass: Float,
    val assimilationEfficiency: Float = 0.2f
) {
    init {
        require(consumerSpeciesId.isNotBlank() && preySpeciesId.isNotBlank() &&
            consumerSpeciesId != preySpeciesId)
        require(maximumDailyIntakePerConsumerBiomass.isFinite() &&
            maximumDailyIntakePerConsumerBiomass >= 0f)
        require(assimilationEfficiency.isFinite() && assimilationEfficiency in 0f..1f)
    }
}

@Serializable
data class MarineFishHabitat(
    val habitatId: String,
    val depthMetres: Float,
    val temperatureC: Float,
    val salinityPsu: Float,
    val dissolvedOxygenMgL: Float,
    val acidityPh: Float = 8.1f,
    val currentMetresPerSecond: Float = 0.2f,
    val pollutionIndex: Float = 0f,
    val planktonBiomassKg: Float = 0f,
    val carryingCapacityKg: Float,
    val connectedHabitatIds: List<String> = emptyList(),
    val fishBiomassKg: Map<String, Float> = emptyMap()
) {
    init {
        require(habitatId.isNotBlank())
        require(listOf(depthMetres, temperatureC, salinityPsu, dissolvedOxygenMgL, acidityPh,
            currentMetresPerSecond, pollutionIndex, planktonBiomassKg, carryingCapacityKg)
            .all { it.isFinite() })
        require(depthMetres >= 0f && salinityPsu >= 0f && dissolvedOxygenMgL >= 0f &&
            currentMetresPerSecond >= 0f && pollutionIndex in 0f..1f &&
            planktonBiomassKg >= 0f && carryingCapacityKg > 0f)
        require(acidityPh in 0f..14f)
        require(connectedHabitatIds.none { it == habitatId } &&
            connectedHabitatIds.distinct().size == connectedHabitatIds.size)
        require(fishBiomassKg.values.all { it.isFinite() && it >= 0f })
    }
}

@Serializable
data class MarineFishSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val species: List<MarineFishSpeciesProfile> = emptyList(),
    val feedingLinks: List<MarineFishFeedingLink> = emptyList(),
    val habitats: List<MarineFishHabitat> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0)
        require(species.map { it.speciesId }.distinct().size == species.size)
        require(habitats.map { it.habitatId }.distinct().size == habitats.size)
    }
}

data class MarineFishHabitatReport(
    val habitatId: String,
    val fishBiomassKg: Map<String, Float>,
    val totalFishBiomassKg: Float,
    val speciesRichness: Int,
    val habitatSuitability: Map<String, Float>,
    val planktonBiomassKg: Float,
    val dissolvedOxygenMgL: Float,
    val carryingCapacityKg: Float
)

data class MarineFishAdvanceReport(
    val daysAdvanced: Float,
    val consumedPreyBiomassKg: Float,
    val growthBiomassKg: Float,
    val recruitedBiomassKg: Float,
    val mortalityBiomassKg: Float,
    val migratedBiomassKg: Float,
    val habitats: List<MarineFishHabitatReport>
)

data class MarineFishHarvestReport(
    val habitatId: String,
    val speciesId: String,
    val requestedKg: Float,
    val caughtKg: Float,
    val remainingBiomassKg: Float
)

/** Biomass-based marine fish population, feeding, recruitment, habitat suitability and migration simulation. */
class MarineFishSystem(initial: MarineFishSnapshot = MarineFishSnapshot()) {
    private val species = linkedMapOf<String, MarineFishSpeciesProfile>().apply {
        initial.species.forEach { put(it.speciesId, it) }
    }
    private val links = initial.feedingLinks.toMutableList()
    private val habitats = linkedMapOf<String, MarineFishHabitat>().apply {
        initial.habitats.forEach { put(it.habitatId, it) }
    }
    var elapsedDays: Double = initial.elapsedDays
        private set

    init { validateReferences() }

    fun registerSpecies(profile: MarineFishSpeciesProfile) {
        require(profile.speciesId !in species) { "Marine fish species already registered." }
        species[profile.speciesId] = profile
    }

    fun speciesProfiles():List<MarineFishSpeciesProfile> = species.values.toList()

    /** Registers a mixed freshwater/coastal/ocean fish catalogue and its food-web links. */
    fun registerStandardSpecies() {
        val profiles=listOf(
            MarineFishSpeciesProfile("sardine",MarineFishGuild.PLANKTIVORE,100000f,0.035f,0.008f,0.018f,0.045f,
                temperatureMinC=8f,temperatureOptimalC=20f,temperatureMaxC=29f,salinityMinPsu=28f,salinityOptimalPsu=35f,salinityMaxPsu=40f,oxygenMinimumMgL=4f,depthMinMetres=0f,depthMaxMetres=220f),
            MarineFishSpeciesProfile("tuna",MarineFishGuild.CARNIVORE,70000f,0.022f,0.006f,0.004f,0.03f,
                temperatureMinC=10f,temperatureOptimalC=22f,temperatureMaxC=30f,salinityMinPsu=30f,salinityOptimalPsu=35f,salinityMaxPsu=40f,oxygenMinimumMgL=4f,depthMinMetres=0f,depthMaxMetres=650f),
            MarineFishSpeciesProfile("sea_bream",MarineFishGuild.OMNIVORE,45000f,0.024f,0.007f,0.008f,0.025f,
                temperatureMinC=10f,temperatureOptimalC=21f,temperatureMaxC=29f,salinityMinPsu=25f,salinityOptimalPsu=36f,salinityMaxPsu=42f,oxygenMinimumMgL=3.5f,depthMinMetres=0f,depthMaxMetres=180f),
            MarineFishSpeciesProfile("sea_bass",MarineFishGuild.CARNIVORE,40000f,0.02f,0.007f,0.006f,0.025f,
                temperatureMinC=7f,temperatureOptimalC=19f,temperatureMaxC=28f,salinityMinPsu=20f,salinityOptimalPsu=35f,salinityMaxPsu=42f,oxygenMinimumMgL=3.5f,depthMinMetres=0f,depthMaxMetres=200f),
            MarineFishSpeciesProfile("mackerel",MarineFishGuild.PLANKTIVORE,60000f,0.03f,0.008f,0.012f,0.04f,
                temperatureMinC=7f,temperatureOptimalC=17f,temperatureMaxC=25f,salinityMinPsu=28f,salinityOptimalPsu=35f,salinityMaxPsu=40f,oxygenMinimumMgL=4f,depthMinMetres=0f,depthMaxMetres=300f),
            MarineFishSpeciesProfile("trout",MarineFishGuild.CARNIVORE,25000f,0.025f,0.009f,0.008f,0.025f,
                temperatureMinC=2f,temperatureOptimalC=12f,temperatureMaxC=20f,salinityMinPsu=0f,salinityOptimalPsu=4f,salinityMaxPsu=12f,oxygenMinimumMgL=6f,depthMinMetres=0f,depthMaxMetres=80f),
            MarineFishSpeciesProfile("carp",MarineFishGuild.HERBIVORE,50000f,0.028f,0.01f,0.012f,0.035f,
                temperatureMinC=5f,temperatureOptimalC=20f,temperatureMaxC=30f,salinityMinPsu=0f,salinityOptimalPsu=3f,salinityMaxPsu=10f,oxygenMinimumMgL=2f,depthMinMetres=0f,depthMaxMetres=40f),
            MarineFishSpeciesProfile("catfish",MarineFishGuild.OMNIVORE,30000f,0.026f,0.012f,0.01f,0.03f,
                temperatureMinC=5f,temperatureOptimalC=22f,temperatureMaxC=32f,salinityMinPsu=0f,salinityOptimalPsu=2f,salinityMaxPsu=8f,oxygenMinimumMgL=1.5f,depthMinMetres=0f,depthMaxMetres=50f)
        )
        profiles.forEach { if(it.speciesId !in species) species[it.speciesId]=it }
        val linksToAdd=listOf(
            MarineFishFeedingLink("tuna","sardine",0.025f,0.22f),
            MarineFishFeedingLink("sea_bass","sardine",0.018f,0.2f),
            MarineFishFeedingLink("sea_bream","sardine",0.008f,0.18f),
            MarineFishFeedingLink("catfish","carp",0.006f,0.16f)
        )
        linksToAdd.forEach { if(it !in links && it.consumerSpeciesId in species && it.preySpeciesId in species) links+=it }
    }
    fun addFeedingLink(link: MarineFishFeedingLink) {
        require(link !in links) { "Feeding link already exists." }
        require(link.consumerSpeciesId in species && link.preySpeciesId in species) {
            "Both fish species must be registered before linking their feeding relationship."
        }
        links += link
    }

    fun addHabitat(habitat: MarineFishHabitat) {
        require(habitat.habitatId !in habitats) { "Marine habitat already exists." }
        require(habitat.fishBiomassKg.keys.all { it in species }) { "Habitat contains an unknown fish species." }
        require(habitat.fishBiomassKg.values.sum() <= habitat.carryingCapacityKg + EPS)
        habitats[habitat.habitatId] = habitat
    }

    /** Adds a one-way corridor; call in both directions for bidirectional migration. */
    fun connectHabitats(fromHabitatId: String, toHabitatId: String) {
        require(fromHabitatId != toHabitatId) { "A habitat cannot connect to itself." }
        val from = habitats[fromHabitatId] ?: error("Unknown source marine habitat.")
        require(toHabitatId in habitats) { "Unknown destination marine habitat." }
        require(toHabitatId !in from.connectedHabitatIds) { "Habitat corridor already exists." }
        habitats[fromHabitatId] = from.copy(connectedHabitatIds = from.connectedHabitatIds + toHabitatId)
    }

    fun updateWaterConditions(
        habitatId: String,
        temperatureC: Float? = null,
        salinityPsu: Float? = null,
        dissolvedOxygenMgL: Float? = null,
        acidityPh: Float? = null,
        currentMetresPerSecond: Float? = null,
        pollutionIndex: Float? = null,
        planktonBiomassKg: Float? = null
    ) {
        val old = habitats[habitatId] ?: error("Unknown marine habitat: $habitatId")
        val updated = old.copy(
            temperatureC = temperatureC ?: old.temperatureC,
            salinityPsu = salinityPsu ?: old.salinityPsu,
            dissolvedOxygenMgL = dissolvedOxygenMgL ?: old.dissolvedOxygenMgL,
            acidityPh = acidityPh ?: old.acidityPh,
            currentMetresPerSecond = currentMetresPerSecond ?: old.currentMetresPerSecond,
            pollutionIndex = pollutionIndex ?: old.pollutionIndex,
            planktonBiomassKg = planktonBiomassKg ?: old.planktonBiomassKg
        )
        habitats[habitatId] = updated
    }

    fun setFishBiomass(habitatId: String, speciesId: String, biomassKg: Float) {
        require(biomassKg.isFinite() && biomassKg >= 0f)
        require(speciesId in species) { "Unknown marine fish species." }
        val habitat = habitats[habitatId] ?: error("Unknown marine habitat.")
        val next = habitat.fishBiomassKg + (speciesId to biomassKg)
        require(next.values.sum() <= habitat.carryingCapacityKg + EPS) {
            "Fish biomass exceeds habitat carrying capacity."
        }
        habitats[habitatId] = habitat.copy(fishBiomassKg = next)
    }

    /** Removes a bounded catch from a species population and returns the actual landed biomass. */
    fun harvest(habitatId: String, speciesId: String, requestedKg: Float): MarineFishHarvestReport {
        require(requestedKg.isFinite() && requestedKg >= 0f)
        require(speciesId in species) { "Unknown marine fish species." }
        val habitat = habitats[habitatId] ?: error("Unknown marine habitat.")
        val current = habitat.fishBiomassKg[speciesId] ?: 0f
        val caught = min(current, requestedKg)
        val remaining = current - caught
        habitats[habitatId] = habitat.copy(fishBiomassKg = habitat.fishBiomassKg + (speciesId to remaining))
        return MarineFishHarvestReport(habitatId, speciesId, requestedKg, caught, remaining)
    }

    fun snapshot() = MarineFishSnapshot(
        elapsedDays = elapsedDays, species = species.values.toList(),
        feedingLinks = links.toList(), habitats = habitats.values.toList()
    )

    fun reports(): List<MarineFishHabitatReport> = habitats.values.map(::reportFor)

    fun advance(deltaDays: Float): MarineFishAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..30f)
        var remaining = deltaDays
        var consumed = 0f
        var growthTotal = 0f
        var recruited = 0f
        var mortality = 0f
        var migrated = 0f
        while (remaining > EPS) {
            val dt = min(remaining, 0.25f)
            for ((id, original) in habitats.toMap()) {
                val biomass = original.fishBiomassKg.toMutableMap()
                var planktonConsumed = 0f
                val requests = links.mapNotNull { link ->
                    val consumer = biomass[link.consumerSpeciesId] ?: 0f
                    if (consumer <= EPS) null else Triple(
                        link, consumer * link.maximumDailyIntakePerConsumerBiomass * dt,
                        biomass[link.preySpeciesId] ?: 0f
                    )
                }
                val totals = requests.groupBy { it.first.preySpeciesId }
                    .mapValues { (_, rs) -> rs.sumOf { it.second.toDouble() }.toFloat() }
                val eaten = mutableMapOf<String, Float>()
                for ((link, requested, _) in requests) {
                    val available = biomass[link.preySpeciesId] ?: 0f
                    val totalRequested = totals.getValue(link.preySpeciesId)
                    val amount = if (totalRequested <= EPS) 0f else requested * min(1f, available / totalRequested)
                    eaten[link.preySpeciesId] = (eaten[link.preySpeciesId] ?: 0f) + amount
                    val consumerBefore = biomass[link.consumerSpeciesId] ?: 0f
                    val assimilated = amount * link.assimilationEfficiency
                    val room = (species.getValue(link.consumerSpeciesId).maximumBiomassKg - consumerBefore).coerceAtLeast(0f)
                    val growth = min(assimilated, room)
                    biomass[link.consumerSpeciesId] = consumerBefore + growth
                    growthTotal += growth
                    consumed += amount
                }
                eaten.forEach { (prey, amount) ->
                    biomass[prey] = ((biomass[prey] ?: 0f) - amount).coerceAtLeast(0f)
                }

                val suitability = species.mapValues { (_, profile) -> suitability(profile, original) }
                for (profile in species.values) {
                    val current = biomass[profile.speciesId] ?: 0f
                    if (current <= EPS) continue
                    val fit = suitability.getValue(profile.speciesId)
                    val densityLimit = (1f - biomass.values.sum() /
                        original.carryingCapacityKg).coerceIn(0f, 1f)
                    val planktonFood = if (profile.guild == MarineFishGuild.PLANKTIVORE ||
                        profile.guild == MarineFishGuild.OMNIVORE) {
                        min(original.planktonBiomassKg, current * profile.foodIntakePerBiomassPerDay * dt)
                    } else 0f
                    planktonConsumed += planktonFood
                    val foodGrowth = planktonFood * profile.assimilationEfficiency
                    val potential = current * profile.dailyGrowthRate * fit * densityLimit * dt
                    val growth = min(profile.maximumBiomassKg - current, max(foodGrowth, potential)).coerceAtLeast(0f)
                    biomass[profile.speciesId] = current + growth
                    growthTotal += growth
                    val stressMortality = (1f - fit) * 0.08f
                    val deaths = min(biomass[profile.speciesId] ?: 0f,
                        (biomass[profile.speciesId] ?: 0f) * (profile.dailyMortalityRate + stressMortality).coerceIn(0f, 1f) * dt)
                    biomass[profile.speciesId] = ((biomass[profile.speciesId] ?: 0f) - deaths).coerceAtLeast(0f)
                    mortality += deaths
                    val mature = biomass[profile.speciesId] ?: 0f
                    val matureBiomass = (mature - profile.maximumBiomassKg * profile.maturityBiomassFraction)
                        .coerceAtLeast(0f)
                    val recruits = min(profile.maximumBiomassKg - mature,
                        matureBiomass * profile.dailyRecruitmentRate * fit * dt)
                    biomass[profile.speciesId] = mature + recruits
                    recruited += recruits
                }
                val total = biomass.values.sum()
                if (total > original.carryingCapacityKg && total > EPS) {
                    val scale = original.carryingCapacityKg / total
                    biomass.keys.toList().forEach { key -> biomass[key] = (biomass[key] ?: 0f) * scale }
                }
                habitats[id] = original.copy(
                    fishBiomassKg = biomass,
                    planktonBiomassKg = (original.planktonBiomassKg - planktonConsumed).coerceAtLeast(0f)
                )
            }
            migrated += migrate(dt)
            elapsedDays += dt.toDouble()
            remaining -= dt
        }
        return MarineFishAdvanceReport(deltaDays, consumed, growthTotal, recruited, mortality, migrated, reports())
    }

    private fun migrate(dt: Float): Float {
        val transfers = mutableListOf<Triple<String, String, Map<String, Float>>>()
        for ((sourceId, source) in habitats) {
            val target = source.connectedHabitatIds.mapNotNull { habitats[it] }
                .maxByOrNull { candidate ->
                    species.values.sumOf { profile ->
                        ((candidate.fishBiomassKg[profile.speciesId] ?: 0f) / candidate.carryingCapacityKg *
                            suitability(profile, candidate)).toDouble()
                    }
                } ?: continue
            val moves = mutableMapOf<String, Float>()
            for (profile in species.values) {
                val sourceMass = source.fishBiomassKg[profile.speciesId] ?: 0f
                val sourceFit = suitability(profile, source)
                val targetFit = suitability(profile, target)
                if (targetFit <= sourceFit + 0.05f || sourceMass <= EPS) continue
                val amount = min(sourceMass * profile.migrationRatePerDay * dt,
                    (target.carryingCapacityKg - target.fishBiomassKg.values.sum()).coerceAtLeast(0f))
                if (amount > EPS) moves[profile.speciesId] = amount
            }
            if (moves.isNotEmpty()) transfers += Triple(sourceId, target.habitatId, moves)
        }
        var totalMoved = 0f
        for ((fromId, toId, values) in transfers) {
            val from = habitats.getValue(fromId)
            val to = habitats.getValue(toId)
            var fromFish = from.fishBiomassKg
            var toFish = to.fishBiomassKg
            values.forEach { (speciesId, amount) ->
                fromFish = fromFish + (speciesId to ((fromFish[speciesId] ?: 0f) - amount).coerceAtLeast(0f))
                toFish = toFish + (speciesId to ((toFish[speciesId] ?: 0f) + amount))
                totalMoved += amount
            }
            habitats[fromId] = from.copy(fishBiomassKg = fromFish)
            habitats[toId] = to.copy(fishBiomassKg = toFish)
        }
        return totalMoved
    }

    private fun suitability(profile: MarineFishSpeciesProfile, habitat: MarineFishHabitat): Float {
        fun range(value: Float, low: Float, optimum: Float, high: Float): Float =
            if (value <= low || value >= high) 0f
            else if (value <= optimum) (value - low) / (optimum - low)
            else (high - value) / (high - optimum)
        val temperature = range(habitat.temperatureC, profile.temperatureMinC,
            profile.temperatureOptimalC, profile.temperatureMaxC)
        val salinity = range(habitat.salinityPsu, profile.salinityMinPsu,
            profile.salinityOptimalPsu, profile.salinityMaxPsu)
        val oxygen = ((habitat.dissolvedOxygenMgL - profile.oxygenMinimumMgL) /
            max(0.1f, profile.oxygenMinimumMgL * 2f)).coerceIn(0f, 1f)
        val depth = if (habitat.depthMetres in profile.depthMinMetres..profile.depthMaxMetres) 1f else 0f
        val ph = (1f - kotlin.math.abs(habitat.acidityPh - 8.1f) / 1.5f).coerceIn(0f, 1f)
        val pollution = 1f - habitat.pollutionIndex * 0.9f
        val current = (1f - max(0f, habitat.currentMetresPerSecond - 1.5f) * 0.25f).coerceIn(0f, 1f)
        return (temperature * salinity * oxygen * depth * ph * pollution * current).coerceIn(0f, 1f)
    }

    private fun reportFor(habitat: MarineFishHabitat): MarineFishHabitatReport {
        val suitability = species.mapValues { (_, profile) -> suitability(profile, habitat) }
        return MarineFishHabitatReport(
            habitat.habitatId, habitat.fishBiomassKg, habitat.fishBiomassKg.values.sum(),
            habitat.fishBiomassKg.values.count { it > EPS }, suitability,
            habitat.planktonBiomassKg, habitat.dissolvedOxygenMgL, habitat.carryingCapacityKg
        )
    }

    private fun validateReferences() {
        require(links.all { it.consumerSpeciesId in species && it.preySpeciesId in species })
        require(habitats.values.all { habitat ->
            habitat.fishBiomassKg.keys.all { it in species } &&
                habitat.fishBiomassKg.values.sum() <= habitat.carryingCapacityKg + EPS &&
                habitat.connectedHabitatIds.all { it in habitats }
        }) { "Marine fish snapshot contains invalid species, biomass or habitat links." }
    }

    private fun validateHabitatConnections() {
        require(habitats.values.all { h -> h.connectedHabitatIds.all { it in habitats } }) {
            "Marine habitat corridors must reference existing habitats."
        }
    }

    private companion object { const val EPS = 0.000001f }
}
