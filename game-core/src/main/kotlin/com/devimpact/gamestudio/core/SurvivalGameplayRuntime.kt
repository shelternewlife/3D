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
    val elapsedSeconds: Float = 0f
) {
    init {
        require(needs.characterId == daily.characterId && needs.characterId == health.characterId)
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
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

    init {
        require(foodItemId.isNotBlank() && waterItemId.isNotBlank() && foodItemId != waterItemId)
        if (inventory.definitions().none { it.id == foodItemId }) inventory.defineItem(CarryItemDefinition(foodItemId, "Food", 0.5f, 20))
        if (inventory.definitions().none { it.id == waterItemId }) inventory.defineItem(CarryItemDefinition(waterItemId, "Water", 1f, 20))
    }

    fun state(characterId: String): SurvivalCharacterRuntimeState? = states[characterId]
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
        val activeCharacters = scene.all().filter { it.active && it.type == GameObjectType.CHARACTER && it.character != null }
        activeCharacters.forEach { character ->
            val old = registerCharacter(scene, character.id)
            val baseSpeed = baseSpeeds.getOrPut(character.id) { character.character!!.moveSpeed }
            val shelter = findNearestShelter(character.transform.position)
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
            val moved = SurvivalNeedsSystem.update(scene, old.needs, deltaSeconds)
            val activity = (moved.state.lastSpeed / baseSpeed.coerceAtLeast(0.1f)).coerceIn(0f, 2f)
            val dailyUpdate = HygieneDailyNeedsSystem.update(scene, world, old.daily, deltaSeconds,
                activityLevel = activity, shelterProtection = shelterProtection)
            val dailyForWeather = dailyUpdate.state.copy(
                bodyTemperatureC = old.daily.bodyTemperatureC,
                wetness = old.daily.wetness,
                elapsedSeconds = old.daily.elapsedSeconds
            )
            val weatherUpdate = weather.updateCharacter(scene, world, dailyForWeather, old.health,
                deltaSeconds, shelterProtection, activityLevel = activity)
            var health = weatherUpdate.health
            val needsHealth = moved.state.health
            if (needsHealth < health.health) health = health.copy(health = needsHealth.coerceAtLeast(0f))
            health = HealthInjuryDiseaseSystem.update(health, deltaSeconds,
                resting = moved.state.resting, sleeping = moved.state.sleeping).state
            val needs = moved.state.copy(health = health.health)
            val nextBaseDaily = weatherUpdate.dailyNeeds
            val next = old.copy(needs = needs, daily = nextBaseDaily, health = health,
                shelterTargetAssetId = if (shelterProtection < 1f && shelter != null) shelter.id else null,
                elapsedSeconds = old.elapsedSeconds + deltaSeconds)
            val emergency = assessEmergency(next, shelter?.id)
            val completed = next.copy(emergency = emergency.level)
            states[character.id] = completed
            val needsSpeed = SurvivalNeedsSystem.effects(needs).movementSpeedMultiplier
            val hygieneSpeed = HygieneDailyNeedsSystem.movementSpeedMultiplier(nextBaseDaily)
            val speed = (baseSpeed * needsSpeed * hygieneSpeed * weatherUpdate.movementSpeedMultiplier *
                inventory.load(character.id).movementSpeedMultiplier).coerceIn(0f, baseSpeed)
            character.character = character.character!!.copy(moveSpeed = speed)
            val events = moved.events.map { it.type } + dailyUpdate.events.map { it.type } + weatherUpdate.events
            val update = SurvivalGameplayUpdate(completed, emergency, events, speed, inventory.inventory(character.id))
            latest[character.id] = update
        }
        return activeCharacters.mapNotNull { latest[it.id] }
    }

    fun emergency(characterId: String): SurvivalEmergency? = states[characterId]?.let { assessEmergency(it, it.shelterTargetAssetId) }

    private fun assessEmergency(state: SurvivalCharacterRuntimeState, shelterId: String?): SurvivalEmergency {
        val causes = mutableListOf<String>()
        val actions = mutableListOf<String>()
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
            causes.isNotEmpty() -> SurvivalEmergencyLevel.WARNING
            n.hunger < 25f || n.thirst < 25f || n.sleepiness > 75f || n.fatigue > 75f -> SurvivalEmergencyLevel.WATCH
            else -> SurvivalEmergencyLevel.NONE
        }
        if (shelterId != null && "SEEK_SHELTER" !in actions && level >= SurvivalEmergencyLevel.WARNING) actions += "SEEK_SHELTER"
        return SurvivalEmergency(state.needs.characterId, level, causes.distinct(), actions.distinct(), shelterId)
    }

    fun snapshot() = SurvivalGameplaySnapshot(states.values.toList(), weather.snapshot())
}
