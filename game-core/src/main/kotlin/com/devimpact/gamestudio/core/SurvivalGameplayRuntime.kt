package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
data class SurvivalCharacterRuntimeState(
    val needs: SurvivalNeedsState,
    val daily: DailyNeedsState = DailyNeedsState(needs.characterId),
    val health: CharacterHealthState = CharacterHealthState(needs.characterId),
    val shelterTargetAssetId: String? = null,
    val emergency: SurvivalEmergencyLevel = SurvivalEmergencyLevel.NONE,
    val elapsedSeconds: Float = 0f,
    val autonomousRoute: List<Float3> = emptyList(),
    val autonomousRouteIndex: Int = 0,
    val autonomousStatus: String = "IDLE"
) {
    init {
        require(needs.characterId == daily.characterId && needs.characterId == health.characterId)
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
        require(autonomousRoute.size <= 4096 && autonomousRouteIndex in 0..autonomousRoute.size)
    }
}

@Serializable
enum class SurvivalEmergencyLevel { NONE, WATCH, WARNING, CRITICAL, FATAL }

@Serializable
data class SurvivalEmergency(
    val characterId: String,
    val level: SurvivalEmergencyLevel,
    val causes: List<String>,
    val recommendedActions: List<String>,
    val shelterAssetId: String? = null
)

@Serializable
data class SurvivalGameplaySnapshot(
    val characters: List<SurvivalCharacterRuntimeState> = emptyList(),
    val weather: WeatherSurvivalSnapshot = WeatherSurvivalSnapshot()
) {
    init { require(characters.map { it.needs.characterId }.distinct().size == characters.size) }
}

data class SurvivalGameplayUpdate(
    val state: SurvivalCharacterRuntimeState,
    val emergency: SurvivalEmergency,
    val events: List<String>,
    val movementSpeed: Float,
    val inventory: CarryInventory
)

/**
 * Integrated survival runtime: needs, body condition, weather exposure, health consequences,
 * food/water consumption, carried resources and shelter discovery. Bind to GameObjectScene
 * to advance it on the same fixed-step loop as character physics.
 */
