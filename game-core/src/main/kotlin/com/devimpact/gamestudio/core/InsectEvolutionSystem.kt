package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable enum class InsectSex { FEMALE, MALE }
@Serializable enum class InsectLifeStage { EGG, LARVA, PUPA, ADULT, DEAD }
@Serializable enum class InsectReproductionMode { OVIPAROUS, VIVIPAROUS }
@Serializable enum class InsectColonyRole { QUEEN, WORKER, SOLDIER, DRONE, NURSE, FORAGER, BROOD }
@Serializable enum class GeneticTrait { BODY_SIZE, LONGEVITY, FECUNDITY, DEVELOPMENT_RATE, DISEASE_RESISTANCE, FORAGING_EFFICIENCY, COLD_TOLERANCE, HEAT_TOLERANCE }

@Serializable data class InsectAlleles(val maternal: Float, val paternal: Float) {
    init { require(maternal.isFinite() && paternal.isFinite() && maternal in 0f..1f && paternal in 0f..1f) }
    fun phenotype(dominance: Float = 0.5f): Float {
        require(dominance.isFinite() && dominance in 0f..1f)
        return (maternal * dominance + paternal * (1f - dominance))
    }
}
@Serializable data class InsectGenome(
    val individualId: String,
    val speciesId: String,
    val generation: Int,
    val motherId: String? = null,
    val fatherId: String? = null,
    val loci: Map<GeneticTrait, InsectAlleles>,
    val strainId: String = "wild"
) {
    init {
        require(individualId.isNotBlank() && speciesId.isNotBlank() && generation >= 0 && strainId.isNotBlank())
        require(loci.keys.containsAll(GeneticTrait.values().toList()))
        require((motherId == null) == (fatherId == null) || generation == 0)
    }
    fun trait(trait: GeneticTrait, dominance: Float = 0.5f): Float =
        loci[trait]?.phenotype(dominance) ?: error("Missing genetic locus: $trait")
}
@Serializable data class InsectSpeciesProfile(
    val speciesId: String,
    val eggDays: Float = 3f,
    val larvaDays: Float = 7f,
    val pupaDays: Float = 7f,
    val adultLifeDays: Float = 30f,
    val reproductionMode: InsectReproductionMode = InsectReproductionMode.OVIPAROUS,
    val gestationDays: Float = 0f,
    val offspringPerBirth: Int = 4,
    val dailyFoodKgPerAdult: Float = 0.0001f,
    val dailyMortality: Float = 0.002f,
    val mutationRate: Float = 0.001f,
    val mutationMagnitude: Float = 0.08f,
    val maximumPopulation: Int = 100000,
    val social: Boolean = false,
    val preferredTemperatureC: Float = 25f,
    val temperatureToleranceC: Float = 15f
) {
    init {
        require(speciesId.isNotBlank())
        require(listOf(eggDays, larvaDays, pupaDays, adultLifeDays).all { it.isFinite() && it > 0f })
        require(gestationDays.isFinite() && gestationDays >= 0f && offspringPerBirth > 0)
        require(dailyFoodKgPerAdult.isFinite() && dailyFoodKgPerAdult >= 0f)
        require(dailyMortality.isFinite() && dailyMortality in 0f..1f)
        require(mutationRate.isFinite() && mutationRate in 0f..1f)
        require(mutationMagnitude.isFinite() && mutationMagnitude in 0f..1f && maximumPopulation > 0)
        require(preferredTemperatureC.isFinite() && preferredTemperatureC in -20f..60f)
        require(temperatureToleranceC.isFinite() && temperatureToleranceC > 0f && temperatureToleranceC <= 50f)
        require(reproductionMode != InsectReproductionMode.VIVIPAROUS || gestationDays > 0f)
    }
}
@Serializable data class InsectPregnancy(
    val fatherId: String,
    val daysRemaining: Float,
    val offspringCount: Int
) {
    init { require(fatherId.isNotBlank() && daysRemaining.isFinite() && daysRemaining >= 0f && offspringCount > 0) }
}
@Serializable data class InsectIndividual(
    val id: String,
    val speciesId: String,
    val sex: InsectSex,
    val genome: InsectGenome,
    val ageDays: Float = 0f,
    val health: Float = 1f,
    val stage: InsectLifeStage = InsectLifeStage.EGG,
    val motherId: String? = genome.motherId,
    val fatherId: String? = genome.fatherId,
    val colonyId: String? = null,
    val colonyRole: InsectColonyRole? = null,
    val pregnancy: InsectPregnancy? = null
) {
    init {
        require(id.isNotBlank() && speciesId.isNotBlank() && genome.individualId == id && genome.speciesId == speciesId)
        require(ageDays.isFinite() && ageDays >= 0f && health.isFinite() && health in 0f..1f)
        require((colonyId == null) == (colonyRole == null))
        require(stage != InsectLifeStage.DEAD || pregnancy == null)
    }
}
@Serializable data class InsectColony(
    val colonyId: String,
    val speciesId: String,
    val habitatId: String,
    val queenId: String,
    val memberIds: Set<String>,
    val foodKg: Float,
    val nestCapacity: Int,
    val health: Float = 1f
) {
    init {
        require(colonyId.isNotBlank() && speciesId.isNotBlank() && habitatId.isNotBlank() && queenId.isNotBlank())
        require(foodKg.isFinite() && foodKg >= 0f && nestCapacity > 0 && health.isFinite() && health in 0f..1f)
        require(queenId in memberIds)
    }
}
@Serializable data class InsectLineageRecord(
    val individualId: String,
    val motherId: String?,
    val fatherId: String?,
    val generation: Int,
    val genome: InsectGenome
)
@Serializable data class InsectEvolutionSummary(
    val speciesId: String,
    val generation: Int,
    val population: Int,
    val meanTraits: Map<GeneticTrait, Float>,
    val strainPopulations: Map<String, Int> = emptyMap()
)
@Serializable data class InsectSimulationSnapshot(
    val version: Int = 1,
    val elapsedDays: Double = 0.0,
    val randomState: Long = 0x4D595DF4D0F33173L,
    val nextId: Long = 1L,
    val species: List<InsectSpeciesProfile> = emptyList(),
    val individuals: List<InsectIndividual> = emptyList(),
    val colonies: List<InsectColony> = emptyList()
) {
    init {
        require(version == 1 && elapsedDays.isFinite() && elapsedDays >= 0.0 && nextId > 0)
        require(species.map { it.speciesId }.distinct().size == species.size)
        require(individuals.map { it.id }.distinct().size == individuals.size)
        require(colonies.map { it.colonyId }.distinct().size == colonies.size)
    }
}
data class InsectAdvanceReport(
    val daysAdvanced: Float,
    val eggsPresent: Int,
    val liveBirths: Int,
    val deaths: Int,
    val stageTransitions: Int,
    val pregnanciesCompleted: Int,
    val colonyReports: List<InsectColonyReport>
)
data class InsectColonyReport(
    val colonyId: String,
    val totalMembers: Int,
    val queenAlive: Boolean,
    val workers: Int,
    val soldiers: Int,
    val drones: Int,
    val foodRemainingKg: Float,
    val health: Float,
    val capacityUsed: Float
)

