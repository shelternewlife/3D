package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable enum class SurvivalRiskKind { FLOOD, FIRE, TOXIC_FOG, COLD, STRUCTURAL_FAILURE, HOSTILE }
@Serializable enum class FacilityKind { FARM, WORKSHOP, CLINIC, POWER_STATION, WATER_PLANT, SHELTER, MARKET }
@Serializable enum class EmployeeRole { MANAGER, BUILDER, TECHNICIAN, MEDIC, FARMER, SECURITY, CLERK }
@Serializable enum class PuzzleKind { LOGIC, PHYSICS, SPATIAL, TEMPORAL, INTERACTIVE }
@Serializable enum class EmergencyStatus { ACTIVE, RESOLVED, FAILED }

@Serializable data class SurvivalResources(
    val food: Int = 40, val water: Int = 40, val medicine: Int = 5,
    val fuel: Int = 30, val materials: Int = 50
) {
    init { require(food >= 0 && water >= 0 && medicine >= 0 && fuel >= 0 && materials >= 0) }
}
@Serializable data class ShelterState(
    val id: String, val name: String, val capacity: Int, val occupants: Set<String> = emptySet(),
    val protection: Int, val integrity: Int = 100, val supplies: SurvivalResources = SurvivalResources()
) {
    init { require(id.isNotBlank() && capacity > 0 && protection in 0..100 && integrity in 0..100 && occupants.size <= capacity) }
}
@Serializable data class SurvivalRisk(
    val id: String, val kind: SurvivalRiskKind, val severity: Int, val position: WorldPosition,
    val radius: Double, val active: Boolean = true
) {
    init { require(id.isNotBlank() && severity in 1..100 && radius > 0.0) }
}
@Serializable data class EmergencyState(
    val id: String, val riskId: String, val status: EmergencyStatus,
    val deadlineHours: Double, val responders: Set<String> = emptySet(), val outcome: String = ""
)
@Serializable data class SurvivalChallenge(
    val id: String, val title: String, val durationHours: Double, val elapsedHours: Double = 0.0,
    val requiredFood: Int, val requiredWater: Int, val completed: Boolean = false, val failed: Boolean = false
)
@Serializable data class EmployeeState(
    val id: String, val name: String, val role: EmployeeRole, val salaryPerHour: Int,
    val assignedFacilityId: String? = null, val skill: Int = 50, val morale: Int = 75
) {
    init { require(id.isNotBlank() && name.isNotBlank() && salaryPerHour >= 0 && skill in 0..100 && morale in 0..100) }
}
@Serializable data class FacilityState(
    val id: String, val name: String, val kind: FacilityKind, val level: Int = 1,
    val condition: Int = 100, val capacity: Int = 10, val operating: Boolean = true,
    val inventory: Int = 0, val revenuePerHour: Int = 0
)
@Serializable data class InstitutionState(
    val id: String, val name: String, val budget: Long, val debt: Long = 0,
    val facilities: List<FacilityState> = emptyList(), val employees: List<EmployeeState> = emptyList(),
    val cumulativeRevenue: Long = 0, val cumulativeExpenses: Long = 0
)
@Serializable data class PuzzleState(
    val id: String, val kind: PuzzleKind, val title: String, val prompt: String,
    val solution: String, val progress: Int = 0, val solved: Boolean = false,
    val attempts: Int = 0, val openedAtTick: Long = 0L, val openedAtHours: Double = 0.0
)
@Serializable data class SurvivalManagementSnapshot(
    val schemaVersion: Int = 1, val revision: Long = 0, val elapsedHours: Double = 0.0,
    val resources: SurvivalResources = SurvivalResources(), val shelters: List<ShelterState> = emptyList(),
    val risks: List<SurvivalRisk> = emptyList(), val emergencies: List<EmergencyState> = emptyList(),
    val challenge: SurvivalChallenge? = null, val institutions: List<InstitutionState> = emptyList(),
    val puzzles: List<PuzzleState> = emptyList(), val activeShelterByPlayer: Map<String, String> = emptyMap(),
    val survivalHealth: Map<String, Int> = emptyMap(), val tick: Long = 0
)

/**
 * Deterministic local survival, emergency response, institution/economy and puzzle simulation.
 * It is persisted by the Android host. It does not claim to be a remote multiplayer authority.
 */
class SurvivalManagementPuzzleRuntime {
    private val lock = ReentrantLock()
    private var state = SurvivalManagementSnapshot(
        shelters = listOf(ShelterState("old-bunker", "Old Bunker", 8, protection = 85)),
        puzzles = defaultPuzzles()
    )