class SurvivalGameplayRuntime(
    private val world: EnvironmentWorldRuntime,
    private val inventory: InventoryCapacitySystem,
    initial: SurvivalGameplaySnapshot = SurvivalGameplaySnapshot(),
    private val foodItemId: String = "food",
    private val waterItemId: String = "water",
    private val weather: WeatherSurvivalSystem = WeatherSurvivalSystem(initial.weather)
) {
    private val states = linkedMapOf<String, SurvivalCharacterRuntimeState>().apply {
        initial.characters.forEach { put(it.needs.characterId, it) }
    }
    private val baseSpeeds = mutableMapOf<String, Float>()
    private val latest = mutableMapOf<String, SurvivalGameplayUpdate>()
    private val foods = linkedMapOf<String, FoodNutritionProfile>()
    private var waterQuality = WaterQualityProfile(DrinkingWaterQuality.POTABLE)

    init {
        require(foodItemId.isNotBlank() && waterItemId.isNotBlank() && foodItemId != waterItemId)
        if (inventory.definitions().none { it.id == foodItemId }) inventory.defineItem(CarryItemDefinition(foodItemId, "Food", 0.5f, 20))
        if (inventory.definitions().none { it.id == waterItemId }) inventory.defineItem(CarryItemDefinition(waterItemId, "Water", 1f, 20))
        if (inventory.definitions().none { it.id == "first_aid" }) inventory.defineItem(CarryItemDefinition("first_aid", "First aid kit", 0.35f, 5))
        foods[foodItemId] = FoodNutritionProfile(foodItemId, caloriesKcal = 260f, hydration = 0f, proteinGrams = 5f, carbohydrateGrams = 55f, fatGrams = 2f)
    }

    fun state(characterId: String): SurvivalCharacterRuntimeState? = states[characterId]
    fun updateMedicalHealth(characterId: String, health: CharacterHealthState): SurvivalCharacterRuntimeState {
        require(health.characterId == characterId)
        val current = states[characterId] ?: error("Character survival state is not registered.")
        val next = current.copy(health = health, needs = current.needs.copy(health = health.health))
        states[characterId] = next
        return next
    }
    fun states(): List<SurvivalCharacterRuntimeState> = states.values.toList()
    fun weatherSystem(): WeatherSurvivalSystem = weather
    fun worldClockAdvance(deltaSeconds: Float) { world.advance(deltaSeconds) }
    fun lastUpdate(characterId: String): SurvivalGameplayUpdate? = latest[characterId]

    fun registerCharacter(scene: GameObjectScene, characterId: String): SurvivalCharacterRuntimeState {
        val character = scene.find(characterId) ?: error("Character not found.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null)
        return states.getOrPut(characterId) {
            baseSpeeds[characterId] = character.character!!.moveSpeed
            SurvivalCharacterRuntimeState(
                SurvivalNeedsSystem.create(scene, characterId),
                HygieneDailyNeedsSystem.create(characterId),
                HealthInjuryDiseaseSystem.create(characterId)
            )
        }
    }

    fun registerFood(profile: FoodNutritionProfile) { foods[profile.itemId] = profile }
    fun setWaterQuality(profile: WaterQualityProfile) { waterQuality = profile }

    /** Consumes one carried food item; nutrition is calculated from the registered food profile. */
    fun eatFood(characterId: String, itemId: String): SurvivalCharacterRuntimeState {
        val profile = foods[itemId] ?: error("Food nutrition profile is not registered.")
        val current = states[characterId] ?: error("Character survival state is not registered.")
        require(current.needs.alive)
        inventory.remove(characterId, itemId, 1)
        val nutrition = profile.satiation * profile.freshness
        val fed = SurvivalNeedsSystem.eat(current.needs, nutrition).state
        val updated = if (profile.hydration > 0f) SurvivalNeedsSystem.drink(fed, profile.hydration * profile.freshness).state else fed
        return current.copy(needs = updated).also { states[characterId] = it }
    }

    fun drinkWater(characterId: String, profile: WaterQualityProfile = waterQuality): SurvivalCharacterRuntimeState {
        val current = states[characterId] ?: error("Character survival state is not registered.")
        require(current.needs.alive)
        inventory.remove(characterId, waterItemId, 1)
        val hydration = profile.hydrationPerUnit * when (profile.quality) {
            DrinkingWaterQuality.POTABLE -> 1f
            DrinkingWaterQuality.FILTERED -> 0.95f
            DrinkingWaterQuality.UNTREATED -> 0.8f
            DrinkingWaterQuality.CONTAMINATED -> 0.45f
        }
        var next = SurvivalNeedsSystem.drink(current.needs, hydration).state
        var health = current.health
        if (profile.quality == DrinkingWaterQuality.CONTAMINATED || profile.contamination >= 35f) {
            val severity = (profile.contamination * 0.55f + if (profile.quality == DrinkingWaterQuality.CONTAMINATED) 18f else 0f).coerceIn(5f, 80f)
            health = HealthInjuryDiseaseSystem.inflictDisease(health, DiseaseType.POISONING, severity, 0f).state
        }
        next = next.copy(health = health.health)
        return current.copy(needs = next, health = health).also { states[characterId] = it }
    }

    /** Consumes one carried food item and applies its nutrition value. */
    fun eat(characterId: String, nutrition: Float = 35f): SurvivalCharacterRuntimeState {
        val current = states[characterId] ?: error("Character survival state is not registered.")
        require(nutrition.isFinite() && nutrition > 0f)
        require(current.needs.alive) { "A dead character cannot eat." }
        inventory.remove(characterId, foodItemId, 1)
        val result = SurvivalNeedsSystem.eat(current.needs, nutrition)
        return current.copy(needs = result.state).also { states[characterId] = it }
    }

    /** Consumes one carried water item and applies its hydration value. */
    fun drink(characterId: String, hydration: Float = 45f): SurvivalCharacterRuntimeState {
        val current = states[characterId] ?: error("Character survival state is not registered.")
        require(hydration.isFinite() && hydration > 0f)
        require(current.needs.alive) { "A dead character cannot drink." }
        inventory.remove(characterId, waterItemId, 1)
        val result = SurvivalNeedsSystem.drink(current.needs, hydration)
        return current.copy(needs = result.state).also { states[characterId] = it }
    }

    fun applyFirstAid(characterId: String, effectiveness: Float = 35f): SurvivalCharacterRuntimeState {
        val current = states[characterId] ?: error("Character survival state is not registered.")
        require(current.health.alive && effectiveness.isFinite() && effectiveness in 0.1f..100f)
        val injury = current.health.injuries.firstOrNull { !it.resolved && (it.bleedingPerHour > 0f || it.severity >= 20f) }
            ?: return current
        inventory.remove(characterId, "first_aid", 1)
        val treated = HealthInjuryDiseaseSystem.treatInjury(current.health, injury.id, effectiveness).state
        return current.copy(health = treated, needs = current.needs.copy(health = treated.health)).also { states[characterId] = it }
    }

    fun setSleeping(characterId: String, sleeping: Boolean): SurvivalCharacterRuntimeState {
        val current = states[characterId] ?: error("Character survival state is not registered.")
        return current.copy(needs = SurvivalNeedsSystem.setSleeping(current.needs, sleeping).state)
            .also { states[characterId] = it }
    }

    fun setResting(characterId: String, resting: Boolean): SurvivalCharacterRuntimeState {
        val current = states[characterId] ?: error("Character survival state is not registered.")
        return current.copy(needs = SurvivalNeedsSystem.setResting(current.needs, resting).state)
            .also { states[characterId] = it }
    }

    fun wash(characterId: String, waterLiters: Float, cleanliness: Float = 45f): SurvivalCharacterRuntimeState {
        val current = states[characterId] ?: error("Character survival state is not registered.")
        require(waterLiters.isFinite() && waterLiters > 0f)
        require(cleanliness.isFinite() && cleanliness in 0.1f..100f)
        val waterUnits = kotlin.math.ceil(waterLiters / 5f).toInt().coerceAtLeast(1)
        inventory.remove(characterId, waterItemId, waterUnits)
        val result = HygieneDailyNeedsSystem.wash(current.daily, waterLiters, cleanliness)
        return current.copy(daily = result.state).also { states[characterId] = it }
    }

    fun useToilet(characterId: String, privacyAvailable: Boolean = true): SurvivalCharacterRuntimeState {
        val current = states[characterId] ?: error("Character survival state is not registered.")
        return current.copy(daily = HygieneDailyNeedsSystem.useToilet(current.daily, privacyAvailable).state)
            .also { states[characterId] = it }
    }

    /**
     * Finds the closest actual interior room or explicitly tagged shelter.
     * A building counts as shelter only when its metadata declares shelter=true
     * or one of its generated rooms has a shelter/sleeping purpose.
     */
    fun findNearestShelter(position: Float3): EnvironmentAsset? {
        val candidates = world.assets.filter { asset ->
            asset.metadata["shelter"]?.equals("true", true) == true ||
                asset.interior?.rooms?.any { room ->
                    val purpose = room.purpose.lowercase()
                    "shelter" in purpose || "sleep" in purpose || "bedroom" in purpose
                } == true
        }
        return candidates.minByOrNull { asset ->
            val target = asset.interior?.rooms?.firstOrNull()?.center
                ?: asset.mesh.vertices.takeIf { it.isNotEmpty() }?.let { vertices ->
                    Float3(vertices.map { it.x }.average().toFloat(), vertices.map { it.y }.average().toFloat(),
                        vertices.map { it.z }.average().toFloat())
                } ?: Float3()
            val dx = target.x - position.x; val dy = target.y - position.y; val dz = target.z - position.z
            dx * dx + dy * dy + dz * dz
        }
    }

    fun advance(scene: GameObjectScene, deltaSeconds: Float): List<SurvivalGameplayUpdate> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..86400f)
        if (deltaSeconds == 0f) return emptyList()
        weather.advance(deltaSeconds)
        val hazards = scene.hazardSimulationSystem()
        val activeCharacters = scene.all().filter { it.active && it.type == GameObjectType.CHARACTER && it.character != null }
        activeCharacters.forEach { character ->
            val old = registerCharacter(scene, character.id)
            val baseSpeed = baseSpeeds.getOrPut(character.id) { character.character!!.moveSpeed }
            val shelter = findNearestShelter(character.transform.position)
            val respirator = character.infantryEquipment?.items?.firstOrNull { it.kind == InfantryEquipmentKind.RESPIRATOR }
            val respiratorProtection = if (respirator != null && !respirator.broken)
                (0.75f * respirator.condition).coerceIn(0f, 0.75f) else 0f
            val airPollution = hazards?.let { system ->
                (system.pollutionAt(character.transform.position, PollutionKind.AIR) +
                    system.pollutionAt(character.transform.position, PollutionKind.SMOKE) +
                    system.pollutionAt(character.transform.position, PollutionKind.TOXIC_GAS) +
                    system.pollutionAt(character.transform.position, PollutionKind.CHEMICAL)).coerceIn(0f, 100f)
            } ?: 0f
            val hazardPressure = hazards?.let { assessHazardExposure(character.transform.position, it, respiratorProtection) }
                ?: HazardExposure(0f, emptyList(), null)
            var healthAfterHazards = old.health
            if (healthAfterHazards.alive && hazardPressure.damagePerSecond > 0f) {
                val damage = (hazardPressure.damagePerSecond * deltaSeconds).coerceAtMost(healthAfterHazards.maximumHealth * 0.15f)
                if (damage >= 0.001f) healthAfterHazards = healthAfterHazards.copy(
                    health = (healthAfterHazards.health - damage).coerceAtLeast(0f)
                )
            }
            if (healthAfterHazards.alive && hazards != null) {
                val toxic = (hazards.pollutionAt(character.transform.position, PollutionKind.TOXIC_GAS) + hazards.pollutionAt(character.transform.position, PollutionKind.SMOKE)) * (1f - respiratorProtection)
                if (toxic >= 45f && healthAfterHazards.diseases.none { it.type == DiseaseType.RESPIRATORY && it.stage != DiseaseStage.RECOVERING }) {
                    healthAfterHazards = HealthInjuryDiseaseSystem.inflictDisease(healthAfterHazards, DiseaseType.RESPIRATORY, (toxic * 0.45f).coerceIn(10f, 70f)).state
                }
            }
            val autonomous = runAutonomousResponse(scene, character, old.copy(health = healthAfterHazards), shelter, hazardPressure, deltaSeconds)
            val responseState = autonomous.first
            val shelterRoom = shelter?.interior?.rooms?.firstOrNull { room ->
                val p = character.transform.position
                kotlin.math.abs(p.x - room.center.x) <= room.halfExtents.x &&
                    kotlin.math.abs(p.y - room.center.y) <= room.halfExtents.y &&
                    kotlin.math.abs(p.z - room.center.z) <= room.halfExtents.z
            }
            val shelterProtection = if (shelterRoom != null ||
                (shelter?.metadata?.get("shelter")?.equals("true", true) == true &&
                    shelter.interior == null && shelter.mesh.vertices.isNotEmpty() &&
                    shelter.mesh.vertices.any { v ->
                        kotlin.math.abs(v.x - character.transform.position.x) < 4f &&
                            kotlin.math.abs(v.z - character.transform.position.z) < 4f
                    })) 1f else 0f
            character.character = character.character!!.copy(moveSpeed = baseSpeed)
            val moved = SurvivalNeedsSystem.update(scene, responseState.needs, deltaSeconds)
            val activity = (moved.state.lastSpeed / baseSpeed.coerceAtLeast(0.1f)).coerceIn(0f, 2f)
            val dailyUpdate = HygieneDailyNeedsSystem.update(scene, world, old.daily, deltaSeconds,
                activityLevel = activity, shelterProtection = shelterProtection)
            val dailyForWeather = dailyUpdate.state.copy(
                bodyTemperatureC = old.daily.bodyTemperatureC,
                wetness = old.daily.wetness,
                elapsedSeconds = old.daily.elapsedSeconds
            )
            val weatherUpdate = weather.updateCharacter(scene, world, dailyForWeather, responseState.health,
                deltaSeconds, shelterProtection, activityLevel = activity)
            var health = weatherUpdate.health.copy(injuries = responseState.health.injuries, diseases = responseState.health.diseases,
                health = minOf(weatherUpdate.health.health, responseState.health.health))
            val needsHealth = moved.state.health
            if (needsHealth < health.health) health = health.copy(health = needsHealth.coerceAtLeast(0f))
            health = HealthInjuryDiseaseSystem.update(health, deltaSeconds,
                resting = moved.state.resting, sleeping = moved.state.sleeping).state
            val needs = moved.state.copy(health = health.health)
            val nextBaseDaily = weatherUpdate.dailyNeeds
            val next = old.copy(needs = needs, daily = nextBaseDaily, health = health,
                shelterTargetAssetId = if (shelterProtection < 1f && shelter != null) shelter.id else null,
                elapsedSeconds = old.elapsedSeconds + deltaSeconds,
                autonomousRoute = responseState.autonomousRoute,
                autonomousRouteIndex = responseState.autonomousRouteIndex,
                autonomousStatus = responseState.autonomousStatus)
            val emergency = assessEmergency(next, shelter?.id, hazardPressure.events)
            val completed = next.copy(emergency = emergency.level)
            if (respirator != null && !respirator.broken && airPollution >= 1f && deltaSeconds > 0f) {
                val wear = deltaSeconds * (airPollution / 100f) * 0.0015f
                val equipment = character.infantryEquipment!!
                character.infantryEquipment = equipment.copy(items = equipment.items.map { item ->
                    if (item.kind == InfantryEquipmentKind.RESPIRATOR)
                        item.copy(durability = (item.durability - wear).coerceAtLeast(0f)) else item
                })
            }
            states[character.id] = completed
            val needsSpeed = SurvivalNeedsSystem.effects(needs).movementSpeedMultiplier
            val hygieneSpeed = HygieneDailyNeedsSystem.movementSpeedMultiplier(nextBaseDaily)
            val speed = (baseSpeed * needsSpeed * hygieneSpeed * weatherUpdate.movementSpeedMultiplier *
                inventory.load(character.id).movementSpeedMultiplier).coerceIn(0f, baseSpeed)
            character.character = character.character!!.copy(moveSpeed = speed)
            val events = moved.events.map { it.type } + dailyUpdate.events.map { it.type } + weatherUpdate.events + hazardPressure.events + autonomous.third
            val update = SurvivalGameplayUpdate(completed, emergency, events, speed, inventory.inventory(character.id))
            latest[character.id] = update
        }
        return activeCharacters.mapNotNull { latest[it.id] }
    }

    fun emergency(characterId: String): SurvivalEmergency? = states[characterId]?.let { assessEmergency(it, it.shelterTargetAssetId) }

    private fun assessEmergency(state: SurvivalCharacterRuntimeState, shelterId: String?, hazardEvents: List<String> = emptyList()): SurvivalEmergency {
        val causes = mutableListOf<String>()
        val actions = mutableListOf<String>()
        if (hazardEvents.isNotEmpty()) {
            causes += hazardEvents.map { it.substringBefore(":") }
            actions += "EVACUATE_AREA"
            if (shelterId != null) actions += "SEEK_SHELTER"
        }
        val n = state.needs; val d = state.daily; val h = state.health
        if (n.hunger <= 10f) { causes += "STARVATION_RISK"; actions += "CONSUME_FOOD" }
        if (n.thirst <= 10f) { causes += "DEHYDRATION_RISK"; actions += "DRINK_WATER" }
        if (n.sleepiness >= 90f || n.fatigue >= 90f) { causes += "EXHAUSTION"; actions += "SLEEP_OR_REST" }
        if (d.bodyTemperatureC < 35f) { causes += "HYPOTHERMIA"; actions += "SEEK_WARM_SHELTER_AND_DRY_CLOTHING" }
        if (d.bodyTemperatureC > 39f) { causes += "HYPERTHERMIA"; actions += "SEEK_SHADE_AND_COOLING" }
        if (d.hygiene <= 10f || d.contamination >= 65f) { causes += "HYGIENE_OR_INFECTION_RISK"; actions += "WASH_AND_TREAT_INFECTION" }
        if (d.needsToilet) { causes += "TOILET_URGENT"; actions += "FIND_TOILET" }
        if (h.bleeding) { causes += "BLEEDING"; actions += "APPLY_FIRST_AID" }
        if (!h.alive || !n.alive) { causes += "LIFE_THREATENING"; actions += "EMERGENCY_MEDICAL_RESPONSE" }
        val level = when {
            !h.alive || !n.alive -> SurvivalEmergencyLevel.FATAL
            d.bodyTemperatureC < 33f || d.bodyTemperatureC > 41f || h.health < 15f ||
                n.thirst <= 2f || n.hunger <= 2f -> SurvivalEmergencyLevel.CRITICAL
            hazardEvents.isNotEmpty() && hazardEvents.any { it.startsWith("DISASTER_EXPOSURE") } -> SurvivalEmergencyLevel.CRITICAL
            causes.isNotEmpty() || hazardEvents.isNotEmpty() -> SurvivalEmergencyLevel.WARNING
            n.hunger < 25f || n.thirst < 25f || n.sleepiness > 75f || n.fatigue > 75f -> SurvivalEmergencyLevel.WATCH
            else -> SurvivalEmergencyLevel.NONE
        }
        if (shelterId != null && "SEEK_SHELTER" !in actions && level >= SurvivalEmergencyLevel.WARNING) actions += "SEEK_SHELTER"
        return SurvivalEmergency(state.needs.characterId, level, causes.distinct(), actions.distinct(), shelterId)
    }

    private data class HazardExposure(val damagePerSecond: Float, val events: List<String>, val nearestThreat: Float3?)

    private fun assessHazardExposure(position: Float3, hazards: PollutionFireDisasterSystem, airProtection: Float = 0f): HazardExposure {
        var damage = 0f
        val events = mutableListOf<String>()
        var threat: Float3? = null
        var threatDistance = Float.POSITIVE_INFINITY
        hazards.fires().forEach { fire ->
            val d = distance(position, fire.position)
            if (d < fire.radius * 3f) {
                val exposure = fire.intensity * (1f - d / (fire.radius * 3f)).coerceAtLeast(0f)
                damage += exposure * 0.9f
                if (d < threatDistance) { threatDistance = d; threat = fire.position }
                events += "FIRE_EXPOSURE:${fire.id}"
            }
        }
        hazards.disasters().forEach { disaster ->
            val d = distance(position, disaster.center)
            val effectiveRadius = disaster.radius * if (disaster.kind == NaturalDisasterKind.FLOOD || disaster.kind == NaturalDisasterKind.TSUNAMI) 1.25f else 1f
            if (d < effectiveRadius) {
                val factor = disaster.intensity * (1f - d / effectiveRadius).coerceAtLeast(0f)
                val rate = when (disaster.kind) {
                    NaturalDisasterKind.EARTHQUAKE, NaturalDisasterKind.TORNADO, NaturalDisasterKind.LANDSLIDE -> 1.4f
                    NaturalDisasterKind.FLOOD, NaturalDisasterKind.TSUNAMI -> 0.55f
                    NaturalDisasterKind.VOLCANO, NaturalDisasterKind.WILDFIRE -> 1.1f
                    NaturalDisasterKind.HURRICANE -> 0.8f
                    NaturalDisasterKind.VOLCANIC_ASH -> 0.35f
                    NaturalDisasterKind.DROUGHT -> 0.08f
                }
                damage += factor * rate
                if (d < threatDistance) { threatDistance = d; threat = disaster.center }
                events += "DISASTER_EXPOSURE:${disaster.kind.name}:${disaster.id}"
            }
        }
        require(airProtection.isFinite() && airProtection in 0f..0.75f)
        val air = (hazards.pollutionAt(position, PollutionKind.AIR) +
            hazards.pollutionAt(position, PollutionKind.SMOKE) +
            hazards.pollutionAt(position, PollutionKind.TOXIC_GAS) +
            hazards.pollutionAt(position, PollutionKind.CHEMICAL)).coerceIn(0f, 100f)
        val nonAir = (hazards.pollutionAt(position) - air).coerceAtLeast(0f)
        val effectivePollution = (nonAir + air * (1f - airProtection)).coerceIn(0f, 100f)
        damage += (effectivePollution / 100f) * 0.12f
        if (effectivePollution >= 40f) events += "POLLUTION_EXPOSURE"
        return HazardExposure(damage.coerceIn(0f, 3f), events.distinct(), threat)
    }

    private fun runAutonomousResponse(scene: GameObjectScene, character: GameObject, state: SurvivalCharacterRuntimeState,
        shelter: EnvironmentAsset?, exposure: HazardExposure, dt: Float): Triple<SurvivalCharacterRuntimeState, Boolean, List<String>> {
        var current = state
        val events = mutableListOf<String>()
        if (current.needs.hunger <= 12f && current.health.alive) {
            val availableFood = foods.values.filter { (inventory.inventory(character.id).items[it.itemId] ?: 0) > 0 }
                .maxByOrNull { it.satiation * it.freshness }
            if (availableFood != null) {
                val fed = eatFood(character.id, availableFood.itemId)
                current = fed
                events += "AUTOMATIC_FOOD_CONSUMPTION:${availableFood.itemId}"
            }
        }
        if (current.needs.thirst <= 12f && current.health.alive && (inventory.inventory(character.id).items[waterItemId] ?: 0) > 0) {
            current = drinkWater(character.id, waterQuality)
            events += "AUTOMATIC_WATER_CONSUMPTION:${waterQuality.quality.name}"
        }
        val emergency = assessEmergency(current, shelter?.id, exposure.events)
        if (current.health.alive && current.health.bleeding && (inventory.inventory(character.id).items["first_aid"] ?: 0) > 0) {
            val injury = current.health.injuries.firstOrNull { !it.resolved && it.bleedingPerHour > 0f }
            if (injury != null) {
                val treated = HealthInjuryDiseaseSystem.treatInjury(current.health, injury.id, 35f).state
                inventory.remove(character.id, "first_aid", 1)
                current = current.copy(health = treated, needs = current.needs.copy(health = treated.health))
                events += "AUTOMATIC_FIRST_AID:${injury.id}"
            }
        }
        val danger = exposure.damagePerSecond > 0.08f || emergency.level >= SurvivalEmergencyLevel.CRITICAL
        if (danger && current.health.alive) {
            val goal = shelter?.interior?.rooms?.minByOrNull { distance(it.center, character.transform.position) }?.center
                ?: shelter?.let { asset -> asset.mesh.vertices.takeIf { it.isNotEmpty() }?.let { v -> Float3(v.map { it.x }.average().toFloat(), v.map { it.y }.average().toFloat(), v.map { it.z }.average().toFloat()) } }
                ?: exposure.nearestThreat?.let { threat ->
                    val dx = character.transform.position.x - threat.x; val dz = character.transform.position.z - threat.z
                    val length = kotlin.math.sqrt(dx*dx + dz*dz).coerceAtLeast(0.1f)
                    Float3(character.transform.position.x + dx / length * 24f, character.transform.position.y, character.transform.position.z + dz / length * 24f)
                }
            if (goal != null) {
                val needsPlan = current.autonomousRoute.isEmpty() || current.autonomousStatus in setOf("BLOCKED", "ARRIVED")
                if (needsPlan) {
                    val plan = CharacterNavigationSystem.plan(scene, character.transform.position, goal)
                    current = current.copy(autonomousRoute = plan.waypoints, autonomousRouteIndex = 0,
                        autonomousStatus = if (plan.reached) "FOLLOWING" else "BLOCKED")
                    if (plan.reached) events += "AUTONOMOUS_EVACUATION_STARTED"
                }
                if (current.autonomousStatus == "FOLLOWING") {
                    var index = current.autonomousRouteIndex
                    while (index < current.autonomousRoute.size && distance(character.transform.position, current.autonomousRoute[index]) < 0.8f) index++
                    if (index >= current.autonomousRoute.size) {
                        current = current.copy(autonomousRouteIndex = index, autonomousStatus = "ARRIVED")
                        events += "AUTONOMOUS_EVACUATION_ARRIVED"
                    } else {
                        val target = current.autonomousRoute[index]
                        val dx = target.x-character.transform.position.x; val dz = target.z-character.transform.position.z
                        val length = kotlin.math.sqrt(dx*dx+dz*dz).coerceAtLeast(0.001f)
                        val step = (character.character!!.moveSpeed.coerceAtLeast(1f) * dt).coerceAtMost(length)
                        val next = Float3(character.transform.position.x+dx/length*step, character.transform.position.y,
                            character.transform.position.z+dz/length*step)
                        if (!scene.environmentCollisionAt(next, Float3(0.35f,0.85f,0.35f))) character.transform = character.transform.copy(position=next)
                        else current = current.copy(autonomousRoute = emptyList(), autonomousRouteIndex = 0, autonomousStatus = "BLOCKED")
                        current = current.copy(autonomousRouteIndex = index)
                    }
                }
            }
        } else if (current.autonomousStatus == "FOLLOWING") {
            current = current.copy(autonomousRoute = emptyList(), autonomousRouteIndex = 0, autonomousStatus = "IDLE")
        }
        return Triple(current, current.autonomousStatus == "FOLLOWING", events)
    }

    private fun distance(a: Float3, b: Float3): Float {
        val dx=a.x-b.x; val dy=a.y-b.y; val dz=a.z-b.z
        return kotlin.math.sqrt(dx*dx+dy*dy+dz*dz)
    }

    fun snapshot() = SurvivalGameplaySnapshot(states.values.toList(), weather.snapshot())
}
