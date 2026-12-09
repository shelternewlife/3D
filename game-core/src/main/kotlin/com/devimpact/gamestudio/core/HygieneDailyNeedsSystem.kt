package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Serializable
data class DailyNeedsConfig(
    val hygieneLossPerHour: Float = 1.6f,
    val clothingDirtPerHour: Float = 0.9f,
    val bladderGainPerHour: Float = 7f,
    val bowelGainPerHour: Float = 3.2f,
    val contaminationGainPerHourAtPoorHygiene: Float = 2.5f,
    val coldDamagePerHourPerDegree: Float = 0.45f,
    val heatDamagePerHourPerDegree: Float = 0.35f,
    val coldThresholdC: Float = 35f,
    val heatThresholdC: Float = 39f,
    val hygieneInfectionThreshold: Float = 5f,
    val contaminationInfectionThreshold: Float = 65f
) {
    init {
        require(listOf(hygieneLossPerHour, clothingDirtPerHour, bladderGainPerHour, bowelGainPerHour,
            contaminationGainPerHourAtPoorHygiene, coldDamagePerHourPerDegree, heatDamagePerHourPerDegree,
            coldThresholdC, heatThresholdC, hygieneInfectionThreshold, contaminationInfectionThreshold)
            .all { it.isFinite() && it >= 0f })
        require(coldThresholdC in 30f..36.9f && heatThresholdC in 37.1f..43f)
        require(hygieneInfectionThreshold <= 100f && contaminationInfectionThreshold <= 100f)
    }
}

@Serializable
data class DailyNeedsState(
    val characterId: String,
    val hygiene: Float = 100f,
    val clothingCleanliness: Float = 100f,
    val bladder: Float = 0f,
    val bowel: Float = 0f,
    val contamination: Float = 0f,
    val bodyTemperatureC: Float = 37f,
    val wetness: Float = 0f,
    val elapsedSeconds: Float = 0f,
    val infectionTriggered: Boolean = false
) {
    init {
        require(characterId.isNotBlank())
        require(listOf(hygiene, clothingCleanliness, bladder, bowel, contamination, wetness).all { it.isFinite() && it in 0f..100f })
        require(bodyTemperatureC.isFinite() && bodyTemperatureC in 25f..45f)
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
    }
    val needsToilet: Boolean get() = bladder >= 85f || bowel >= 85f
    val hypothermic: Boolean get() = bodyTemperatureC < 35f
    val hyperthermic: Boolean get() = bodyTemperatureC > 39f
    val hygieneCritical: Boolean get() = hygiene <= 15f
}

@Serializable
data class DailyNeedsEvent(
    val type: String,
    val characterId: String,
    val value: Float = 0f,
    val detail: String = ""
)

data class DailyNeedsUpdate(
    val state: DailyNeedsState,
    val events: List<DailyNeedsEvent> = emptyList(),
    val healthDamage: Float = 0f
)

data class DailyNeedsHealthUpdate(val dailyNeeds: DailyNeedsState, val health: HealthUpdate)

/** Hygiene, toilet, clothing contamination and thermoregulation simulation driven by the world clock. */
object HygieneDailyNeedsSystem {
    fun create(characterId: String): DailyNeedsState {
        require(characterId.isNotBlank())
        return DailyNeedsState(characterId)
    }

