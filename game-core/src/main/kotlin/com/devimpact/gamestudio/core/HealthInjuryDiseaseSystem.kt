package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class InjuryType { WOUND, FRACTURE, BURN, CONTUSION }
@Serializable
enum class DiseaseType { INFECTION, FEVER, POISONING, RESPIRATORY }
@Serializable
enum class DiseaseStage { INCUBATING, ACTIVE, RECOVERING }
@Serializable
data class CharacterInjury(
    val id: String, val type: InjuryType, val region: BodyRegion,
    val severity: Float, val healing: Float = 0f, val bleedingPerHour: Float = 0f,
    val infected: Boolean = false
) {
    init {
        require(id.isNotBlank() && severity.isFinite() && severity in 0f..100f)
        require(healing.isFinite() && healing in 0f..100f)
        require(bleedingPerHour.isFinite() && bleedingPerHour >= 0f)
    }
    val resolved: Boolean get() = healing >= severity
}
@Serializable
data class CharacterDisease(
    val type: DiseaseType, val stage: DiseaseStage, val severity: Float,
    val incubationRemainingHours: Float = 0f, val treatment: Float = 0f
) {
    init {
        require(severity.isFinite() && severity in 0f..100f)
        require(incubationRemainingHours.isFinite() && incubationRemainingHours >= 0f)
        require(treatment.isFinite() && treatment in 0f..100f)
    }
}
@Serializable
data class HealthRecoveryConfig(
    val naturalHealingPerHour: Float = 0.8f,
    val restingHealingMultiplier: Float = 2f,
    val sleepingHealingMultiplier: Float = 3f,
    val bleedingDamagePerSeverityHour: Float = 0.025f,
    val infectionProgressPerHour: Float = 1.5f,
    val diseaseProgressPerHour: Float = 1.2f,
    val diseaseDamagePerSeverityHour: Float = 0.012f,
    val fractureHealingMultiplier: Float = 0.25f
) {
    init {
        require(listOf(naturalHealingPerHour, restingHealingMultiplier, sleepingHealingMultiplier,
            bleedingDamagePerSeverityHour, infectionProgressPerHour, diseaseProgressPerHour,
            diseaseDamagePerSeverityHour, fractureHealingMultiplier).all { it.isFinite() && it >= 0f })
    }
}
@Serializable
data class CharacterHealthState(
    val characterId: String, val maximumHealth: Float = 100f, val health: Float = 100f,
    val injuries: List<CharacterInjury> = emptyList(),
    val diseases: List<CharacterDisease> = emptyList(),
    val immunity: Float = 0f, val sequence: Long = 0L, val elapsedHours: Float = 0f
) {
    init {
        require(characterId.isNotBlank())
        require(maximumHealth.isFinite() && maximumHealth > 0f && health.isFinite() && health in 0f..maximumHealth)
        require(immunity.isFinite() && immunity in 0f..100f && sequence >= 0L)
        require(elapsedHours.isFinite() && elapsedHours >= 0f)
        require(injuries.size <= 256 && diseases.size <= DiseaseType.values().size)
        require(injuries.map { it.id }.distinct().size == injuries.size)
        require(diseases.map { it.type }.distinct().size == diseases.size)
    }
    val alive: Boolean get() = health > 0f
    val bleeding: Boolean get() = injuries.any { !it.resolved && it.bleedingPerHour > 0f }
    val criticalInjuries: List<CharacterInjury> get() = injuries.filter { !it.resolved && it.severity >= 60f }
}
@Serializable
data class HealthEvent(val type: String, val characterId: String, val amount: Float = 0f, val detail: String = "")
data class HealthUpdate(val state: CharacterHealthState, val events: List<HealthEvent> = emptyList())

/** Persistent gameplay health, injury, disease and recovery simulation. State is serializable. */
object HealthInjuryDiseaseSystem {
    fun create(characterId: String, maximumHealth: Float = 100f): CharacterHealthState =
        CharacterHealthState(characterId = characterId, maximumHealth = maximumHealth, health = maximumHealth)