/**
 * Individual-based insect life history, colony organization, Mendelian inheritance and
 * lineage tracking. Egg laying is used by oviparous species; gestation/live birth is only
 * enabled for explicitly viviparous species (for example, some aphids).
 */
class InsectEvolutionSystem(initial: InsectSimulationSnapshot = InsectSimulationSnapshot()) {
    private val species = linkedMapOf<String, InsectSpeciesProfile>().apply { initial.species.forEach { put(it.speciesId, it) } }
    private val individuals = linkedMapOf<String, InsectIndividual>().apply { initial.individuals.forEach { put(it.id, it) } }
    private val colonies = linkedMapOf<String, InsectColony>().apply { initial.colonies.forEach { put(it.colonyId, it) } }
    private var randomState = initial.randomState
    private var nextId = initial.nextId
    var elapsedDays: Double = initial.elapsedDays
        private set

    init {
        require(individuals.values.all { it.speciesId in species })
        require(colonies.values.all { c -> c.speciesId in species && c.memberIds.all { it in individuals } })
    }

    fun registerSpecies(profile: InsectSpeciesProfile) {
        require(profile.speciesId !in species) { "Species already registered." }
        species[profile.speciesId] = profile
    }

    fun createFounder(id: String, speciesId: String, sex: InsectSex, ageDays: Float = 0f,
        stage: InsectLifeStage = InsectLifeStage.ADULT, traits: Map<GeneticTrait, Float> = emptyMap(),
        strainId: String = "wild"): InsectIndividual {
        require(id.isNotBlank() && id !in individuals)
        val profile = species[speciesId] ?: error("Unknown insect species: $speciesId")
        require(ageDays.isFinite() && ageDays >= 0f && stage != InsectLifeStage.DEAD)
        val loci = GeneticTrait.values().associateWith { trait ->
            val value = traits[trait] ?: nextUnit()
            require(value.isFinite() && value in 0f..1f)
            InsectAlleles(value, value)
        }
        require(strainId.isNotBlank())
        val genome = InsectGenome(id, speciesId, 0, loci = loci, strainId = strainId)
        return InsectIndividual(id, speciesId, sex, genome, ageDays, stage = stage).also { individuals[id] = it }
    }

