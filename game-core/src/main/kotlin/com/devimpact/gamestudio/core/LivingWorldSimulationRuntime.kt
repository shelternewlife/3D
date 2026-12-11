package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.ArrayDeque
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable enum class CharacterClass { SCOUT, GUARDIAN, MEDIC, ENGINEER, TRADER }
@Serializable enum class GearSlot { HEAD, BODY, HANDS, LEGS, TOOL, VEHICLE }
@Serializable enum class Profession { FARMER, MINER, BUILDER, MECHANIC, COOK, MERCHANT, MEDIC }
@Serializable enum class LivingWorldVehicleKind { CAR, TRUCK, BOAT, MOTORCYCLE }
@Serializable enum class LivingWorldWeatherKind { CLEAR, RAIN, FOG, STORM }
@Serializable enum class WorldEventKind { QUEST_ACCEPTED, QUEST_COMPLETED, LOOT_FOUND, LEVEL_UP, PLAYER_JOINED, PLAYER_LEFT, SOCIAL, THREAT_SPAWNED, CHASE_STARTED, CHASE_ESCAPED, HORROR_EVENT, BOSS_DAMAGED, BOSS_DEFEATED, MARKET_TRADE, PRODUCTION_COMPLETED, VEHICLE_MOVED, WEATHER_CHANGED }

@Serializable data class WorldPosition(val x: Double = 0.0, val y: Double = 0.0, val z: Double = 0.0) {
    fun distanceTo(other: WorldPosition): Double {
        val dx=x-other.x; val dy=y-other.y; val dz=z-other.z
        return kotlin.math.sqrt(dx*dx+dy*dy+dz*dz)
    }
}
@Serializable data class GearItem(val id: String, val slot: GearSlot, val power: Int, val value: Int)
@Serializable data class LivingWorldQuestObjective(val id: String, val target: Int)
@Serializable data class LivingWorldQuestDefinition(val id: String, val title: String, val objectives: List<LivingWorldQuestObjective>, val rewardXp: Int, val rewardCredits: Int)
@Serializable data class PlayerCharacter(
    val id: String, val name: String, val characterClass: CharacterClass,
    val level: Int = 1, val experience: Int = 0, val credits: Int = 100,
    val health: Int = 100, val stamina: Int = 100, val fear: Int = 0,
    val position: WorldPosition = WorldPosition(), val online: Boolean = true,
    val inventory: Map<String, Int> = emptyMap(), val equipment: Map<GearSlot, String> = emptyMap(),
    val activeQuests: List<String> = emptyList(), val completedQuests: List<String> = emptyList(),
    val profession: Profession? = null, val socialLinks: Map<String, Int> = emptyMap(),
    val lastRunnerScore: Int = 0, val lastRunnerCoins: Int = 0
)
@Serializable data class CitizenAgent(val id: String, val name: String, val profession: Profession, val position: WorldPosition, val routinePhase: Int = 0, val energy: Int = 100, val socialNeed: Int = 50)
@Serializable data class MarketGood(val id: String, val basePrice: Int, val stock: Int, val demand: Int, val productionPerHour: Int = 0, val price: Int = basePrice, val productionRemainder: Double = 0.0, val demandDecayRemainder: Double = 0.0)
@Serializable data class ProductionOrder(val id: String, val goodId: String, val profession: Profession, val units: Int, val progressHours: Double = 0.0, val hoursRequired: Double = 1.0)
@Serializable data class VehicleState(val id: String, val kind: LivingWorldVehicleKind, val ownerPlayerId: String, val position: WorldPosition, val destination: WorldPosition? = null, val speed: Double = 0.0, val fuel: Double = 100.0, val durability: Int = 100)
@Serializable data class ThreatState(val id: String, val position: WorldPosition, val targetPlayerId: String, val pursuitSpeed: Double, val active: Boolean = true)
@Serializable data class BossState(val id: String, val name: String, val health: Int, val maxHealth: Int, val phase: Int = 1, val defeated: Boolean = false)
@Serializable data class TeamMissionState(val id: String, val title: String, val requiredContributions: Int, val contributions: Map<String, Int> = emptyMap(), val completed: Boolean = false)
@Serializable data class WorldEvent(val id: Long, val timeHours: Double, val kind: WorldEventKind, val subjectId: String, val message: String)
@Serializable data class LivingWorldSnapshot(
    val schemaVersion: Int = 1, val worldId: String, val revision: Long, val timeHours: Double,
    val players: List<PlayerCharacter>, val citizens: List<CitizenAgent>, val market: List<MarketGood>,
    val production: List<ProductionOrder>, val vehicles: List<VehicleState>, val threat: ThreatState?,
    val boss: BossState?, val teamMission: TeamMissionState?, val weather: LivingWorldWeatherKind,
    val tension: Int, val events: List<WorldEvent>
)