    fun applyDamage(
        state: CharacterHealthState, amount: Float, region: BodyRegion,
        type: WeaponDamageType = WeaponDamageType.KINETIC
    ): HealthUpdate {
        require(amount.isFinite() && amount > 0f)
        require(state.alive) { "A dead character cannot receive further damage." }
        val damage = amount.coerceAtMost(state.maximumHealth * 2f)
        val injuryType = when {
            type == WeaponDamageType.EXPLOSIVE -> InjuryType.BURN
            type == WeaponDamageType.MELEE -> InjuryType.CONTUSION
            damage >= 35f -> InjuryType.FRACTURE
            else -> InjuryType.WOUND
        }
        val bleed = if (injuryType == InjuryType.WOUND || injuryType == InjuryType.BURN) damage * 0.035f else 0f
        val injury = CharacterInjury("injury-${state.sequence + 1}", injuryType, region,
            damage.coerceAtMost(100f), bleedingPerHour = bleed)
        val nextHealth = (state.health - damage).coerceAtLeast(0f)
        val next = state.copy(health = nextHealth, injuries = state.injuries + injury, sequence = state.sequence + 1)
        val events = mutableListOf(HealthEvent("DAMAGE", state.characterId, damage, region.name))
        events += HealthEvent("INJURY_RECEIVED", state.characterId, injury.severity, injuryType.name)
        if (nextHealth == 0f) events += HealthEvent("DEATH", state.characterId, damage, "Character health reached zero.")
        return HealthUpdate(next, events)
    }

    /** Bridges actual combat HIT events into persistent injury state; pass the events returned by WeaponSystem. */
    fun applyCombatEvents(state: CharacterHealthState, events: List<WeaponEvent>): HealthUpdate {
        var current = state
        val output = mutableListOf<HealthEvent>()
        events.filter { it.type in setOf(WeaponEventType.HIT, WeaponEventType.DESTROYED) && it.targetId == state.characterId && it.amount > 0f }
            .forEach { hit ->
                if (current.alive) {
                    val result = applyDamage(current, hit.amount, hit.bodyRegion ?: BodyRegion.TORSO)
                    current = result.state
                    output += result.events
                }
            }
        return HealthUpdate(current, output)
    }

    fun inflictDisease(
        state: CharacterHealthState, type: DiseaseType, severity: Float = 20f,
        incubationHours: Float = 0f
    ): HealthUpdate {
        require(severity.isFinite() && severity in 1f..100f)
        require(incubationHours.isFinite() && incubationHours in 0f..720f)
        require(state.alive) { "A dead character cannot contract disease." }
        if (state.diseases.any { it.type == type && it.stage != DiseaseStage.RECOVERING })
            return HealthUpdate(state, listOf(HealthEvent("DISEASE_ALREADY_PRESENT", state.characterId, severity, type.name)))
        val disease = CharacterDisease(type,
            if (incubationHours > 0f) DiseaseStage.INCUBATING else DiseaseStage.ACTIVE,
            severity, incubationHours)
        val next = state.copy(diseases = (state.diseases.filterNot { it.type == type } + disease))
        return HealthUpdate(next, listOf(HealthEvent("DISEASE_CONTRACTED", state.characterId, severity, type.name)))
    }

    /** Medical supplies reduce active disease severity and improve treatment progress. */
    fun treatDisease(state: CharacterHealthState, type: DiseaseType, effectiveness: Float): HealthUpdate {
        require(effectiveness.isFinite() && effectiveness in 0.1f..100f)
        require(state.alive)
        val disease = state.diseases.firstOrNull { it.type == type } ?: return HealthUpdate(state)
        val updated = disease.copy(
            severity = (disease.severity - effectiveness).coerceAtLeast(0f),
            treatment = (disease.treatment + effectiveness).coerceAtMost(100f),
            stage = DiseaseStage.RECOVERING
        )
        val diseases = if (updated.severity <= 0f) state.diseases - disease else state.diseases.map { if (it.type == type) updated else it }
        val next = state.copy(diseases = diseases, immunity = (state.immunity + effectiveness * 0.08f).coerceAtMost(100f))
        return HealthUpdate(next, listOf(HealthEvent("DISEASE_TREATED", state.characterId, effectiveness, type.name)))
    }