    fun individual(id: String): InsectIndividual = individuals[id] ?: error("Unknown insect: $id")
    fun allIndividuals(speciesId: String? = null): List<InsectIndividual> =
        individuals.values.filter { speciesId == null || it.speciesId == speciesId }
    fun colony(id: String): InsectColony = colonies[id] ?: error("Unknown colony: $id")

    fun createColony(colonyId: String, speciesId: String, habitatId: String, queenId: String,
        foodKg: Float, nestCapacity: Int): InsectColony {
        val queen = individual(queenId)
        require(species[speciesId]?.social == true && queen.speciesId == speciesId)
        require(queen.sex == InsectSex.FEMALE && queen.stage == InsectLifeStage.ADULT)
        require(queen.colonyId == null && colonyId !in colonies)
        require(foodKg.isFinite() && foodKg >= 0f && nestCapacity > 0)
        val updatedQueen = queen.copy(colonyId = colonyId, colonyRole = InsectColonyRole.QUEEN)
        individuals[queenId] = updatedQueen
        return InsectColony(colonyId, speciesId, habitatId, queenId, setOf(queenId), foodKg, nestCapacity)
            .also { colonies[colonyId] = it }
    }

    fun assignToColony(individualId: String, colonyId: String, role: InsectColonyRole): InsectIndividual {
        val member = individual(individualId)
        val colony = colony(colonyId)
        require(member.speciesId == colony.speciesId && member.colonyId == null)
        require(role != InsectColonyRole.QUEEN || (member.sex == InsectSex.FEMALE && member.stage == InsectLifeStage.ADULT))
        require(colony.memberIds.size < colony.nestCapacity)
        val updated = member.copy(colonyId = colonyId, colonyRole = role)
        individuals[individualId] = updated
        colonies[colonyId] = colony.copy(memberIds = colony.memberIds + individualId)
        return updated
    }

    fun addColonyFood(colonyId: String, kilograms: Float) {
        require(kilograms.isFinite() && kilograms >= 0f)
        val c = colony(colonyId)
        colonies[colonyId] = c.copy(foodKg = c.foodKg + kilograms)
    }