    /** Uses the actual character location and EnvironmentWorldRuntime clock/weather settings. */
    fun update(
        scene: GameObjectScene,
        world: EnvironmentWorldRuntime,
        state: DailyNeedsState,
        deltaSeconds: Float,
        activityLevel: Float = 0f,
        shelterProtection: Float = 0f,
        clothingInsulation: Float = 0.35f,
        config: DailyNeedsConfig = DailyNeedsConfig()
    ): DailyNeedsUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f)
        require(activityLevel.isFinite() && activityLevel in 0f..2f)
        require(shelterProtection.isFinite() && shelterProtection in 0f..1f)
        require(clothingInsulation.isFinite() && clothingInsulation in 0f..1f)
        val character = scene.find(state.characterId) ?: error("Character no longer exists.")
        require(character.type == GameObjectType.CHARACTER && character.character != null)
        if (!character.active || deltaSeconds == 0f) return DailyNeedsUpdate(state)
        val hours = deltaSeconds / 3600f
        val position = character.transform.position
        val ambient = ambientTemperatureC(world.settings, world.lighting().timeOfDayHours, position.y)
        val protectedAmbient = 22f + (ambient - 22f) * (1f - shelterProtection * 0.82f)
        val insulation = (clothingInsulation * (1f - state.wetness / 130f)).coerceIn(0f, 0.95f)
        val effectiveAmbient = 37f + (protectedAmbient - 22f) * 0.12f * (1f - insulation)
        val metabolicWarmth = activityLevel * 0.12f
        val targetTemperature = (effectiveAmbient + metabolicWarmth).coerceIn(25f, 45f)
        val thermalRate = if (targetTemperature < state.bodyTemperatureC) 0.22f else 0.16f
        val temperature = (state.bodyTemperatureC +
            (targetTemperature - state.bodyTemperatureC) * (1f - kotlin.math.exp(-thermalRate * hours))).coerceIn(25f, 45f)
        val hygiene = (state.hygiene - config.hygieneLossPerHour * (1f + activityLevel * 0.45f) * hours).coerceIn(0f, 100f)
        val clothes = (state.clothingCleanliness - config.clothingDirtPerHour * (1f + activityLevel * 0.7f) * hours).coerceIn(0f, 100f)
        val bladder = (state.bladder + config.bladderGainPerHour * hours).coerceIn(0f, 100f)
        val bowel = (state.bowel + config.bowelGainPerHour * hours).coerceIn(0f, 100f)
        val contaminationGain = if (hygiene < 35f) config.contaminationGainPerHourAtPoorHygiene * (35f - hygiene) / 35f else 0f
        val contamination = (state.contamination + contaminationGain * hours).coerceIn(0f, 100f)
        val wetness = (state.wetness - (if (shelterProtection > 0.5f) 7f else 2f) * hours).coerceIn(0f, 100f)
        val coldExcess = (config.coldThresholdC - temperature).coerceAtLeast(0f)
        val heatExcess = (temperature - config.heatThresholdC).coerceAtLeast(0f)
        val damage = (coldExcess * config.coldDamagePerHourPerDegree +
            heatExcess * config.heatDamagePerHourPerDegree) * hours
        val next = state.copy(hygiene = hygiene, clothingCleanliness = clothes, bladder = bladder, bowel = bowel,
            contamination = contamination, bodyTemperatureC = temperature, wetness = wetness,
            elapsedSeconds = state.elapsedSeconds + deltaSeconds)
        val events = mutableListOf<DailyNeedsEvent>()
        if (state.hygiene > 30f && hygiene <= 30f) events += DailyNeedsEvent("HYGIENE_LOW", state.characterId, hygiene, "Personal hygiene is poor.")
        if (state.hygiene > config.hygieneInfectionThreshold && hygiene <= config.hygieneInfectionThreshold)
            events += DailyNeedsEvent("HYGIENE_CRITICAL", state.characterId, hygiene, "Severe hygiene neglect increases infection risk.")
        if (state.bladder < 85f && bladder >= 85f) events += DailyNeedsEvent("BLADDER_URGENT", state.characterId, bladder, "The character urgently needs a toilet.")
        if (state.bowel < 85f && bowel >= 85f) events += DailyNeedsEvent("BOWEL_URGENT", state.characterId, bowel, "The character urgently needs a toilet.")
        if (state.bodyTemperatureC >= config.coldThresholdC && temperature < config.coldThresholdC)
            events += DailyNeedsEvent("HYPOTHERMIA", state.characterId, temperature, "Body temperature is dangerously low.")
        if (state.bodyTemperatureC <= config.heatThresholdC && temperature > config.heatThresholdC)
            events += DailyNeedsEvent("HYPERTHERMIA", state.characterId, temperature, "Body temperature is dangerously high.")
        if (damage > 0f) events += DailyNeedsEvent("THERMAL_HEALTH_DAMAGE", state.characterId, damage, "Extreme body temperature is damaging health.")
        if (state.contamination < config.contaminationInfectionThreshold && contamination >= config.contaminationInfectionThreshold)
            events += DailyNeedsEvent("INFECTION_RISK", state.characterId, contamination, "Contamination has reached an infection-risk level.")
        return DailyNeedsUpdate(next, events, damage)
    }

    /** Estimates ambient temperature from biome, sun cycle, cloud cover, wind and terrain elevation. */
    fun ambientTemperatureC(settings: EnvironmentWorldSettings, timeOfDayHours: Float, altitudeMeters: Float = 0f): Float {
        require(timeOfDayHours.isFinite() && timeOfDayHours in 0f..24f)
        require(altitudeMeters.isFinite())
        val daylight = kotlin.math.cos((timeOfDayHours - 14f) / 12f * Math.PI.toFloat()).coerceAtLeast(-0.75f)
        val base = when (settings.biome) {
            EnvironmentBiome.DESERT -> 27f
            EnvironmentBiome.BEACH -> 24f
            EnvironmentBiome.GRASSLAND -> 17f
            EnvironmentBiome.FOREST -> 15f
            EnvironmentBiome.MOUNTAIN -> 5f
            EnvironmentBiome.ROCKY -> 12f
            EnvironmentBiome.URBAN -> 19f
        }
        val cloudCooling = settings.cloudCoverage * if (daylight > 0f) 4f else -1.5f
        val windCooling = min(settings.windSpeed, 25f) * 0.12f
        return (base + daylight * when (settings.biome) {
            EnvironmentBiome.DESERT -> 13f
            EnvironmentBiome.BEACH -> 8f
            EnvironmentBiome.GRASSLAND, EnvironmentBiome.URBAN -> 10f
            EnvironmentBiome.FOREST -> 8f
            EnvironmentBiome.MOUNTAIN, EnvironmentBiome.ROCKY -> 7f
        } - cloudCooling - windCooling - max(altitudeMeters, 0f) * 0.0065f).coerceIn(-30f, 55f)
    }

    fun wash(state: DailyNeedsState, waterLiters: Float, cleanliness: Float = 45f): DailyNeedsUpdate {
        require(waterLiters.isFinite() && waterLiters > 0f)
        require(cleanliness.isFinite() && cleanliness in 0.1f..100f)
        val effectiveness = (cleanliness * min(waterLiters / 8f, 1f)).coerceAtMost(100f)
        val next = state.copy(hygiene = (state.hygiene + effectiveness).coerceAtMost(100f),
            contamination = (state.contamination - effectiveness * 0.9f).coerceAtLeast(0f),
            wetness = (state.wetness + min(waterLiters * 2f, 35f)).coerceAtMost(100f))
        return DailyNeedsUpdate(next, listOf(DailyNeedsEvent("WASHED", state.characterId, effectiveness, "Water was used for personal cleaning.")))
    }

    fun useToilet(state: DailyNeedsState, privacyAvailable: Boolean = true): DailyNeedsUpdate {
        require(privacyAvailable) { "A private toilet area is required." }
        val relieved = state.bladder + state.bowel
        val next = state.copy(bladder = 0f, bowel = 0f)
        return DailyNeedsUpdate(next, listOf(DailyNeedsEvent("TOILET_USED", state.characterId, relieved, "Bladder and bowel needs were relieved.")))
    }

    fun changeClothes(state: DailyNeedsState, cleanliness: Float): DailyNeedsUpdate {
        require(cleanliness.isFinite() && cleanliness in 0f..100f)
        val next = state.copy(clothingCleanliness = cleanliness)
        return DailyNeedsUpdate(next, listOf(DailyNeedsEvent("CLOTHES_CHANGED", state.characterId, cleanliness, "Clothing cleanliness was updated.")))
    }

    fun getWet(state: DailyNeedsState, amount: Float): DailyNeedsUpdate {
        require(amount.isFinite() && amount > 0f)
        val next = state.copy(wetness = (state.wetness + amount).coerceAtMost(100f))
        return DailyNeedsUpdate(next, listOf(DailyNeedsEvent("GOT_WET", state.characterId, next.wetness)))
    }

    fun dryOff(state: DailyNeedsState, amount: Float): DailyNeedsUpdate {
        require(amount.isFinite() && amount > 0f)
        val next = state.copy(wetness = (state.wetness - amount).coerceAtLeast(0f))
        return DailyNeedsUpdate(next, listOf(DailyNeedsEvent("DRIED_OFF", state.characterId, next.wetness)))
    }

    fun movementSpeedMultiplier(state: DailyNeedsState): Float {
        val toiletPenalty = if (state.needsToilet) 0.82f else 1f
        val hygienePenalty = if (state.hygiene < 10f) 0.9f else 1f
        val thermalPenalty = if (state.hypothermic || state.hyperthermic) 0.65f else 1f
        return toiletPenalty * hygienePenalty * thermalPenalty
    }

    /** Applies thermal damage and hygiene-triggered infection to the existing persistent health state. */
    fun applyHealthConsequences(
        state: DailyNeedsState,
        health: CharacterHealthState,
        thermalDamage: Float = 0f,
        config: DailyNeedsConfig = DailyNeedsConfig()
    ): DailyNeedsHealthUpdate {
        require(thermalDamage.isFinite() && thermalDamage >= 0f)
        require(state.characterId == health.characterId) { "Daily needs and health states must belong to the same character." }
        if (!health.alive) return DailyNeedsHealthUpdate(state, HealthUpdate(health))
        var current = health
        val events = mutableListOf<HealthEvent>()
        if (state.hygiene <= config.hygieneInfectionThreshold &&
            state.contamination >= config.contaminationInfectionThreshold && !state.infectionTriggered &&
            current.diseases.none { it.type == DiseaseType.INFECTION && it.stage != DiseaseStage.RECOVERING }) {
            val infection = HealthInjuryDiseaseSystem.inflictDisease(current, DiseaseType.INFECTION, 15f, 2f)
            current = infection.state
            events += infection.events
        }
        if (thermalDamage > 0f) {
            val before = current.health
            current = current.copy(health = (current.health - thermalDamage).coerceAtLeast(0f))
            events += HealthEvent("THERMAL_DAMAGE", current.characterId, before - current.health, "Extreme body temperature.")
            if (!current.alive) events += HealthEvent("DEATH", current.characterId, before, "Thermal exposure.")
        }
        val nextNeeds = if (events.any { it.type == "DISEASE_CONTRACTED" }) state.copy(infectionTriggered = true) else state
        return DailyNeedsHealthUpdate(nextNeeds, HealthUpdate(current, events))
    }
}