    fun snapshot(): SurvivalManagementSnapshot = lock.withLock { state }

    fun addResources(food: Int = 0, water: Int = 0, medicine: Int = 0, fuel: Int = 0, materials: Int = 0) = lock.withLock {
        require(listOf(food, water, medicine, fuel, materials).all { it >= 0 })
        val r = state.resources
        state = state.copy(resources = SurvivalResources(r.food + food, r.water + water, r.medicine + medicine, r.fuel + fuel, r.materials + materials), revision = state.revision + 1)
    }

    fun buildShelter(id: String, name: String, capacity: Int, protection: Int, materialCost: Int): Boolean = lock.withLock {
        require(id.isNotBlank() && name.isNotBlank() && capacity in 1..500 && protection in 1..100 && materialCost in 1..10000)
        if (state.shelters.any { it.id == id } || state.resources.materials < materialCost) return false
        state = state.copy(resources = state.resources.copy(materials = state.resources.materials - materialCost),
            shelters = state.shelters + ShelterState(id, name, capacity, protection = protection), revision = state.revision + 1)
        true
    }

    fun enterShelter(playerId: String, shelterId: String): Boolean = lock.withLock {
        require(playerId.isNotBlank())
        val shelter = state.shelters.firstOrNull { it.id == shelterId } ?: return false
        if (playerId in shelter.occupants || shelter.occupants.size >= shelter.capacity || shelter.integrity <= 0) return false
        val next = shelter.copy(occupants = shelter.occupants + playerId)
        state = state.copy(shelters = state.shelters.map { if (it.id == shelterId) next else it },
            activeShelterByPlayer = state.activeShelterByPlayer + (playerId to shelterId), revision = state.revision + 1)
        true
    }

    fun applyRiskExposure(playerId: String, position: WorldPosition): Int = lock.withLock {
        require(playerId.isNotBlank())
        val health = state.survivalHealth[playerId] ?: 100
        val activeRisks = state.risks.filter { it.active && it.position.distanceTo(position) <= it.radius }
        if (activeRisks.isEmpty()) return health
        val shelterId = state.activeShelterByPlayer[playerId]
        val shelter = state.shelters.firstOrNull { it.id == shelterId && it.integrity > 0 }
        val protection = shelter?.protection ?: 0
        val damage = activeRisks.sumOf { max(1, (it.severity * (100 - protection) / 100.0 / 10.0).toInt()) }.coerceAtMost(40)
        val remaining = max(0, health - damage)
        state = state.copy(survivalHealth = state.survivalHealth + (playerId to remaining), revision = state.revision + 1)
        remaining
    }

    fun leaveShelter(playerId: String): Boolean = lock.withLock {
        val id = state.activeShelterByPlayer[playerId] ?: return false
        state = state.copy(shelters = state.shelters.map { if (it.id == id) it.copy(occupants = it.occupants - playerId) else it },
            activeShelterByPlayer = state.activeShelterByPlayer - playerId, revision = state.revision + 1)
        true
    }

    fun triggerRisk(id: String, kind: SurvivalRiskKind, severity: Int, position: WorldPosition = WorldPosition(), radius: Double = 30.0): Boolean = lock.withLock {
        require(severity in 1..100 && radius > 0.0)
        if (state.risks.any { it.id == id && it.active }) return false
        val risk = SurvivalRisk(id, kind, severity, position, radius)
        val emergency = EmergencyState("emergency-$id", id, EmergencyStatus.ACTIVE, state.elapsedHours + max(0.25, 2.0 - severity / 60.0))
        state = state.copy(risks = state.risks.filterNot { it.id == id } + risk, emergencies = state.emergencies + emergency, revision = state.revision + 1)
        true
    }

    fun respondToEmergency(emergencyId: String, responderId: String, suppliesUsed: Int = 1): Boolean = lock.withLock {
        require(suppliesUsed in 0..20 && responderId.isNotBlank())
        val emergency = state.emergencies.firstOrNull { it.id == emergencyId && it.status == EmergencyStatus.ACTIVE } ?: return false
        val risk = state.risks.firstOrNull { it.id == emergency.riskId && it.active } ?: return false
        if (state.resources.medicine < suppliesUsed) return false
        val shelterCoverage = state.shelters.filter { it.integrity > 0 }.maxOfOrNull { it.protection } ?: 0
        val responsePower = 25 + suppliesUsed * 18 + shelterCoverage / 4
        val resolved = responsePower >= risk.severity
        state = state.copy(resources = state.resources.copy(medicine = state.resources.medicine - suppliesUsed),
            emergencies = state.emergencies.map { if (it.id == emergencyId) it.copy(
                status = if (resolved) EmergencyStatus.RESOLVED else EmergencyStatus.ACTIVE,
                responders = it.responders + responderId,
                outcome = if (resolved) "Contained by response team." else "Response insufficient; reinforce with supplies."
            ) else it },
            risks = state.risks.map { if (it.id == risk.id && resolved) it.copy(active = false) else it },
            revision = state.revision + 1)
        resolved
    }