    /** Mating produces eggs immediately or starts a real gestation timer, based on species biology. */
    fun mate(motherId: String, fatherId: String, offspringCount: Int? = null): List<InsectIndividual> {
        val mother = individual(motherId)
        val father = individual(fatherId)
        require(mother.sex == InsectSex.FEMALE && father.sex == InsectSex.MALE)
        require(mother.speciesId == father.speciesId && mother.stage == InsectLifeStage.ADULT && father.stage == InsectLifeStage.ADULT)
        require(mother.health > 0.25f && father.health > 0.25f && mother.pregnancy == null)
        val profile = species.getValue(mother.speciesId)
        val fecundity = 0.5f + mother.genome.trait(GeneticTrait.FECUNDITY)
        val count = offspringCount ?: max(1, (profile.offspringPerBirth * fecundity).toInt())
        require(count in 1..profile.maximumPopulation)
        if (profile.reproductionMode == InsectReproductionMode.VIVIPAROUS) {
            individuals[motherId] = mother.copy(pregnancy = InsectPregnancy(fatherId, profile.gestationDays, count))
            return emptyList()
        }
        return createOffspring(mother, father, count, InsectLifeStage.EGG)
    }

    fun lineage(individualId: String, maximumAncestors: Int = 64): List<InsectLineageRecord> {
        require(maximumAncestors in 1..10000)
        val result = mutableListOf<InsectLineageRecord>()
        val queue = ArrayDeque<String>()
        val seen = mutableSetOf<String>()
        queue.add(individualId)
        while (queue.isNotEmpty() && result.size < maximumAncestors) {
            val id = queue.removeFirst()
            if (!seen.add(id)) continue
            val member = individual(id)
            result += InsectLineageRecord(id, member.motherId, member.fatherId, member.genome.generation, member.genome)
            member.motherId?.let(queue::addLast)
            member.fatherId?.let(queue::addLast)
        }
        return result
    }

    fun evolutionSummary(speciesId: String): List<InsectEvolutionSummary> {
        require(speciesId in species)
        return individuals.values.filter { it.speciesId == speciesId && it.stage != InsectLifeStage.DEAD }
            .groupBy { it.genome.generation }.toSortedMap().map { (generation, population) ->
                val means = GeneticTrait.values().associateWith { trait ->
                    if (population.isEmpty()) 0f else population.map { it.genome.trait(trait) }.average().toFloat()
                }
                InsectEvolutionSummary(speciesId, generation, population.size, means,
                    population.groupingBy { it.genome.strainId }.eachCount())
            }
    }

    fun snapshot() = InsectSimulationSnapshot(elapsedDays = elapsedDays, randomState = randomState, nextId = nextId,
        species = species.values.toList(), individuals = individuals.values.toList(), colonies = colonies.values.toList())