/**
 * Local authoritative simulation for classes, characters, quests, loot, equipment,
 * progression, NPC life/jobs, market supply/demand, production, vehicles, weather,
 * social relationships, co-op objectives, bosses, fear, pursuit and horror cues.
 * A persistent Internet multiplayer world additionally needs a deployed, authenticated
 * WorldAuthorityPort; this local runtime is not falsely presented as a remote server.
 */
class LivingWorldSimulationRuntime(
    private val worldId: String = "devimpact-world",
    seed: Long = 0xD3A1L,
    private val quests: List<LivingWorldQuestDefinition> = defaultQuests()
) {
    private val lock = ReentrantLock()
    private val random = Random(seed)
    private var revision = 0L
    private var timeHours = 8.0
    private var weather = LivingWorldWeatherKind.CLEAR
    private var tension = 0
    private var eventSequence = 0L
    private var lastRoutineSlot = -1
    private var fearDecay = 0.0
    private var tensionDecay = 0.0
    private var threatDamage = 0.0
    private val players = linkedMapOf<String, PlayerCharacter>()
    private val citizens = linkedMapOf<String, CitizenAgent>()
    private val market = linkedMapOf<String, MarketGood>()
    private val production = linkedMapOf<String, ProductionOrder>()
    private val vehicles = linkedMapOf<String, VehicleState>()
    private val events = ArrayDeque<WorldEvent>()
    private var threat: ThreatState? = null
    private var boss: BossState? = null
    private var teamMission: TeamMissionState? = null
    private val gear = defaultGear()

    init {
        require(worldId.isNotBlank())
        defaultCitizens().forEach { citizens[it.id] = it }
        defaultMarket().forEach { market[it.id] = it }
    }

    fun createCharacter(id: String, name: String, characterClass: CharacterClass): PlayerCharacter = lock.withLock {
        require(id.isNotBlank() && name.isNotBlank() && id !in players)
        PlayerCharacter(id, name, characterClass).also {
            players[id] = it; changed(); emit(WorldEventKind.PLAYER_JOINED, id, name + " entered the world.")
        }
    }

    fun connectPlayer(player: PlayerCharacter): PlayerCharacter = lock.withLock {
        val connected = (players[player.id] ?: player).copy(online = true)
        players[player.id] = connected; changed()
        emit(WorldEventKind.PLAYER_JOINED, player.id, connected.name + " connected.")
        connected
    }

    fun disconnectPlayer(id: String): Boolean = lock.withLock {
        val p = players[id] ?: return false
        players[id] = p.copy(online = false); changed()
        emit(WorldEventKind.PLAYER_LEFT, id, p.name + " disconnected; character retained.")
        true
    }

    fun acceptQuest(playerId: String, questId: String): Boolean = lock.withLock {
        val p = requirePlayer(playerId)
        val q = quests.firstOrNull { it.id == questId } ?: return false
        if (questId in p.activeQuests || questId in p.completedQuests) return false
        players[playerId] = p.copy(activeQuests = p.activeQuests + questId); changed()
        emit(WorldEventKind.QUEST_ACCEPTED, playerId, "Accepted " + q.title + ".")
        true
    }

    fun advanceObjective(playerId: String, objectiveId: String, amount: Int = 1): Boolean = lock.withLock {
        require(amount > 0)
        if (playerId !in players) return false
        advanceObjectiveInternal(playerId, objectiveId, amount)
        changed()
        true
    }

    fun grantLoot(playerId: String, tableId: String = "field-cache"): GearItem? = lock.withLock {
        val p = requirePlayer(playerId)
        val table = lootTables[tableId] ?: return null
        var roll = random.nextInt(table.sumOf { it.second })
        var selected = table.last().first
        for ((itemId, weight) in table) { if (roll < weight) { selected = itemId; break }; roll -= weight }
        players[playerId] = awardExperience(p.copy(inventory = p.inventory + (selected to ((p.inventory[selected] ?: 0) + 1))), 5)
        changed(); emit(WorldEventKind.LOOT_FOUND, playerId, "Found " + selected + ".")
        gear[selected]
    }

    fun equip(playerId: String, itemId: String): Boolean = lock.withLock {
        val p = requirePlayer(playerId); val item = gear[itemId] ?: return false
        if ((p.inventory[itemId] ?: 0) <= 0) return false
        players[playerId] = p.copy(equipment = p.equipment + (item.slot to itemId)); changed(); true
    }

    fun setCharacterClass(playerId: String, characterClass: CharacterClass) = lock.withLock {
        players[playerId] = requirePlayer(playerId).copy(characterClass = characterClass)
        changed()
    }

    fun setProfession(playerId: String, profession: Profession) = lock.withLock {
        players[playerId] = requirePlayer(playerId).copy(profession = profession); changed()
    }

    fun startProduction(playerId: String, goodId: String, units: Int): String = lock.withLock {
        val p = requirePlayer(playerId)
        require(units in 1..1000 && p.profession != null) { "Choose a profession before production." }
        require(goodId in market) { "Unknown market good: " + goodId }
        val id = "production-" + playerId + "-" + (revision + 1)
        val productionSpeed = if (p.characterClass == CharacterClass.ENGINEER) 1.25 else 1.0
        production[id] = ProductionOrder(id, goodId, p.profession, units, hoursRequired = max(0.25, units / (10.0 * productionSpeed)))
        changed(); id
    }

    fun buy(playerId: String, goodId: String, quantity: Int): Boolean = lock.withLock {
        require(quantity in 1..100)
        val p = requirePlayer(playerId); val g = market[goodId] ?: return false
        val total = if (p.characterClass == CharacterClass.TRADER) max(1, g.price * quantity * 9 / 10) else g.price * quantity
        if (g.stock < quantity || p.credits < total) return false
        players[playerId] = p.copy(credits = p.credits - total, inventory = p.inventory + (goodId to ((p.inventory[goodId] ?: 0) + quantity)))
        market[goodId] = g.copy(stock = g.stock - quantity, demand = g.demand + quantity)
        changed(); emit(WorldEventKind.MARKET_TRADE, playerId, "Bought " + quantity + " " + goodId + "."); true
    }

    fun sell(playerId: String, goodId: String, quantity: Int): Boolean = lock.withLock {
        require(quantity in 1..100)
        val p = requirePlayer(playerId); val g = market[goodId] ?: return false
        val owned = p.inventory[goodId] ?: 0
        if (owned < quantity) return false
        val payout = if (p.characterClass == CharacterClass.TRADER) g.price * quantity else max(1, g.price * quantity * 9 / 10)
        players[playerId] = p.copy(credits = p.credits + payout, inventory = p.inventory + (goodId to (owned - quantity)))
        market[goodId] = g.copy(stock = g.stock + quantity)
        changed(); emit(WorldEventKind.MARKET_TRADE, playerId, "Sold " + quantity + " " + goodId + "."); true
    }

    fun healPlayer(medicId: String, targetPlayerId: String): Boolean = lock.withLock {
        val medic = requirePlayer(medicId)
        val target = players[targetPlayerId] ?: return false
        if ((medic.inventory["medkit"] ?: 0) <= 0 || target.health >= 100) return false
        val healing = if (medic.characterClass == CharacterClass.MEDIC) 60 else 40
        val consumedInventory = medic.inventory + ("medkit" to ((medic.inventory["medkit"] ?: 0) - 1))
        if (medicId == targetPlayerId) {
            players[medicId] = medic.copy(inventory = consumedInventory, health = min(100, medic.health + healing))
        } else {
            players[medicId] = medic.copy(inventory = consumedInventory)
            players[targetPlayerId] = target.copy(health = min(100, target.health + healing))
        }
        changed()
        true
    }

    fun damagePlayer(playerId: String, amount: Int): Boolean = lock.withLock {
        require(amount in 1..100)
        val player = players[playerId] ?: return false
        if (player.health <= 0) return false
        players[playerId] = player.copy(health = max(0, player.health - amount))
        changed()
        true
    }

    fun movePlayer(playerId: String, destination: WorldPosition): Boolean = lock.withLock {
        val p = players[playerId] ?: return false
        players[playerId] = p.copy(position = destination, stamina = max(0, p.stamina - 1)); changed(); true
    }

    fun interactWithCitizen(playerId: String, citizenId: String, strength: Int = 5): Boolean = lock.withLock {
        require(strength in 1..20)
        val p = requirePlayer(playerId); val citizen = citizens[citizenId] ?: return false
        if (p.position.distanceTo(citizen.position) > 15.0) return false
        players[playerId] = p.copy(socialLinks = p.socialLinks + (citizenId to min(100, (p.socialLinks[citizenId] ?: 0) + strength)))
        citizens[citizenId] = citizen.copy(socialNeed = max(0, citizen.socialNeed - strength), energy = max(0, citizen.energy - 1))
        changed(); emit(WorldEventKind.SOCIAL, citizenId, p.name + " interacted with " + citizen.name + "."); true
    }

    fun socialize(firstId: String, secondId: String, strength: Int = 5): Boolean = lock.withLock {
        require(strength in 1..20)
        val a = requirePlayer(firstId); val b = requirePlayer(secondId)
        if (a.id == b.id) return false
        players[a.id] = a.copy(socialLinks = a.socialLinks + (b.id to min(100, (a.socialLinks[b.id] ?: 0) + strength)))
        players[b.id] = b.copy(socialLinks = b.socialLinks + (a.id to min(100, (b.socialLinks[a.id] ?: 0) + strength)))
        changed(); emit(WorldEventKind.SOCIAL, a.id, a.name + " and " + b.name + " strengthened their relationship."); true
    }

    fun addVehicle(vehicle: VehicleState) = lock.withLock {
        require(vehicle.ownerPlayerId in players && vehicle.id !in vehicles)
        vehicles[vehicle.id] = vehicle; changed()
    }

    fun setVehicleDestination(playerId: String, vehicleId: String, destination: WorldPosition): Boolean = lock.withLock {
        val v = vehicles[vehicleId] ?: return false
        if (v.ownerPlayerId != playerId || v.fuel <= 0.0 || v.durability <= 0) return false
        vehicles[vehicleId] = v.copy(destination = destination); changed(); true
    }

    fun createTeamMission(id: String, title: String, required: Int) = lock.withLock {
        require(teamMission == null || teamMission?.completed == true)
        require(id.isNotBlank() && title.isNotBlank() && required > 0)
        teamMission = TeamMissionState(id, title, required); changed()
    }

    fun contributeToTeamMission(playerId: String, amount: Int = 1): Boolean = lock.withLock {
        require(amount in 1..100); requirePlayer(playerId)
        val m = teamMission ?: return false
        if (m.completed) return false
        val contributions = m.contributions + (playerId to ((m.contributions[playerId] ?: 0) + amount))
        val done = contributions.values.sum() >= m.requiredContributions
        teamMission = m.copy(contributions = contributions, completed = done); changed()
        if (done) emit(WorldEventKind.QUEST_COMPLETED, m.id, "Team mission " + m.title + " completed.")
        true
    }

    fun spawnBoss(id: String, name: String, health: Int) = lock.withLock {
        require(health > 0 && (boss == null || boss?.defeated == true))
        boss = BossState(id, name, health, health); changed()
    }

    fun damageBoss(playerId: String, damage: Int): Boolean = lock.withLock {
        require(damage in 1..500)
        val p = requirePlayer(playerId); val b = boss ?: return false
        if (b.defeated || !p.online) return false
        val classBonus = if (p.characterClass == CharacterClass.GUARDIAN) 3 else if (p.characterClass == CharacterClass.SCOUT) 2 else 0
        val bonus = p.equipment.values.sumOf { gear[it]?.power ?: 0 } / 10
        val hp = max(0, b.health - damage - classBonus - bonus)
        val next = b.copy(health = hp, phase = if (hp < b.maxHealth / 3) 3 else if (hp < b.maxHealth * 2 / 3) 2 else 1, defeated = hp == 0)
        boss = next; changed()
        emit(if (next.defeated) WorldEventKind.BOSS_DEFEATED else WorldEventKind.BOSS_DAMAGED, playerId, p.name + " attacked " + next.name + ".")
        if (next.defeated) players[playerId] = awardExperience(p, 250)
        true
    }

    fun spawnThreat(playerId: String, pursuitSpeed: Double = 2.2): Boolean = lock.withLock {
        val p = players[playerId] ?: return false
        if (threat?.active == true || pursuitSpeed <= 0) return false
        threat = ThreatState("stalker-" + (revision + 1), WorldPosition(p.position.x - 20, p.position.y, p.position.z - 20), playerId, pursuitSpeed)
        tension = max(tension, 45); players[playerId] = p.copy(fear = max(p.fear, 30)); changed()
        emit(WorldEventKind.THREAT_SPAWNED, playerId, "A hostile presence entered the area.")
        emit(WorldEventKind.CHASE_STARTED, playerId, "The threat is pursuing the player."); true
    }

    fun triggerHorrorEvent(playerId: String, intensity: Int = 35): Boolean = lock.withLock {
        val p = players[playerId] ?: return false
        require(intensity in 1..100)
        tension = min(100, tension + intensity); players[playerId] = p.copy(fear = min(100, p.fear + intensity))
        changed(); emit(WorldEventKind.HORROR_EVENT, playerId, "Environmental horror cue triggered."); true
    }

    fun escapeThreat(playerId: String): Boolean = lock.withLock {
        val t = threat ?: return false
        if (t.targetPlayerId != playerId) return false
        val p = requirePlayer(playerId)
        if (t.position.distanceTo(p.position) < 30.0) return false
        threat = null
        players[playerId] = p.copy(fear = max(0, p.fear - 25), stamina = max(0, p.stamina - 15))
        tension = max(0, tension - 30); changed()
        emit(WorldEventKind.CHASE_ESCAPED, playerId, "Player escaped the pursuit."); true
    }

    fun recordRunnerMetrics(playerId: String, score: Int, coins: Int): Boolean = lock.withLock {
        require(score >= 0 && coins >= 0)
        val p = requirePlayer(playerId)
        val ds = if (score >= p.lastRunnerScore) score - p.lastRunnerScore else score
        val dc = if (coins >= p.lastRunnerCoins) coins - p.lastRunnerCoins else coins
        if (ds == 0 && dc == 0 && score == p.lastRunnerScore && coins == p.lastRunnerCoins) return false
        players[playerId] = awardExperience(p.copy(lastRunnerScore = score, lastRunnerCoins = coins), ds / 10 + dc * 2)
        if (dc > 0) advanceObjectiveInternal(playerId, "collect-coins", dc)
        if (ds > 0) advanceObjectiveInternal(playerId, "travel-distance", ds)
        changed(); true
    }

    fun advance(deltaHours: Double) = lock.withLock {
        require(deltaHours.isFinite() && deltaHours in 0.0..0.25) { "Simulation step must be between zero and 15 minutes." }
        if (deltaHours == 0.0) return
        val oldWeather = weather
        timeHours = (timeHours + deltaHours) % 24.0
        val weatherSlot = (timeHours / 6.0).toInt() % 4
        weather = when (weatherSlot) { 0 -> LivingWorldWeatherKind.CLEAR; 1 -> LivingWorldWeatherKind.RAIN; 2 -> LivingWorldWeatherKind.FOG; else -> LivingWorldWeatherKind.STORM }
        if (weather != oldWeather) emit(WorldEventKind.WEATHER_CHANGED, worldId, "Weather changed to " + weather.name + ".")
        advanceCitizens()
        advanceEconomy(deltaHours)
        advanceVehicles(deltaHours)
        advanceThreat(deltaHours)
        fearDecay += deltaHours * 1.5
        val fearPoints = fearDecay.toInt()
        if (fearPoints > 0) {
            fearDecay -= fearPoints
            players.replaceAll { _, p -> p.copy(fear = max(0, p.fear - fearPoints), stamina = min(100, p.stamina + fearPoints)) }
        }
        tensionDecay += deltaHours * 2.0
        val tensionPoints = tensionDecay.toInt()
        if (tensionPoints > 0) { tensionDecay -= tensionPoints; tension = max(0, tension - tensionPoints) }
        changed()
    }

    fun snapshot(): LivingWorldSnapshot = lock.withLock { snapshotUnsafe() }
    fun drainEvents(): List<WorldEvent> = lock.withLock { events.toList().also { events.clear() } }

    fun save(file: File) = lock.withLock {
        val parent = file.parentFile
        require(parent == null || parent.exists() || parent.mkdirs())
        val temp = File(parent, "." + file.name + ".tmp")
        temp.writeText(Json.encodeToString(snapshotUnsafe()))
        try { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
        catch (_: Exception) { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
    }

    fun restore(file: File) = lock.withLock {
        require(file.isFile && file.length() <= 16L * 1024L * 1024L)
        val state = Json.decodeFromString<LivingWorldSnapshot>(file.readText())
        require(state.schemaVersion == 1 && state.worldId == worldId) { "Save belongs to another world or schema." }
        players.clear(); state.players.forEach { players[it.id] = it }
        citizens.clear(); state.citizens.forEach { citizens[it.id] = it }
        market.clear(); state.market.forEach { market[it.id] = it }
        production.clear(); state.production.forEach { production[it.id] = it }
        vehicles.clear(); state.vehicles.forEach { vehicles[it.id] = it }
        threat = state.threat; boss = state.boss; teamMission = state.teamMission
        weather = state.weather; tension = state.tension; timeHours = state.timeHours
        revision = state.revision; eventSequence = state.events.maxOfOrNull { it.id } ?: 0L
        events.clear(); state.events.takeLast(500).forEach { events.addLast(it) }
    }

    private fun advanceObjectiveInternal(playerId: String, objectiveId: String, amount: Int) {
        var p = players[playerId] ?: return
        for (questId in p.activeQuests.toList()) {
            val def = quests.firstOrNull { it.id == questId } ?: continue
            val objective = def.objectives.firstOrNull { it.id == objectiveId } ?: continue
            val key = questId + ":" + objectiveId
            val progress = min(objective.target, (p.inventory[key] ?: 0) + amount)
            p = p.copy(inventory = p.inventory + (key to progress))
            if (def.objectives.all { o ->
                    val currentProgress = if (o.id == objectiveId) progress else (p.inventory[questId + ":" + o.id] ?: 0)
                    currentProgress >= o.target
                }) {
                p = p.copy(activeQuests = p.activeQuests - questId, completedQuests = p.completedQuests + questId, credits = p.credits + def.rewardCredits)
                p = awardExperience(p, def.rewardXp)
                emit(WorldEventKind.QUEST_COMPLETED, playerId, "Completed " + def.title + ".")
            }
        }
        players[playerId] = p
    }

    private fun advanceCitizens() {
        val slot = (timeHours / 6.0).toInt()
        if (slot == lastRoutineSlot) return
        lastRoutineSlot = slot
        citizens.replaceAll { _, a ->
            val phase = (a.routinePhase + 1) % 4
            val dx = if (phase == 1) 1.0 else if (phase == 3) -1.0 else 0.0
            val dz = if (a.profession == Profession.FARMER) 0.5 else if (a.profession == Profession.MERCHANT) -0.5 else 0.0
            a.copy(routinePhase = phase, energy = if (phase == 0) min(100, a.energy + 15) else max(0, a.energy - 10), socialNeed = min(100, a.socialNeed + 5), position = WorldPosition(a.position.x + dx, a.position.y, a.position.z + dz))
        }
    }

    private fun advanceEconomy(dt: Double) {
        market.replaceAll { _, g ->
            val raw = g.productionPerHour * dt + g.productionRemainder
            val produced = raw.toInt()
            val decayRaw = dt * 2.0 + g.demandDecayRemainder
            val demandDecay = decayRaw.toInt()
            val stock = g.stock + produced
            val nextDemand = max(0, g.demand - demandDecay)
            val scarcity = (nextDemand - stock).toDouble() / max(1, stock + nextDemand)
            val price = (g.basePrice * (1.0 + scarcity * 1.5)).toInt().coerceIn(max(1, g.basePrice / 3), g.basePrice * 5)
            g.copy(stock = stock, demand = nextDemand, price = price, productionRemainder = raw - produced, demandDecayRemainder = decayRaw - demandDecay)
        }
        production.replaceAll { _, o ->
            val progress = o.progressHours + dt
            if (progress >= o.hoursRequired) {
                val output = if (o.profession == Profession.FARMER && o.goodId == "food") o.units + o.units / 5 else if (o.profession == Profession.MINER && o.goodId == "scrap") o.units + o.units / 5 else o.units
                market[o.goodId]?.let { market[o.goodId] = it.copy(stock = it.stock + output) }
                emit(WorldEventKind.PRODUCTION_COMPLETED, o.id, "Produced " + output + " " + o.goodId + ".")
                o.copy(progressHours = o.hoursRequired)
            } else o.copy(progressHours = progress)
        }
        production.entries.removeAll { it.value.progressHours >= it.value.hoursRequired }
    }

    private fun advanceVehicles(dt: Double) {
        vehicles.replaceAll { _, v ->
            val target = v.destination
            if (target == null || v.fuel <= 0.0 || v.durability <= 0) v else {
                val distance = v.position.distanceTo(target)
                val step = min(distance, v.speed * dt * 3600.0)
                val ratio = if (distance <= 0.0001) 1.0 else step / distance
                val pos = WorldPosition(v.position.x + (target.x-v.position.x)*ratio, v.position.y + (target.y-v.position.y)*ratio, v.position.z + (target.z-v.position.z)*ratio)
                val arrived = pos.distanceTo(target) < 0.5
                if (step > 0) emit(WorldEventKind.VEHICLE_MOVED, v.id, "Vehicle " + v.id + " moved.")
                v.copy(position = pos, destination = if (arrived) null else target, fuel = max(0.0, v.fuel - step * 0.002), durability = max(0, v.durability - if (weather == LivingWorldWeatherKind.STORM && step > 0) 1 else 0))
            }
        }
    }

    private fun advanceThreat(dt: Double) {
        val t = threat ?: return
        val p = players[t.targetPlayerId] ?: return
        val distance = t.position.distanceTo(p.position)
        if (distance < 2.0) {
            threatDamage += dt * 8.0
            val damage = threatDamage.toInt()
            if (damage > 0) { threatDamage -= damage; players[p.id] = p.copy(health = max(0, p.health - damage), fear = min(100, p.fear + damage)) }
        }
        val step = min(distance, t.pursuitSpeed * dt * 3600.0)
        val ratio = if (distance <= 0.0001) 1.0 else step / distance
        threat = t.copy(position = WorldPosition(t.position.x + (p.position.x-t.position.x)*ratio, t.position.y + (p.position.y-t.position.y)*ratio, t.position.z + (p.position.z-t.position.z)*ratio))
    }

    private fun awardExperience(p: PlayerCharacter, amount: Int): PlayerCharacter {
        var xp = p.experience + amount.coerceAtLeast(0); var level = p.level
        while (xp >= level * 100) { xp -= level * 100; level++; emit(WorldEventKind.LEVEL_UP, p.id, p.name + " reached level " + level + ".") }
        return p.copy(level = level, experience = xp)
    }
    private fun requirePlayer(id: String) = players[id] ?: error("Unknown player: " + id)
    private fun changed() { revision++ }
    private fun emit(kind: WorldEventKind, subject: String, message: String) {
        events.addLast(WorldEvent(++eventSequence, timeHours, kind, subject, message))
        while (events.size > 500) events.removeFirst()
    }
    private fun snapshotUnsafe() = LivingWorldSnapshot(worldId = worldId, revision = revision, timeHours = timeHours, players = players.values.toList(), citizens = citizens.values.toList(), market = market.values.toList(), production = production.values.toList(), vehicles = vehicles.values.toList(), threat = threat, boss = boss, teamMission = teamMission, weather = weather, tension = tension, events = events.toList())

    companion object {
        private val lootTables = mapOf("field-cache" to listOf("medkit" to 40, "scrap" to 35, "scout-vest" to 15, "repair-kit" to 10))
        private fun defaultGear() = listOf(GearItem("scout-vest", GearSlot.BODY, 12, 80), GearItem("medkit", GearSlot.TOOL, 0, 25), GearItem("repair-kit", GearSlot.TOOL, 0, 40)).associateBy { it.id }
        private fun defaultQuests() = listOf(LivingWorldQuestDefinition("first-patrol", "First patrol", listOf(LivingWorldQuestObjective("travel-distance", 250)), 80, 35), LivingWorldQuestDefinition("field-supply", "Field supplies", listOf(LivingWorldQuestObjective("collect-coins", 10)), 60, 25))
        private fun defaultCitizens() = listOf(CitizenAgent("citizen-farmer", "Mira", Profession.FARMER, WorldPosition(12.0, 0.0, 8.0)), CitizenAgent("citizen-mechanic", "Rafi", Profession.MECHANIC, WorldPosition(-8.0, 0.0, 5.0)), CitizenAgent("citizen-merchant", "Nora", Profession.MERCHANT, WorldPosition(2.0, 0.0, -12.0)))
        private fun defaultMarket() = listOf(MarketGood("food", 8, 120, 30, 12), MarketGood("scrap", 15, 60, 20, 4), MarketGood("fuel", 20, 45, 35, 2), MarketGood("medicine", 35, 25, 18, 1))
    }
}

/** Remote authenticated authority contract. It requires a deployed server implementation. */
interface WorldAuthorityPort {
    suspend fun publish(commandId: String, playerId: String, expectedRevision: Long, command: String): Boolean
    suspend fun fetchSnapshot(worldId: String, afterRevision: Long): LivingWorldSnapshot?
}