    fun startSurvivalChallenge(id: String, title: String, durationHours: Double, requiredFood: Int, requiredWater: Int): Boolean = lock.withLock {
        require(durationHours > 0.0 && requiredFood >= 0 && requiredWater >= 0)
        if (state.challenge?.let { !it.completed && !it.failed } == true) return false
        state = state.copy(challenge = SurvivalChallenge(id, title, durationHours, requiredFood = requiredFood, requiredWater = requiredWater), revision = state.revision + 1)
        true
    }

    fun consumeSupply(food: Int = 0, water: Int = 0): Boolean = lock.withLock {
        require(food >= 0 && water >= 0)
        if (state.resources.food < food || state.resources.water < water) return false
        state = state.copy(resources = state.resources.copy(food = state.resources.food - food, water = state.resources.water - water), revision = state.revision + 1)
        true
    }

    fun createInstitution(id: String, name: String, startingBudget: Long): Boolean = lock.withLock {
        require(id.isNotBlank() && name.isNotBlank() && startingBudget >= 0)
        if (state.institutions.any { it.id == id }) return false
        state = state.copy(institutions = state.institutions + InstitutionState(id, name, startingBudget), revision = state.revision + 1)
        true
    }

    fun buildFacility(institutionId: String, facility: FacilityState, constructionCost: Long): Boolean = lock.withLock {
        require(constructionCost >= 0 && facility.level > 0 && facility.capacity > 0)
        val institution = state.institutions.firstOrNull { it.id == institutionId } ?: return false
        if (institution.facilities.any { it.id == facility.id } || institution.budget < constructionCost) return false
        updateInstitution(institution.copy(budget = institution.budget - constructionCost,
            facilities = institution.facilities + facility, cumulativeExpenses = institution.cumulativeExpenses + constructionCost))
        true
    }

    fun hireEmployee(institutionId: String, employee: EmployeeState): Boolean = lock.withLock {
        val institution = state.institutions.firstOrNull { it.id == institutionId } ?: return false
        if (institution.employees.any { it.id == employee.id } || institution.budget < employee.salaryPerHour) return false
        updateInstitution(institution.copy(employees = institution.employees + employee))
        true
    }

    fun assignEmployee(institutionId: String, employeeId: String, facilityId: String): Boolean = lock.withLock {
        val institution = state.institutions.firstOrNull { it.id == institutionId } ?: return false
        val facility = institution.facilities.firstOrNull { it.id == facilityId && it.operating && it.condition > 0 } ?: return false
        val employee = institution.employees.firstOrNull { it.id == employeeId } ?: return false
        val compatible = when (facility.kind) {
            FacilityKind.CLINIC -> employee.role == EmployeeRole.MEDIC
            FacilityKind.FARM -> employee.role == EmployeeRole.FARMER
            FacilityKind.WORKSHOP -> employee.role == EmployeeRole.TECHNICIAN || employee.role == EmployeeRole.BUILDER
            FacilityKind.POWER_STATION, FacilityKind.WATER_PLANT -> employee.role == EmployeeRole.TECHNICIAN
            FacilityKind.SHELTER -> employee.role == EmployeeRole.SECURITY || employee.role == EmployeeRole.MEDIC
            FacilityKind.MARKET -> employee.role == EmployeeRole.CLERK || employee.role == EmployeeRole.MANAGER
        }
        if (!compatible) return false
        updateInstitution(institution.copy(employees = institution.employees.map {
            if (it.id == employeeId) it.copy(assignedFacilityId = facilityId) else it
        }))
        true
    }

    fun transferBudget(institutionId: String, amount: Long): Boolean = lock.withLock {
        require(amount != 0L)
        val institution = state.institutions.firstOrNull { it.id == institutionId } ?: return false
        if (amount < 0 && institution.budget < -amount) return false
        updateInstitution(institution.copy(budget = institution.budget + amount))
        true
    }