    fun advance(deltaDays: Float, ambientTemperatureC: Float = 25f): InsectAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..365f)
        require(ambientTemperatureC.isFinite() && ambientTemperatureC in -100f..100f)
        var eggs = 0
        var births = 0
        var deaths = 0
        var transitions = 0
        var pregnancies = 0
        var remaining = deltaDays
        while (remaining > 0.00001f) {
            val dt = min(remaining, 0.25f)
            for ((id, old) in individuals.toMap()) {
                if (old.stage == InsectLifeStage.DEAD) continue
                val profile = species.getValue(old.speciesId)
                var next = old.copy(ageDays = old.ageDays + dt)
                val pregnancy = old.pregnancy
                if (pregnancy != null) {
                    val left = (pregnancy.daysRemaining - dt).coerceAtLeast(0f)
                    if (left <= 0f) {
                        val father = individuals[pregnancy.fatherId]
                        if (father != null && father.stage == InsectLifeStage.ADULT) {
                            val newborns = createOffspring(next.copy(pregnancy = null), father, pregnancy.offspringCount, InsectLifeStage.LARVA)
                            births += newborns.size
                            pregnancies++
                            next = next.copy(pregnancy = null)
                        } else next = next.copy(pregnancy = null, health = (next.health - 0.1f).coerceAtLeast(0f))
                    } else next = next.copy(pregnancy = pregnancy.copy(daysRemaining = left))
                }
                if (next.stage != InsectLifeStage.DEAD) {
                    val rate = 0.5f + next.genome.trait(GeneticTrait.DEVELOPMENT_RATE)
                    val developmentAge = next.ageDays * rate
                    val target = when (next.stage) {
                        InsectLifeStage.EGG -> if (developmentAge >= profile.eggDays) InsectLifeStage.LARVA else next.stage
                        InsectLifeStage.LARVA -> if (developmentAge >= profile.eggDays + profile.larvaDays) InsectLifeStage.PUPA else next.stage
                        InsectLifeStage.PUPA -> if (developmentAge >= profile.eggDays + profile.larvaDays + profile.pupaDays) InsectLifeStage.ADULT else next.stage
                        else -> next.stage
                    }
                    if (target != next.stage) {
                        next = next.copy(stage = target, colonyRole = if (target == InsectLifeStage.ADULT && next.colonyRole == InsectColonyRole.BROOD) {
                            if (next.sex == InsectSex.FEMALE) InsectColonyRole.WORKER else InsectColonyRole.DRONE
                        } else next.colonyRole); transitions++
                    }
                    if (next.stage == InsectLifeStage.ADULT && next.ageDays > profile.eggDays + profile.larvaDays + profile.pupaDays + profile.adultLifeDays *
                        (0.5f + next.genome.trait(GeneticTrait.LONGEVITY))) {
                        next = next.copy(stage = InsectLifeStage.DEAD, pregnancy = null)
                    } else {
                        val resistance = next.genome.trait(GeneticTrait.DISEASE_RESISTANCE)
                        val coldLimit = profile.preferredTemperatureC - profile.temperatureToleranceC * (0.5f + next.genome.trait(GeneticTrait.COLD_TOLERANCE))
                        val heatLimit = profile.preferredTemperatureC + profile.temperatureToleranceC * (0.5f + next.genome.trait(GeneticTrait.HEAT_TOLERANCE))
                        val thermalStress = max(0f, max(coldLimit - ambientTemperatureC, ambientTemperatureC - heatLimit)) / 20f
                        val mortality = (profile.dailyMortality * (1.5f - resistance) * (1.5f - next.health) + thermalStress * 0.01f).coerceIn(0f, 1f)
                        if (nextUnit() < mortality * dt) next = next.copy(stage = InsectLifeStage.DEAD, pregnancy = null)
                    }
                }
                if (old.stage != InsectLifeStage.DEAD && next.stage == InsectLifeStage.DEAD) deaths++
                individuals[id] = next
            }
            for ((colonyId, colony) in colonies.toMap()) {
                val living = colony.memberIds.mapNotNull(individuals::get).filter { it.stage != InsectLifeStage.DEAD }
                val adults = living.count { it.stage == InsectLifeStage.ADULT }
                val profile = species.getValue(colony.speciesId)
                val bodyFactor = if (adults == 0) 1f else living.filter { it.stage == InsectLifeStage.ADULT }.map { 0.5f + it.genome.trait(GeneticTrait.BODY_SIZE) }.average().toFloat()
                val foragingFactor = if (adults == 0) 1f else living.filter { it.stage == InsectLifeStage.ADULT }.map { 0.5f + it.genome.trait(GeneticTrait.FORAGING_EFFICIENCY) }.average().toFloat()
                val need = adults * profile.dailyFoodKgPerAdult * bodyFactor / foragingFactor * dt
                val consumed = min(colony.foodKg, need)
                val shortage = if (need <= 0f) 0f else 1f - consumed / need
                val health = (colony.health - shortage * 0.025f * dt + (1f - shortage) * 0.002f * dt).coerceIn(0f, 1f)
                colonies[colonyId] = colony.copy(foodKg = colony.foodKg - consumed, health = health)
                if (shortage > 0f) for (member in living) {
                    val current = individuals.getValue(member.id)
                    individuals[member.id] = current.copy(health = (current.health - shortage * 0.01f * dt).coerceIn(0f, 1f))
                }
            }
            elapsedDays += dt.toDouble()
            remaining -= dt
        }
        eggs = individuals.values.count { it.stage == InsectLifeStage.EGG }
        return InsectAdvanceReport(deltaDays, eggs, births, deaths, transitions, pregnancies, colonyReports())
    }

    fun colonyReports(): List<InsectColonyReport> = colonies.values.map { c ->
        val members = c.memberIds.mapNotNull(individuals::get).filter { it.stage != InsectLifeStage.DEAD }
        InsectColonyReport(c.colonyId, members.size, members.any { it.id == c.queenId && it.stage == InsectLifeStage.ADULT },
            members.count { it.colonyRole == InsectColonyRole.WORKER || it.colonyRole == InsectColonyRole.NURSE || it.colonyRole == InsectColonyRole.FORAGER },
            members.count { it.colonyRole == InsectColonyRole.SOLDIER },
            members.count { it.colonyRole == InsectColonyRole.DRONE }, c.foodKg, c.health,
            members.size.toFloat() / c.nestCapacity)
    }

    private fun createOffspring(mother: InsectIndividual, father: InsectIndividual, count: Int,
        initialStage: InsectLifeStage): List<InsectIndividual> {
        val profile = species.getValue(mother.speciesId)
        val current = individuals.values.count { it.speciesId == mother.speciesId && it.stage != InsectLifeStage.DEAD }
        val colony = mother.colonyId?.let { colonies[it] }
        val colonyRoom = colony?.let { (it.nestCapacity - it.memberIds.size).coerceAtLeast(0) } ?: count
        val actual = min(count, min((profile.maximumPopulation - current).coerceAtLeast(0), colonyRoom))
        val result = mutableListOf<InsectIndividual>()
        repeat(actual) {
            val id = "insect-${nextId++}"
            val loci = GeneticTrait.values().associateWith { trait ->
                val maternal = if (nextUnit() < 0.5f) mother.genome.loci.getValue(trait).maternal else mother.genome.loci.getValue(trait).paternal
                val paternal = if (nextUnit() < 0.5f) father.genome.loci.getValue(trait).maternal else father.genome.loci.getValue(trait).paternal
                InsectAlleles(mutate(maternal, profile), mutate(paternal, profile))
            }
            val genome = InsectGenome(id, mother.speciesId, max(mother.genome.generation, father.genome.generation) + 1,
                mother.id, father.id, loci,
                if (mother.genome.strainId == father.genome.strainId) mother.genome.strainId
                else "hybrid:${mother.genome.strainId}+${father.genome.strainId}")
            val sex = if (nextUnit() < 0.5f) InsectSex.FEMALE else InsectSex.MALE
            val childRole = if (colony != null) InsectColonyRole.BROOD else null
            val child = InsectIndividual(id, mother.speciesId, sex, genome, stage = initialStage,
                colonyId = colony?.colonyId, colonyRole = childRole)
            individuals[id] = child
            if (colony != null) colonies[colony.colonyId] =
                colonies.getValue(colony.colonyId).copy(memberIds = colonies.getValue(colony.colonyId).memberIds + id)
            result += child
        }
        return result
    }

    private fun mutate(value: Float, profile: InsectSpeciesProfile): Float =
        if (nextUnit() < profile.mutationRate) (value + (nextUnit() * 2f - 1f) * profile.mutationMagnitude).coerceIn(0f, 1f) else value

    private fun nextUnit(): Float {
        randomState = randomState xor (randomState shl 13)
        randomState = randomState xor (randomState ushr 7)
        randomState = randomState xor (randomState shl 17)
        val bits = (randomState ushr 40).toInt() and 0xFFFFFF
        return bits.toFloat() / 0x1000000
    }
}