    /** First aid stops bleeding; a splint accelerates fracture recovery; burn dressing treats burns. */
    fun treatInjury(state: CharacterHealthState, injuryId: String, effectiveness: Float): HealthUpdate {
        require(effectiveness.isFinite() && effectiveness in 0.1f..100f)
        require(state.alive)
        val injury = state.injuries.firstOrNull { it.id == injuryId } ?: error("Injury not found.")
        val healed = (injury.healing + effectiveness).coerceAtMost(injury.severity)
        val updated = injury.copy(healing = healed, bleedingPerHour = 0f,
            infected = false)
        val next = state.copy(injuries = state.injuries.map { if (it.id == injuryId) updated else it })
        return HealthUpdate(next, listOf(HealthEvent("INJURY_TREATED", state.characterId, effectiveness, injuryId)))
    }

    fun update(
        state: CharacterHealthState, deltaSeconds: Float,
        resting: Boolean = false, sleeping: Boolean = false,
        config: HealthRecoveryConfig = HealthRecoveryConfig()
    ): HealthUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f)
        require(!(resting && sleeping))
        if (!state.alive || deltaSeconds == 0f) return HealthUpdate(state)
        val hours = deltaSeconds / 3600f
        val recoveryMultiplier = when { sleeping -> config.sleepingHealingMultiplier; resting -> config.restingHealingMultiplier; else -> 1f }
        val injuries = state.injuries.mapNotNull { injury ->
            if (injury.resolved) return@mapNotNull null
            val rate = config.naturalHealingPerHour * recoveryMultiplier *
                if (injury.type == InjuryType.FRACTURE) config.fractureHealingMultiplier else 1f
            val healing = (injury.healing + rate * hours).coerceAtMost(injury.severity)
            injury.copy(healing = healing, bleedingPerHour = injury.bleedingPerHour)
                .takeUnless { it.healing >= it.severity }
        }
        var damageOverTime = 0f
        state.injuries.filterNot { it.resolved }.forEach {
            damageOverTime += it.bleedingPerHour * config.bleedingDamagePerSeverityHour * hours
        }
        val diseases = state.diseases.mapNotNull { disease ->
            when (disease.stage) {
                DiseaseStage.INCUBATING -> {
                    val remaining = (disease.incubationRemainingHours - hours).coerceAtLeast(0f)
                    if (remaining == 0f) disease.copy(stage = DiseaseStage.ACTIVE, incubationRemainingHours = 0f)
                    else disease.copy(incubationRemainingHours = remaining)
                }
                DiseaseStage.ACTIVE -> {
                    val progressionRate = if (disease.type == DiseaseType.INFECTION) config.infectionProgressPerHour else config.diseaseProgressPerHour
                    val severity = (disease.severity + progressionRate * hours -
                        disease.treatment * 0.002f * hours).coerceIn(0f, 100f)
                    damageOverTime += severity * config.diseaseDamagePerSeverityHour * hours
                    disease.copy(severity = severity)
                }
                DiseaseStage.RECOVERING -> {
                    val recoveryRate = if (disease.type == DiseaseType.INFECTION) config.infectionProgressPerHour else config.diseaseProgressPerHour
                    val severity = (disease.severity - (recoveryRate + disease.treatment * 0.05f) * hours).coerceAtLeast(0f)
                    if (severity <= 0f) null else disease.copy(severity = severity)
                }
            }
        }
        val naturalRecovery = config.naturalHealingPerHour * recoveryMultiplier * hours
        val health = (state.health - damageOverTime + naturalRecovery).coerceIn(0f, state.maximumHealth)
        val next = state.copy(health = health, injuries = injuries, diseases = diseases,
            elapsedHours = state.elapsedHours + hours)
        val output = mutableListOf<HealthEvent>()
        if (health > state.health) output += HealthEvent("HEALTH_RECOVERED", state.characterId, health - state.health)
        if (health < state.health) output += HealthEvent("HEALTH_LOST", state.characterId, state.health - health)
        if (state.injuries.size > injuries.size) output += HealthEvent("INJURY_RECOVERED", state.characterId)
        if (state.diseases.size > diseases.size) output += HealthEvent("DISEASE_RECOVERED", state.characterId)
        if (health <= 0f) output += HealthEvent("DEATH", state.characterId)
        return HealthUpdate(next, output)
    }

    fun restoreHealth(state: CharacterHealthState, amount: Float): HealthUpdate {
        require(amount.isFinite() && amount > 0f)
        require(state.alive)
        val next = state.copy(health = (state.health + amount).coerceAtMost(state.maximumHealth))
        return HealthUpdate(next, listOf(HealthEvent("HEALTH_RESTORED", state.characterId, next.health - state.health)))
    }
}