    fun advance(deltaHours: Double) = lock.withLock {
        require(deltaHours.isFinite() && deltaHours in 0.0..24.0)
        if (deltaHours == 0.0) return
        val nextHours = state.elapsedHours + deltaHours
        val billableHours = (nextHours.toLong() - state.elapsedHours.toLong()).coerceAtLeast(0L)
        var resources = state.resources
        val shelters = state.shelters.map { shelter ->
            val occupied = shelter.occupants.size
            if (occupied == 0) shelter else {
                val foodNeed = occupied * billableHours.toInt()
                val waterNeed = occupied * 2 * billableHours.toInt()
                val shelterFood = min(shelter.supplies.food, foodNeed)
                val shelterWater = min(shelter.supplies.water, waterNeed)
                val globalFood = min(resources.food, foodNeed - shelterFood)
                val globalWater = min(resources.water, waterNeed - shelterWater)
                resources = resources.copy(food = resources.food - globalFood, water = resources.water - globalWater)
                shelter.copy(
                    supplies = shelter.supplies.copy(food = shelter.supplies.food - shelterFood, water = shelter.supplies.water - shelterWater),
                    integrity = max(0, shelter.integrity - if (billableHours >= 24L) 1 else 0)
                )
            }
        }
        val challenge = state.challenge?.let { c ->
            if (c.completed || c.failed) c else {
                val elapsed = min(c.durationHours, c.elapsedHours + deltaHours)
                val foodDue = ((elapsed / c.durationHours) * c.requiredFood).toInt() - ((c.elapsedHours / c.durationHours) * c.requiredFood).toInt()
                val waterDue = ((elapsed / c.durationHours) * c.requiredWater).toInt() - ((c.elapsedHours / c.durationHours) * c.requiredWater).toInt()
                val supplied = resources.food >= foodDue && resources.water >= waterDue
                if (supplied) resources = resources.copy(food = resources.food - foodDue, water = resources.water - waterDue)
                c.copy(elapsedHours = elapsed, completed = supplied && elapsed >= c.durationHours, failed = !supplied)
            }
        }
        var institutions = state.institutions
        institutions = institutions.map { org ->
            val payroll = org.employees.sumOf { it.salaryPerHour.toLong() } * billableHours
            val staffedFacilities = org.employees.mapNotNull { it.assignedFacilityId }.toSet()
            val revenue = org.facilities.filter { it.operating && it.condition > 0 && it.id in staffedFacilities }.sumOf { it.revenuePerHour.toLong() } * billableHours
            val nextBudget = org.budget + revenue - payroll
            org.copy(budget = nextBudget, debt = if (nextBudget < 0) -nextBudget else 0L,
                cumulativeRevenue = org.cumulativeRevenue + revenue, cumulativeExpenses = org.cumulativeExpenses + payroll)
        }
        val expired = state.emergencies.map { emergency ->
            if (emergency.status == EmergencyStatus.ACTIVE && nextHours > emergency.deadlineHours)
                emergency.copy(status = EmergencyStatus.FAILED, outcome = "Response deadline exceeded.") else emergency
        }
        state = state.copy(elapsedHours = nextHours, tick = state.tick + 1, resources = resources, shelters = shelters,
            challenge = challenge, institutions = institutions, emergencies = expired, revision = state.revision + 1)
    }

    fun beginPuzzle(puzzleId: String): Boolean = lock.withLock {
        val puzzle = state.puzzles.firstOrNull { it.id == puzzleId && !it.solved } ?: return false
        state = state.copy(puzzles = state.puzzles.map { if (it.id == puzzleId) it.copy(openedAtTick = state.tick, openedAtHours = state.elapsedHours) else it }, revision = state.revision + 1)
        true
    }

    fun submitLogicSequence(puzzleId: String, nextNumber: Int): Boolean = lock.withLock {
        val puzzle = state.puzzles.firstOrNull { it.id == puzzleId && it.kind == PuzzleKind.LOGIC && !it.solved } ?: return false
        recordPuzzleAttempt(puzzle, nextNumber == 32)
    }

    fun balanceLever(puzzleId: String, leftMass: Double, leftArmMeters: Double, rightMass: Double, rightArmMeters: Double): Boolean = lock.withLock {
        val puzzle = state.puzzles.firstOrNull { it.id == puzzleId && it.kind == PuzzleKind.PHYSICS && !it.solved } ?: return false
        require(listOf(leftMass, leftArmMeters, rightMass, rightArmMeters).all { it.isFinite() && it > 0.0 })
        val leftTorque = leftMass * leftArmMeters
        val rightTorque = rightMass * rightArmMeters
        recordPuzzleAttempt(puzzle, kotlin.math.abs(leftTorque - rightTorque) <= 0.01)
    }

    fun rotateSpatialPath(puzzleId: String, initialDirection: String, clockwiseQuarterTurns: Int): Boolean = lock.withLock {
        val puzzle = state.puzzles.firstOrNull { it.id == puzzleId && it.kind == PuzzleKind.SPATIAL && !it.solved } ?: return false
        val directions = listOf("north", "east", "south", "west")
        val start = directions.indexOf(initialDirection.trim().lowercase())
        require(start >= 0 && clockwiseQuarterTurns in -4..4)
        val result = directions[Math.floorMod(start + clockwiseQuarterTurns, 4)]
        recordPuzzleAttempt(puzzle, result == "east")
    }

    fun submitPuzzle(puzzleId: String, action: String): Boolean = lock.withLock {
        val puzzle = state.puzzles.firstOrNull { it.id == puzzleId && !it.solved } ?: return false
        if (puzzle.kind != PuzzleKind.TEMPORAL) return false
        val valid = state.elapsedHours - puzzle.openedAtHours >= 0.001 && action.trim().equals(puzzle.solution, true)
        recordPuzzleAttempt(puzzle, valid)
    }

    private fun recordPuzzleAttempt(puzzle: PuzzleState, solved: Boolean): Boolean {
        val updated = puzzle.copy(attempts = puzzle.attempts + 1, solved = solved)
        state = state.copy(puzzles = state.puzzles.map { if (it.id == puzzle.id) updated else it }, revision = state.revision + 1)
        return solved
    }

    fun performPuzzleStep(puzzleId: String, step: String): Boolean = lock.withLock {
        val puzzle = state.puzzles.firstOrNull { it.id == puzzleId && !it.solved } ?: return false
        if (puzzle.kind != PuzzleKind.INTERACTIVE) return false
        val expected = listOf("red", "blue", "green")
        val nextIndex = puzzle.progress
        if (nextIndex !in expected.indices || step.lowercase() != expected[nextIndex]) {
            state = state.copy(puzzles = state.puzzles.map { if (it.id == puzzleId) it.copy(progress = 0, attempts = it.attempts + 1) else it }, revision = state.revision + 1)
            return false
        }
        val progress = nextIndex + 1
        state = state.copy(puzzles = state.puzzles.map { if (it.id == puzzleId) it.copy(progress = progress, solved = progress == expected.size, attempts = it.attempts + 1) else it }, revision = state.revision + 1)
        progress == expected.size
    }

    fun save(file: File) = lock.withLock {
        require(file.parentFile.exists() || file.parentFile.mkdirs())
        val temp = File(file.parentFile, "." + file.name + ".tmp")
        temp.writeText(Json.encodeToString(state))
        try { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
        catch (_: Exception) { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
    }

    fun restore(file: File) = lock.withLock {
        require(file.isFile && file.length() <= 16L * 1024L * 1024L)
        val restored = Json.decodeFromString<SurvivalManagementSnapshot>(file.readText())
        require(restored.schemaVersion == 1 && restored.revision >= 0)
        state = restored
    }

    private fun updateInstitution(updated: InstitutionState) {
        state = state.copy(institutions = state.institutions.map { if (it.id == updated.id) updated else it }, revision = state.revision + 1)
    }

    companion object {
        private fun defaultPuzzles() = listOf(
            PuzzleState("logic-sequence", PuzzleKind.LOGIC, "Sequence lock", "2, 4, 8, 16, ? — enter the next number.", "32"),
            PuzzleState("physics-lever", PuzzleKind.PHYSICS, "Lever balance", "A 2 kg weight is 3 m from the pivot. What mass balances it at 2 m?", "3"),
            PuzzleState("spatial-rotation", PuzzleKind.SPATIAL, "Rotating corridor", "The marked path initially points north. Rotate it clockwise by a quarter turn and enter the resulting direction.", "east"),
            PuzzleState("temporal-gate", PuzzleKind.TEMPORAL, "Timed gate", "Wait for the timed gate to charge, then enter OPEN.", "open"),
            PuzzleState("interactive-switches", PuzzleKind.INTERACTIVE, "Power sequence", "Activate the switches in order: red, blue, green.", "red,blue,green")
        )
    }
}
